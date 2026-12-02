package com.ordrino.orderman;

import static com.ordrino.orderman.LoginActivity.EXTRA_RESTAURANT_ID;
import static com.ordrino.orderman.OrderSummaryActivity.EXTRA_SELECTED_ITEMS;
import static com.ordrino.orderman.OrderSummaryActivity.EXTRA_BACKEND_URL;
import static com.ordrino.orderman.OrderSummaryActivity.EXTRA_SUBTOTAL_AMOUNT;
import static com.ordrino.orderman.OrderSummaryActivity.EXTRA_TIP_AMOUNT;
import static com.ordrino.orderman.OrderTakingActivity.EXTRA_TABLE_ID;
import static com.ordrino.orderman.OrderTakingActivity.EXTRA_TABLE_NUMBER;
import static com.ordrino.orderman.OrderTakingActivity.EXTRA_TABLE_TOTAL_PRICE;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.util.Log;
import android.widget.Toast;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.RequiresPermission;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.stripe.stripeterminal.Terminal;
import com.stripe.stripeterminal.external.callable.Callback;
import com.stripe.stripeterminal.external.callable.Cancelable;
import com.stripe.stripeterminal.external.callable.ReaderCallback;
import com.stripe.stripeterminal.external.callable.TerminalListener;
import com.stripe.stripeterminal.external.models.ConnectionConfiguration;
import com.stripe.stripeterminal.external.models.ConnectionStatus;
import com.stripe.stripeterminal.external.models.DiscoveryConfiguration.TapToPayDiscoveryConfiguration;
import com.stripe.stripeterminal.external.models.PaymentStatus;
import com.stripe.stripeterminal.external.models.Reader;
import com.stripe.stripeterminal.external.models.TerminalException;
import com.stripe.stripeterminal.log.LogLevel;

import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;

public class DiscoverReadersActivity extends BaseActivity {
    public static final String TAG = "DISCOVEREADER";
    private Cancelable discoverCancelable;
    private boolean isDiscovering = false;
    private double currentTableTotalPrice;
    private String restaurantId;
    private String backendUrl;
    private ArrayList<OrderItem> selectedItemsList;
    private static final int REQUEST_CODE_LOCATION = 100;

    private String tableId;
    private  int tableNumber;
    private double tip;
    private double subTotal;
    ActivityResultLauncher<Intent> launcher;


    @RequiresPermission(allOf = {Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_discover_readers);

        launcher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == Activity.RESULT_OK) {
                        // Forward the result from PaymentActivity to OrderSummaryActivity
                        setResult(RESULT_OK, result.getData());
                        finish();
                    } else {
                        // Forward the failure result back up the chain
                        setResult(RESULT_CANCELED, result.getData());
                        finish();
                    }
                });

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

        if (ContextCompat.checkSelfPermission(this,
                android.Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            String[] permissions = {
                    android.Manifest.permission.ACCESS_FINE_LOCATION
            };
            // Discovery fails without location, so wait for the user's answer first.
            ActivityCompat.requestPermissions(this, permissions, REQUEST_CODE_LOCATION);
            return;
        }
        startTerminal();
    }

    @SuppressLint("MissingPermission")
    private void startTerminal() {
        // Create your listener object. Override any methods that you want to be notified about
        TerminalListener listener = new TerminalListener() {
            @Override
            public void onConnectionStatusChange(ConnectionStatus status) {
                Log.d(TAG, "onConnectionStatusChange: "+status);
            }

            @Override
            public void onPaymentStatusChange(PaymentStatus status) {
                Log.d(TAG, "onPaymentStatusChange: "+status);
            }
        };

        // Choose the level of messages that should be logged to your console
        LogLevel logLevel = LogLevel.VERBOSE;

        // Create your token provider.
        CustomConnectionTokenProvider tokenProvider = new CustomConnectionTokenProvider(restaurantId, backendUrl);

        // Pass in the current application context, your desired logging level, your token provider, and the listener you created
        if (!Terminal.isInitialized()) {
            try {
                Terminal.initTerminal(getApplicationContext(), logLevel, tokenProvider, listener);
            } catch (TerminalException e) {
                AppLog.e(TAG, "Failed to initialise Stripe Terminal", e);
                Toast.makeText(this, getString(R.string.reader_start_failed, e.getErrorMessage()), Toast.LENGTH_LONG).show();
                setResult(RESULT_CANCELED);
                finish();
                return;
            }
        }

        if (Terminal.getInstance().getConnectedReader() == null) {
            onDiscoverReaders();
        } else {
            Log.d(TAG, "Reader already connected. Skipping discovery.");
            // Directly go to PaymentActivity or handle as needed
            Intent paymentIntent = new Intent(this, PaymentActivity.class);
            paymentIntent.putExtra(EXTRA_TABLE_TOTAL_PRICE, currentTableTotalPrice);
            paymentIntent.putExtra(EXTRA_RESTAURANT_ID, restaurantId);
            paymentIntent.putExtra(EXTRA_TABLE_ID, tableId);
            paymentIntent.putExtra(EXTRA_TABLE_NUMBER, tableNumber);
            paymentIntent.putParcelableArrayListExtra(EXTRA_SELECTED_ITEMS, selectedItemsList);
            paymentIntent.putExtra(EXTRA_TIP_AMOUNT, tip);
            paymentIntent.putExtra(EXTRA_SUBTOTAL_AMOUNT, subTotal);
            paymentIntent.putExtra(EXTRA_BACKEND_URL, backendUrl);
            paymentIntent.putExtra(OrderSummaryActivity.EXTRA_OPERATION_ID, getIntent().getStringExtra(OrderSummaryActivity.EXTRA_OPERATION_ID));
            launcher.launch(paymentIntent);
        }
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode,
            @NotNull String[] permissions,
            @NotNull int[] grantResults
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        if (requestCode != REQUEST_CODE_LOCATION) return;

        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startTerminal();
        } else {
            Toast.makeText(this, R.string.reader_location_needed, Toast.LENGTH_LONG).show();
            setResult(RESULT_CANCELED);
            finish();
        }
    }

    @RequiresPermission(allOf = {Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION})
    public void onDiscoverReaders() {
        if (isDiscovering) return;
        isDiscovering = true;
        // Simulated reader in debug builds (unless built with -PrealCardReader=true); release takes real cards
        TapToPayDiscoveryConfiguration configDiscover = new TapToPayDiscoveryConfiguration(BuildConfig.SIMULATED_CARD_READER);


        discoverCancelable = Terminal.getInstance().discoverReaders(
                configDiscover,
                readers -> {
                    isDiscovering = false;
                    if (readers.isEmpty()) {
                        Log.d(TAG, "No readers found. Please try again.");
                        runOnUiThread(() -> {
                            Toast.makeText(this, R.string.reader_none_found, Toast.LENGTH_LONG).show();
                            finish();
                        });
                        return;
                    }

                    Reader reader = readers.get(0); // Already discovered
                    Log.d(TAG, reader.toString());
                    if (reader.getLocation() != null) {
                        connectReader(reader, reader.getLocation().getId());
                        return;
                    }
                    // Tap to Pay readers have no location of their own: use the restaurant's,
                    // which lives in the restaurant's own (connected) Stripe account
                    new CustomConnectionTokenProvider(restaurantId, backendUrl).fetchTerminalLocation(
                            new CustomConnectionTokenProvider.TextCallback() {
                                @Override
                                public void onSuccess(String locationId) {
                                    connectReader(reader, locationId);
                                }

                                @Override
                                public void onFailure(Exception e) {
                                    // Usually something to fix in "Restaurant details": keep it on
                                    // screen until read, a short pop-up is easily missed
                                    AppLog.e(TAG, "Terminal location failed", e);
                                    if (isFinishing()) return;
                                    new MaterialAlertDialogBuilder(DiscoverReadersActivity.this)
                                            .setTitle(R.string.no_nfc_title)
                                            .setMessage(getString(R.string.reader_not_ready, e.getMessage()))
                                            .setCancelable(false)
                                            .setPositiveButton(R.string.ok, (d, w) -> finish())
                                            .show();
                                }
                            });
                },
                new Callback() {
                    @Override
                    public void onSuccess() {
                        // Placeholder for handling successful operation
                        Log.d(TAG, "Reader discovery started successfully");
                        // No UI changes needed here, as the discovery process is ongoing.
                    }

                    @Override
                    public void onFailure(TerminalException e) {
                        // Placeholder for handling exception
                        AppLog.e(TAG, "Reader discovery failed", e);
                        // Stripe says why here (e.g. TAP_TO_PAY_UNSUPPORTED_DEVICE, TAP_TO_PAY_INSECURE_ENVIRONMENT):
                        // keep it on screen, a short pop-up is easily missed
                        runOnUiThread(() -> {
                            if (isFinishing()) return;
                            new MaterialAlertDialogBuilder(DiscoverReadersActivity.this)
                                    .setTitle(R.string.no_nfc_title)
                                    .setMessage(getString(R.string.reader_search_failed, e.getErrorCode().name(), e.getErrorMessage()))
                                    .setCancelable(false)
                                    .setPositiveButton(R.string.ok, (d, w) -> finish())
                                    .show();
                        });
                    }
                }

        );
    }

    private void connectReader(Reader reader, String locationId) {
        Terminal.getInstance().connectReader(reader,
                new ConnectionConfiguration.TapToPayConnectionConfiguration(
                        locationId,
                        true,
                        new CustomTapToPayReaderListener()
                ),
                new ReaderCallback() {
                    @Override
                    public void onSuccess(@NonNull Reader reader) {
                        Log.d(TAG, "Connected to reader: " + reader.getSerialNumber());
                        // "Restaurant details > POS link" marks this phone's number in the list
                        PosLink.rememberThisPhone(DiscoverReadersActivity.this, reader.getSerialNumber());
                        discoverCancelable = null;

                        runOnUiThread(() -> {
                            Intent paymentIntent = new Intent(DiscoverReadersActivity.this, PaymentActivity.class);
                            paymentIntent.putExtra(EXTRA_TABLE_TOTAL_PRICE, currentTableTotalPrice);
                            paymentIntent.putExtra(EXTRA_RESTAURANT_ID, restaurantId);
                            paymentIntent.putExtra(EXTRA_TABLE_ID, tableId);
                            paymentIntent.putExtra(EXTRA_TABLE_NUMBER, tableNumber);
                            paymentIntent.putExtra(EXTRA_SELECTED_ITEMS, selectedItemsList);
                            paymentIntent.putExtra(EXTRA_TIP_AMOUNT, tip);
                            paymentIntent.putExtra(EXTRA_SUBTOTAL_AMOUNT, subTotal);
                            paymentIntent.putExtra(EXTRA_BACKEND_URL, backendUrl);
                            paymentIntent.putExtra(OrderSummaryActivity.EXTRA_OPERATION_ID, getIntent().getStringExtra(OrderSummaryActivity.EXTRA_OPERATION_ID));
                            launcher.launch(paymentIntent);
                        });
                    }

                    @Override
                    public void onFailure(@NonNull TerminalException e) {
                        AppLog.e(TAG, "Failed to connect to reader", e);
                        runOnUiThread(() -> {
                            Toast.makeText(DiscoverReadersActivity.this, getString(R.string.reader_start_failed, e.getErrorMessage()), Toast.LENGTH_LONG).show();
                            finish();
                        });
                    }
                }
        );
    }

    @Override
    public void onStop() {
        super.onStop();
        Log.d(TAG, "Discovery stop");

    }

    @Override
    protected void onDestroy() {
        super.onDestroy();

        if (discoverCancelable != null) {
            discoverCancelable.cancel(new Callback() {
                @Override
                public void onSuccess() {
                    Log.d(TAG, "Discovery cancelled successfully");
                    runOnUiThread(() -> {
                        finish();
                    });
                }

                @Override
                public void onFailure(TerminalException e) {
                    AppLog.e(TAG, "Failed to cancel discovery", e);
                    runOnUiThread(() -> {
                        Toast.makeText(DiscoverReadersActivity.this, R.string.reader_stop_failed, Toast.LENGTH_SHORT).show();
                        finish();
                    });
                }
            });
            discoverCancelable = null;
        }

        if (Terminal.getInstance().getConnectedReader() != null) {
            Terminal.getInstance().disconnectReader(new Callback() {
                @Override
                public void onSuccess() {
                    Log.d(TAG, "Reader disconnected on stop");
                    isDiscovering = false;
                    runOnUiThread(() -> {
                        finish();
                    });
                }

                @Override
                public void onFailure(@NonNull TerminalException e) {
                    AppLog.e(TAG, "Failed to disconnect reader", e);
                    isDiscovering = false;
                    runOnUiThread(() -> {
                        Toast.makeText(DiscoverReadersActivity.this, R.string.reader_disconnect_failed, Toast.LENGTH_SHORT).show();
                        finish();
                    });
                }
            });
        }
    }
}