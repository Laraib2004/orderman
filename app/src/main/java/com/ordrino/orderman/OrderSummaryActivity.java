package com.ordrino.orderman;

import static com.ordrino.orderman.LoginActivity.EXTRA_RESTAURANT_ID;
import static com.ordrino.orderman.OrderTakingActivity.EXTRA_TABLE_ID;
import static com.ordrino.orderman.OrderTakingActivity.EXTRA_TABLE_NUMBER;
import static com.ordrino.orderman.OrderTakingActivity.EXTRA_TABLE_TOTAL_PRICE;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import android.app.Activity;
import android.content.Intent;
import android.nfc.NfcAdapter;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.firebase.ui.firestore.FirestoreRecyclerOptions;
import com.google.firebase.firestore.CollectionReference;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.FirebaseFirestoreException;
import com.google.firebase.firestore.Query;
import com.google.firebase.firestore.Transaction;
import com.google.firebase.firestore.WriteBatch;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class OrderSummaryActivity extends BaseActivity {

    private static final String TAG = "OrderSummaryActivity";
    public static final String EXTRA_SELECTED_ITEMS = "EXTRA_SELECTED_ITEMS";
    public static final String EXTRA_TIP_AMOUNT = "EXTRA_TIP_AMOUNT";
    public static final String EXTRA_SUBTOTAL_AMOUNT = "EXTRA_SUBTOTAL_AMOUNT";
    public static final String EXTRA_BACKEND_URL = "EXTRA_BACKEND_URL";
    private FirebaseFirestore db = FirebaseFirestore.getInstance();
    private CollectionReference itemsOrderedRef;
    private DocumentReference tableDocRef;
    private DocumentReference restaurantDocRef;
    private CollectionReference tablesRef;

    private OrderSummaryAdapter orderSummaryAdapter;
    private TextView textViewSummaryTableInfo;
    private RecyclerView recyclerViewOrderSummary;
    private Button buttonCashPayment;
    private Button buttonCardPayment;
    private Button buttonTransferTables;
    private Button buttonSelectAll;
    private ProgressBar progressBar;

    private String restaurantId;
    private String orderQueueId;
    private String tableId;
    private String backendUrl;
    private int tableNumber;
    private double currentTableTotalPrice;
    private NfcAdapter nfcAdapter;
    public static String EXTRA_INVOICE_PDF_URL = "EXTRA_INVOICE_PDF_URL";

    // Your ActivityResultLauncher should be updated to use the finalizeSelectedItemsPayment method.
// You need to get the selected items from the adapter, but the adapter state might be gone
// if the activity was recreated. A safer way is to pass the list of selected items
// to the next activity and get them back.
// Since that's more complex, for now we will just re-fetch the items to be sure.
    // In your OrderSummaryActivity.java
    // OrderSummaryActivity.java

    private ActivityResultLauncher<Intent> cardPaymentLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                hideProgressBar();
                if (result.getResultCode() == Activity.RESULT_OK) {
                    // Payment was successful.
                    Intent data = result.getData();
                    if (data != null) {
                        // Retrieve the list of paid items from the Intent
                        ArrayList<OrderItem> paidItemsList = data.getParcelableArrayListExtra(EXTRA_SELECTED_ITEMS);
                        if (paidItemsList != null && !paidItemsList.isEmpty()) {

                            // *** CONVERT the returned OrderItem list into the final QUANTITY map ***
                            Map<String, Integer> itemsToFinalizeQuantities = new HashMap<>();
                            for (OrderItem item : paidItemsList) {
                                // Map: Item ID -> Quantity Paid
                                itemsToFinalizeQuantities.put(item.getId(), item.getQuantity());
                            }

                            // *** CALL THE UPDATED FINALIZATION METHOD ***
                            finalizeSelectedItemsPayment(itemsToFinalizeQuantities);

                        } else {
                            Toast.makeText(this, "Error: No items were returned after payment.", Toast.LENGTH_LONG).show();
                        }
                    }
                } else {
                    // Payment was cancelled or failed.
                    Toast.makeText(this, "Card payment was cancelled or failed.", Toast.LENGTH_SHORT).show();
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_order_summary);

        textViewSummaryTableInfo = findViewById(R.id.text_view_summary_table_info);
        recyclerViewOrderSummary = findViewById(R.id.recycler_view_order_summary);
        buttonCashPayment = findViewById(R.id.button_cash_payment);
        buttonCardPayment = findViewById(R.id.button_card_payment);
        buttonTransferTables = findViewById(R.id.button_transfer_tables);
        buttonSelectAll = findViewById(R.id.button_select_all);
        progressBar = findViewById(R.id.progress_bar_loading);

        if (getIntent().hasExtra(EXTRA_RESTAURANT_ID) &&
                getIntent().hasExtra(EXTRA_TABLE_ID) &&
                getIntent().hasExtra(EXTRA_TABLE_NUMBER) &&
                getIntent().hasExtra(EXTRA_TABLE_TOTAL_PRICE)) {

            restaurantId = getIntent().getStringExtra(EXTRA_RESTAURANT_ID);
            tableId = getIntent().getStringExtra(EXTRA_TABLE_ID);
            tableNumber = getIntent().getIntExtra(EXTRA_TABLE_NUMBER, 0);
            currentTableTotalPrice = getIntent().getDoubleExtra(EXTRA_TABLE_TOTAL_PRICE, 0.0);

            tablesRef = db.collection("restaurants").document(restaurantId).collection("tables");
            tableDocRef = tablesRef.document(tableId);
            itemsOrderedRef = tableDocRef.collection("currentOrder");
            restaurantDocRef = db.collection("restaurants").document(restaurantId);

            setTitle(getString(R.string.title_bill) + " · " + getString(R.string.table_number, tableNumber));
            updateSummaryTableInfoDisplay();

        } else {
            Toast.makeText(this, "Please open the table again.", Toast.LENGTH_LONG).show();
            Log.e(TAG, "Required Intent extras missing for OrderSummaryActivity.");
            finish();
            return;
        }

        // Fetch the activeOrderQueueId from the table document
        tableDocRef.get().addOnSuccessListener(snapshot -> {
            // Tables that only received items via a transfer have no kitchen ticket; that's fine.
            if (snapshot.exists() && snapshot.contains("activeOrderQueueId")) {
                orderQueueId = snapshot.getString("activeOrderQueueId");
                Log.d(TAG, "Fetched active OrderQueue ID: " + orderQueueId);
            }
        }).addOnFailureListener(e -> {
            Log.e(TAG, "Failed to fetch table data for active order ID.", e);
        });

        restaurantDocRef.get().addOnCompleteListener(task -> {
            if (task.isSuccessful()) {
                DocumentSnapshot document = task.getResult();
                if (document.exists()) {
                    backendUrl = document.getString("api_domain");
                }
            }
        });


        buttonCashPayment.setOnClickListener(v -> {
            Log.d(TAG, "Cash button clicked for Table " + tableNumber);
            Map<String, Integer> itemsToPayQuantities = orderSummaryAdapter.getItemsToPay();

            if (itemsToPayQuantities.isEmpty()) {
                Toast.makeText(this, "First choose what is paid: tap \"Select everything\" or the green +.", Toast.LENGTH_LONG).show();
                return;
            }

            // --- CRITICAL FIXES FOR EFFECTIVELY FINAL ---

            // 1. Calculate subTotal and build the list outside, ensuring final variables capture the result.
            // The inner calculation is wrapped in a dedicated helper or logic block to guarantee finality.

            double calculatedSubTotal = 0.0;
            final ArrayList<OrderItem> selectedItemsList = new ArrayList<>();

            // Iterate through adapter items to find selected ones and build the list
            for (int i = 0; i < orderSummaryAdapter.getItemCount(); i++) {
                OrderItem originalItem = orderSummaryAdapter.getItem(i);
                String itemId = originalItem.getId();

                if (itemsToPayQuantities.containsKey(itemId)) {
                    int selectedQuantity = itemsToPayQuantities.get(itemId);

                    // Accumulate subtotal. We use a local variable to accumulate the result.
                    calculatedSubTotal += originalItem.getPrice() * selectedQuantity;

                    // Create a new OrderItem object representing *only* the quantity being paid
                    OrderItem paidItem = new OrderItem(
                            itemId,
                            originalItem.getName(),
                            originalItem.getPrice(),
                            selectedQuantity, // Use the selected quantity
                            originalItem.getCategory(),
                            originalItem.getType(),
                            originalItem.getStatus()
                    );
                    paidItem.setId(originalItem.getId());
                    selectedItemsList.add(paidItem);
                }
            }

            // Now, ensure the variable used in the inner lambda is final or effectively final.
            // Since 'calculatedSubTotal' is no longer modified after the loop, it is effectively final.
            final double subTotal = calculatedSubTotal;


            showTippingDialog(false, subTotal, selectedItemsList);
        });

        buttonSelectAll.setOnClickListener(v -> {
            orderSummaryAdapter.selectAllForPayment();
            updatePaymentButtonTotalPrice();
        });

        buttonCardPayment.setOnClickListener(v -> {
            showProgressBar();
            nfcAdapter = NfcAdapter.getDefaultAdapter(this);
            if (nfcAdapter == null) {
                // Device does not support NFC
                showAlertDialog(
                        "Card payments not available",
                        "This phone has no NFC, so it can't take contactless cards. Use Cash, or take the card payment on an NFC phone.",
                        false
                );
                hideProgressBar();
            }
            else {
                if (!nfcAdapter.isEnabled()) {
                    // NFC supported but disabled
                    new MaterialAlertDialogBuilder(this)
                            .setTitle("Enable NFC")
                            .setMessage("This app requires NFC to work. Do you want to enable it now?")
                            .setCancelable(false)
                            .setPositiveButton("Yes", (dialog, which) -> {
                                // Open NFC settings
                                Intent intent = new Intent(android.provider.Settings.ACTION_NFC_SETTINGS);
                                startActivity(intent);
                            })
                            .setNegativeButton("No", (dialog, which) -> {
                                dialog.dismiss();
                            })
                            .show();

                    hideProgressBar();
                }
                else  {
                    Log.d(TAG, "Card button clicked for Table " + tableNumber);
                    // You'll want to pass the total price of all selected items, not the whole table
                    Map<String, Integer> itemsToPayQuantities = orderSummaryAdapter.getItemsToPay();
                    if (itemsToPayQuantities.isEmpty()) {
                        Toast.makeText(this, "First choose what is paid: tap \"Select everything\" or the green +.", Toast.LENGTH_LONG).show();
                        hideProgressBar();
                        return;
                    }
                    // *** 2. BUILD LIST AND CALCULATE TOTAL PRICE BASED ON SELECTED QUANTITIES ***
                    double totalPriceOfSelectedItems = 0.0;
                    ArrayList<OrderItem> selectedItemsList = new ArrayList<>();
                    // Iterate through adapter items to find selected ones and build the list
                    for (int i = 0; i < orderSummaryAdapter.getItemCount(); i++) {
                        OrderItem originalItem = orderSummaryAdapter.getItem(i);
                        String itemId = originalItem.getId();

                        if (itemsToPayQuantities.containsKey(itemId)) {
                            int selectedQuantity = itemsToPayQuantities.get(itemId);

                            totalPriceOfSelectedItems += originalItem.getPrice() * selectedQuantity;

                            // Create a new OrderItem object representing *only* the quantity being paid
                            OrderItem paidItem = new OrderItem(
                                    itemId,
                                    originalItem.getName(),
                                    originalItem.getPrice(),
                                    selectedQuantity, // Use the selected quantity
                                    originalItem.getCategory(),
                                    originalItem.getType(),
                                    originalItem.getStatus()
                            );
                            paidItem.setId(originalItem.getId());
                            selectedItemsList.add(paidItem);
                        }
                    }

                    showTippingDialog(true, totalPriceOfSelectedItems, selectedItemsList);
                }

            }

        });
        // OrderSummaryActivity.java

        buttonTransferTables.setOnClickListener(v -> {
            // 1. Get the new quantity-based selection map
            Map<String, Integer> itemsToTransferQuantities = orderSummaryAdapter.getItemsToPay();

            if (itemsToTransferQuantities.isEmpty()) {
                Toast.makeText(this, "First choose what to move with the green +, then tap \"Move to table\".", Toast.LENGTH_LONG).show();
                return;
            }

            // 2. Convert the quantity map into the Map<String, OrderItem> structure
            //    that showTableSelectionDialog and transferSelectedItems expect.
            Map<String, OrderItem> itemsToTransferMap = new HashMap<>();

            // Iterate through the adapter's items to retrieve the full OrderItem details
            for (int i = 0; i < orderSummaryAdapter.getItemCount(); i++) {
                OrderItem originalItem = orderSummaryAdapter.getItem(i);
                String itemId = originalItem.getId();

                if (itemsToTransferQuantities.containsKey(itemId)) {
                    int transferQuantity = itemsToTransferQuantities.get(itemId);

                    // Create a new OrderItem representing *only* the quantity being transferred
                    OrderItem transferItem = new OrderItem(
                            itemId,
                            originalItem.getName(),
                            originalItem.getPrice(),
                            transferQuantity, // Use the selected quantity
                            originalItem.getCategory(),
                            originalItem.getType(),
                            originalItem.getStatus()
                    );
                    transferItem.setId(originalItem.getId());
                    itemsToTransferMap.put(itemId, transferItem);
                }
            }

            // 3. Launch the transfer process with the newly constructed map.
            // The displayed total is only updated once the transfer actually succeeds.
            showTableSelectionDialog(itemsToTransferMap);
        });
    }

    // Create this helper method in OrderSummaryActivity.java
    private List<OrderItem> createOrderItemListFromSelection(Map<String, Integer> itemsToPayQuantities) {
        List<OrderItem> list = new ArrayList<>();
        for (int i = 0; i < orderSummaryAdapter.getItemCount(); i++) {
            OrderItem originalItem = orderSummaryAdapter.getItem(i);
            String itemId = originalItem.getId();

            if (itemsToPayQuantities.containsKey(itemId)) {
                int selectedQuantity = itemsToPayQuantities.get(itemId);

                // Create a new OrderItem object representing *only* the quantity being paid
                OrderItem paidItem = new OrderItem(
                        itemId, originalItem.getName(), originalItem.getPrice(), selectedQuantity,
                        originalItem.getCategory(), originalItem.getType(), originalItem.getStatus()
                );
                list.add(paidItem);
            }
        }
        return list;
    }

    private void showTableSelectionDialog(Map<String, OrderItem> itemsToTransfer) {
        tablesRef.orderBy("number").get().addOnSuccessListener(querySnapshot -> {
            List<Table> allTables = new ArrayList<>();
            int selectedTableIndex = -1;

            for (DocumentSnapshot doc : querySnapshot.getDocuments()) {
                Table table = doc.toObject(Table.class);
                if (table != null) {
                    table.setId(doc.getId());
                    allTables.add(table);
                }
            }

            List<Table> destinationTables = new ArrayList<>();
            for (Table table : allTables) {
                if (!table.getId().equals(tableId)) {
                    destinationTables.add(table);
                }
            }

            if (destinationTables.isEmpty()) {
                Toast.makeText(this, "No other tables available for transfer.", Toast.LENGTH_SHORT).show();
                return;
            }

            String[] tableNumbers = new String[destinationTables.size()];
            for (int i = 0; i < destinationTables.size(); i++) {
                tableNumbers[i] = "Table " + destinationTables.get(i).getNumber();
            }

            new MaterialAlertDialogBuilder(this)
                    .setTitle("Move to which table?")
                    .setSingleChoiceItems(tableNumbers, -1, (dialog, which) -> {
                        Table selectedTable = destinationTables.get(which);
                        dialog.dismiss();
                        transferSelectedItems(itemsToTransfer, selectedTable);
                    })
                    .setNegativeButton("Cancel", null)
                    .show();

        }).addOnFailureListener(e -> {
            Log.e(TAG, "Failed to fetch tables for selection: " + e.getMessage(), e);
            Toast.makeText(this, "Error fetching table list.", Toast.LENGTH_SHORT).show();
        });
    }

    private void addReceiptToHistory(String url, String tableId, String restaurantId) {
        if (tableId == null || tableId.isEmpty()) {
            Log.e(TAG, "Table ID is missing, cannot add receipt to history.");
            return;
        }

        CollectionReference historyRef = db.collection("restaurants")
                .document(restaurantId)
                .collection("tables")
                .document(tableId)
                .collection("historyReceiptToday");

        Map<String, Object> receiptData = new HashMap<>();
        receiptData.put("url", url);
        receiptData.put("timestamp", new Date());
        receiptData.put("voided", false);

        historyRef.add(receiptData)
                .addOnSuccessListener(documentReference -> {
                    Log.d(TAG, "Receipt URL added to history for table " + tableId + " with ID: " + documentReference.getId());
                })
                .addOnFailureListener(e -> {
                    Log.e(TAG, "Error adding receipt to history for table " + tableId, e);
                });
    }

    private void transferSelectedItems(Map<String, OrderItem> itemsToTransfer, Table destinationTable) {
        showProgressBar();
        Log.d(TAG, "Attempting to transfer " + itemsToTransfer.size() + " items from Table " + tableNumber + " to Table " + destinationTable.getNumber());

        DocumentReference destTableDocRef = tablesRef.document(destinationTable.getId());
        CollectionReference destOrderRef = destTableDocRef.collection("currentOrder");
        CollectionReference orderQueueRef = restaurantDocRef.collection("orderQueue");
        DocumentReference activeTicketRef = (orderQueueId == null || orderQueueId.isEmpty())
                ? null : orderQueueRef.document(orderQueueId);

        db.runTransaction(transaction -> {

            // --- PHASE 1: READS ---

            DocumentSnapshot sourceTableSnapshot = transaction.get(tableDocRef);
            DocumentSnapshot destTableSnapshot = transaction.get(destTableDocRef);
            DocumentSnapshot ticketSnapshot = activeTicketRef != null ? transaction.get(activeTicketRef) : null;

            // 1. Read all destination items for merging
            Map<String, DocumentSnapshot> destOrderSnapshots = new HashMap<>();
            for(String itemId : itemsToTransfer.keySet()){
                DocumentReference destItemRef = destOrderRef.document(itemId);
                destOrderSnapshots.put(itemId, transaction.get(destItemRef));
            }

            // 2. Read all SOURCE items for updating/deleting
            Map<String, DocumentSnapshot> sourceOrderSnapshots = new HashMap<>();
            for(String itemId : itemsToTransfer.keySet()){
                DocumentReference sourceItemRef = itemsOrderedRef.document(itemId);
                sourceOrderSnapshots.put(itemId, transaction.get(sourceItemRef));
            }

            // Freshly created tables have no totalPrice field yet, so getDouble() can return null.
            double sourceTotal = totalPriceOf(sourceTableSnapshot);
            double destTotal = totalPriceOf(destTableSnapshot);

            double transferPrice = 0.0;

            // --- PHASE 2: CALCULATIONS AND WRITES ---

            for (Map.Entry<String, OrderItem> entry : itemsToTransfer.entrySet()) {
                OrderItem itemToTransfer = entry.getValue();
                String itemId = itemToTransfer.getId();
                int transferQuantity = itemToTransfer.getQuantity(); // e.g., 1x Pommes

                // --- A. SOURCE TABLE UPDATE ---
                DocumentReference sourceItemRef = itemsOrderedRef.document(itemId);
                DocumentSnapshot sourceItemSnapshot = sourceOrderSnapshots.get(itemId);

                if (sourceItemSnapshot != null && sourceItemSnapshot.exists()) {
                    OrderItem existingSourceItem = sourceItemSnapshot.toObject(OrderItem.class);
                    int originalSourceQuantity = existingSourceItem.getQuantity(); // e.g., 7x Pommes
                    int remainingSourceQuantity = originalSourceQuantity - transferQuantity; // 7 - 1 = 6

                    if (remainingSourceQuantity > 0) {
                        // PARTIAL TRANSFER: Update the source item's quantity
                        transaction.update(sourceItemRef, "quantity", remainingSourceQuantity);
                    } else {
                        // FULL TRANSFER: Delete the source item
                        transaction.delete(sourceItemRef);
                    }
                }

                // --- B. DESTINATION TABLE UPDATE ---

                DocumentSnapshot destItemSnapshot = destOrderSnapshots.get(itemId);
                int newQuantityForDest = transferQuantity; // Start with the quantity being transferred

                if (destItemSnapshot != null && destItemSnapshot.exists()) {
                    OrderItem existingDestItem = destItemSnapshot.toObject(OrderItem.class);
                    newQuantityForDest += existingDestItem.getQuantity(); // Add to existing destination quantity
                }

                // Write the new item or updated item to the destination
                OrderItem updatedItem = new OrderItem(
                        itemId,
                        itemToTransfer.getName(),
                        itemToTransfer.getPrice(),
                        newQuantityForDest,
                        itemToTransfer.getCategory(),
                        itemToTransfer.getType(),
                        itemToTransfer.getStatus()
                );

                transaction.set(destOrderRef.document(itemId), updatedItem);

                // --- C. TOTAL PRICE UPDATE ---
                transferPrice += (transferQuantity * itemToTransfer.getPrice());
            }

            sourceTotal = Money.round(sourceTotal - transferPrice);
            destTotal = Money.round(destTotal + transferPrice);
            if (Money.isZeroOrLess(sourceTotal)) sourceTotal = 0.0;

            // --- D. KITCHEN TICKET ---
            // Units still being prepared must be served at the new table, so move them
            // from this table's open ticket onto a ticket for the destination table.
            Order ticket = openTicketOf(ticketSnapshot);
            if (ticket != null) {
                List<OrderItem> movedItems = new ArrayList<>();
                for (OrderItem itemToTransfer : itemsToTransfer.values()) {
                    int taken = takeFromTicket(ticket, menuItemIdOf(itemToTransfer), itemToTransfer.getQuantity());
                    if (taken > 0) {
                        movedItems.add(new OrderItem(menuItemIdOf(itemToTransfer), itemToTransfer.getName(),
                                itemToTransfer.getPrice(), taken, itemToTransfer.getCategory(),
                                itemToTransfer.getType(), "New"));
                    }
                }
                if (!movedItems.isEmpty()) {
                    writeTicket(transaction, activeTicketRef, ticket);
                    DocumentReference movedTicketRef = orderQueueRef.document();
                    // Keep status and time so the kitchen's progress isn't lost
                    transaction.set(movedTicketRef, newTicket(destinationTable.getNumber(), movedItems,
                            ticket.getStatus(), ticket.getTimestamp()));
                    transaction.update(destTableDocRef, "activeOrderQueueId", movedTicketRef.getId());
                }
            }

            // --- E. TABLE TOTALS UPDATE ---
            transaction.update(tableDocRef, "totalPrice", sourceTotal);
            transaction.update(destTableDocRef, "totalPrice", destTotal);
            transaction.update(destTableDocRef, "status", "Occupied");

            if (sourceTotal == 0.0) {
                transaction.update(tableDocRef, "status", "Available");
            }

            return sourceTotal;
        }).addOnSuccessListener(newSourceTotal -> {
            hideProgressBar();
            Toast.makeText(this, "Selected items transferred to Table " + destinationTable.getNumber() + "!", Toast.LENGTH_LONG).show();
            Log.d(TAG, "Transfer transaction successful.");
            currentTableTotalPrice = newSourceTotal;
            updateSummaryTableInfoDisplay();
            // Clear the selection after successful transfer
            orderSummaryAdapter.getItemsToPay().clear();
            orderSummaryAdapter.notifyDataSetChanged();
            updatePaymentButtonTotalPrice();
            if (newSourceTotal == 0.0) {
                finish(); // Everything moved away, nothing left to pay here
            }
        }).addOnFailureListener(e -> {
            hideProgressBar();
            Toast.makeText(this, "Failed to transfer items: " + e.getMessage(), Toast.LENGTH_LONG).show();
            Log.e(TAG, "Transfer transaction failed: ", e);
        });
    }

    // Add this method to OrderSummaryActivity.java

    private void showTippingDialog(boolean isCard, double subTotal, ArrayList<OrderItem> itemsToPay) {
        // 1. Inflate the custom layout (You need to create layout/dialog_tipping.xml)
        View dialogView = getLayoutInflater().inflate(R.layout.dialog_tipping, null);

        TextView tvSubTotal = dialogView.findViewById(R.id.tv_sub_total); // You need this ID in dialog_tipping.xml
        EditText etTipAmount = dialogView.findViewById(R.id.et_tip_amount); // You need this ID

        tvSubTotal.setText(String.format("To pay: €%.2f", subTotal));

        // 2. Build the AlertDialog
        new MaterialAlertDialogBuilder(this)
                .setTitle(isCard ? "Card payment" : "Cash payment")
                .setView(dialogView)
                .setPositiveButton(isCard ? "Continue to card" : "Cash received", (dialog, which) -> {
                    String tipText = etTipAmount.getText().toString().trim();
                    double tipAmount = 0.0;
                    if (!tipText.isEmpty()) {
                        try {
                            tipAmount = Money.round(Money.parse(tipText));
                        } catch (NumberFormatException e) {
                            tipAmount = -1;
                        }
                        if (tipAmount < 0) {
                            Toast.makeText(this, "The tip \"" + tipText + "\" is not a valid amount.", Toast.LENGTH_LONG).show();
                            hideProgressBar();
                            return;
                        }
                    }
                    double grandTotal = Money.round(subTotal + tipAmount);

                    // 3. PROCEED TO PAYMENT (Call the payment logic method)
                    if (isCard)
                        proceedToCardPayment(itemsToPay, grandTotal, subTotal, tipAmount);
                    else
                        proceedToCashPayment(itemsToPay, grandTotal, subTotal, tipAmount);
                })
                .setNegativeButton("Cancel", (dialog, which) -> {
                    hideProgressBar();
                    dialog.dismiss();
                })
                // Tapping outside / back also cancels; without this the pay buttons stay disabled
                .setOnCancelListener(dialog -> hideProgressBar())
                .show();
    }

    // OrderSummaryActivity.java

// ... (Existing class code) ...

    private void proceedToCashPayment(
            ArrayList<OrderItem> selectedItemsList,
            double grandTotal,
            double subTotal,
            double tipAmount) {

        showProgressBar();
        Log.d(TAG, "Proceeding to Cash Payment. Grand Total: €" + String.format("%.2f", grandTotal) +
                ", SubTotal: €" + String.format("%.2f", subTotal) +
                ", Tip: €" + String.format("%.2f", tipAmount));

        // The description can be updated to reflect the new Grand Total
        String description = "Cash payment for Table " + tableNumber + " (Total: €" + String.format("%.2f", grandTotal) + ")";

        restaurantDocRef.get().addOnCompleteListener(task -> {
            if (task.isSuccessful()) {
                DocumentSnapshot document = task.getResult();
                if(document.exists()) {
                    String address = document.getString("address");
                    String city = document.getString("city");
                    String country = document.getString("country");
                    String name = document.getString("name");
                    String province = document.getString("province");
                    String recipientCode = document.getString("recipient_code");
                    String vatNumber = document.getString("vat_number");
                    String restaurantId = document.getId();
                    String backendUrl = document.getString("api_domain");
                    // GeoPoint location = document.getGeoPoint("location"); // Not needed for the provider call

                    CustomConnectionTokenProvider provider = new CustomConnectionTokenProvider(restaurantId, backendUrl);

                    // CRITICAL CHANGE: Pass the subtotal and tip to the provider
                    provider.createCashPayment(
                            Money.toCents(subTotal), // Subtotal in cents
                            Money.toCents(tipAmount), // Tip in cents
                            address, city, country, name, province, recipientCode, vatNumber, restaurantId,
                            selectedItemsList, description, new CustomConnectionTokenProvider.CreateCashCallback() {
                                @Override
                                public void onSuccess(String invoiceUrl, String invoicePdfUrl, String fiscalError) {
                                    hideProgressBar();
                                    if (invoiceUrl == null || invoiceUrl.isEmpty()) {
                                        // The sale is booked, so close the items, but staff must know there's no receipt.
                                        new MaterialAlertDialogBuilder(OrderSummaryActivity.this)
                                                .setTitle("No fiscal receipt issued")
                                                .setMessage("The cash payment was recorded, but the fiscal receipt failed:\n\n"
                                                        + fiscalError + "\n\nIssue the receipt manually.")
                                                .setCancelable(false)
                                                .setPositiveButton("OK", (d, w) ->
                                                        finalizeSelectedItemsPayment(createItemsToPayQuantitiesMap(selectedItemsList)))
                                                .show();
                                        return;
                                    }
                                    Intent qr = new Intent(OrderSummaryActivity.this, InvoiceQRCodeActivity.class);
                                    qr.putExtra(EXTRA_INVOICE_PDF_URL, invoiceUrl);
                                    qr.putExtra(EXTRA_RESTAURANT_ID, restaurantId);
                                    qr.putExtra(EXTRA_TABLE_ID, tableId);
                                    addReceiptToHistory(invoiceUrl, tableId, restaurantId);
                                    startActivity(qr);
                                    /*if (invoicePdfUrl != null) {
                                        try {
                                            // 1. Decode Base64 to Byte Array
                                            byte[] pdfAsBytes = Base64.decode(invoicePdfUrl, Base64.DEFAULT);

                                            // 2. Save to a temporary file
                                            File pdfFile = new File(context.getCacheDir(), "scontrino.pdf");
                                            FileOutputStream os = new FileOutputStream(pdfFile);
                                            os.write(pdfAsBytes);
                                            os.close();

                                            // 3. Open PDF Viewer or Send to Printer
                                            // (Use a FileProvider to open the file intent)

                                        } catch (IOException e) {
                                            e.printStackTrace();
                                        }
                                    }*/
                                    Toast.makeText(OrderSummaryActivity.this, "Cash payment recorded successfully.", Toast.LENGTH_SHORT).show();

                                    // Use the original itemsToPayQuantities map to finalize the payment
                                    // NOTE: You need to retrieve this map or ensure the selection is correct before calling this method.
                                    // Assuming you can correctly finalize the items paid after a successful cash transaction:
                                    finalizeSelectedItemsPayment(createItemsToPayQuantitiesMap(selectedItemsList));
                                }

                                @Override
                                public void onFailure(Exception e) {
                                    hideProgressBar();
                                    Toast.makeText(OrderSummaryActivity.this, "Failed to process cash payment: " + e.getMessage(), Toast.LENGTH_LONG).show();
                                    Log.e(TAG, "Cash payment error", e);
                                }
                            });
                } else {
                    Log.d(TAG, "No such document for restaurantId: " + restaurantId);
                    hideProgressBar();
                }
            } else {
                Log.e(TAG, "Failed to get restaurant document: ", task.getException());
                hideProgressBar();
            }
        });
    }

    private void proceedToCardPayment(ArrayList<OrderItem> selectedItemsList, double grandTotal, double subTotal, double tipAmount) {
        // Re-check NFC state right before launching payment
        if (nfcAdapter == null || !nfcAdapter.isEnabled()) {
            hideProgressBar();
            // Handle NFC not ready here if necessary, though it should be caught earlier
            return;
        }

        Log.d(TAG, "Proceeding to Card Payment. Grand Total: €" + String.format("%.2f", grandTotal) + ", Tip: €" + String.format("%.2f", tipAmount));

        Intent discoverIntent = new Intent(OrderSummaryActivity.this, DiscoverReadersActivity.class);

        // Pass the final values
        discoverIntent.putParcelableArrayListExtra(EXTRA_SELECTED_ITEMS, selectedItemsList);
        discoverIntent.putExtra(EXTRA_TABLE_TOTAL_PRICE, grandTotal); // Pass the grand total (subtotal + tip)
        discoverIntent.putExtra(EXTRA_TIP_AMOUNT, tipAmount); // Pass the tip amount separately if your reader app needs it
        discoverIntent.putExtra(EXTRA_SUBTOTAL_AMOUNT, subTotal);
        discoverIntent.putExtra(EXTRA_RESTAURANT_ID, restaurantId);
        discoverIntent.putExtra(EXTRA_TABLE_ID, tableId);
        discoverIntent.putExtra(EXTRA_TABLE_NUMBER, tableNumber);
        discoverIntent.putExtra(EXTRA_BACKEND_URL, backendUrl);

        cardPaymentLauncher.launch(discoverIntent);
        // Note: hideProgressBar() will typically happen after the payment result returns via the launcher.
    }

    private void updateSummaryTableInfoDisplay() {
        textViewSummaryTableInfo.setText(String.format("Total on the bill: €%.2f", currentTableTotalPrice));
    }

    // In OrderSummaryActivity.java

    private void setUpOrderSummaryRecyclerView() {
        // If an adapter already exists, stop it before creating a new one
        if (orderSummaryAdapter != null) {
            orderSummaryAdapter.stopListening();
        }

        Query query = itemsOrderedRef.orderBy("name", Query.Direction.ASCENDING);
        FirestoreRecyclerOptions<OrderItem> options = new FirestoreRecyclerOptions.Builder<OrderItem>()
                .setQuery(query, OrderItem.class)
                .build();

        // Create the new adapter instance with the listener
        orderSummaryAdapter = new OrderSummaryAdapter(options, new OrderSummaryAdapter.OnItemActionListener() {
            @Override
            public void onIncrementClick(OrderItem orderItem) {
                try {
                    updateItemQuantityInOrderQueueAndTable(restaurantId, orderQueueId, orderItem, 1, false);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }

            @Override
            public void onDecrementClick(OrderItem orderItem) {
                try {
                    updateItemQuantityInOrderQueueAndTable(restaurantId, orderQueueId, orderItem, -1, false);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }

            @Override
            public void onRemoveClick(OrderItem orderItem) {
                removeOrderItem(orderItem);
            }

            @Override
            public void onSelectionChange(OrderItem orderItem, int delta) {
                // 1. Get the current quantity selected for payment
                Map<String, Integer> itemsToPay = orderSummaryAdapter.getItemsToPay();
                int currentSelected = itemsToPay.getOrDefault(orderItem.getId(), 0);
                int newSelected = currentSelected + delta;

                // 2. Validate against the total quantity
                if (newSelected >= 0 && newSelected <= orderItem.getQuantity()) {
                    if (newSelected == 0) {
                        itemsToPay.remove(orderItem.getId());
                    } else {
                        itemsToPay.put(orderItem.getId(), newSelected);
                    }
                    // Notify the adapter to refresh the view where the selection count changed
                    orderSummaryAdapter.notifyDataSetChanged();

                    // Optionally, update the header total price here
                    updatePaymentButtonTotalPrice();
                }
            }
        },
            new OrderSummaryAdapter.OnSelectionChangedListener() {
                @Override
                public void onSelectionChanged(int selectedCount, int totalCount) {
                    // Called after every data change; the selection may have been clamped
                    updatePaymentButtonTotalPrice();
                }
        });

        recyclerViewOrderSummary.setLayoutManager(new LinearLayoutManager(this));
        recyclerViewOrderSummary.setAdapter(orderSummaryAdapter);

        // We don't need to call startListening() here as it's handled in onStart()
        // but leaving it here doesn't hurt as long as the adapter is not null when onStart() is called
    }

    // Add a helper method to update the button text
    private void updatePaymentButtonTotalPrice() {
        double totalPriceOfSelectedItems = 0.0;

        // Get the map containing item IDs and the quantity selected for payment
        Map<String, Integer> itemsToPay = orderSummaryAdapter.getItemsToPay();

        // Iterate through the adapter's list by index to get the OrderItem model object directly
        for (int i = 0; i < orderSummaryAdapter.getItemCount(); i++) {

            // Use the adapter's built-in method to get the OrderItem model at the current position
            OrderItem item = orderSummaryAdapter.getItem(i);

            // Get the unique ID for the lookup
            String itemId = item.getId();

            // Check if this item is one the user selected for payment
            if (itemsToPay.containsKey(itemId)) {
                int selectedQuantity = itemsToPay.get(itemId);

                // Calculate the price for the selected quantity
                totalPriceOfSelectedItems += item.getPrice() * selectedQuantity;
            }
        }

        boolean nothingSelected = totalPriceOfSelectedItems <= 0;
        String priceText = String.format("€%.2f", totalPriceOfSelectedItems);
        buttonCashPayment.setText(nothingSelected ? getString(R.string.pay_cash) : getString(R.string.pay_cash) + " " + priceText);
        buttonCardPayment.setText(nothingSelected ? getString(R.string.pay_card) : getString(R.string.pay_card) + " " + priceText);
        buttonSelectAll.setEnabled(!orderSummaryAdapter.isEverythingSelected());
    }
    /**
     * Changes the quantity of one item on the table's bill (tables/{id}/currentOrder) and the
     * table total in one transaction. The bill is the source of truth: the item can come from
     * several kitchen tickets, so the ticket quantity must never be copied back onto the bill.
     * The kitchen is kept informed: the active ticket is adjusted when it still has the item,
     * otherwise an extra unit is sent as a new ticket.
     *
     * @param removeAll take the item off the bill completely (change is then ignored)
     */
    private void updateItemQuantityInOrderQueueAndTable(
            String restaurantId,
            String orderQueueId, // ID of the active document in 'orderQueue', may be null
            OrderItem orderItem,
            int change,
            boolean removeAll
    ) {
        if (change == 0 && !removeAll) return;

        DocumentReference currentOrderItemRef = itemsOrderedRef.document(orderItem.getId());
        CollectionReference orderQueueRef = db.collection("restaurants")
                .document(restaurantId)
                .collection("orderQueue");
        DocumentReference activeTicketRef = (orderQueueId == null || orderQueueId.isEmpty())
                ? null : orderQueueRef.document(orderQueueId);
        String targetMenuItemId = menuItemIdOf(orderItem);

        db.runTransaction((Transaction.Function<Double>) transaction -> {

                    // --- READS: Must be done first ---
                    DocumentSnapshot itemSnapshot = transaction.get(currentOrderItemRef);
                    DocumentSnapshot tableSnapshot = transaction.get(tableDocRef);
                    DocumentSnapshot ticketSnapshot = activeTicketRef != null ? transaction.get(activeTicketRef) : null;

                    OrderItem item = itemSnapshot.toObject(OrderItem.class);
                    if (item == null) {
                        throw new FirebaseFirestoreException("This item is no longer on the order.",
                                FirebaseFirestoreException.Code.ABORTED);
                    }

                    int delta = removeAll ? -item.getQuantity() : change;
                    int newQuantity = item.getQuantity() + delta;
                    double tableTotal = Money.round(totalPriceOf(tableSnapshot) + delta * item.getPrice());
                    if (Money.isZeroOrLess(tableTotal)) tableTotal = 0.0;

                    // --- WRITES ---
                    // 1. The bill
                    if (newQuantity <= 0) {
                        transaction.delete(currentOrderItemRef);
                    } else {
                        transaction.update(currentOrderItemRef, "quantity", newQuantity);
                    }

                    Map<String, Object> tableUpdates = new HashMap<>();
                    tableUpdates.put("totalPrice", tableTotal);
                    if (tableTotal == 0.0) {
                        tableUpdates.put("status", "Available");
                    }

                    // 2. The kitchen ticket, only while it is still being worked on
                    Order ticket = openTicketOf(ticketSnapshot);
                    if (delta < 0) {
                        // Cancelled units: stop the kitchen from preparing them
                        if (ticket != null && takeFromTicket(ticket, targetMenuItemId, -delta) > 0) {
                            writeTicket(transaction, activeTicketRef, ticket);
                        }
                    } else {
                        boolean ticketUpdated = false;
                        if (ticket != null) {
                            for (OrderItem ticketItem : ticket.getOrderedItems()) {
                                if (targetMenuItemId.equals(ticketItem.getMenuItemId())) {
                                    ticketItem.setQuantity(ticketItem.getQuantity() + delta);
                                    ticket.setTotalPrice(Money.round(ticket.getTotalPrice() + delta * ticketItem.getPrice()));
                                    writeTicket(transaction, activeTicketRef, ticket);
                                    ticketUpdated = true;
                                    break;
                                }
                            }
                        }
                        if (!ticketUpdated) {
                            // Nothing pending for this item in the kitchen: send the extra units as a new ticket
                            List<OrderItem> kitchenItems = new ArrayList<>();
                            kitchenItems.add(new OrderItem(targetMenuItemId, item.getName(), item.getPrice(),
                                    delta, item.getCategory(), item.getType(), "New"));
                            DocumentReference newTicketRef = orderQueueRef.document();
                            transaction.set(newTicketRef, newTicket(tableNumber, kitchenItems, "New", new Date()));
                            tableUpdates.put("activeOrderQueueId", newTicketRef.getId());
                        }
                    }

                    transaction.update(tableDocRef, tableUpdates);
                    return tableTotal;
                })
                .addOnSuccessListener(newTableTotal -> {
                    Log.d(TAG, "Quantity change committed. Table total: " + newTableTotal);
                    if (removeAll) {
                        Toast.makeText(this, orderItem.getName() + " removed from order.", Toast.LENGTH_SHORT).show();
                        orderSummaryAdapter.getItemsToPay().remove(orderItem.getId());
                    }
                    currentTableTotalPrice = newTableTotal;
                    updateSummaryTableInfoDisplay();
                    updatePaymentButtonTotalPrice();
                    // A new ticket may have been created; keep using the latest one
                    tableDocRef.get().addOnSuccessListener(snapshot -> {
                        if (snapshot.exists()) this.orderQueueId = snapshot.getString("activeOrderQueueId");
                    });
                    if (newTableTotal == 0.0) {
                        finish(); // Last item removed, table is free again
                    }
                })
                .addOnFailureListener(e -> {
                    Toast.makeText(this, "Could not change the order: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    Log.e(TAG, "Quantity update transaction failed: ", e);
                });
    }

    // totalPrice is missing on tables that never had an order, and getDouble() then returns null
    private static double totalPriceOf(DocumentSnapshot tableSnapshot) {
        if (tableSnapshot == null || !tableSnapshot.exists()) return 0.0;
        Double total = tableSnapshot.getDouble("totalPrice");
        return total != null ? total : 0.0;
    }

    // Items that arrived via OrderItem's Parcelable lose menuItemId; the document id is the same value.
    private static String menuItemIdOf(OrderItem item) {
        return item.getMenuItemId() != null ? item.getMenuItemId() : item.getId();
    }

    // The kitchen ticket behind a snapshot, or null if it is gone or already served.
    private static Order openTicketOf(DocumentSnapshot ticketSnapshot) {
        if (ticketSnapshot == null || !ticketSnapshot.exists()) return null;
        Order ticket = ticketSnapshot.toObject(Order.class);
        if (ticket == null || ticket.getOrderedItems() == null || "Served".equals(ticket.getStatus())) return null;
        return ticket;
    }

    /**
     * Takes up to {@code quantity} units of an item off a kitchen ticket (in memory) and
     * returns how many were actually taken off; 0 if the ticket doesn't contain the item.
     */
    private static int takeFromTicket(Order ticket, String menuItemId, int quantity) {
        List<OrderItem> ticketItems = ticket.getOrderedItems();
        for (int i = 0; i < ticketItems.size(); i++) {
            OrderItem ticketItem = ticketItems.get(i);
            if (menuItemId.equals(ticketItem.getMenuItemId())) {
                int taken = Math.min(quantity, ticketItem.getQuantity());
                if (ticketItem.getQuantity() - taken <= 0) {
                    ticketItems.remove(i);
                } else {
                    ticketItem.setQuantity(ticketItem.getQuantity() - taken);
                }
                ticket.setTotalPrice(Money.round(ticket.getTotalPrice() - taken * ticketItem.getPrice()));
                return taken;
            }
        }
        return 0;
    }

    // Saves a changed ticket; a ticket with nothing left on it is removed from the kitchen screen.
    private static void writeTicket(Transaction transaction, DocumentReference ticketRef, Order ticket) {
        if (ticket.getOrderedItems().isEmpty()) {
            transaction.delete(ticketRef);
        } else {
            transaction.update(ticketRef,
                    "orderedItems", ticket.getOrderedItems(),
                    "totalPrice", Money.round(ticket.getTotalPrice()));
        }
    }

    private static Order newTicket(int tableNr, List<OrderItem> items, String status, Date timestamp) {
        Order kitchenOrder = new Order();
        kitchenOrder.setTableNr(tableNr);
        kitchenOrder.setOrderedItems(items);
        kitchenOrder.setStatus(status);
        kitchenOrder.setTimestamp(timestamp);
        double total = 0.0;
        for (OrderItem item : items) total += item.getQuantity() * item.getPrice();
        kitchenOrder.setTotalPrice(Money.round(total));
        return kitchenOrder;
    }

    private void removeOrderItem(OrderItem orderItem) {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Remove Item")
                .setMessage("Are you sure you want to remove " + orderItem.getName() + " from the order?")
                .setPositiveButton("Yes", (dialog, which) ->
                        updateItemQuantityInOrderQueueAndTable(restaurantId, orderQueueId, orderItem, 0, true))
                .setNegativeButton("No", null)
                .show();
    }

    // OrderSummaryActivity.java

    // RENAME and UPDATE this method to handle QUANTITY map
    private void finalizeSelectedItemsPayment(Map<String, Integer> itemsToPayQuantities) {
        showProgressBar();

        // Use transaction for safe concurrent quantity update
        db.runTransaction(transaction -> {

            // --- PHASE 1: READS AND CALCULATION ---

            // 1. Read the Table document (First Read)
            DocumentSnapshot tableSnapshot = transaction.get(tableDocRef);
            double currentTotal = totalPriceOf(tableSnapshot);
            double paidTotal = 0.0;

            // 2. Storage for new data (must be calculated before writes)
            // Store the final action and new quantity for each item
            Map<String, Object> itemUpdates = new HashMap<>(); // Key: itemId, Value: Integer (remainingQty) or null (for delete)

            // 3. Loop through all selected items to READ and calculate updates
            for (Map.Entry<String, Integer> entry : itemsToPayQuantities.entrySet()) {
                String itemId = entry.getKey();
                int selectedQuantity = entry.getValue();

                DocumentReference itemDocRef = itemsOrderedRef.document(itemId);
                // !! CRITICAL: This is the second read. All item reads must happen now.
                DocumentSnapshot itemSnapshot = transaction.get(itemDocRef);

                if (itemSnapshot.exists()) {
                    OrderItem item = itemSnapshot.toObject(OrderItem.class);

                    if (item != null) {
                        int originalQuantity = item.getQuantity();
                        // Never take more units off the bill than are still on it
                        selectedQuantity = Math.min(selectedQuantity, originalQuantity);
                        paidTotal += item.getPrice() * selectedQuantity;

                        int remainingQuantity = originalQuantity - selectedQuantity;

                        if (remainingQuantity > 0) {
                            // Store the new quantity for an update later
                            itemUpdates.put(itemId, remainingQuantity);
                        } else {
                            // Store null to indicate deletion later
                            itemUpdates.put(itemId, null);
                        }
                    }
                }
            }

            // --- PHASE 2: WRITES ---

            // 4. Loop through the calculated updates and apply the writes
            for (Map.Entry<String, Object> entry : itemUpdates.entrySet()) {
                String itemId = entry.getKey();
                Object remainingQuantityOrNull = entry.getValue();

                DocumentReference itemDocRef = itemsOrderedRef.document(itemId);

                if (remainingQuantityOrNull != null) {
                    // PARTIAL PAYMENT: Update the item's quantity
                    int remainingQuantity = (Integer) remainingQuantityOrNull;
                    transaction.update(itemDocRef, "quantity", remainingQuantity);
                } else {
                    // FULL PAYMENT: Delete the item from the order
                    transaction.delete(itemDocRef);
                }
            }

            // 5. Update Table Total Price (Final Write)
            // Round, otherwise e.g. 3.30 - 2.20 - 1.10 leaves 4e-16 and the table never frees up
            double newTotal = Money.round(currentTotal - paidTotal);
            Map<String, Object> tableUpdates = new HashMap<>();

            if (Money.isZeroOrLess(newTotal)) {
                newTotal = 0.0;
                tableUpdates.put("status", "Available");
            }
            tableUpdates.put("totalPrice", newTotal);
            transaction.update(tableDocRef, tableUpdates);

            // Return the total amount paid and what is left on the table
            return new double[]{Money.round(paidTotal), newTotal};

        }).addOnSuccessListener(result -> {
            hideProgressBar();
            currentTableTotalPrice = result[1];
            orderSummaryAdapter.getItemsToPay().clear();
            orderSummaryAdapter.notifyDataSetChanged();
            updatePaymentButtonTotalPrice();

            Toast.makeText(OrderSummaryActivity.this,
                    String.format("Payment of €%.2f finalized.", result[0]),
                    Toast.LENGTH_LONG).show();

            updateSummaryTableInfoDisplay();
            if (currentTableTotalPrice == 0.0) {
                finish();
            }
        }).addOnFailureListener(e -> {
            // ... (Failure logic remains the same)
            hideProgressBar();
            Log.e(TAG, "Finalize payment transaction failed: ", e);
            Toast.makeText(OrderSummaryActivity.this, "Payment processing failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
        });
    }

    /**
     * Creates a map of item IDs to quantities from a list of OrderItem objects.
     * This is used to convert the list back to the format needed for database finalization.
     * * @param itemsList The list of OrderItem objects selected for payment (already containing
     * the aggregated quantity to be paid for).
     * @return A Map where keys are item IDs and values are the quantity to be paid for.
     */
    private Map<String, Integer> createItemsToPayQuantitiesMap(List<OrderItem> itemsList) {
        Map<String, Integer> itemsToPayQuantities = new HashMap<>();

        // Iterate through the list and map the ID to the quantity
        for (OrderItem item : itemsList) {
            // Use the ID as the key and the quantity as the value
            itemsToPayQuantities.put(item.getId(), item.getQuantity());
        }

        return itemsToPayQuantities;
    }

    private void finalizeOrder() {
        showProgressBar();
        itemsOrderedRef.get()
                .addOnSuccessListener(queryDocumentSnapshots -> {
                    WriteBatch batch = db.batch();
                    for (DocumentSnapshot doc : queryDocumentSnapshots.getDocuments()) {
                        batch.delete(doc.getReference());
                        Log.d(TAG, "Adding delete operation for order item: " + doc.getId());
                    }
                    Map<String, Object> tableUpdates = new HashMap<>();
                    tableUpdates.put("status", "Available");
                    tableUpdates.put("totalPrice", 0.0);
                    batch.update(tableDocRef, tableUpdates);
                    Log.d(TAG, "Adding update operation for table " + tableId + ": status=Available, totalPrice=0.0");
                    batch.commit()
                            .addOnSuccessListener(aVoid -> {
                                Toast.makeText(OrderSummaryActivity.this, "Order finalized for Table " + tableNumber + ". Table now Available.", Toast.LENGTH_LONG).show();
                                Log.d(TAG, "Batch commit successful. Order cleared and table status updated.");
                                finish();
                            })
                            .addOnFailureListener(e -> {
                                Toast.makeText(OrderSummaryActivity.this, "Error finalizing order: " + e.getMessage(), Toast.LENGTH_LONG).show();
                                Log.e(TAG, "Failed to commit batch operations for order finalization: " + e.getMessage(), e);
                                hideProgressBar();
                            });
                })
                .addOnFailureListener(e -> {
                    Toast.makeText(OrderSummaryActivity.this, "Error fetching order items to finalize: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    Log.e(TAG, "Failed to get current order items for finalization: " + e.getMessage(), e);
                    hideProgressBar();
                });
    }

    @Override
    protected void onStart() {
        super.onStart();
        setUpOrderSummaryRecyclerView();
        if (orderSummaryAdapter != null) {
            orderSummaryAdapter.startListening();
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (orderSummaryAdapter != null) {
            orderSummaryAdapter.stopListening();
        }
    }

    private void showAlertDialog(String title, String message, boolean openSettings) {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this);
        builder.setTitle(title)
                .setMessage(message)
                .setCancelable(false)
                .setPositiveButton("OK", (dialog, which) -> {
                    if (openSettings) {
                        // Open NFC settings
                        Intent intent = new Intent(android.provider.Settings.ACTION_NFC_SETTINGS);
                        startActivity(intent);
                    }
                    dialog.dismiss();
                });

        if (openSettings) {
            builder.setNegativeButton("Cancel", (dialog, which) -> dialog.dismiss());
        }

        AlertDialog alert = builder.create();
        alert.show();
    }


    public void showProgressBar() {
        if (progressBar != null) {
            progressBar.setVisibility(View.VISIBLE);
            buttonCashPayment.setEnabled(false);
            buttonCardPayment.setEnabled(false);
            if(buttonTransferTables != null) {
                buttonTransferTables.setEnabled(false);
            }
        }
    }

    public void hideProgressBar() {
        if (progressBar != null) {
            progressBar.setVisibility(View.GONE);
            buttonCashPayment.setEnabled(true);
            buttonCardPayment.setEnabled(true);
            if(buttonTransferTables != null) {
                buttonTransferTables.setEnabled(true);
            }
        }
    }
}