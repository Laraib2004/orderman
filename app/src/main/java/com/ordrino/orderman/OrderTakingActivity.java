package com.ordrino.orderman;

import static com.ordrino.orderman.LoginActivity.EXTRA_RESTAURANT_ID;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Menu;
import android.util.Log;
import android.view.View;
import android.widget.EditText;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.firebase.ui.firestore.FirestoreRecyclerOptions;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.firebase.auth.FirebaseAuth;
import com.google.android.gms.tasks.Task;
import com.google.firebase.firestore.CollectionReference;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.MetadataChanges;
import com.google.firebase.firestore.SetOptions;
import com.google.firebase.firestore.WriteBatch;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.ListenerRegistration;
import com.google.firebase.firestore.Query;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class OrderTakingActivity extends BaseActivity
        implements CategoryFilterAdapter.OnCategoryClickListener,
        MenuItemAdapter.OnItemQuantityChangeListener {

    private static final String TAG = "OrderTakingActivity";

    public static final String EXTRA_TABLE_ID = "extraTableId";
    public static final String EXTRA_TABLE_NUMBER = "extraTableNumber";
    public static final String EXTRA_TABLE_STATUS = "extraTableStatus";
    public static final String EXTRA_TABLE_TOTAL_PRICE = "extraTableTotalPrice";

    // Firestore
    private FirebaseFirestore db = FirebaseFirestore.getInstance();
    private CollectionReference menuItemsRef;
    private DocumentReference tableDocRef;
    private CollectionReference currentOrderSubcollectionRef;
    private ListenerRegistration tableListenerRegistration;

    // UI Components
    private TextView textViewTableInfo;
    private RecyclerView recyclerViewMenuForOrder;
    private RecyclerView recyclerViewCategories;
    private Button buttonSendOrder;
    private Button buttonSummaryOrder;
    private ProgressBar progressBarLoading;
    private TextView textViewPending;
    private TextView textViewMenuEmpty;

    // Adapters
    private MenuItemAdapter menuAdapter;
    private CategoryFilterAdapter categoryAdapter;
    private boolean searching;
    // The restaurant's quick notes (see QuickNotes); the defaults until they are loaded
    private List<String> noteSuggestions;

    // Data State
    private String restaurantId;
    private String tableId;
    private int tableNumber;
    private String tableStatus;
    private double currentTableTotalPrice;
    private double temporaryOrderTotal = 0.0;
    private Map<String, PendingOrderItemData> pendingOrderItems = new HashMap<>();
    private Set<String> currentSelectedCategories = new HashSet<>();

    // One line waiting to be sent: a dish, optionally with a note for the kitchen
    private static class PendingOrderItemData {
        final String menuItemId;
        int quantity;
        final double price;
        final String name;
        final String category;
        final String type;
        final String station;
        final String note; // null when none

        PendingOrderItemData(MenuItem item, String note) {
            this.menuItemId = item.getId();
            this.price = item.getPrice();
            this.name = item.getName();
            this.category = item.getCategory();
            this.type = item.getType();
            this.station = Station.of(item);
            this.note = note;
        }

        String key() {
            return key(menuItemId, note);
        }

        static String key(String menuItemId, String note) {
            return menuItemId + "|" + (note == null ? "" : note);
        }

        int getQuantity() { return quantity; }
        double getPrice() { return price; }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_order_taking);

        // 1. Initialize Views
        textViewTableInfo = findViewById(R.id.text_view_order_table_info);
        recyclerViewMenuForOrder = findViewById(R.id.recycler_view_menu_for_order);
        buttonSendOrder = findViewById(R.id.button_send_order);
        buttonSummaryOrder = findViewById(R.id.button_view_order_summary);
        recyclerViewCategories = findViewById(R.id.recycler_view_categories);
        progressBarLoading = findViewById(R.id.progress_bar_loading);
        textViewPending = findViewById(R.id.text_view_pending);
        textViewMenuEmpty = findViewById(R.id.text_menu_empty);

        // 2. Setup Recycler Views Layout Managers
        recyclerViewMenuForOrder.setLayoutManager(new WrapContentLinearLayoutManager(this));
        recyclerViewCategories.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));

        // 3. Setup Categories
        String[] categoryArray = getResources().getStringArray(R.array.category_item);
        List<String> allCategories = new ArrayList<>(Arrays.asList(categoryArray));
        // Same order as the menu below: main dishes first
        allCategories.sort((a, b) -> MenuItemAdapter.categoryRank(a) - MenuItemAdapter.categoryRank(b));
        categoryAdapter = new CategoryFilterAdapter(allCategories, this);
        recyclerViewCategories.setAdapter(categoryAdapter);

        // 4. Retrieve Intent Data & Initialize Firestore
        if (getIntent().hasExtra(EXTRA_RESTAURANT_ID) &&
                getIntent().hasExtra(EXTRA_TABLE_ID) &&
                getIntent().hasExtra(EXTRA_TABLE_NUMBER) &&
                getIntent().hasExtra(EXTRA_TABLE_STATUS) &&
                getIntent().hasExtra(EXTRA_TABLE_TOTAL_PRICE)) {

            restaurantId = getIntent().getStringExtra(EXTRA_RESTAURANT_ID);
            tableId = getIntent().getStringExtra(EXTRA_TABLE_ID);
            tableNumber = getIntent().getIntExtra(EXTRA_TABLE_NUMBER, 0);
            tableStatus = getIntent().getStringExtra(EXTRA_TABLE_STATUS);
            currentTableTotalPrice = getIntent().getDoubleExtra(EXTRA_TABLE_TOTAL_PRICE, 0.0);
            temporaryOrderTotal = currentTableTotalPrice;

            // Initialize References
            menuItemsRef = db.collection("restaurants").document(restaurantId).collection("menuItems");
            tableDocRef = db.collection("restaurants").document(restaurantId).collection("tables").document(tableId);
            currentOrderSubcollectionRef = tableDocRef.collection("currentOrder");

            setTitle(getString(R.string.table_number, tableNumber));
            updateTableInfoDisplay();
            db.collection("restaurants").document(restaurantId).get()
                    .addOnSuccessListener(restaurant -> noteSuggestions = QuickNotes.of(this, restaurant));

            // 5. Initialize Menu Adapter (Fix: Done once here)
            setUpMenuRecyclerView();

        } else {
            Toast.makeText(this, R.string.open_table_again, Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        // 6. Setup Buttons
        buttonSendOrder.setOnClickListener(v -> sendOrderToFirestore());

        buttonSummaryOrder.setOnClickListener(v -> {
            if (currentTableTotalPrice > 0) {
                Intent summaryIntent = new Intent(OrderTakingActivity.this, OrderSummaryActivity.class);
                summaryIntent.putExtra(EXTRA_RESTAURANT_ID, restaurantId);
                summaryIntent.putExtra(EXTRA_TABLE_ID, tableId);
                summaryIntent.putExtra(EXTRA_TABLE_NUMBER, tableNumber);
                summaryIntent.putExtra(EXTRA_TABLE_TOTAL_PRICE, currentTableTotalPrice);
                startActivity(summaryIntent);
            } else if (!pendingOrderItems.isEmpty()) {
                Toast.makeText(this, R.string.order_send_first, Toast.LENGTH_LONG).show();
            } else {
                Toast.makeText(this, R.string.order_bill_empty, Toast.LENGTH_SHORT).show();
            }
        });

        ((TextView) findViewById(R.id.edit_search_menu)).addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable text) {
                // Searching looks through the whole menu, whatever category is selected
                boolean nowSearching = !text.toString().trim().isEmpty();
                if (nowSearching != searching) {
                    searching = nowSearching;
                    if (!currentSelectedCategories.isEmpty()) setUpMenuRecyclerView();
                }
                if (menuAdapter != null) menuAdapter.setSearchText(text.toString());
            }
        });

        // Leaving with items that were never sent would silently lose them
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (pendingOrderItems.isEmpty()) {
                    finish();
                    return;
                }
                new MaterialAlertDialogBuilder(OrderTakingActivity.this)
                        .setTitle(R.string.order_leave_title)
                        .setMessage(getString(R.string.order_leave_message, pendingCount()))
                        .setPositiveButton(R.string.order_leave_send, (d, w) -> sendOrderToFirestore())
                        .setNegativeButton(R.string.order_leave_discard, (d, w) -> finish())
                        .setNeutralButton(R.string.order_leave_stay, null)
                        .show();
            }
        });
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_order_taking, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull android.view.MenuItem item) {
        if (item.getItemId() == R.id.action_receipts) {
            Intent historyIntent = new Intent(this, HistoryReceiptActivity.class);
            historyIntent.putExtra(EXTRA_RESTAURANT_ID, restaurantId);
            historyIntent.putExtra(EXTRA_TABLE_ID, tableId);
            startActivity(historyIntent);
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private int pendingCount() {
        int count = 0;
        for (PendingOrderItemData item : pendingOrderItems.values()) count += item.getQuantity();
        return count;
    }

    /**
     * FIX: Configures the adapter. If it exists, updates options. If not, creates it.
     */
    private void setUpMenuRecyclerView() {
        if (menuItemsRef == null) return;

        // Base Query
        Query query = menuItemsRef
                .whereEqualTo("available", true)
                .orderBy("name", Query.Direction.ASCENDING);

        // Apply Category Filter
        if (!currentSelectedCategories.isEmpty() && !searching) {
            query = query.whereIn("category", new ArrayList<>(currentSelectedCategories));
            Log.d(TAG, "Filtering by: " + currentSelectedCategories.toString());
        }

        FirestoreRecyclerOptions<MenuItem> options = new FirestoreRecyclerOptions.Builder<MenuItem>()
                .setQuery(query, MenuItem.class)
                .build();

        if (menuAdapter == null) {
            // First time setup
            menuAdapter = new MenuItemAdapter(options);
            menuAdapter.setOnItemQuantityChangeListener(this);
            menuAdapter.setOnDataChangedListener(() ->
                    showEmptyState(recyclerViewMenuForOrder, textViewMenuEmpty, menuAdapter.getVisibleCount() == 0));
            recyclerViewMenuForOrder.setAdapter(menuAdapter);
            recyclerViewMenuForOrder.setItemAnimator(null);
        } else {
            // Hot swap options for smooth filtering
            menuAdapter.updateOptions(options);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        Log.d(TAG, "onStart: Listening for updates");

        // FIX: Start listening immediately
        if (menuAdapter != null) {
            menuAdapter.startListening();
        }

        // Listen for Table Updates (Total Price changes from other waiters)
        if (tableDocRef != null) {
            tableListenerRegistration = tableDocRef.addSnapshotListener(this, MetadataChanges.INCLUDE, (snapshot, e) -> {
                if (e != null) {
                    Log.w(TAG, "Table listener failed", e);
                    return;
                }
                if (snapshot != null) waitingForInternet = snapshot.getMetadata().hasPendingWrites();
                if (snapshot != null && snapshot.exists()) {
                    Table table = snapshot.toObject(Table.class);
                    if (table != null) {
                        currentTableTotalPrice = table.getTotalPrice();
                        tableStatus = table.getStatus();
                        recalculateTemporaryTotal();
                        updateTableInfoDisplay();
                    }
                }
            });
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        Log.d(TAG, "onStop: Stopping listeners");

        if (menuAdapter != null) {
            menuAdapter.stopListening();
        }
        if (tableListenerRegistration != null) {
            tableListenerRegistration.remove();
        }
    }

    // Recalculates total based on DB confirmed total + local pending items
    private void recalculateTemporaryTotal() {
        temporaryOrderTotal = currentTableTotalPrice;
        for (PendingOrderItemData item : pendingOrderItems.values()) {
            // Note: Ideally, you should subtract the old quantity if modifying an existing order item.
            // This logic assumes we are adding NEW items or purely local modifications.
            temporaryOrderTotal += (item.getQuantity() * item.getPrice());
        }
    }

    private void updateTableInfoDisplay() {
        textViewTableInfo.setText(getString(R.string.order_bill_total, tableNumber, currentTableTotalPrice));
        int count = pendingCount();
        if (count == 0 && waitingForInternet) {
            textViewPending.setText(R.string.order_waiting_for_internet);
            textViewPending.setTextColor(ContextCompat.getColor(this, R.color.busy));
            buttonSendOrder.setText(R.string.order_send);
        } else if (count == 0) {
            textViewPending.setText(R.string.order_nothing_new);
            textViewPending.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
            buttonSendOrder.setText(R.string.order_send);
        } else {
            double pendingTotal = Money.round(temporaryOrderTotal - currentTableTotalPrice);
            textViewPending.setText(getString(R.string.order_new_items, count, pendingTotal));
            textViewPending.setTextColor(ContextCompat.getColor(this, R.color.warning));
            buttonSendOrder.setText(getString(R.string.order_send) + " (" + count + ")");
        }
        buttonSendOrder.setEnabled(count > 0);
    }

    // --- Interface Implementations ---

    @Override
    public void onCategoryClick(String categoryName, boolean isSelected) {
        if (isSelected) {
            currentSelectedCategories.add(categoryName);
        } else {
            currentSelectedCategories.remove(categoryName);
        }
        // Re-run setup to filter
        setUpMenuRecyclerView();
    }

    @Override
    public void onPlusClick(MenuItem menuItem, int position, int currentQuantity) {
        changePending(menuItem, null, +1);
    }

    @Override
    public void onMinusClick(MenuItem menuItem, int position, int currentQuantity) {
        if (pendingOrderItems.containsKey(PendingOrderItemData.key(menuItem.getId(), null))) {
            changePending(menuItem, null, -1);
            return;
        }
        String lastNote = null;
        for (PendingOrderItemData line : pendingOrderItems.values()) {
            if (line.menuItemId.equals(menuItem.getId()) && line.note != null) lastNote = line.note;
        }
        if (lastNote != null) changePending(menuItem, lastNote, -1);
    }

    @Override
    public void onNoteClick(MenuItem menuItem) {
        View form = getLayoutInflater().inflate(R.layout.dialog_item_note, null);
        EditText noteField = form.findViewById(R.id.edit_item_note);
        ChipGroup quickNotes = form.findViewById(R.id.chips_quick_notes);
        for (String suggestion : noteSuggestions != null ? noteSuggestions : QuickNotes.defaults(this)) {
            Chip chip = (Chip) getLayoutInflater().inflate(R.layout.item_quick_note_chip, quickNotes, false);
            chip.setText(suggestion);
            quickNotes.addView(chip);
            chip.setOnClickListener(v -> {
                String current = noteField.getText().toString().trim();
                String add = ((Chip) v).getText().toString();
                noteField.setText(current.isEmpty() ? add : current + ", " + add);
                noteField.setSelection(noteField.getText().length());
            });
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.note_title, menuItem.getName()))
                .setView(form)
                .setPositiveButton(R.string.note_add, (d, w) -> {
                    String note = noteField.getText().toString().trim();
                    changePending(menuItem, note.isEmpty() ? null : note, +1);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void changePending(MenuItem menuItem, String note, int delta) {
        String key = PendingOrderItemData.key(menuItem.getId(), note);
        PendingOrderItemData line = pendingOrderItems.get(key);
        if (line == null) {
            if (delta <= 0) return;
            line = new PendingOrderItemData(menuItem, note);
            pendingOrderItems.put(key, line);
        }
        line.quantity += delta;
        if (line.quantity <= 0) pendingOrderItems.remove(key);
        temporaryOrderTotal += delta * menuItem.getPrice();

        // The card shows all units of the dish and the notes added to it
        int total = 0;
        StringBuilder notes = new StringBuilder();
        for (PendingOrderItemData l : pendingOrderItems.values()) {
            if (!l.menuItemId.equals(menuItem.getId())) continue;
            total += l.quantity;
            if (l.note != null) {
                if (notes.length() > 0) notes.append("\n");
                notes.append(l.quantity).append(" × ").append(l.note);
            }
        }
        menuAdapter.updateItemQuantity(menuItem.getId(), total);
        menuAdapter.setNotes(menuItem.getId(), notes.toString());
        updateTableInfoDisplay();
    }

    private void sendOrderToFirestore() {
        showLoading(true);

        if (FirebaseAuth.getInstance().getCurrentUser() == null) {
            Toast.makeText(this, R.string.sign_in_again, Toast.LENGTH_SHORT).show();
            showLoading(false);
            return;
        }

        if (pendingOrderItems.isEmpty()) {
            Toast.makeText(this, R.string.order_nothing_to_send, Toast.LENGTH_SHORT).show();
            showLoading(false);
            return;
        }

        // One batch of plain writes instead of a transaction: Firestore applies it on this phone
        // at once, keeps it on disk (also across restarts) and sends it as soon as there is
        // internet. Quantities and totals use increments, so nothing has to be read first.
        WriteBatch batch = db.batch();
        Map<String, List<OrderItem>> ticketsByStation = new HashMap<>();
        double addedTotal = 0.0;
        for (PendingOrderItemData line : pendingOrderItems.values()) {
            String lineId = Tickets.billLineId(line.menuItemId, line.note);
            Map<String, Object> billLine = new HashMap<>();
            billLine.put("menuItemId", line.menuItemId);
            billLine.put("name", line.name);
            billLine.put("price", line.price);
            billLine.put("category", line.category);
            billLine.put("type", line.type);
            billLine.put("status", "Preparing");
            billLine.put("station", line.station);
            if (line.note != null) billLine.put("note", line.note);
            billLine.put("quantity", FieldValue.increment(line.quantity));
            batch.set(currentOrderSubcollectionRef.document(lineId), billLine, SetOptions.merge());
            addedTotal += line.quantity * line.price;

            // Only the new units go to the station
            OrderItem ticketLine = new OrderItem(line.menuItemId, line.name, line.price,
                    line.quantity, line.category, line.type, "New");
            ticketLine.setNote(line.note);
            ticketLine.setStation(line.station);
            ticketsByStation.computeIfAbsent(line.station, k -> new ArrayList<>()).add(ticketLine);
        }

        CollectionReference queue = db.collection("restaurants").document(restaurantId).collection("orderQueue");
        Map<String, Object> activeTickets = new HashMap<>();
        Date now = new Date();
        for (Map.Entry<String, List<OrderItem>> ticket : ticketsByStation.entrySet()) {
            // The id is made on the phone, so a ticket can never be created twice
            DocumentReference ticketRef = queue.document();
            batch.set(ticketRef, Tickets.newTicket(tableNumber, ticket.getKey(), ticket.getValue(), "New", now));
            activeTickets.put(ticket.getKey(), ticketRef.getId());
        }
        Map<String, Object> tableUpdates = new HashMap<>();
        tableUpdates.put("status", "Occupied");
        tableUpdates.put("totalPrice", FieldValue.increment(Money.round(addedTotal)));
        tableUpdates.put(Tickets.ACTIVE_TICKETS, activeTickets);
        batch.set(tableDocRef, tableUpdates, SetOptions.merge());

        Task<Void> sent = batch.commit();
        sent.addOnFailureListener(e -> {
            // Only a refusal (e.g. no permission) ends up here, never missing internet
            AppLog.e(TAG, "Order refused", e);
            Toast.makeText(this, getString(R.string.order_refused, e.getMessage()), Toast.LENGTH_LONG).show();
        });

        // The order is safe on this phone from now on: clear the screen right away
        pendingOrderItems.clear();
        for (String key : menuAdapter.getSelectedItemsWithQuantities().keySet()) {
            menuAdapter.updateItemQuantity(key, 0);
            menuAdapter.setNotes(key, "");
        }
        recalculateTemporaryTotal();
        updateTableInfoDisplay();
        showLoading(false);
        new Handler(Looper.getMainLooper()).postDelayed(() -> Toast.makeText(this,
                sent.isComplete() && sent.isSuccessful() ? getString(R.string.order_sent)
                        : getString(R.string.order_saved_offline), Toast.LENGTH_LONG).show(), 2500);
    }

    // The last order is saved on this phone but has not reached the server (no internet)
    private boolean waitingForInternet;

    private void showLoading(boolean show) {
        progressBarLoading.setVisibility(show ? View.VISIBLE : View.GONE);
        buttonSendOrder.setEnabled(!show && !pendingOrderItems.isEmpty());
        buttonSummaryOrder.setEnabled(!show);
    }
}