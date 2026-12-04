package com.ordrino.orderman;

import static com.ordrino.orderman.LoginActivity.EXTRA_RESTAURANT_ID;
import static com.ordrino.orderman.OrderSummaryActivity.EXTRA_INVOICE_PDF_URL;
import static com.ordrino.orderman.OrderSummaryActivity.EXTRA_SELECTED_ITEMS;
import static com.ordrino.orderman.OrderSummaryActivity.EXTRA_BACKEND_URL;
import static com.ordrino.orderman.OrderSummaryActivity.EXTRA_SUBTOTAL_AMOUNT;
import static com.ordrino.orderman.OrderSummaryActivity.EXTRA_TIP_AMOUNT;
import static com.ordrino.orderman.OrderTakingActivity.EXTRA_TABLE_ID;
import static com.ordrino.orderman.OrderTakingActivity.EXTRA_TABLE_NUMBER;
import static com.ordrino.orderman.OrderTakingActivity.EXTRA_TABLE_TOTAL_PRICE;

import android.Manifest;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.RequiresPermission;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.firebase.firestore.CollectionReference;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.FirebaseFirestore;
import com.stripe.stripeterminal.Terminal;
import com.stripe.stripeterminal.external.callable.Callback;
import com.stripe.stripeterminal.external.callable.Cancelable;
import com.stripe.stripeterminal.external.callable.PaymentIntentCallback;
import com.stripe.stripeterminal.external.models.CollectConfiguration;
import com.stripe.stripeterminal.external.models.PaymentIntent;
import com.stripe.stripeterminal.external.models.TerminalException;

import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;

public class PaymentActivity extends BaseActivity {

    private static final String TAG = "PaymentActivity";
    private Cancelable collectCancelable;
    private double currentTableTotalPrice;
    private ArrayList<OrderItem> selectedItemsList;
    private String restaurantId;
    private String backendUrl;
    private String tableId;
    private double tip;
    private double subTotal;
    private  int tableNumber;
    private String operationId;
    private FirebaseFirestore db = FirebaseFirestore.getInstance();
    private CollectionReference itemsOrderedRef; // Reference to the subcollection of ordered items
    private DocumentReference tableDocRef; // Reference to the table document

    @RequiresPermission(allOf = {Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_payment);
        Log.d(TAG, "Starting PaymentActivity");
        // Rebuilt by Android in the middle of a payment (e.g. after Stripe's card screen):
        // the first instance's payment is still running, so never start a second one.
        // The manifest's configChanges avoid this; this is the safety net.
        if (savedInstanceState != null) {
            setResult(RESULT_CANCELED);
            finish();
            return;
        }

        if (getIntent().hasExtra(EXTRA_TABLE_TOTAL_PRICE) &&
                getIntent().hasExtra(EXTRA_RESTAURANT_ID) &&
                getIntent().hasExtra(EXTRA_TABLE_ID) &&
                getIntent().hasExtra(EXTRA_TABLE_NUMBER) &&
                getIntent().hasExtra(EXTRA_SELECTED_ITEMS) &&
                getIntent().hasExtra(EXTRA_TIP_AMOUNT) &&
                getIntent().hasExtra(EXTRA_SUBTOTAL_AMOUNT) &&
                getIntent().hasExtra(EXTRA_BACKEND_URL)) {
            currentTableTotalPrice = getIntent().getDoubleExtra(EXTRA_TABLE_TOTAL_PRICE, 0.0);
            restaurantId = getIntent().getStringExtra(EXTRA_RESTAURANT_ID);
            tableId = getIntent().getStringExtra(EXTRA_TABLE_ID);
            tableNumber = getIntent().getIntExtra(EXTRA_TABLE_NUMBER, 0);
            selectedItemsList = getIntent().getParcelableArrayListExtra(EXTRA_SELECTED_ITEMS);
            tip = getIntent().getDoubleExtra(EXTRA_TIP_AMOUNT, 0.0);
            subTotal = getIntent().getDoubleExtra(EXTRA_SUBTOTAL_AMOUNT, 0.0);
            backendUrl = getIntent().getStringExtra(EXTRA_BACKEND_URL);
        }
        else {
            Toast.makeText(this, R.string.order_info_missing, Toast.LENGTH_LONG).show();
            AppLog.e(TAG, "Required Intent extras missing for OrderSummaryActivity.");
            finish();
            return;
        }

        operationId = getIntent().getStringExtra(OrderSummaryActivity.EXTRA_OPERATION_ID);
        CustomConnectionTokenProvider tokenProvider = new CustomConnectionTokenProvider(restaurantId, backendUrl);

        // STEP 1: Create the PaymentIntent via the backend (the same operation id returns the same one)
        tokenProvider.createPaymentIntent(restaurantId, Money.toCents(currentTableTotalPrice), operationId,
                new CustomConnectionTokenProvider.CreateIntentCallback() {
                    @Override
                    public void onSuccess(String clientSecret) {
                        collect(tokenProvider, clientSecret);
                    }

                    @Override
                    public void onAlreadyCompleted(String invoiceUrl, String fiscalError) {
                        // An earlier try went through but its answer was lost: don't take the card again
                        Toast.makeText(PaymentActivity.this, R.string.card_already_paid, Toast.LENGTH_LONG).show();
                        paymentCompleted(invoiceUrl, fiscalError);
                    }

                    @Override
                    public void onFailure(Exception e) {
                        AppLog.e(TAG, "Failed to create PaymentIntent via backend", e);
                        cancelWith(getString(R.string.card_prepare_failed, e.getMessage()));
                    }
                });
    }

    // STEP 2-4: Tap to Pay reads the card and confirms the payment
    private void collect(CustomConnectionTokenProvider tokenProvider, String clientSecret) {
        Terminal.getInstance().retrievePaymentIntent(clientSecret, new PaymentIntentCallback() {
            @Override
            public void onSuccess(@NotNull PaymentIntent paymentIntent) {
                collectCancelable = Terminal.getInstance().collectPaymentMethod(paymentIntent, new PaymentIntentCallback() {
                    @Override
                    public void onSuccess(@NotNull PaymentIntent collectedIntent) {
                        Terminal.getInstance().confirmPaymentIntent(collectedIntent, new PaymentIntentCallback() {
                            @Override
                            public void onSuccess(@NotNull PaymentIntent confirmedIntent) {
                                Log.d(TAG, "Payment confirmed: " + confirmedIntent.getId());
                                runOnUiThread(() -> capture(tokenProvider, confirmedIntent.getId(), 0));
                            }

                            @Override
                            public void onFailure(@NotNull TerminalException exception) {
                                AppLog.e(TAG, "Failed to confirm PaymentIntent: " + exception.getErrorMessage(), exception);
                                cancelWith(getString(R.string.card_payment_failed, exception.getErrorMessage()));
                            }
                        });
                    }

                    @Override
                    public void onFailure(@NotNull TerminalException exception) {
                        AppLog.e(TAG, "Failed to collect payment method: " + exception.getErrorMessage(), exception);
                        cancelWith(getString(R.string.card_cancelled_or_failed));
                    }
                }, new CollectConfiguration.Builder().build());
            }

            @Override
            public void onFailure(@NotNull TerminalException exception) {
                AppLog.e(TAG, "Failed to retrieve PaymentIntent: " + exception.getErrorMessage(), exception);
                cancelWith(getString(R.string.card_start_failed));
            }
        });
    }

    /**
     * STEP 5: Captures the authorised payment. The operation id makes retries safe: the backend never
     * captures twice nor issues a second receipt, so after a lost answer it is simply asked again.
     */
    private void capture(CustomConnectionTokenProvider tokenProvider, String paymentIntentId, int attempt) {
        tokenProvider.capturePaymentIntent(Money.toCents(tip), Money.toCents(subTotal), restaurantId, tableId,
                selectedItemsList, paymentIntentId, operationId,
                new CustomConnectionTokenProvider.CaptureIntentCallback() {
                    @Override
                    public void onSuccess(String status, String invoiceUrl, String invoicePdf, String fiscalError) {
                        Log.d(TAG, "Payment captured. Status: " + status);
                        paymentCompleted(invoiceUrl, fiscalError);
                    }

                    @Override
                    public void onFailure(Exception e) {
                        AppLog.e(TAG, "Capture failed (attempt " + (attempt + 1) + ")", e);
                        if (attempt < 2) {
                            // Bad Wi-Fi: ask again by itself a few seconds later
                            new Handler(Looper.getMainLooper())
                                    .postDelayed(() -> capture(tokenProvider, paymentIntentId, attempt + 1), 3000L * (attempt + 1));
                            return;
                        }
                        new MaterialAlertDialogBuilder(PaymentActivity.this)
                                .setTitle(R.string.card_not_confirmed_title)
                                .setMessage(getString(R.string.card_not_confirmed_message, e.getMessage()))
                                .setCancelable(false)
                                .setPositiveButton(R.string.try_again, (d, w) -> capture(tokenProvider, paymentIntentId, 0))
                                .setNegativeButton(R.string.close, (d, w) -> cancelWith(
                                        getString(R.string.card_not_confirmed_closed)))
                                .show();
                    }
                });
    }

    private void paymentCompleted(String invoiceUrl, String fiscalError) {
        Intent resultIntent = new Intent();
        resultIntent.putParcelableArrayListExtra(EXTRA_SELECTED_ITEMS, selectedItemsList);
        resultIntent.putExtra(EXTRA_INVOICE_PDF_URL, invoiceUrl);
        setResult(RESULT_OK, resultIntent);

        // The card was charged, so the table is paid even if the fiscal receipt failed. Without
        // an error there is simply no digital receipt: the restaurant's Epson printer prints it
        // (OrderSummaryActivity does that next).
        if (invoiceUrl == null || invoiceUrl.isEmpty()) {
            if (fiscalError != null) {
                Toast.makeText(this, getString(R.string.card_charged_no_receipt, fiscalError), Toast.LENGTH_LONG).show();
            }
            finish();
            return;
        }
        Toast.makeText(this, R.string.paid, Toast.LENGTH_LONG).show();
        addReceiptToHistory(invoiceUrl, tableId, restaurantId);
        Intent qr = new Intent(this, InvoiceQRCodeActivity.class);
        qr.putExtra(EXTRA_INVOICE_PDF_URL, invoiceUrl);
        qr.putExtra(EXTRA_RESTAURANT_ID, restaurantId);
        qr.putExtra(EXTRA_TABLE_ID, tableId);
        qr.putExtra(InvoiceQRCodeActivity.EXTRA_PAID_WITH, "stripe");
        startActivity(qr);
        finish();
    }

    private void cancelWith(String message) {
        runOnUiThread(() -> {
            Toast.makeText(this, message, Toast.LENGTH_LONG).show();
            setResult(RESULT_CANCELED);
            finish();
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (collectCancelable != null) {
            collectCancelable.cancel(new Callback() {
                @Override
                public void onSuccess() {
                    Log.d(TAG, "collectCancelable canceled successfully");
                }

                @Override
                public void onFailure(@NotNull TerminalException e) {
                    AppLog.e(TAG, "Failed to cancel collectCancelable", e);
                }
            });
        }
    }

    // Keep the addReceiptToHistory method here as it's a direct consequence of a successful payment.
    private void addReceiptToHistory(String url, String tableId, String restaurantId) {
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
        receiptData.put("paid_with", "stripe");

        historyRef.add(receiptData)
                .addOnSuccessListener(documentReference -> {
                    Log.d(TAG, "Receipt URL added to history for table " + tableId + " with ID: " + documentReference.getId());
                })
                .addOnFailureListener(e -> {
                    AppLog.e(TAG, "Error adding receipt to history for table " + tableId, e);
                });
    }
}