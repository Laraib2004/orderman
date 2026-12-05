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
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.CollectionReference;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.FirebaseFirestoreException;
import com.google.firebase.firestore.Query;
import com.google.firebase.firestore.Transaction;
import com.google.firebase.firestore.WriteBatch;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.Map;

public class OrderSummaryActivity extends BaseActivity {

    private static final String TAG = "OrderSummaryActivity";
    public static final String EXTRA_SELECTED_ITEMS = "EXTRA_SELECTED_ITEMS";
    public static final String EXTRA_TIP_AMOUNT = "EXTRA_TIP_AMOUNT";
    public static final String EXTRA_SUBTOTAL_AMOUNT = "EXTRA_SUBTOTAL_AMOUNT";
    public static final String EXTRA_BACKEND_URL = "EXTRA_BACKEND_URL";
    // One-time code of a payment, so a retry never charges or issues a receipt twice
    public static final String EXTRA_OPERATION_ID = "EXTRA_OPERATION_ID";
    // The card payment in progress; its operation id is kept until it is settled
    private String cardPaymentFingerprint;
    // Its tip, for the payments log once the card screen reports back
    private double cardPaymentTip;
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
                    // Payment was successful: the next payment gets a new operation id
                    if (cardPaymentFingerprint != null) PaymentOperation.settled(this, cardPaymentFingerprint);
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

                            if (this.paymentSettings.printsOnEpson()) {
                                // The card is charged; the receipt comes from the restaurant's printer
                                printOnEpson(paidItemsList, cardPaymentTip, true, "stripe");
                            } else {
                                finalizeSelectedItemsPayment(itemsToFinalizeQuantities,
                                        Sale.acube(true, "stripe", Sale.itemsTotal(paidItemsList), cardPaymentTip));
                            }

                        } else {
                            Toast.makeText(this, getString(R.string.bill_no_items_returned), Toast.LENGTH_LONG).show();
                        }
                    }
                } else {
                    // Payment was cancelled or failed.
                    Toast.makeText(this, getString(R.string.card_payment_cancelled), Toast.LENGTH_SHORT).show();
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
            saveWaitingPayments();

        } else {
            Toast.makeText(this, R.string.open_table_again, Toast.LENGTH_LONG).show();
            AppLog.e(TAG, "Required Intent extras missing for OrderSummaryActivity.");
            finish();
            return;
        }

        restaurantDocRef.get().addOnCompleteListener(task -> {
            if (task.isSuccessful()) {
                DocumentSnapshot document = task.getResult();
                if (document.exists()) {
                    backendUrl = document.getString("api_domain");
                    paymentSettings = PaymentSettings.from(document);
                    // Paid on the restaurant's own till: one button instead of Cash and Card
                    if (paymentSettings.paidOnOwnRegister()) {
                        buttonCardPayment.setVisibility(View.GONE);
                        if (orderSummaryAdapter != null) updatePaymentButtonTotalPrice();
                        else buttonCashPayment.setText(R.string.pay_register);
                    }
                    String defaultVat = document.getString("default_vat_rate");
                    if (defaultVat != null) restaurantDefaultVat = defaultVat;
                }
            }
        });


        buttonCashPayment.setOnClickListener(v -> {
            if (paymentSettings.paidOnOwnRegister()) {
                confirmPaidOnRegister();
                return;
            }
            // Digital receipts (A-Cube) need the internet; an Epson printer only needs the Wi-Fi
            if (!paymentSettings.printsOnEpson() && !hasInternet()) {
                showOfflineMessage(getString(R.string.offline_acube));
                return;
            }
            Log.d(TAG, "Cash button clicked for Table " + tableNumber);
            Map<String, Integer> itemsToPayQuantities = orderSummaryAdapter.getItemsToPay();

            if (itemsToPayQuantities.isEmpty()) {
                Toast.makeText(this, getString(R.string.bill_choose_first), Toast.LENGTH_LONG).show();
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
                    OrderItem paidItem = originalItem.copy(selectedQuantity, originalItem.getStatus());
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
            // Tap to Pay and SumUp need the internet; the restaurant's own or Nexi terminal works without
            if (!paymentSettings.usesOwnCardTerminal() && !paymentSettings.usesNexi() && !hasInternet()) {
                showOfflineMessage(getString(R.string.offline_card));
                return;
            }
            // A separate terminal reads the card: this phone's NFC doesn't matter
            if (paymentSettings.usesOwnCardTerminal() || paymentSettings.usesSumup() || paymentSettings.usesNexi()) {
                if (orderSummaryAdapter.getItemsToPay().isEmpty()) {
                    Toast.makeText(this, getString(R.string.bill_choose_first), Toast.LENGTH_LONG).show();
                    return;
                }
                ArrayList<OrderItem> selected = new ArrayList<>(createOrderItemListFromSelection(orderSummaryAdapter.getItemsToPay()));
                double selectedTotal = 0.0;
                for (OrderItem item : selected) selectedTotal += item.getPrice() * item.getQuantity();
                showTippingDialog(true, Money.round(selectedTotal), selected);
                return;
            }
            showProgressBar();
            nfcAdapter = NfcAdapter.getDefaultAdapter(this);
            if (nfcAdapter == null) {
                // Device does not support NFC
                showAlertDialog(
                        getString(R.string.no_nfc_title),
                        getString(R.string.no_nfc_message),
                        false
                );
                hideProgressBar();
            }
            else {
                if (!nfcAdapter.isEnabled()) {
                    // NFC supported but disabled
                    new MaterialAlertDialogBuilder(this)
                            .setTitle(R.string.nfc_off_title)
                            .setMessage(R.string.nfc_off_message)
                            .setCancelable(false)
                            .setPositiveButton(R.string.yes, (dialog, which) -> {
                                // Open NFC settings
                                Intent intent = new Intent(android.provider.Settings.ACTION_NFC_SETTINGS);
                                startActivity(intent);
                            })
                            .setNegativeButton(R.string.no, (dialog, which) -> {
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
                        Toast.makeText(this, getString(R.string.bill_choose_first), Toast.LENGTH_LONG).show();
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
                            OrderItem paidItem = originalItem.copy(selectedQuantity, originalItem.getStatus());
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
                Toast.makeText(this, getString(R.string.move_choose_first), Toast.LENGTH_LONG).show();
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
                    OrderItem transferItem = originalItem.copy(transferQuantity, originalItem.getStatus());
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
                OrderItem paidItem = originalItem.copy(selectedQuantity, originalItem.getStatus());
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
                Toast.makeText(this, R.string.move_no_tables, Toast.LENGTH_SHORT).show();
                return;
            }

            String[] tableNumbers = new String[destinationTables.size()];
            for (int i = 0; i < destinationTables.size(); i++) {
                tableNumbers[i] = getString(R.string.table_number, destinationTables.get(i).getNumber());
            }

            new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.move_title)
                    .setSingleChoiceItems(tableNumbers, -1, (dialog, which) -> {
                        Table selectedTable = destinationTables.get(which);
                        dialog.dismiss();
                        transferSelectedItems(itemsToTransfer, selectedTable);
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();

        }).addOnFailureListener(e -> {
            AppLog.e(TAG, "Failed to fetch tables for selection: " + e.getMessage(), e);
            Toast.makeText(this, R.string.tables_load_failed, Toast.LENGTH_SHORT).show();
        });
    }

    private void addReceiptToHistory(String url, String tableId, String restaurantId, String paidWith) {
        if (tableId == null || tableId.isEmpty()) {
            AppLog.e(TAG, "Table ID is missing, cannot add receipt to history.");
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
        receiptData.put("paid_with", paidWith);

        historyRef.add(receiptData)
                .addOnSuccessListener(documentReference -> {
                    Log.d(TAG, "Receipt URL added to history for table " + tableId + " with ID: " + documentReference.getId());
                })
                .addOnFailureListener(e -> {
                    AppLog.e(TAG, "Error adding receipt to history for table " + tableId, e);
                });
    }

    private void transferSelectedItems(Map<String, OrderItem> itemsToTransfer, Table destinationTable) {
        showProgressBar();
        DocumentReference destTableDocRef = tablesRef.document(destinationTable.getId());
        CollectionReference destOrderRef = destTableDocRef.collection("currentOrder");
        CollectionReference queue = restaurantDocRef.collection("orderQueue");

        db.runTransaction(transaction -> {
            // --- PHASE 1: READS ---
            DocumentSnapshot sourceTableSnapshot = transaction.get(tableDocRef);
            DocumentSnapshot destTableSnapshot = transaction.get(destTableDocRef);

            Map<String, DocumentSnapshot> destLines = new HashMap<>();
            Map<String, DocumentSnapshot> sourceLines = new HashMap<>();
            for (String lineId : itemsToTransfer.keySet()) {
                destLines.put(lineId, transaction.get(destOrderRef.document(lineId)));
                sourceLines.put(lineId, transaction.get(itemsOrderedRef.document(lineId)));
            }

            // The open ticket of each station involved
            Map<String, DocumentReference> ticketRefs = new HashMap<>();
            Map<String, Order> tickets = new HashMap<>();
            for (OrderItem item : itemsToTransfer.values()) {
                String station = Station.of(item);
                if (ticketRefs.containsKey(station)) continue;
                DocumentReference ref = Tickets.activeRef(sourceTableSnapshot, station, queue);
                ticketRefs.put(station, ref);
                // Older tables share one ticket between stations: read it only once
                Order ticket = null;
                if (ref != null) {
                    for (Map.Entry<String, DocumentReference> other : ticketRefs.entrySet()) {
                        if (other.getValue() != null && other.getValue().equals(ref) && tickets.get(other.getKey()) != null) {
                            ticket = tickets.get(other.getKey());
                        }
                    }
                    if (ticket == null) ticket = Tickets.openTicketOf(transaction.get(ref));
                }
                tickets.put(station, ticket);
            }

            double sourceTotal = totalPriceOf(sourceTableSnapshot);
            double destTotal = totalPriceOf(destTableSnapshot);
            double transferPrice = 0.0;

            // --- PHASE 2: WRITES ---
            Map<String, List<OrderItem>> movedByStation = new HashMap<>();
            for (Map.Entry<String, OrderItem> entry : itemsToTransfer.entrySet()) {
                String lineId = entry.getKey();
                OrderItem item = entry.getValue();
                int quantity = item.getQuantity();

                DocumentSnapshot source = sourceLines.get(lineId);
                if (source != null && source.exists()) {
                    OrderItem sourceLine = source.toObject(OrderItem.class);
                    int remaining = sourceLine.getQuantity() - quantity;
                    if (remaining > 0) transaction.update(itemsOrderedRef.document(lineId), "quantity", remaining);
                    else transaction.delete(itemsOrderedRef.document(lineId));
                }

                DocumentSnapshot dest = destLines.get(lineId);
                int destQuantity = quantity;
                if (dest != null && dest.exists()) destQuantity += dest.toObject(OrderItem.class).getQuantity();
                // copy() keeps the menu item id (for VAT), the note and the station
                transaction.set(destOrderRef.document(lineId), item.copy(destQuantity, item.getStatus()));
                transferPrice += quantity * item.getPrice();

                // Units still being prepared must be served at the new table
                String station = Station.of(item);
                Order ticket = tickets.get(station);
                if (ticket != null) {
                    int taken = Tickets.take(ticket, item.lineKey(), quantity);
                    if (taken > 0) {
                        OrderItem moved = item.copy(taken, "New");
                        moved.setStation(station);
                        movedByStation.computeIfAbsent(station, k -> new ArrayList<>()).add(moved);
                    }
                }
            }

            for (Map.Entry<String, List<OrderItem>> moved : movedByStation.entrySet()) {
                String station = moved.getKey();
                Order sourceTicket = tickets.get(station);
                DocumentReference movedRef = queue.document();
                // Keep status and time so the station's progress isn't lost; it was printed already
                Order movedTicket = Tickets.newTicket(destinationTable.getNumber(), station, moved.getValue(),
                        sourceTicket.getStatus(), sourceTicket.getTimestamp());
                movedTicket.setPrintedAt(sourceTicket.getPrintedAt() != null ? sourceTicket.getPrintedAt() : new Date());
                transaction.set(movedRef, movedTicket);
                transaction.update(destTableDocRef, Tickets.activeField(station), movedRef.getId());
                // The station has the ticket on paper: print that these dishes go to another table
                if (TicketChanges.needsSlip(sourceTicket, station, paymentSettings)) {
                    TicketChanges.add(transaction, restaurantDocRef.collection(TicketChanges.COLLECTION), station,
                            tableNumber, destinationTable.getNumber(), moved.getValue());
                }
            }
            // Save each changed source ticket once
            List<DocumentReference> written = new ArrayList<>();
            for (String station : movedByStation.keySet()) {
                DocumentReference ref = ticketRefs.get(station);
                if (written.contains(ref)) continue;
                written.add(ref);
                Tickets.write(transaction, ref, tickets.get(station));
            }

            sourceTotal = Money.round(sourceTotal - transferPrice);
            destTotal = Money.round(destTotal + transferPrice);
            if (Money.isZeroOrLess(sourceTotal)) sourceTotal = 0.0;
            transaction.update(tableDocRef, "totalPrice", sourceTotal);
            transaction.update(destTableDocRef, "totalPrice", destTotal, "status", "Occupied");
            if (sourceTotal == 0.0) transaction.update(tableDocRef, "status", "Available");
            return sourceTotal;
        }).addOnSuccessListener(newSourceTotal -> {
            hideProgressBar();
            Toast.makeText(this, getString(R.string.moved_to_table, destinationTable.getNumber()), Toast.LENGTH_LONG).show();
            currentTableTotalPrice = newSourceTotal;
            updateSummaryTableInfoDisplay();
            orderSummaryAdapter.getItemsToPay().clear();
            orderSummaryAdapter.notifyDataSetChanged();
            updatePaymentButtonTotalPrice();
            if (newSourceTotal == 0.0) {
                finish(); // Everything moved away, nothing left to pay here
            }
        }).addOnFailureListener(e -> {
            hideProgressBar();
            Toast.makeText(this, getString(R.string.move_failed, e.getMessage()), Toast.LENGTH_LONG).show();
            AppLog.e(TAG, "Transfer transaction failed: ", e);
        });
    }

    // Add this method to OrderSummaryActivity.java

    private void showTippingDialog(boolean isCard, double subTotal, ArrayList<OrderItem> itemsToPay) {
        // 1. Inflate the custom layout (You need to create layout/dialog_tipping.xml)
        View dialogView = getLayoutInflater().inflate(R.layout.dialog_tipping, null);

        TextView tvSubTotal = dialogView.findViewById(R.id.tv_sub_total); // You need this ID in dialog_tipping.xml
        EditText etTipAmount = dialogView.findViewById(R.id.et_tip_amount); // You need this ID

        tvSubTotal.setText(getString(R.string.to_pay, subTotal));

        // 2. Build the AlertDialog
        new MaterialAlertDialogBuilder(this)
                .setTitle(isCard ? R.string.title_payment : R.string.pay_cash_title)
                .setView(dialogView)
                .setPositiveButton(isCard ? R.string.pay_continue_to_card : R.string.pay_cash_received, (dialog, which) -> {
                    String tipText = etTipAmount.getText().toString().trim();
                    double tipAmount = 0.0;
                    if (!tipText.isEmpty()) {
                        try {
                            tipAmount = Money.round(Money.parse(tipText));
                        } catch (NumberFormatException e) {
                            tipAmount = -1;
                        }
                        if (tipAmount < 0) {
                            Toast.makeText(this, getString(R.string.tip_invalid, tipText), Toast.LENGTH_LONG).show();
                            hideProgressBar();
                            return;
                        }
                    }
                    double grandTotal = Money.round(subTotal + tipAmount);

                    // 3. PROCEED TO PAYMENT (Call the payment logic method)
                    if (isCard && paymentSettings.usesSumup())
                        payWithSumup(itemsToPay, grandTotal, subTotal, tipAmount);
                    else if (isCard && paymentSettings.usesNexi())
                        payWithNexi(itemsToPay, grandTotal, subTotal, tipAmount);
                    else if (isCard && paymentSettings.usesOwnCardTerminal())
                        confirmOwnTerminalPayment(itemsToPay, grandTotal, subTotal, tipAmount);
                    else if (isCard)
                        proceedToCardPayment(itemsToPay, grandTotal, subTotal, tipAmount);
                    else if (paymentSettings.printsOnEpson())
                        printOnEpson(itemsToPay, tipAmount, false, null);
                    else
                        proceedToCashPayment(itemsToPay, grandTotal, subTotal, tipAmount, "cash", null);
                })
                .setNegativeButton(R.string.cancel, (dialog, which) -> {
                    hideProgressBar();
                    dialog.dismiss();
                })
                // Tapping outside / back also cancels; without this the pay buttons stay disabled
                .setOnCancelListener(dialog -> hideProgressBar())
                .show();
    }

    // OrderSummaryActivity.java

// ... (Existing class code) ...

    /**
     * Card payment on the restaurant's own terminal (e.g. Nexi): staff type the amount into the
     * terminal; once it says approved, the receipt is issued as an electronic payment.
     */
    private void confirmPaidOnRegister() {
        Map<String, Integer> itemsToPay = orderSummaryAdapter.getItemsToPay();
        if (itemsToPay.isEmpty()) {
            Toast.makeText(this, getString(R.string.bill_choose_first), Toast.LENGTH_LONG).show();
            return;
        }
        double total = 0.0;
        for (OrderItem item : createOrderItemListFromSelection(itemsToPay)) total += item.getPrice() * item.getQuantity();
        final double registerTotal = total;
        new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.pay_register_title, Money.format(Money.round(total))))
                .setMessage(R.string.pay_register_message)
                .setPositiveButton(R.string.pay_register, (d, w) -> {
                    Toast.makeText(this, R.string.pay_register_done, Toast.LENGTH_SHORT).show();
                    finalizeSelectedItemsPayment(itemsToPay, Sale.onRegister(Money.round(registerTotal)));
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /** SumUp Solo: the amount reaches the terminal by itself; the bill closes once SumUp confirms. */
    private void payWithSumup(ArrayList<OrderItem> items, double grandTotal, double subTotal, double tipAmount) {
        hideProgressBar();
        String fingerprint = PaymentOperation.fingerprint(tableId, items, subTotal, tipAmount, "sumup");
        SumupPayment.start(this, new CustomConnectionTokenProvider(restaurantId, backendUrl), grandTotal,
                PaymentOperation.idFor(this, fingerprint), new SumupPayment.Callback() {
                    @Override
                    public void onPaid() {
                        PaymentOperation.settled(OrderSummaryActivity.this, fingerprint);
                        if (paymentSettings.printsOnEpson()) printOnEpson(items, tipAmount, true, "sumup");
                        else proceedToCashPayment(items, grandTotal, subTotal, tipAmount, "card", "sumup");
                    }

                    @Override
                    public void onNotPaid(String reason, boolean declined) {
                        if (declined) PaymentOperation.settled(OrderSummaryActivity.this, fingerprint);
                        if (isFinishing()) return;
                        new MaterialAlertDialogBuilder(OrderSummaryActivity.this)
                                .setTitle(R.string.sumup_not_paid_title)
                                .setMessage(reason)
                                .setPositiveButton(R.string.ok, null)
                                .show();
                    }
                });
    }

    /** Nexi terminal on the restaurant's network: the amount goes to the terminal by itself. */
    private void payWithNexi(ArrayList<OrderItem> items, double grandTotal, double subTotal, double tipAmount) {
        hideProgressBar();
        NexiPayment.start(this, paymentSettings, grandTotal, new NexiPayment.Callback() {
            @Override
            public void onPaid() {
                if (paymentSettings.printsOnEpson()) printOnEpson(items, tipAmount, true, "nexi");
                else proceedToCashPayment(items, grandTotal, subTotal, tipAmount, "card", "nexi");
            }

            @Override
            public void onNotPaid(String reason) {
                if (isFinishing()) return;
                new MaterialAlertDialogBuilder(OrderSummaryActivity.this)
                        .setTitle(R.string.nexi_not_paid_title)
                        .setMessage(reason)
                        .setPositiveButton(R.string.ok, null)
                        .show();
            }
        });
    }

    private void confirmOwnTerminalPayment(ArrayList<OrderItem> items, double grandTotal, double subTotal, double tipAmount) {
        hideProgressBar();
        new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.own_terminal_title, grandTotal))
                .setMessage(getString(R.string.own_terminal_steps, grandTotal))
                .setCancelable(false)
                .setPositiveButton(R.string.own_terminal_approved, (d, w) -> {
                    if (paymentSettings.printsOnEpson()) printOnEpson(items, tipAmount, true, "own_terminal");
                    else proceedToCashPayment(items, grandTotal, subTotal, tipAmount, "card", "own_terminal");
                })
                .setNegativeButton(R.string.own_terminal_failed, null)
                .show();
    }

    /**
     * Prints the fiscal receipt on the restaurant's Epson printer (no A-Cube). The items are
     * only marked as paid once the printer confirms, or when staff say they handled it by hand.
     */
    private void printOnEpson(ArrayList<OrderItem> items, double tipAmount, boolean card, String via) {
        // Each phone prints on its own cash register's printer; with several, it is asked once
        Printers.Fiscal printer = Printers.chosen(this, restaurantId, paymentSettings.fiscalPrinters);
        if (printer == null) {
            hideProgressBar();
            Printers.ask(this, restaurantId, paymentSettings.fiscalPrinters,
                    chosen -> printOnEpson(items, tipAmount, card, via));
            return;
        }
        showProgressBar();
        CollectionReference menu = restaurantDocRef.collection("menuItems");
        new Thread(() -> {
            EpsonFiscalPrinter.Result result;
            try {
                List<EpsonFiscalPrinter.Line> lines = new ArrayList<>();
                for (OrderItem item : items) {
                    String menuItemId = item.getMenuItemId() != null ? item.getMenuItemId() : item.getId();
                    DocumentSnapshot menuItem = Tasks.await(menu.document(menuItemId).get(), 15, TimeUnit.SECONDS);
                    String vat = menuItem.exists() ? menuItem.getString("vatRate") : null;
                    lines.add(new EpsonFiscalPrinter.Line(item.getName(), item.getQuantity(), item.getPrice(),
                            VatRate.normalize(vat != null ? vat : restaurantDefaultVat)));
                }
                result = EpsonFiscalPrinter.printReceipt(printer.ip, lines, tipAmount, card,
                        paymentSettings.departments);
            } catch (Exception e) {
                result = null;
                final String reason = EpsonFiscalPrinter.describe(this, e);
                runOnUiThread(() -> epsonFailed(printer, items, tipAmount, card, via, reason, false));
                return;
            }
            final EpsonFiscalPrinter.Result printed = result;
            runOnUiThread(() -> {
                if (printed.success) {
                    hideProgressBar();
                    Toast.makeText(this, printed.paperLow()
                            ? getString(R.string.epson_paper_low, Printers.label(printer))
                            : getString(R.string.epson_paid_printing), Toast.LENGTH_LONG).show();
                    finalizeSelectedItemsPayment(createItemsToPayQuantitiesMap(items),
                            Sale.epson(printer.id, card, via, Sale.itemsTotal(items), tipAmount, printed.info));
                } else {
                    epsonFailed(printer, items, tipAmount, card, via, printed.message(this), printed.paperOut());
                }
            });
        }).start();
    }

    private void epsonFailed(Printers.Fiscal printer, ArrayList<OrderItem> items, double tipAmount, boolean card,
                             String via, String reason, boolean paperOut) {
        hideProgressBar();
        // Out of paper (very common): the printer said so, the receipt was not issued. The next
        // print first cancels the cut-off receipt on the printer, so printing again is safe.
        new MaterialAlertDialogBuilder(this)
                .setTitle(paperOut ? R.string.epson_paper_out_title : R.string.epson_check_title)
                .setMessage(paperOut ? getString(R.string.epson_paper_out_message)
                        : getString(R.string.epson_check_message, reason))
                .setCancelable(false)
                .setPositiveButton(R.string.epson_print_again, (d, w) -> printOnEpson(items, tipAmount, card, via))
                // Paper came out, or the money is taken and staff print it on the till by hand.
                // The daily closing lists these, since the printer never confirmed them.
                .setNeutralButton(R.string.epson_it_printed, (d, w) ->
                        finalizeSelectedItemsPayment(createItemsToPayQuantitiesMap(items),
                                Sale.epson(printer.id, card, via, Sale.itemsTotal(items), tipAmount, null)))
                .setNegativeButton(R.string.not_paid, null)
                .show();
    }

    private void proceedToCashPayment(
            ArrayList<OrderItem> selectedItemsList,
            double grandTotal,
            double subTotal,
            double tipAmount,
            String paymentMethod,
            String via) {

        showProgressBar();
        Sale sale = Sale.acube("card".equals(paymentMethod), via, subTotal, tipAmount);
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
                    String fingerprint = PaymentOperation.fingerprint(tableId, selectedItemsList, subTotal, tipAmount, paymentMethod);
                    String operationId = PaymentOperation.idFor(OrderSummaryActivity.this, fingerprint);

                    provider.createCashPayment(
                            Money.toCents(subTotal), // Subtotal in cents
                            Money.toCents(tipAmount), // Tip in cents
                            address, city, country, name, province, recipientCode, vatNumber, restaurantId,
                            selectedItemsList, description, paymentMethod, operationId, new CustomConnectionTokenProvider.CreateCashCallback() {
                                @Override
                                public void onSuccess(String invoiceUrl, String invoicePdfUrl, String fiscalError) {
                                    hideProgressBar();
                                    PaymentOperation.settled(OrderSummaryActivity.this, fingerprint);
                                    if (invoiceUrl == null || invoiceUrl.isEmpty()) {
                                        // The sale is booked, so close the items, but staff must know there's no receipt.
                                        new MaterialAlertDialogBuilder(OrderSummaryActivity.this)
                                                .setTitle(R.string.no_receipt_title)
                                                .setMessage(getString(R.string.no_receipt_message, fiscalError))
                                                .setCancelable(false)
                                                .setPositiveButton(R.string.ok, (d, w) ->
                                                        finalizeSelectedItemsPayment(createItemsToPayQuantitiesMap(selectedItemsList), sale))
                                                .show();
                                        return;
                                    }
                                    Intent qr = new Intent(OrderSummaryActivity.this, InvoiceQRCodeActivity.class);
                                    qr.putExtra(EXTRA_INVOICE_PDF_URL, invoiceUrl);
                                    qr.putExtra(EXTRA_RESTAURANT_ID, restaurantId);
                                    qr.putExtra(EXTRA_TABLE_ID, tableId);
                                    qr.putExtra(InvoiceQRCodeActivity.EXTRA_PAID_WITH, paymentMethod);
                                    addReceiptToHistory(invoiceUrl, tableId, restaurantId, paymentMethod);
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
                                    Toast.makeText(OrderSummaryActivity.this, R.string.payment_recorded, Toast.LENGTH_SHORT).show();

                                    // Use the original itemsToPayQuantities map to finalize the payment
                                    // NOTE: You need to retrieve this map or ensure the selection is correct before calling this method.
                                    // Assuming you can correctly finalize the items paid after a successful cash transaction:
                                    finalizeSelectedItemsPayment(createItemsToPayQuantitiesMap(selectedItemsList), sale);
                                }

                                @Override
                                public void onFailure(Exception e) {
                                    hideProgressBar();
                                    AppLog.e(TAG, "Payment not confirmed", e);
                                    // The answer may just have been lost: the same operation id makes a retry safe
                                    new MaterialAlertDialogBuilder(OrderSummaryActivity.this)
                                            .setTitle(R.string.payment_not_confirmed)
                                            .setMessage(getString(R.string.payment_retry_no_double_receipt, e.getMessage()))
                                            .setPositiveButton(R.string.try_again, (d, w) ->
                                                    proceedToCashPayment(selectedItemsList, grandTotal, subTotal, tipAmount, paymentMethod, via))
                                            .setNegativeButton(R.string.cancel, null)
                                            .show();
                                }
                            });
                } else {
                    Log.d(TAG, "No such document for restaurantId: " + restaurantId);
                    hideProgressBar();
                }
            } else {
                AppLog.e(TAG, "Failed to get restaurant document: ", task.getException());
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
        cardPaymentFingerprint = PaymentOperation.fingerprint(tableId, selectedItemsList, subTotal, tipAmount, "stripe");
        cardPaymentTip = tipAmount;
        discoverIntent.putExtra(EXTRA_OPERATION_ID, PaymentOperation.idFor(this, cardPaymentFingerprint));

        cardPaymentLauncher.launch(discoverIntent);
        // Note: hideProgressBar() will typically happen after the payment result returns via the launcher.
    }

    private void updateSummaryTableInfoDisplay() {
        textViewSummaryTableInfo.setText(getString(R.string.bill_total, currentTableTotalPrice));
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
                    updateItemQuantityInOrderQueueAndTable(orderItem, 1, false);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }

            @Override
            public void onDecrementClick(OrderItem orderItem) {
                try {
                    updateItemQuantityInOrderQueueAndTable(orderItem, -1, false);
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
        String priceText = Money.format(totalPriceOfSelectedItems);
        String cash = getString(paymentSettings.paidOnOwnRegister() ? R.string.pay_register : R.string.pay_cash);
        buttonCashPayment.setText(nothingSelected ? cash : cash + " " + priceText);
        buttonCardPayment.setText(nothingSelected ? getString(R.string.pay_card) : getString(R.string.pay_card) + " " + priceText);
        buttonSelectAll.setEnabled(!orderSummaryAdapter.isEverythingSelected());
    }
    /**
     * Changes the quantity of one bill line (tables/{id}/currentOrder) and the table total in
     * one transaction. The bill is the source of truth. The station that prepares the item is
     * kept informed: its open ticket is adjusted, or extra units go out as a new ticket.
     *
     * @param removeAll take the line off the bill completely (change is then ignored)
     */
    private void updateItemQuantityInOrderQueueAndTable(OrderItem orderItem, int change, boolean removeAll) {
        if (change == 0 && !removeAll) return;

        DocumentReference billLineRef = itemsOrderedRef.document(orderItem.getId());
        CollectionReference queue = restaurantDocRef.collection("orderQueue");
        String station = Station.of(orderItem);

        db.runTransaction((Transaction.Function<Double>) transaction -> {
                    // --- READS (all before any write) ---
                    DocumentSnapshot lineSnapshot = transaction.get(billLineRef);
                    DocumentSnapshot tableSnapshot = transaction.get(tableDocRef);
                    DocumentReference ticketRef = Tickets.activeRef(tableSnapshot, station, queue);
                    Order ticket = ticketRef != null ? Tickets.openTicketOf(transaction.get(ticketRef)) : null;

                    OrderItem line = lineSnapshot.toObject(OrderItem.class);
                    if (line == null) {
                        throw new FirebaseFirestoreException(getString(R.string.item_no_longer_on_order),
                                FirebaseFirestoreException.Code.ABORTED);
                    }
                    int delta = removeAll ? -line.getQuantity() : change;
                    int newQuantity = line.getQuantity() + delta;
                    double tableTotal = Money.round(totalPriceOf(tableSnapshot) + delta * line.getPrice());
                    if (Money.isZeroOrLess(tableTotal)) tableTotal = 0.0;

                    // --- WRITES ---
                    if (newQuantity <= 0) transaction.delete(billLineRef);
                    else transaction.update(billLineRef, "quantity", newQuantity);

                    Map<String, Object> tableUpdates = new HashMap<>();
                    tableUpdates.put("totalPrice", tableTotal);
                    if (tableTotal == 0.0) tableUpdates.put("status", "Available");

                    CollectionReference printJobs = restaurantDocRef.collection(TicketChanges.COLLECTION);
                    if (delta < 0) {
                        // Cancelled units: stop the station from preparing them
                        int taken = ticket != null ? Tickets.take(ticket, line.lineKey(), -delta) : 0;
                        if (taken > 0) {
                            Tickets.write(transaction, ticketRef, ticket);
                            // The station has the ticket on paper: print what is cancelled
                            if (TicketChanges.needsSlip(ticket, station, paymentSettings)) {
                                TicketChanges.add(transaction, printJobs, station, tableNumber, null,
                                        Collections.singletonList(TicketChanges.line(line, -taken)));
                            }
                        }
                    } else if (ticket != null && Tickets.add(ticket, line.lineKey(), delta)) {
                        Tickets.write(transaction, ticketRef, ticket);
                        if (TicketChanges.needsSlip(ticket, station, paymentSettings)) {
                            TicketChanges.add(transaction, printJobs, station, tableNumber, null,
                                    Collections.singletonList(TicketChanges.line(line, delta)));
                        }
                    } else {
                        // Nothing pending for this line: send the extra units as a new ticket
                        List<OrderItem> extra = new ArrayList<>();
                        OrderItem unit = line.copy(delta, "New");
                        unit.setStation(station);
                        extra.add(unit);
                        DocumentReference newTicketRef = queue.document();
                        transaction.set(newTicketRef, Tickets.newTicket(tableNumber, station, extra, "New", new Date()));
                        tableUpdates.put(Tickets.activeField(station), newTicketRef.getId());
                    }

                    transaction.update(tableDocRef, tableUpdates);
                    return tableTotal;
                })
                .addOnSuccessListener(newTableTotal -> {
                    if (removeAll) {
                        Toast.makeText(this, getString(R.string.item_removed, orderItem.getName()), Toast.LENGTH_SHORT).show();
                        orderSummaryAdapter.getItemsToPay().remove(orderItem.getId());
                    }
                    currentTableTotalPrice = newTableTotal;
                    updateSummaryTableInfoDisplay();
                    updatePaymentButtonTotalPrice();
                    if (newTableTotal == 0.0) {
                        finish(); // Last item removed, table is free again
                    }
                })
                .addOnFailureListener(e -> {
                    Toast.makeText(this, getString(R.string.order_change_failed, e.getMessage()), Toast.LENGTH_LONG).show();
                    AppLog.e(TAG, "Quantity update transaction failed: ", e);
                });
    }

    // totalPrice is missing on tables that never had an order, and getDouble() then returns null
    private static double totalPriceOf(DocumentSnapshot tableSnapshot) {
        if (tableSnapshot == null || !tableSnapshot.exists()) return 0.0;
        Double total = tableSnapshot.getDouble("totalPrice");
        return total != null ? total : 0.0;
    }

    private void removeOrderItem(OrderItem orderItem) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.remove_item_title)
                .setMessage(getString(R.string.remove_item_message, orderItem.getName()))
                .setPositiveButton(R.string.yes, (dialog, which) ->
                        updateItemQuantityInOrderQueueAndTable(orderItem, 0, true))
                .setNegativeButton(R.string.no, null)
                .show();
    }

    // OrderSummaryActivity.java

    // RENAME and UPDATE this method to handle QUANTITY map
    private void finalizeSelectedItemsPayment(Map<String, Integer> itemsToPayQuantities, Sale sale) {
        showProgressBar();
        // An order sent a moment ago may still be on this phone only, while the transaction below
        // reads the bill from the server: wait until everything sent is there. Without internet
        // this never finishes, so after a while the payment is kept on the phone (saveAgainLater).
        boolean[] decided = {false};
        Runnable tooSlow = () -> {
            if (decided[0]) return;
            decided[0] = true;
            hideProgressBar();
            PendingPayments.keep(this, tableId, itemsToPayQuantities, sale);
            saveAgainLater(itemsToPayQuantities, sale, new Exception(getString(R.string.payment_waiting_internet)));
        };
        saveAgainHandler.postDelayed(tooSlow, UNSENT_WAIT_MS);
        db.waitForPendingWrites().addOnCompleteListener(written -> {
            if (decided[0]) return;
            decided[0] = true;
            saveAgainHandler.removeCallbacks(tooSlow);
            savePayment(itemsToPayQuantities, sale);
        });
    }

    private static final long UNSENT_WAIT_MS = 10_000;

    /** Takes the paid units off the bill and writes the payment's log entry, in one transaction. */
    private void savePayment(Map<String, Integer> itemsToPayQuantities, Sale sale) {
        DocumentReference saleRef = restaurantDocRef.collection("sales").document(sale.id);

        // Use transaction for safe concurrent quantity update
        db.runTransaction(transaction -> {

            // --- PHASE 1: READS AND CALCULATION ---

            // 0. Saved already (the answer got lost the first time): nothing more to take off the bill
            if (transaction.get(saleRef).exists()) return null;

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

            // The payments log for the daily closing, in the same transaction: no payment without it
            FirebaseUser staff = FirebaseAuth.getInstance().getCurrentUser();
            if (Money.toCents(paidTotal) != sale.itemsCents()) {
                // The bill changed meanwhile (e.g. someone else took items off): the log keeps what was charged
                AppLog.e(TAG, "Charged " + sale.itemsCents() + " cents but the bill had " + Money.toCents(paidTotal));
            }
            transaction.set(saleRef, sale.toMap(tableNumber, staff != null ? staff.getUid() : null));

            // Return the total amount paid and what is left on the table
            return new double[]{Money.round(paidTotal), newTotal};

        }).addOnSuccessListener(result -> {
            PendingPayments.done(this, sale.id);
            stopSavingAgain(sale.id);
            hideProgressBar();
            if (result == null) return; // saved by an earlier attempt
            currentTableTotalPrice = result[1];
            orderSummaryAdapter.getItemsToPay().clear();
            orderSummaryAdapter.notifyDataSetChanged();
            updatePaymentButtonTotalPrice();

            Toast.makeText(OrderSummaryActivity.this,
                    getString(R.string.payment_finalized, result[0]),
                    Toast.LENGTH_LONG).show();

            updateSummaryTableInfoDisplay();
            if (currentTableTotalPrice == 0.0) {
                finish();
            }
        }).addOnFailureListener(e -> {
            hideProgressBar();
            AppLog.e(TAG, "Finalize payment transaction failed: ", e);
            // The money is taken and the receipt issued: this payment must not be lost or taken
            // again. Keep it on the phone and save it as soon as the connection is back.
            PendingPayments.keep(this, tableId, itemsToPayQuantities, sale);
            saveAgainLater(itemsToPayQuantities, sale, e);
        });
    }

    // ---- Payments done but not saved yet (see PendingPayments) ----

    private static final long SAVE_AGAIN_MS = 10_000;
    private final android.os.Handler saveAgainHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Map<String, Runnable> savingAgain = new HashMap<>();
    private AlertDialog notSavedDialog;

    /** Tells staff not to take the money again and keeps trying to save the payment. */
    private void saveAgainLater(Map<String, Integer> items, Sale sale, Exception e) {
        if (isFinishing() || isDestroyed()) return;
        if (notSavedDialog == null || !notSavedDialog.isShowing()) {
            notSavedDialog = new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.payment_not_saved_title)
                    .setMessage(getString(R.string.payment_not_saved_message, e.getMessage()))
                    .setCancelable(false)
                    .setPositiveButton(R.string.try_again, (d, w) -> finalizeSelectedItemsPayment(items, sale))
                    .setNegativeButton(R.string.later, null)
                    .show();
        }
        cancelRetry(sale.id);
        Runnable retry = () -> {
            savingAgain.remove(sale.id);
            finalizeSelectedItemsPayment(items, sale);
        };
        savingAgain.put(sale.id, retry);
        saveAgainHandler.postDelayed(retry, SAVE_AGAIN_MS);
    }

    private void cancelRetry(String saleId) {
        Runnable retry = savingAgain.remove(saleId);
        if (retry != null) saveAgainHandler.removeCallbacks(retry);
    }

    /** Saved: no more retries, and once nothing is waiting the warning goes away. */
    private void stopSavingAgain(String saleId) {
        cancelRetry(saleId);
        if (savingAgain.isEmpty() && notSavedDialog != null && notSavedDialog.isShowing()) {
            notSavedDialog.dismiss();
            Toast.makeText(this, R.string.payment_saved_now, Toast.LENGTH_LONG).show();
        }
    }

    /** Payments of this table still waiting on this phone: save them first. */
    private void saveWaitingPayments() {
        for (PendingPayments.Pending pending : PendingPayments.forTable(this, tableId)) {
            finalizeSelectedItemsPayment(pending.items, pending.sale);
        }
    }

    @Override
    protected void onDestroy() {
        saveAgainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    /**
     * Creates a map of item IDs to quantities from a list of OrderItem objects.
     * This is used to convert the list back to the format needed for database finalization.
     * * @param itemsList The list of OrderItem objects selected for payment (already containing
     * the aggregated quantity to be paid for).
     * @return A Map where keys are item IDs and values are the quantity to be paid for.
     */
    private PaymentSettings paymentSettings = PaymentSettings.defaults();

    private void showOfflineMessage(String message) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.offline_banner)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }
    private String restaurantDefaultVat = VatRate.DEFAULT_CODE;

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
                                Toast.makeText(OrderSummaryActivity.this, getString(R.string.order_finalized, tableNumber), Toast.LENGTH_LONG).show();
                                Log.d(TAG, "Batch commit successful. Order cleared and table status updated.");
                                finish();
                            })
                            .addOnFailureListener(e -> {
                                Toast.makeText(OrderSummaryActivity.this, getString(R.string.order_finalize_failed, e.getMessage()), Toast.LENGTH_LONG).show();
                                AppLog.e(TAG, "Failed to commit batch operations for order finalization: " + e.getMessage(), e);
                                hideProgressBar();
                            });
                })
                .addOnFailureListener(e -> {
                    Toast.makeText(OrderSummaryActivity.this, getString(R.string.order_finalize_failed, e.getMessage()), Toast.LENGTH_LONG).show();
                    AppLog.e(TAG, "Failed to get current order items for finalization: " + e.getMessage(), e);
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
                .setPositiveButton(R.string.ok, (dialog, which) -> {
                    if (openSettings) {
                        // Open NFC settings
                        Intent intent = new Intent(android.provider.Settings.ACTION_NFC_SETTINGS);
                        startActivity(intent);
                    }
                    dialog.dismiss();
                });

        if (openSettings) {
            builder.setNegativeButton(R.string.cancel, (dialog, which) -> dialog.dismiss());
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