package com.ordrino.orderman;

import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Business details printed on fiscal receipts, the default VAT rate, and how this restaurant
 * issues receipts (A-Cube or its own Epson printer) and takes cards (Stripe, SumUp, Nexi or its own terminal).
 * Managers only; the Firestore rules allow exactly these fields.
 */
public class RestaurantSettingsActivity extends BaseActivity {

    // Printer departments the manager can set, by VAT code (and tips)
    private static final String[] DEPARTMENTS = {"22", "10", "5", "4", EpsonFiscalPrinter.TIP_DEPARTMENT_KEY};

    private DocumentReference restaurantRef;
    private EditText name, address, postalCode, city, province, vatNumber, quickNotes;
    // RT fiscal printers, one row each (item_printer_row); the row's tag is the printer's id
    private LinearLayout fiscalList;
    // Ticket printer address by station
    private final Map<String, EditText> stationFields = new HashMap<>();
    private EditText nexiIp, nexiPort, nexiTerminalId;
    private final Map<String, EditText> departmentFields = new HashMap<>();
    private RadioGroup receipts, cardMode;
    private String backendUrl;
    private String restaurantId;
    private boolean retryStatusOnClick;
    private boolean stripeStatusLoaded;
    private boolean sumupStatusLoaded;
    private Spinner defaultVat;
    private Button save;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_restaurant_settings);
        setTitle(R.string.title_settings);

        restaurantId = getIntent().getStringExtra(LoginActivity.EXTRA_RESTAURANT_ID);
        if (restaurantId == null) {
            finish();
            return;
        }
        restaurantRef = FirebaseFirestore.getInstance().collection("restaurants").document(restaurantId);

        name = findViewById(R.id.edit_settings_name);
        address = findViewById(R.id.edit_settings_address);
        postalCode = findViewById(R.id.edit_settings_postal_code);
        city = findViewById(R.id.edit_settings_city);
        province = findViewById(R.id.edit_settings_province);
        vatNumber = findViewById(R.id.edit_settings_vat_number);
        quickNotes = findViewById(R.id.edit_settings_quick_notes);
        fiscalList = findViewById(R.id.list_fiscal_printers);
        nexiIp = findViewById(R.id.edit_nexi_ip);
        nexiPort = findViewById(R.id.edit_nexi_port);
        nexiTerminalId = findViewById(R.id.edit_nexi_terminal_id);
        defaultVat = findViewById(R.id.spinner_settings_default_vat);
        receipts = findViewById(R.id.radio_receipts);
        cardMode = findViewById(R.id.radio_card_mode);
        save = findViewById(R.id.button_save_settings);

        ArrayAdapter<String> vatAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, VatRate.labels(this));
        vatAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        defaultVat.setAdapter(vatAdapter);
        addDepartmentFields();
        addStationRows();

        receipts.setOnCheckedChangeListener((group, id) -> findViewById(R.id.group_epson)
                .setVisibility(id == R.id.radio_receipts_epson ? View.VISIBLE : View.GONE));
        cardMode.setOnCheckedChangeListener((group, id) -> showCardMode(id));
        findViewById(R.id.button_sumup_connect).setOnClickListener(v -> connectSumup());
        findViewById(R.id.button_sumup_key).setOnClickListener(v -> askSumupKey());
        findViewById(R.id.button_sumup_pair).setOnClickListener(v -> askPairingCode());
        findViewById(R.id.button_add_fiscal_printer).setOnClickListener(v -> addFiscalRow(null));
        findViewById(R.id.button_test_nexi).setOnClickListener(v -> testNexi());
        findViewById(R.id.button_pos_link).setOnClickListener(v -> PosLink.show(this, restaurantId, backendUrl,
                cardMode.getCheckedRadioButtonId() != R.id.radio_card_stripe, receiptDevice()));

        save.setEnabled(false);
        restaurantRef.get()
                .addOnSuccessListener(this::show)
                .addOnFailureListener(e -> Toast.makeText(this, getString(R.string.settings_load_failed, e.getMessage()), Toast.LENGTH_LONG).show());
        save.setOnClickListener(v -> saveSettings());
        findViewById(R.id.button_card_payments).setOnClickListener(v -> {
            if (retryStatusOnClick) loadCardPaymentStatus();
            else openCardPaymentSetup();
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Coming back from the Stripe or SumUp page: show the new state
        if (backendUrl != null && cardMode.getCheckedRadioButtonId() == R.id.radio_card_stripe) loadCardPaymentStatus();
        if (backendUrl != null && cardMode.getCheckedRadioButtonId() == R.id.radio_card_sumup) loadSumupStatus();
    }

    private void addDepartmentFields() {
        LinearLayout group = findViewById(R.id.group_departments);
        float density = getResources().getDisplayMetrics().density;
        for (String department : DEPARTMENTS) {
            String text = EpsonFiscalPrinter.TIP_DEPARTMENT_KEY.equals(department)
                    ? getString(R.string.vat_tips) : getString(R.string.vat_short, department);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(Math.round(56 * density));

            TextView label = new TextView(this);
            label.setText(text);
            label.setTextSize(18);
            label.setTextColor(getColor(R.color.text_primary));
            row.addView(label, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

            EditText number = new EditText(this);
            number.setInputType(InputType.TYPE_CLASS_NUMBER);
            number.setTextSize(20);
            number.setGravity(Gravity.CENTER);
            number.setHint(EpsonFiscalPrinter.departmentFor(department, null));
            number.setContentDescription(getString(R.string.epson_department_desc, text));
            row.addView(number, new LinearLayout.LayoutParams(Math.round(88 * density), LinearLayout.LayoutParams.WRAP_CONTENT));

            departmentFields.put(department, number);
            group.addView(row);
        }
    }

    private void showCardMode(int checkedId) {
        boolean stripe = checkedId == R.id.radio_card_stripe;
        boolean sumup = checkedId == R.id.radio_card_sumup;
        findViewById(R.id.group_stripe).setVisibility(stripe ? View.VISIBLE : View.GONE);
        findViewById(R.id.group_sumup).setVisibility(sumup ? View.VISIBLE : View.GONE);
        findViewById(R.id.group_nexi).setVisibility(checkedId == R.id.radio_card_nexi ? View.VISIBLE : View.GONE);
        findViewById(R.id.text_own_terminal_help).setVisibility(checkedId == R.id.radio_card_own_terminal ? View.VISIBLE : View.GONE);
        if (stripe && backendUrl != null && !stripeStatusLoaded) loadCardPaymentStatus();
        if (sumup && backendUrl != null && !sumupStatusLoaded) loadSumupStatus();
    }

    /** SumUp: account connected? terminal paired and online? */
    private void loadSumupStatus() {
        sumupStatusLoaded = true;
        TextView status = findViewById(R.id.text_sumup_status);
        Button pair = findViewById(R.id.button_sumup_pair);
        status.setText(R.string.sumup_status_checking);
        showChecking(status, true);
        new CustomConnectionTokenProvider(restaurantId, backendUrl).request("GET", "/sumup/status", null,
                new CustomConnectionTokenProvider.JsonCallback() {
                    @Override
                    public void onSuccess(JSONObject response) {
                        showChecking(status, false);
                        boolean configured = response.optBoolean("configured");
                        pair.setEnabled(configured);
                        // The SumUp login is the normal way; the API key stays for testing
                        Button connect = findViewById(R.id.button_sumup_connect);
                        connect.setVisibility(response.optBoolean("oauth_available") ? View.VISIBLE : View.GONE);
                        connect.setText(configured && "oauth".equals(response.optString("connected_by"))
                                ? R.string.sumup_reconnect : R.string.sumup_connect);
                        if (!configured) {
                            status.setText(response.optBoolean("oauth_available")
                                    ? R.string.sumup_status_not_set_up : R.string.sumup_status_not_set_up_key);
                        } else if (!response.optBoolean("paired")) {
                            status.setText(getString(R.string.sumup_status_account, response.optString("merchant_code")));
                        } else if (response.isNull("online")) {
                            status.setText(R.string.sumup_status_paired);
                        } else {
                            status.setText(response.optBoolean("online") ? R.string.sumup_status_ready : R.string.sumup_status_offline);
                        }
                    }

                    @Override
                    public void onFailure(Exception e) {
                        sumupStatusLoaded = false;
                        showChecking(status, false);
                        status.setText(getString(R.string.sumup_status_failed, e.getMessage()));
                    }
                });
    }

    /** A status still being checked: brand blue, italic and gently pulsing; then normal text. */
    private void showChecking(TextView status, boolean checking) {
        status.animate().cancel();
        status.setTextColor(getColor(checking ? R.color.brand : R.color.text_primary));
        status.setTypeface(null, checking ? Typeface.ITALIC : Typeface.NORMAL);
        status.setAlpha(1f);
        if (checking) pulse(status);
    }

    private static void pulse(TextView view) {
        if (!view.isAttachedToWindow()) return; // screen closed
        view.animate().alpha(view.getAlpha() < 1f ? 1f : 0.45f).setDuration(700)
                .withEndAction(() -> pulse(view)).start();
    }

    // Opens SumUp's own login page in the browser; Ordrino never sees the SumUp password
    private void connectSumup() {
        Button connect = findViewById(R.id.button_sumup_connect);
        connect.setEnabled(false);
        new CustomConnectionTokenProvider(restaurantId, backendUrl).request("POST", "/sumup/oauth/start", new JSONObject(),
                new CustomConnectionTokenProvider.JsonCallback() {
                    @Override
                    public void onSuccess(JSONObject response) {
                        connect.setEnabled(true);
                        sumupStatusLoaded = false;
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(response.optString("url"))));
                    }

                    @Override
                    public void onFailure(Exception e) {
                        connect.setEnabled(true);
                        if (isFinishing()) return;
                        new MaterialAlertDialogBuilder(RestaurantSettingsActivity.this)
                                .setTitle(R.string.sumup_title)
                                .setMessage(e.getMessage())
                                .setPositiveButton(R.string.ok, null)
                                .show();
                    }
                });
    }

    private void askSumupKey() {
        EditText key = new EditText(this);
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setHint(R.string.sumup_key_hint);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.sumup_enter_key)
                .setMessage(R.string.sumup_key_where)
                .setView(padded(key))
                .setPositiveButton(R.string.save, (d, w) -> sendToSumup("/sumup/setup", "api_key", text(key),
                        response -> getString(R.string.sumup_key_saved, response.optString("merchant_code"))))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void askPairingCode() {
        EditText code = new EditText(this);
        code.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        code.setHint(R.string.sumup_pair_hint);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.sumup_pair)
                .setMessage(R.string.sumup_pair_steps)
                .setView(padded(code))
                .setPositiveButton(R.string.sumup_pair_button, (d, w) -> sendToSumup("/sumup/pair", "pairing_code", text(code),
                        response -> getString(R.string.sumup_paired)))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private interface Message {
        String of(JSONObject response);
    }

    private void sendToSumup(String path, String field, String value, Message done) {
        if (value.isEmpty()) return;
        JSONObject body = new JSONObject();
        try {
            body.put(field, value);
        } catch (Exception ignored) {
            // a string value never fails
        }
        TextView status = findViewById(R.id.text_sumup_status);
        status.setText(R.string.sumup_status_checking);
        new CustomConnectionTokenProvider(restaurantId, backendUrl).request("POST", path, body,
                new CustomConnectionTokenProvider.JsonCallback() {
                    @Override
                    public void onSuccess(JSONObject response) {
                        Toast.makeText(RestaurantSettingsActivity.this, done.of(response), Toast.LENGTH_LONG).show();
                        loadSumupStatus();
                    }

                    @Override
                    public void onFailure(Exception e) {
                        if (isFinishing()) return;
                        loadSumupStatus();
                        new MaterialAlertDialogBuilder(RestaurantSettingsActivity.this)
                                .setTitle(R.string.sumup_title)
                                .setMessage(e.getMessage())
                                .setPositiveButton(R.string.ok, null)
                                .show();
                    }
                });
    }

    // An input field with the dialog's usual side margins
    private View padded(EditText field) {
        LinearLayout frame = new LinearLayout(this);
        int side = Math.round(24 * getResources().getDisplayMetrics().density);
        frame.setPadding(side, 0, side, 0);
        frame.addView(field, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return frame;
    }

    /** Where this restaurant's receipts are stored, for the POS link: the device the cards are linked to. */
    private int receiptDevice() {
        int id = receipts.getCheckedRadioButtonId();
        if (id == R.id.radio_receipts_epson) return R.string.pos_link_device_epson;
        if (id == R.id.radio_receipts_register) return R.string.pos_link_device_register;
        return R.string.pos_link_device_acube;
    }

    /** Port the manager typed, or 0 when it isn't a valid port number. */
    private int nexiPortValue() {
        try {
            int port = Integer.parseInt(text(nexiPort));
            return port > 0 && port <= 65535 ? port : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // Asks the Nexi terminal for its last result: nothing is paid or printed
    private void testNexi() {
        if (!EpsonFiscalPrinter.isLocalAddress(text(nexiIp))) {
            nexiIp.setError(getString(R.string.nexi_ip_invalid));
            return;
        }
        if (nexiPortValue() == 0) {
            nexiPort.setError(getString(R.string.nexi_port_invalid));
            return;
        }
        Button test = findViewById(R.id.button_test_nexi);
        test.setEnabled(false);
        test.setText(R.string.nexi_testing);
        NexiEcr terminal = new NexiEcr(text(nexiIp), nexiPortValue(), text(nexiTerminalId), null);
        new Thread(() -> {
            String message;
            try {
                terminal.lastResult(NexiEcr.QUICK_RESULT_TIMEOUT_MS);
                message = getString(R.string.nexi_test_ok);
            } catch (NexiEcr.EcrException e) {
                // A terminal that confirmed the request but has no saved result yet is reachable too
                message = e.mayHavePaid ? getString(R.string.nexi_test_ok) : getString(R.string.nexi_test_failed);
            }
            final String shown = message;
            runOnUiThread(() -> {
                test.setEnabled(true);
                test.setText(R.string.nexi_test);
                if (isFinishing()) return;
                new MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.nexi_test)
                        .setMessage(shown)
                        .setPositiveButton(R.string.ok, null)
                        .show();
            });
        }).start();
    }

    /** A fiscal printer's row; {@code printer} null for a new, empty one. */
    private void addFiscalRow(Printers.Fiscal printer) {
        View row = getLayoutInflater().inflate(R.layout.item_printer_row, fiscalList, false);
        row.setTag(printer != null ? printer.id : restaurantRef.collection("closures").document().getId());
        EditText printerName = row.findViewById(R.id.edit_printer_name);
        EditText ip = row.findViewById(R.id.edit_printer_ip);
        if (printer != null) {
            printerName.setText(printer.name);
            ip.setText(printer.ip);
        }
        row.findViewById(R.id.button_printer_test).setOnClickListener(v ->
                testPrinter(ip, (Button) v, false, null));
        row.findViewById(R.id.button_printer_remove).setOnClickListener(v -> fiscalList.removeView(row));
        fiscalList.addView(row);
    }

    private void addStationRows() {
        LinearLayout list = findViewById(R.id.list_station_printers);
        for (String station : Station.ALL) {
            View row = getLayoutInflater().inflate(R.layout.item_printer_row, list, false);
            TextView label = row.findViewById(R.id.text_printer_station);
            label.setText(Station.label(station));
            label.setVisibility(View.VISIBLE);
            row.findViewById(R.id.layout_printer_name).setVisibility(View.GONE);
            row.findViewById(R.id.button_printer_remove).setVisibility(View.GONE);
            EditText ip = row.findViewById(R.id.edit_printer_ip);
            Button test = row.findViewById(R.id.button_printer_test);
            test.setText(R.string.ticket_printer_test);
            test.setOnClickListener(v -> testPrinter(ip, test, true, getString(Station.label(station))));
            stationFields.put(station, ip);
            list.addView(row);
        }
    }

    /**
     * A fiscal printer is only asked for its state (nothing printed); a ticket printer prints a
     * short test ticket, so staff see which printer it is.
     */
    private void testPrinter(EditText field, Button test, boolean ticket, String station) {
        String ip = text(field);
        int idleText = ticket ? R.string.ticket_printer_test : R.string.epson_test;
        if (!EpsonFiscalPrinter.isLocalAddress(ip)) {
            field.setError(getString(R.string.epson_ip_invalid));
            return;
        }
        test.setEnabled(false);
        test.setText(R.string.epson_testing);
        new Thread(() -> {
            String message;
            try {
                EpsonFiscalPrinter.Result result = ticket
                        ? TicketPrinter.print(ip, TicketPrinter.testXml("Ordrino · " + station))
                        : EpsonFiscalPrinter.checkStatus(ip);
                message = result.success ? getString(ticket ? R.string.ticket_printer_test_ok : R.string.epson_test_ok)
                        : getString(R.string.epson_test_failed, result.message(this));
            } catch (Exception e) {
                message = getString(R.string.epson_test_failed, EpsonFiscalPrinter.describe(this, e));
            }
            final String shown = message;
            runOnUiThread(() -> {
                test.setEnabled(true);
                test.setText(idleText);
                if (isFinishing()) return;
                new MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.epson_test_title)
                        .setMessage(shown)
                        .setPositiveButton(R.string.ok, null)
                        .show();
            });
        }).start();
    }

    private void loadCardPaymentStatus() {
        stripeStatusLoaded = true;
        TextView status = findViewById(R.id.text_card_payments_status);
        Button button = findViewById(R.id.button_card_payments);
        status.setText(R.string.card_payments_checking);
        button.setVisibility(View.GONE);
        // The free server sleeps when idle and needs up to a minute to wake up
        status.postDelayed(() -> {
            if (getString(R.string.card_payments_checking).contentEquals(status.getText())) {
                status.setText(R.string.card_payments_waking_up);
            }
        }, 4000);
        new CustomConnectionTokenProvider(restaurantId, backendUrl).fetchCardPaymentStatus(
                new CustomConnectionTokenProvider.TextCallback() {
                    @Override
                    public void onSuccess(String value) {
                        retryStatusOnClick = false;
                        button.setVisibility(View.VISIBLE);
                        if ("ready".equals(value)) {
                            status.setText(R.string.card_payments_ready);
                            button.setText(R.string.card_payments_manage);
                        } else if ("unfinished".equals(value)) {
                            status.setText(R.string.card_payments_unfinished);
                            button.setText(R.string.card_payments_continue);
                        } else {
                            status.setText(R.string.card_payments_not_set_up);
                            button.setText(R.string.card_payments_set_up);
                        }
                    }

                    @Override
                    public void onFailure(Exception e) {
                        String reason = e instanceof java.net.SocketTimeoutException
                                ? getString(R.string.card_payments_timeout) : e.getMessage();
                        status.setText(getString(R.string.card_payments_unknown, reason));
                        button.setVisibility(View.VISIBLE);
                        button.setText(R.string.try_again);
                        retryStatusOnClick = true;
                    }
                });
    }

    // Opens Stripe's own page in the browser; Ordrino never sees bank details
    private void openCardPaymentSetup() {
        Button button = findViewById(R.id.button_card_payments);
        button.setEnabled(false);
        new CustomConnectionTokenProvider(restaurantId, backendUrl).startCardPaymentSetup(
                new CustomConnectionTokenProvider.TextCallback() {
                    @Override
                    public void onSuccess(String url) {
                        button.setEnabled(true);
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                    }

                    @Override
                    public void onFailure(Exception e) {
                        button.setEnabled(true);
                        Toast.makeText(RestaurantSettingsActivity.this, e.getMessage(), Toast.LENGTH_LONG).show();
                    }
                });
    }

    private void show(DocumentSnapshot doc) {
        name.setText(doc.getString("name"));
        address.setText(doc.getString("address"));
        postalCode.setText(doc.getString("postal_code"));
        city.setText(doc.getString("city"));
        province.setText(doc.getString("province"));
        vatNumber.setText(doc.getString("vat_number"));
        defaultVat.setSelection(VatRate.indexOf(doc.getString("default_vat_rate")));
        quickNotes.setText(QuickNotes.toText(QuickNotes.of(this, doc)));
        backendUrl = doc.getString("api_domain");

        PaymentSettings payments = PaymentSettings.from(doc);
        receipts.check(payments.printsOnEpson() ? R.id.radio_receipts_epson
                : payments.paidOnOwnRegister() ? R.id.radio_receipts_register : R.id.radio_receipts_acube);
        fiscalList.removeAllViews();
        for (Printers.Fiscal printer : payments.fiscalPrinters) addFiscalRow(printer);
        if (payments.fiscalPrinters.isEmpty()) addFiscalRow(null);
        for (Map.Entry<String, EditText> field : stationFields.entrySet()) {
            field.getValue().setText(payments.stationPrinters.get(field.getKey()));
        }
        for (Map.Entry<String, EditText> field : departmentFields.entrySet()) {
            String stored = payments.departments.get(field.getKey());
            if (stored != null) field.getValue().setText(stored);
        }
        cardMode.check(payments.usesSumup() ? R.id.radio_card_sumup
                : payments.usesNexi() ? R.id.radio_card_nexi
                : payments.usesOwnCardTerminal() ? R.id.radio_card_own_terminal : R.id.radio_card_stripe);
        nexiIp.setText(payments.nexiIp);
        if (payments.nexiPort > 0) nexiPort.setText(String.valueOf(payments.nexiPort));
        nexiTerminalId.setText(payments.nexiTerminalId);
        showCardMode(cardMode.getCheckedRadioButtonId());
        save.setEnabled(true);
    }

    private void saveSettings() {
        if (text(name).isEmpty()) {
            name.setError(getString(R.string.settings_name_missing));
            name.requestFocus();
            return;
        }
        boolean epson = receipts.getCheckedRadioButtonId() == R.id.radio_receipts_epson;
        // Fiscal printers: rows without an address are left out
        List<Map<String, Object>> fiscalPrinters = new ArrayList<>();
        for (int i = 0; i < fiscalList.getChildCount(); i++) {
            View row = fiscalList.getChildAt(i);
            EditText ip = row.findViewById(R.id.edit_printer_ip);
            if (text(ip).isEmpty()) continue;
            if (!EpsonFiscalPrinter.isLocalAddress(text(ip))) {
                ip.setError(getString(R.string.epson_ip_invalid));
                ip.requestFocus();
                return;
            }
            fiscalPrinters.add(new Printers.Fiscal((String) row.getTag(),
                    text(row.findViewById(R.id.edit_printer_name)), text(ip)).toMap());
        }
        if (epson && fiscalPrinters.isEmpty()) {
            Toast.makeText(this, R.string.fiscal_printer_missing, Toast.LENGTH_LONG).show();
            if (fiscalList.getChildCount() == 0) addFiscalRow(null);
            fiscalList.getChildAt(0).findViewById(R.id.edit_printer_ip).requestFocus();
            return;
        }
        Map<String, String> stationPrinters = new HashMap<>();
        for (Map.Entry<String, EditText> field : stationFields.entrySet()) {
            String ip = text(field.getValue());
            if (ip.isEmpty()) continue;
            if (!EpsonFiscalPrinter.isLocalAddress(ip)) {
                field.getValue().setError(getString(R.string.epson_ip_invalid));
                field.getValue().requestFocus();
                return;
            }
            stationPrinters.put(field.getKey(), ip);
        }
        Map<String, Object> updates = new HashMap<>();
        updates.put("name", text(name));
        updates.put("address", text(address));
        updates.put("postal_code", text(postalCode));
        updates.put("city", text(city));
        updates.put("province", text(province).toUpperCase());
        updates.put("vat_number", text(vatNumber).toUpperCase().replace(" ", ""));
        updates.put("default_vat_rate", VatRate.ALL.get(defaultVat.getSelectedItemPosition()).code);
        // Unchanged defaults are not stored, so they keep following the app's language
        List<String> notes = QuickNotes.fromText(text(quickNotes));
        updates.put(QuickNotes.FIELD, notes.equals(QuickNotes.defaults(this)) ? FieldValue.delete() : notes);
        boolean register = receipts.getCheckedRadioButtonId() == R.id.radio_receipts_register;
        updates.put("receipt_mode", epson ? PaymentSettings.RECEIPTS_EPSON
                : register ? PaymentSettings.RECEIPTS_REGISTER : PaymentSettings.RECEIPTS_ACUBE);
        updates.put("fiscal_printers", fiscalPrinters);
        // Older app versions only know one printer: the first one
        updates.put("epson_printer_ip", fiscalPrinters.isEmpty() ? "" : fiscalPrinters.get(0).get("ip"));
        updates.put("station_printers", stationPrinters);
        Map<String, String> departments = new HashMap<>();
        for (Map.Entry<String, EditText> field : departmentFields.entrySet()) {
            String value = text(field.getValue());
            if (value.matches("\\d{1,2}")) departments.put(field.getKey(), value);
        }
        updates.put("epson_departments", departments);
        int card = cardMode.getCheckedRadioButtonId();
        if (card == R.id.radio_card_nexi && !EpsonFiscalPrinter.isLocalAddress(text(nexiIp))) {
            nexiIp.setError(getString(R.string.nexi_ip_invalid));
            nexiIp.requestFocus();
            return;
        }
        if (card == R.id.radio_card_nexi && nexiPortValue() == 0) {
            nexiPort.setError(getString(R.string.nexi_port_invalid));
            nexiPort.requestFocus();
            return;
        }
        updates.put("nexi_terminal_ip", text(nexiIp));
        updates.put("nexi_terminal_port", nexiPortValue() > 0 ? String.valueOf(nexiPortValue()) : "");
        updates.put("nexi_terminal_id", text(nexiTerminalId).replaceAll("\\D", ""));
        updates.put("card_mode", card == R.id.radio_card_own_terminal ? PaymentSettings.CARD_OWN_TERMINAL
                : card == R.id.radio_card_sumup ? PaymentSettings.CARD_SUMUP
                : card == R.id.radio_card_nexi ? PaymentSettings.CARD_NEXI : PaymentSettings.CARD_STRIPE);

        save.setEnabled(false);
        restaurantRef.update(updates)
                .addOnSuccessListener(v -> {
                    Toast.makeText(this, R.string.settings_saved, Toast.LENGTH_SHORT).show();
                    finish();
                })
                .addOnFailureListener(e -> {
                    save.setEnabled(true);
                    Toast.makeText(this, getString(R.string.not_saved, e.getMessage()), Toast.LENGTH_LONG).show();
                });
    }

    private static String text(EditText field) {
        return field.getText().toString().trim();
    }
}
