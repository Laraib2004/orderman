package com.ordrino.orderman;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.Query;
import com.google.firebase.firestore.QuerySnapshot;
import com.google.firebase.firestore.WriteBatch;

import org.json.JSONException;
import org.json.JSONObject;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Daily closing ("chiusura giornaliera", Z report) on the restaurant's Epson fiscal printers.
 *
 * Each fiscal printer is its own cash register, so each closes its own day, with its own card
 * here. The day is not "today" but every sale of that printer not closed yet (see {@link Sale}),
 * so a payment can never slip through: anything missed by one closing is in the next. Before
 * closing, open bills and receipts the printer never confirmed are listed. The printer reports its
 * own day total; Ordrino compares it with the receipts it printed there and saves the closing with
 * the money by payment method.
 */
public class DailyClosingActivity extends BaseActivity {

    private static final String TAG = "DailyClosing";
    private static final String PREFS = "daily_closing";
    // A closing a printer did but Ordrino couldn't save yet, per printer: {"id": ..., "printer": {...}}
    private static final String UNSAVED = "unsaved_closing_";
    private static final int BATCH_LIMIT = 450; // Firestore allows 500 writes per batch

    private final FirebaseFirestore db = FirebaseFirestore.getInstance();
    private DocumentReference restaurantRef;
    private PaymentSettings settings;
    private final List<Integer> openTables = new ArrayList<>();
    private final List<Button> buttons = new ArrayList<>();

    private View progress;
    private TextView warnings;
    private LinearLayout printerCards;
    private TextView history;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_daily_closing);
        String restaurantId = getIntent().getStringExtra(LoginActivity.EXTRA_RESTAURANT_ID);
        if (restaurantId == null) {
            finish();
            return;
        }
        restaurantRef = db.collection("restaurants").document(restaurantId);
        progress = findViewById(R.id.progress_closing);
        warnings = findViewById(R.id.text_closing_warnings);
        printerCards = findViewById(R.id.list_closing_printers);
        history = findViewById(R.id.text_closing_history);

        restaurantRef.get().addOnSuccessListener(restaurant -> {
            settings = PaymentSettings.from(restaurant);
            if (!settings.printsOnEpson() || settings.fiscalPrinters.isEmpty()) {
                progress.setVisibility(View.GONE);
                warnings.setText(R.string.closing_not_epson);
                warnings.setVisibility(View.VISIBLE);
                return;
            }
            for (Printers.Fiscal printer : settings.fiscalPrinters) {
                String unsaved = prefs().getString(UNSAVED + printer.id, null);
                if (unsaved != null) askToSaveAgain(printer, unsaved, getString(R.string.closing_save_pending));
            }
            load();
        }).addOnFailureListener(this::loadFailed);
    }

    // ---- What has not been closed yet ----

    private void load() {
        progress.setVisibility(View.VISIBLE);
        restaurantRef.collection("tables").whereGreaterThan("totalPrice", 0).get()
                .addOnSuccessListener(tables -> {
                    openTables.clear();
                    for (DocumentSnapshot table : tables) {
                        Long number = table.getLong("number");
                        if (number != null) openTables.add(number.intValue());
                    }
                    Collections.sort(openTables);
                    unclosedSales().get().addOnSuccessListener(this::showSales).addOnFailureListener(this::loadFailed);
                })
                .addOnFailureListener(this::loadFailed);
        restaurantRef.collection("closures").orderBy("created_at", Query.Direction.DESCENDING).limit(10).get()
                .addOnSuccessListener(this::showHistory);
    }

    private Query unclosedSales() {
        return restaurantRef.collection("sales").whereEqualTo(Sale.CLOSURE, null);
    }

    /**
     * The printer a sale belongs to. Sales without one (from before several printers, a printer
     * that was removed, or a receipt not from a printer) count for the first printer.
     */
    private boolean belongsTo(DocumentSnapshot sale, Printers.Fiscal printer) {
        String id = sale.getString(Sale.PRINTER);
        Printers.Fiscal own = id != null ? Printers.byId(settings.fiscalPrinters, id) : null;
        if (own == null) own = settings.fiscalPrinters.get(0);
        return own.id.equals(printer.id);
    }

    private void showSales(QuerySnapshot sales) {
        progress.setVisibility(View.GONE);
        StringBuilder warning = new StringBuilder();
        if (!openTables.isEmpty()) warning.append(getString(R.string.closing_warn_open, join(openTables)));

        printerCards.removeAllViews();
        buttons.clear();
        boolean several = settings.fiscalPrinters.size() > 1;
        for (Printers.Fiscal printer : settings.fiscalPrinters) {
            DailyTotals sum = new DailyTotals();
            List<String> unconfirmedTables = new ArrayList<>();
            for (DocumentSnapshot sale : sales) {
                if (!belongsTo(sale, printer)) continue;
                sum.add(sale.getData());
                if (Sale.RECEIPT_EPSON.equals(sale.getString(Sale.RECEIPT))
                        && !Boolean.TRUE.equals(sale.getBoolean(Sale.RECEIPT_CONFIRMED))) {
                    Long table = sale.getLong(Sale.TABLE);
                    unconfirmedTables.add(table != null ? String.valueOf(table) : "?");
                }
            }
            if (sum.receiptsNotConfirmed > 0) {
                if (warning.length() > 0) warning.append("\n\n");
                if (several) warning.append(Printers.label(printer)).append(": ");
                warning.append(getString(R.string.closing_warn_unconfirmed, sum.receiptsNotConfirmed,
                        android.text.TextUtils.join(", ", unconfirmedTables)));
            }

            View card = getLayoutInflater().inflate(R.layout.item_closing_printer, printerCards, false);
            ((TextView) card.findViewById(R.id.text_closing_printer)).setText(several
                    ? getString(R.string.closing_printer_title, Printers.label(printer))
                    : getString(R.string.closing_totals_title));
            ((TextView) card.findViewById(R.id.text_closing_totals)).setText(describe(sum));
            Button reading = card.findViewById(R.id.button_closing_reading);
            Button close = card.findViewById(R.id.button_closing_close);
            reading.setOnClickListener(v -> printReading(printer));
            close.setOnClickListener(v -> confirmClosing(printer));
            buttons.add(reading);
            buttons.add(close);
            printerCards.addView(card);
        }
        warnings.setText(warning);
        warnings.setVisibility(warning.length() > 0 ? View.VISIBLE : View.GONE);
    }

    private String describe(DailyTotals sum) {
        StringBuilder text = new StringBuilder();
        text.append(getString(R.string.closing_line_payments, sum.payments));
        text.append('\n').append(getString(R.string.closing_line_cash, euros(sum.cashCents)));
        text.append('\n').append(getString(R.string.closing_line_card, euros(sum.cardCents)));
        for (Map.Entry<String, Long> via : sum.cardByVia.entrySet()) {
            text.append('\n').append(getString(R.string.closing_line_card_via, viaName(via.getKey()), euros(via.getValue())));
        }
        if (sum.registerCents > 0) {
            text.append('\n').append(getString(R.string.closing_line_register, euros(sum.registerCents)));
        }
        text.append('\n').append(getString(R.string.closing_line_tips, euros(sum.tipCents)));
        text.append('\n').append(getString(R.string.closing_line_total, euros(sum.totalCents())));
        text.append("\n\n").append(getString(R.string.closing_line_printer, sum.epsonReceipts, euros(sum.epsonCents)));
        return text.toString();
    }

    private String viaName(String via) {
        switch (via) {
            case "stripe": return getString(R.string.via_stripe);
            case "sumup": return getString(R.string.via_sumup);
            case "nexi": return getString(R.string.via_nexi);
            case "own_terminal": return getString(R.string.via_own_terminal);
            default: return getString(R.string.via_other);
        }
    }

    private void showHistory(QuerySnapshot closures) {
        if (closures.isEmpty()) return;
        DateFormat format = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);
        boolean several = settings != null && settings.fiscalPrinters.size() > 1;
        StringBuilder text = new StringBuilder();
        for (DocumentSnapshot closure : closures) {
            Timestamp when = closure.getTimestamp("created_at");
            String number = closure.getString("z_number");
            Long ordrino = closure.getLong("epson_cents");
            Long difference = closure.getLong("difference_cents");
            String printerName = closure.getString("printer_name");
            if (text.length() > 0) text.append('\n');
            if (several && printerName != null && !printerName.isEmpty()) text.append(printerName).append(" · ");
            text.append(getString(R.string.closing_history_line,
                    when != null ? format.format(when.toDate()) : "…",
                    number != null ? number : "–",
                    euros(ordrino != null ? ordrino : 0)));
            if (difference != null && difference != 0) {
                text.append(getString(R.string.closing_history_difference, euros(difference)));
            }
        }
        history.setText(text);
    }

    // ---- X reading: totals on paper, nothing closed ----

    private void printReading(Printers.Fiscal printer) {
        setBusy(true, R.string.closing_reading_running);
        new Thread(() -> {
            String error = null;
            try {
                EpsonFiscalPrinter.Result result = EpsonFiscalPrinter.printReport(printer.ip, EpsonFiscalPrinter.Report.READING);
                if (!result.success) error = result.message(this);
            } catch (Exception e) {
                error = EpsonFiscalPrinter.describe(this, e);
            }
            final String failure = error;
            runOnUiThread(() -> {
                setBusy(false, 0);
                if (failure == null) Toast.makeText(this, R.string.closing_reading_done, Toast.LENGTH_LONG).show();
                else showMessage(R.string.closing_reading_failed_title, failure);
            });
        }).start();
    }

    // ---- Z closing ----

    private void confirmClosing(Printers.Fiscal printer) {
        String message = getString(R.string.closing_confirm_message);
        if (settings.fiscalPrinters.size() > 1) {
            message = getString(R.string.closing_confirm_printer, Printers.label(printer)) + "\n\n" + message;
        }
        if (!openTables.isEmpty()) message += "\n\n" + getString(R.string.closing_warn_open, join(openTables));
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.closing_confirm_title)
                .setMessage(message)
                .setPositiveButton(R.string.closing_close, (d, w) -> runClosing(printer))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void runClosing(Printers.Fiscal printer) {
        setBusy(true, R.string.closing_running);
        new Thread(() -> {
            EpsonFiscalPrinter.Result result = null;
            Exception error = null;
            try {
                result = EpsonFiscalPrinter.printReport(printer.ip, EpsonFiscalPrinter.Report.CLOSING);
            } catch (Exception e) {
                error = e;
            }
            final EpsonFiscalPrinter.Result closed = result;
            final Exception failure = error;
            runOnUiThread(() -> {
                setBusy(false, 0);
                if (failure instanceof EpsonFiscalPrinter.NoAnswerException) {
                    // It may have closed: only the paper can tell
                    new MaterialAlertDialogBuilder(this)
                            .setTitle(R.string.closing_no_answer_title)
                            .setMessage(R.string.closing_no_answer_message)
                            .setCancelable(false)
                            .setPositiveButton(R.string.closing_it_printed, (d, w) -> save(printer, newClosingId(), null))
                            .setNeutralButton(R.string.closing_nothing_printed, (d, w) -> runClosing(printer))
                            .setNegativeButton(R.string.cancel, null)
                            .show();
                } else if (failure != null) {
                    showMessage(R.string.closing_failed_title, EpsonFiscalPrinter.describe(this, failure));
                } else if (!closed.success) {
                    showMessage(R.string.closing_failed_title, closed.message(this));
                } else {
                    save(printer, newClosingId(), closed.info);
                }
            });
        }).start();
    }

    /**
     * Saves the closing and marks every sale of this printer not closed yet as part of it.
     * {@code printerInfo} is null when staff confirmed the closing from the paper because the
     * printer didn't answer.
     */
    private void save(Printers.Fiscal printer, String closingId, Map<String, String> printerInfo) {
        // Remember it first: if saving fails, the printer's closing is not lost
        String pending = toJson(closingId, printerInfo);
        prefs().edit().putString(UNSAVED + printer.id, pending).apply();
        setBusy(true, R.string.closing_saving);
        DocumentReference closureRef = restaurantRef.collection("closures").document(closingId);
        closureRef.get().addOnSuccessListener(existing -> {
            if (existing.exists()) {
                // An earlier attempt got through after all
                prefs().edit().remove(UNSAVED + printer.id).apply();
                setBusy(false, 0);
                load();
                return;
            }
            saveNew(printer, closureRef, printerInfo, pending);
        }).addOnFailureListener(e -> {
            setBusy(false, 0);
            askToSaveAgain(printer, pending, getString(R.string.closing_save_failed, e.getMessage()));
        });
    }

    private void saveNew(Printers.Fiscal printer, DocumentReference closureRef, Map<String, String> printerInfo,
                         String pending) {
        unclosedSales().get().addOnSuccessListener(all -> {
            List<DocumentSnapshot> sales = new ArrayList<>();
            DailyTotals sum = new DailyTotals();
            for (DocumentSnapshot sale : all) {
                if (!belongsTo(sale, printer)) continue;
                sales.add(sale);
                sum.add(sale.getData());
            }
            Long printerCents = printerInfo != null ? EpsonFiscalPrinter.cents(printerInfo.get("dailyAmount")) : null;
            Long difference = sum.differenceTo(printerCents);

            Map<String, Object> closure = new HashMap<>();
            FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
            closure.put("created_at", FieldValue.serverTimestamp());
            closure.put("by_uid", user != null ? user.getUid() : null);
            closure.put("printer_id", printer.id);
            closure.put("printer_name", Printers.label(printer));
            closure.put("confirmed_by_printer", printerInfo != null);
            closure.put("z_number", printerInfo != null ? printerInfo.get("zRepNumber") : null);
            closure.put("printer_serial", printerInfo != null ? printerInfo.get("serialNumber") : null);
            closure.put("printer_daily_cents", printerCents);
            closure.put("difference_cents", difference);
            closure.put("payments", sum.payments);
            closure.put("cash_cents", sum.cashCents);
            closure.put("card_cents", sum.cardCents);
            closure.put("card_by_via", new HashMap<>(sum.cardByVia));
            closure.put("register_cents", sum.registerCents);
            closure.put("tip_cents", sum.tipCents);
            closure.put("total_cents", sum.totalCents());
            closure.put("epson_cents", sum.epsonCents);
            closure.put("epson_receipts", sum.epsonReceipts);
            closure.put("receipts_not_confirmed", sum.receiptsNotConfirmed);
            closure.put("open_tables", new ArrayList<>(openTables));

            // The closing and its first sales in one batch, the rest in further batches
            List<WriteBatch> batches = new ArrayList<>();
            WriteBatch batch = db.batch();
            batch.set(closureRef, closure);
            int writes = 1;
            for (DocumentSnapshot sale : sales) {
                if (writes == BATCH_LIMIT) {
                    batches.add(batch);
                    batch = db.batch();
                    writes = 0;
                }
                batch.update(sale.getReference(), Sale.CLOSURE, closureRef.getId());
                writes++;
            }
            batches.add(batch);
            commit(batches, 0, () -> {
                prefs().edit().remove(UNSAVED + printer.id).apply();
                setBusy(false, 0);
                showResult(printerInfo, sum, printerCents, difference);
                load();
            }, e -> {
                setBusy(false, 0);
                AppLog.e(TAG, "Closing done on the printer but not saved", e);
                askToSaveAgain(printer, pending, getString(R.string.closing_save_failed, e.getMessage()));
            });
        }).addOnFailureListener(e -> {
            setBusy(false, 0);
            askToSaveAgain(printer, pending, getString(R.string.closing_save_failed, e.getMessage()));
        });
    }

    private void commit(List<WriteBatch> batches, int index, Runnable done, java.util.function.Consumer<Exception> failed) {
        if (index == batches.size()) {
            done.run();
            return;
        }
        batches.get(index).commit()
                .addOnSuccessListener(v -> commit(batches, index + 1, done, failed))
                .addOnFailureListener(failed::accept);
    }

    private void showResult(Map<String, String> printerInfo, DailyTotals sum, Long printerCents, Long difference) {
        String number = printerInfo != null && printerInfo.get("zRepNumber") != null ? printerInfo.get("zRepNumber") : "–";
        String message;
        if (printerCents == null) {
            message = getString(R.string.closing_done_unknown, number, euros(sum.epsonCents));
        } else if (difference == 0) {
            message = getString(R.string.closing_done_match, number, euros(printerCents), euros(sum.epsonCents));
        } else {
            message = getString(R.string.closing_done_difference, number, euros(printerCents),
                    euros(sum.epsonCents), euros(difference));
        }
        showMessage(R.string.closing_done_title, message);
    }

    private void askToSaveAgain(Printers.Fiscal printer, String pending, String message) {
        if (settings.fiscalPrinters.size() > 1) message = Printers.label(printer) + ": " + message;
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.closing_not_saved_title)
                .setMessage(message)
                .setCancelable(false)
                .setPositiveButton(R.string.closing_save_again, (d, w) ->
                        save(printer, closingIdOf(pending), printerInfoOf(pending)))
                .setNegativeButton(R.string.later, null)
                .show();
    }

    // ---- Helpers ----

    private void setBusy(boolean busy, int messageRes) {
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        for (Button button : buttons) button.setEnabled(!busy);
        if (busy && messageRes != 0) Toast.makeText(this, messageRes, Toast.LENGTH_LONG).show();
    }

    private void showMessage(int title, String message) {
        if (isFinishing()) return;
        new MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton(R.string.ok, null)
                .show();
    }

    private void loadFailed(Exception e) {
        progress.setVisibility(View.GONE);
        AppLog.e(TAG, "Loading the day failed", e);
        warnings.setText(getString(R.string.closing_load_failed, e.getMessage()));
        warnings.setVisibility(View.VISIBLE);
    }

    private SharedPreferences prefs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    private static String euros(long cents) {
        return Money.format(cents / 100.0);
    }

    private static String join(List<Integer> numbers) {
        return android.text.TextUtils.join(", ", numbers);
    }

    private String newClosingId() {
        return restaurantRef.collection("closures").document().getId();
    }

    // No "printer" means the closing was confirmed from the paper
    private static String toJson(String closingId, Map<String, String> info) {
        try {
            JSONObject json = new JSONObject().put("id", closingId);
            if (info != null) json.put("printer", new JSONObject(info));
            return json.toString();
        } catch (JSONException e) {
            return "{}";
        }
    }

    private String closingIdOf(String pending) {
        try {
            return new JSONObject(pending).getString("id");
        } catch (JSONException e) {
            return newClosingId();
        }
    }

    private static Map<String, String> printerInfoOf(String pending) {
        try {
            JSONObject object = new JSONObject(pending).optJSONObject("printer");
            if (object == null) return null;
            Map<String, String> info = new HashMap<>();
            for (Iterator<String> keys = object.keys(); keys.hasNext(); ) {
                String key = keys.next();
                info.put(key, object.getString(key));
            }
            return info;
        } catch (JSONException e) {
            return null;
        }
    }
}
