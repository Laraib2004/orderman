package com.ordrino.orderman;

import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.RecyclerView;

import com.firebase.ui.firestore.FirestoreRecyclerOptions;
import com.google.firebase.firestore.CollectionReference;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.Query;

/**
 * The tables of the restaurant as a grid of large cards.
 *
 * MODE_ORDERS (waiters and managers): tapping a table opens its order.
 * MODE_SETUP (managers only): tapping a table edits it, and "Add table" creates one.
 */
public class TableManagementActivity extends BaseActivity {

    public static final String EXTRA_MODE = "EXTRA_MODE";
    public static final String MODE_ORDERS = "orders";
    public static final String MODE_SETUP = "setup";

    private final FirebaseFirestore db = FirebaseFirestore.getInstance();
    private TableAdapter adapter;
    private String restaurantId;
    private boolean setupMode;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_table_management);

        restaurantId = getIntent().getStringExtra(LoginActivity.EXTRA_RESTAURANT_ID);
        if (restaurantId == null) {
            Toast.makeText(this, "Please sign in again.", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        CollectionReference tablesRef = db.collection("restaurants").document(restaurantId).collection("tables");
        setupMode = MODE_SETUP.equals(getIntent().getStringExtra(EXTRA_MODE));

        setTitle(setupMode ? R.string.title_edit_tables : R.string.title_tables);
        ((TextView) findViewById(R.id.text_tables_hint))
                .setText(setupMode ? R.string.tables_hint_admin : R.string.tables_hint_waiter);
        TextView emptyView = findViewById(R.id.text_tables_empty);
        emptyView.setText(setupMode ? R.string.tables_empty_admin : R.string.tables_empty_waiter);

        View addButton = findViewById(R.id.button_add_table);
        addButton.setVisibility(setupMode ? View.VISIBLE : View.GONE);
        addButton.setOnClickListener(v -> {
            Intent intent = new Intent(this, AddEditTableActivity.class);
            intent.putExtra(LoginActivity.EXTRA_RESTAURANT_ID, restaurantId);
            startActivity(intent);
        });

        RecyclerView recyclerView = findViewById(R.id.recycler_view_tables);
        boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        recyclerView.setLayoutManager(new SafeGridLayoutManager(this, landscape ? 4 : 2));
        recyclerView.setItemAnimator(null);

        Query query = tablesRef.orderBy("number", Query.Direction.ASCENDING);
        FirestoreRecyclerOptions<Table> options = new FirestoreRecyclerOptions.Builder<Table>()
                .setQuery(query, Table.class)
                .build();
        adapter = new TableAdapter(options);
        adapter.setOnDataChangedListener(() -> showEmptyState(recyclerView, emptyView, adapter.getItemCount() == 0));
        adapter.setOnItemClickListener((table, position) -> {
            if (setupMode) openTableEditor(table);
            else openOrder(table);
        });
        recyclerView.setAdapter(adapter);
    }

    private void openOrder(Table table) {
        Intent intent = new Intent(this, OrderTakingActivity.class);
        intent.putExtra(LoginActivity.EXTRA_RESTAURANT_ID, restaurantId);
        intent.putExtra(OrderTakingActivity.EXTRA_TABLE_ID, table.getId());
        intent.putExtra(OrderTakingActivity.EXTRA_TABLE_NUMBER, table.getNumber());
        intent.putExtra(OrderTakingActivity.EXTRA_TABLE_STATUS, table.getStatus());
        intent.putExtra(OrderTakingActivity.EXTRA_TABLE_TOTAL_PRICE, table.getTotalPrice());
        startActivity(intent);
    }

    private void openTableEditor(Table table) {
        Intent intent = new Intent(this, AddEditTableActivity.class);
        intent.putExtra("table", table);
        intent.putExtra("tableId", table.getId());
        intent.putExtra(LoginActivity.EXTRA_RESTAURANT_ID, restaurantId);
        startActivity(intent);
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (adapter != null) adapter.startListening();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (adapter != null) adapter.stopListening();
    }
}
