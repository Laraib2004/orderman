package com.ordrino.orderman;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.DrawableRes;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.FirebaseFirestore;

/**
 * The start screen after login, for every role. Instead of menus it shows one large tile per
 * task, and only the tasks this person's role may do.
 */
public class HomeActivity extends AppCompatActivity {

    public static final String EXTRA_ROLE = "EXTRA_ROLE";

    private String restaurantId;
    private String role;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_home);

        restaurantId = getIntent().getStringExtra(LoginActivity.EXTRA_RESTAURANT_ID);
        role = getIntent().getStringExtra(EXTRA_ROLE);
        if (restaurantId == null || role == null) {
            signOut();
            return;
        }

        new AppUpdater(this).checkForUpdate();

        ((TextView) findViewById(R.id.text_restaurant_and_role)).setText(roleLabel());
        loadNames();
        addTiles();

        findViewById(R.id.button_sign_out).setOnClickListener(v -> new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.sign_out_confirm_title)
                .setMessage(R.string.sign_out_confirm_message)
                .setPositiveButton(R.string.sign_out, (d, w) -> signOut())
                .setNegativeButton(R.string.cancel, null)
                .show());
        findViewById(R.id.button_language).setOnClickListener(v -> Lang.choose(this));
        ((TextView) findViewById(R.id.text_version)).setText(
                getString(R.string.version_label, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE));
    }

    private void addTiles() {
        boolean isAdmin = "admin".equals(role);
        boolean takesOrders = isAdmin || "waiter".equals(role);

        if (takesOrders) {
            addTile(R.drawable.ic_tables, R.string.tile_tables, R.string.tile_tables_subtitle,
                    () -> openTables(TableManagementActivity.MODE_ORDERS));
        }
        // Preparers see their own station; managers and waiters see all of them
        addTile(R.drawable.ic_kitchen,
                takesOrders ? R.string.tile_all_stations
                        : "barkeeper_preparer".equals(role) ? R.string.tile_bar
                        : "pizzeria_preparer".equals(role) ? R.string.tile_pizzeria : R.string.tile_kitchen,
                takesOrders ? R.string.tile_all_stations_subtitle : R.string.tile_queue_subtitle,
                () -> open(OrderQueueActivity.class));
        if (isAdmin) {
            addTile(R.drawable.ic_restaurant_menu, R.string.tile_menu, R.string.tile_menu_subtitle,
                    () -> open(MenuManagementActivity.class));
            addTile(R.drawable.ic_edit, R.string.tile_edit_tables, R.string.tile_edit_tables_subtitle,
                    () -> openTables(TableManagementActivity.MODE_SETUP));
            addTile(R.drawable.ic_staff, R.string.tile_staff, R.string.tile_staff_subtitle,
                    () -> open(StaffActivity.class));
            addTile(R.drawable.ic_settings, R.string.tile_settings, R.string.tile_settings_subtitle,
                    () -> open(RestaurantSettingsActivity.class));
        }
    }

    private View addTile(@DrawableRes int icon, @StringRes int title, @StringRes int subtitle, Runnable action) {
        LinearLayout tiles = findViewById(R.id.tiles);
        View tile = LayoutInflater.from(this).inflate(R.layout.item_home_tile, tiles, false);
        ((ImageView) tile.findViewById(R.id.tile_icon)).setImageResource(icon);
        ((TextView) tile.findViewById(R.id.tile_title)).setText(title);
        ((TextView) tile.findViewById(R.id.tile_subtitle)).setText(subtitle);
        tile.setOnClickListener(v -> action.run());
        tiles.addView(tile);
        return tile;
    }

    /**
     * Restaurants with their own Epson fiscal printer close the day in Ordrino. The tile warns
     * when sales from before today are still not closed (yesterday's closing was forgotten).
     */
    private void addClosingTile() {
        View tile = addTile(R.drawable.ic_receipt, R.string.tile_closing, R.string.tile_closing_subtitle,
                () -> open(DailyClosingActivity.class));
        java.util.Calendar today = java.util.Calendar.getInstance();
        today.set(java.util.Calendar.HOUR_OF_DAY, 0);
        today.set(java.util.Calendar.MINUTE, 0);
        today.set(java.util.Calendar.SECOND, 0);
        today.set(java.util.Calendar.MILLISECOND, 0);
        FirebaseFirestore.getInstance().collection("restaurants").document(restaurantId).collection("sales")
                .whereEqualTo(Sale.CLOSURE, null).get().addOnSuccessListener(sales -> {
                    java.util.Date oldest = null;
                    for (com.google.firebase.firestore.DocumentSnapshot sale : sales) {
                        java.util.Date when = sale.getDate(Sale.CREATED_AT);
                        if (when != null && (oldest == null || when.before(oldest))) oldest = when;
                    }
                    if (oldest == null || !oldest.before(today.getTime())) return;
                    TextView subtitle = tile.findViewById(R.id.tile_subtitle);
                    subtitle.setText(getString(R.string.tile_closing_overdue,
                            java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(oldest)));
                    subtitle.setTextColor(getColor(R.color.danger));
                });
    }

    private void openTables(String mode) {
        Intent intent = new Intent(this, TableManagementActivity.class);
        intent.putExtra(LoginActivity.EXTRA_RESTAURANT_ID, restaurantId);
        intent.putExtra(TableManagementActivity.EXTRA_MODE, mode);
        startActivity(intent);
    }

    private void open(Class<?> screen) {
        Intent intent = new Intent(this, screen);
        intent.putExtra(LoginActivity.EXTRA_RESTAURANT_ID, restaurantId);
        intent.putExtra(EXTRA_ROLE, role);
        startActivity(intent);
    }

    private String roleLabel() {
        switch (role) {
            case "admin": return getString(R.string.role_admin);
            case "waiter": return getString(R.string.role_waiter);
            case "barkeeper_preparer": return getString(R.string.role_bar);
            case "pizzeria_preparer": return getString(R.string.role_pizzeria);
            default: return getString(R.string.role_kitchen);
        }
    }

    // "Hello, Maria!" and "Trattoria · Waiter"
    private void loadNames() {
        FirebaseFirestore db = FirebaseFirestore.getInstance();
        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        if (user != null) {
            db.collection("users").document(user.getUid()).get().addOnSuccessListener(doc -> {
                String name = doc.getString("name");
                if (name != null && !name.trim().isEmpty()) {
                    ((TextView) findViewById(R.id.text_greeting)).setText(getString(R.string.home_greeting, name.trim()));
                }
            });
        }
        db.collection("restaurants").document(restaurantId).get().addOnSuccessListener(doc -> {
            // The free server sleeps when idle: wake it now, before someone needs to pay
            new CustomConnectionTokenProvider(restaurantId, doc.getString("api_domain")).wakeUp();
            String restaurantName = doc.getString("name");
            if (restaurantName != null && !restaurantName.trim().isEmpty()) {
                ((TextView) findViewById(R.id.text_restaurant_and_role)).setText(restaurantName.trim() + " · " + roleLabel());
            }
            if ("admin".equals(role) && PaymentSettings.from(doc).printsOnEpson()) addClosingTile();
        });
    }

    // The printer buttons follow the settings while this screen is shown: they appear or go
    // away as soon as the manager adds or removes printers
    private com.google.firebase.firestore.ListenerRegistration settingsListener;

    // The hub button also says when a ticket printer is out of paper
    private final Runnable hubStatus = this::showHubStatus;
    private boolean stationsHavePrinters;

    @Override
    protected void onStart() {
        super.onStart();
        if (restaurantId == null) return;
        PrintHub.watch(hubStatus);
        settingsListener = FirebaseFirestore.getInstance().collection("restaurants").document(restaurantId)
                .addSnapshotListener((doc, e) -> {
                    if (doc != null && doc.exists() && !isFinishing()) showPrinterButtons(PaymentSettings.from(doc));
                });
    }

    @Override
    protected void onStop() {
        PrintHub.unwatch(hubStatus);
        if (settingsListener != null) settingsListener.remove();
        settingsListener = null;
        super.onStop();
    }

    /**
     * Two choices that belong to this device: which fiscal printer it prints receipts on (only
     * when there are several) and whether it prints the order tickets (only when stations have printers).
     */
    private void showPrinterButtons(PaymentSettings settings) {
        TextView receiptPrinter = findViewById(R.id.button_receipt_printer);
        boolean takesPayments = "admin".equals(role) || "waiter".equals(role);
        if (takesPayments && settings.printsOnEpson() && settings.fiscalPrinters.size() > 1) {
            Printers.Fiscal chosen = Printers.chosen(this, restaurantId, settings.fiscalPrinters);
            receiptPrinter.setText(chosen != null
                    ? getString(R.string.printer_this_phone, Printers.label(chosen))
                    : getString(R.string.printer_this_phone_none));
            receiptPrinter.setOnClickListener(v -> Printers.ask(this, restaurantId, settings.fiscalPrinters,
                    printer -> receiptPrinter.setText(getString(R.string.printer_this_phone, Printers.label(printer)))));
            receiptPrinter.setVisibility(View.VISIBLE);
        } else {
            receiptPrinter.setVisibility(View.GONE);
        }

        // Only when orders go to a printer: at least one station has a ticket printer
        TextView hub = findViewById(R.id.button_print_hub);
        stationsHavePrinters = !settings.stationPrinters.isEmpty();
        if (!stationsHavePrinters) {
            hub.setVisibility(View.GONE);
        } else {
            hub.setOnClickListener(v -> askPrintHub());
            hub.setVisibility(View.VISIBLE);
            showHubStatus();
        }
        PrintHubService.sync(this, restaurantId, stationsHavePrinters);
    }

    /** "Order tickets print from this device: on", and below it any printer that doesn't print. */
    private void showHubStatus() {
        TextView hub = findViewById(R.id.button_print_hub);
        if (hub == null || isFinishing()) return;
        boolean on = Printers.isPrintHub(this, restaurantId);
        StringBuilder text = new StringBuilder(getString(on ? R.string.print_hub_on : R.string.print_hub_off));
        boolean problem = false;
        if (on) {
            for (PrintHub.StationStatus station : PrintHub.status()) {
                if (station.problem == null) continue;
                problem = true;
                text.append('\n').append(getString(R.string.print_hub_problem_line,
                        getString(Station.label(station.station)), station.problem));
            }
        }
        hub.setText(text);
        if (hubColor == null) hubColor = hub.getTextColors();
        if (problem) hub.setTextColor(getColor(R.color.danger)); else hub.setTextColor(hubColor);
    }

    private android.content.res.ColorStateList hubColor;

    private void askPrintHub() {
        boolean on = Printers.isPrintHub(this, restaurantId);
        new MaterialAlertDialogBuilder(this)
                .setTitle(on ? R.string.print_hub_stop_title : R.string.print_hub_start_title)
                .setMessage(on ? R.string.print_hub_stop_message : R.string.print_hub_start_message)
                .setPositiveButton(on ? R.string.print_hub_stop : R.string.print_hub_start, (d, w) -> {
                    Printers.setPrintHub(this, restaurantId, !on);
                    PrintHubService.sync(this, restaurantId, stationsHavePrinters);
                    showHubStatus();
                    // Without notifications the hub can't warn about a printer out of paper
                    if (!on && android.os.Build.VERSION.SDK_INT >= 33
                            && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                            != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        Toast.makeText(this, R.string.print_hub_notifications_needed, Toast.LENGTH_LONG).show();
                        requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 41);
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void signOut() {
        PrintHubService.stop(this);
        FirebaseAuth.getInstance().signOut();
        Intent intent = new Intent(this, LoginActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK | Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(intent);
        if (restaurantId == null) Toast.makeText(this, R.string.sign_in_again, Toast.LENGTH_LONG).show();
        finish();
    }
}
