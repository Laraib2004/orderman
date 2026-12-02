package com.ordrino.orderman;

import static com.ordrino.orderman.LoginActivity.EXTRA_RESTAURANT_ID;

import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.view.Menu;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.firebase.firestore.CollectionReference;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.ListenerRegistration;
import com.google.firebase.firestore.Query;
import com.google.firebase.firestore.QueryDocumentSnapshot;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public class OrderQueueActivity extends BaseActivity {

    private static final String TAG = "OrderQueueActivity";

    private FirebaseFirestore db = FirebaseFirestore.getInstance();
    private CollectionReference orderItemsRef;
    private OrderAdapter adapter;
    private ListenerRegistration firestoreListener;

    private RecyclerView recyclerViewOrderQueue;
    private String restaurantId;
    private TextView emptyView;
    private static final int MENU_SERVED = 1;
    // Only tickets of this station are shown; null = every station
    private String stationFilter;
    private List<Order> allOpenTickets = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_order_queue);

        recyclerViewOrderQueue = findViewById(R.id.recycler_view_order_queue);
        emptyView = findViewById(R.id.text_queue_empty);
        String role = getIntent().getStringExtra(HomeActivity.EXTRA_ROLE);
        stationFilter = Station.ofRole(role);
        if (stationFilter != null) {
            setTitle(Station.BAR.equals(stationFilter) ? R.string.tile_bar
                    : Station.PIZZERIA.equals(stationFilter) ? R.string.tile_pizzeria : R.string.tile_kitchen);
        } else {
            setTitle(R.string.title_queue);
            setUpStationChips();
        }

        if (getIntent().hasExtra(EXTRA_RESTAURANT_ID)) {
            restaurantId = getIntent().getStringExtra(EXTRA_RESTAURANT_ID);
        } else {
            Toast.makeText(this, R.string.sign_in_again, Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        setupRecyclerView();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(Menu.NONE, MENU_SERVED, Menu.NONE, R.string.title_served)
                .setIcon(R.drawable.outline_archive_24)
                .setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS | android.view.MenuItem.SHOW_AS_ACTION_WITH_TEXT);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull android.view.MenuItem item) {
        if (item.getItemId() == MENU_SERVED) {
            Intent intent = new Intent(this, ArchivedOrdersActivity.class);
            intent.putExtra(EXTRA_RESTAURANT_ID, restaurantId);
            startActivity(intent);
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    protected void onStart() {
        super.onStart();
        setupFirestoreListener();
    }

    private void setupRecyclerView() {
        orderItemsRef = db.collection("restaurants").document(restaurantId).collection("orderQueue");

        adapter = new OrderAdapter(this, (documentReference, currentStatus) -> {
            updateOrderStatus(documentReference, currentStatus);
        });

        recyclerViewOrderQueue.setHasFixedSize(true);
        recyclerViewOrderQueue.setLayoutManager(new LinearLayoutManager(this));
        recyclerViewOrderQueue.setAdapter(adapter);
    }

    private void setupFirestoreListener() {
        // Keep the query simple and stable, sorted only by timestamp
        Query query = orderItemsRef
                .whereNotIn("status", Arrays.asList(new String[]{"Served"}))
                .orderBy("timestamp", Query.Direction.ASCENDING);

        firestoreListener = query.addSnapshotListener((querySnapshot, e) -> {
            if (e != null) {
                Log.w(TAG, "Listen failed.", e);
                return;
            }

            if (querySnapshot != null) {
                List<Order> newOrders = new ArrayList<>();
                for (QueryDocumentSnapshot doc : querySnapshot) {
                    Order order = doc.toObject(Order.class);
                    order.setDocumentReference(doc.getReference());
                    newOrders.add(order);
                }

                // --- NEW CODE: MANUALLY SORT THE LIST BY STATUS ---
                Collections.sort(newOrders, new Comparator<Order>() {
                    @Override
                    public int compare(Order o1, Order o2) {
                        return getStatusPriority(o1.getStatus()) - getStatusPriority(o2.getStatus());
                    }
                });
                // --- END NEW CODE ---

                allOpenTickets = newOrders;
                showTickets();
            }
        });
    }

    private void showTickets() {
        List<Order> shown = new ArrayList<>();
        for (Order ticket : allOpenTickets) {
            // Tickets from older app versions have no station: everybody sees those
            if (stationFilter == null || ticket.getStation() == null || stationFilter.equals(ticket.getStation())) {
                shown.add(ticket);
            }
        }
        adapter.updateData(shown);
        showEmptyState(recyclerViewOrderQueue, emptyView, shown.isEmpty());
    }

    private void setUpStationChips() {
        findViewById(R.id.scroll_station_filter).setVisibility(View.VISIBLE);
        ChipGroup chips = findViewById(R.id.chips_station);
        String[] stations = {null, Station.KITCHEN, Station.BAR, Station.PIZZERIA};
        for (String station : stations) {
            Chip chip = new Chip(this, null, com.google.android.material.R.attr.chipStyle);
            chip.setText(station == null ? getString(R.string.station_all) : getString(Station.label(station)));
            chip.setTextSize(18);
            chip.setCheckable(true);
            chip.setChecked(station == null);
            chip.setOnClickListener(v -> {
                stationFilter = station;
                showTickets();
            });
            chips.addView(chip);
        }
    }

    private int getStatusPriority(String status) {
        switch (status) {
            case "New":
                return 0; // Highest priority
            case "Preparing":
                return 1;
            case "Ready":
                return 2; // Lowest priority
            default:
                return 99; // Fallback for any other status
        }
    }

    private void updateOrderStatus(DocumentReference documentReference, String currentStatus) {
        String newStatus;
        switch (currentStatus) {
            case "New":
                newStatus = "Preparing";
                break;
            case "Preparing":
                newStatus = "Ready";
                break;
            case "Ready":
                newStatus = "Served";
                break;
            default:
                Toast.makeText(this, R.string.ticket_already_served, Toast.LENGTH_SHORT).show();
                return;
        }

        documentReference.update("status", newStatus)
                .addOnSuccessListener(aVoid -> Log.d(TAG, "Ticket moved to " + newStatus))
                .addOnFailureListener(e -> {
                    AppLog.e(TAG, "Error updating document", e);
                    adapter.notifyDataSetChanged(); // re-enable the button
                    Toast.makeText(this, getString(R.string.ticket_update_failed, e.getMessage()), Toast.LENGTH_LONG).show();
                });
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (firestoreListener != null) {
            firestoreListener.remove();
        }
    }
}