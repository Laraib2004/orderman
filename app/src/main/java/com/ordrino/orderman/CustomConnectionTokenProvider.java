package com.ordrino.orderman;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.CollectionReference;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import com.stripe.stripeterminal.external.callable.ConnectionTokenCallback;
import com.stripe.stripeterminal.external.callable.ConnectionTokenProvider;
import com.stripe.stripeterminal.external.models.ConnectionTokenException;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class CustomConnectionTokenProvider implements ConnectionTokenProvider {
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private FirebaseFirestore db = FirebaseFirestore.getInstance();

    // Cloud Firestore References
    private CollectionReference itemsOrderedRef;
    private DocumentReference tableDocRef;
    private DocumentReference restaurantDocRef;

    // 🔹 NEW: Store these at class level
    private final String restaurantId;
    private final String backendUrl;

    /**
     * Constructor
     * @param restaurantId The ID of the currently logged-in restaurant (from Firestore/Prefs)
     * @param backendUrl The base URL of your backend (e.g. "https://ordrino-backend.onrender.com")
     */
    public CustomConnectionTokenProvider(String restaurantId, String backendUrl) {
        this.restaurantId = restaurantId;
        // api_domain is read asynchronously by callers and may still be null (or unset for a tenant)
        if (backendUrl == null || backendUrl.trim().isEmpty()) {
            backendUrl = DEFAULT_BACKEND_URL;
        }
        backendUrl = backendUrl.trim();
        // Staff login tokens are sent to this URL: never over plain HTTP (except the emulator's
        // own computer in debug builds)
        if (!backendUrl.startsWith("https://") && !(BuildConfig.DEBUG && backendUrl.startsWith("http://10.0.2.2"))) {
            Log.w("CustomConnection", "Ignoring insecure backend URL " + backendUrl);
            backendUrl = DEFAULT_BACKEND_URL;
        }
        // Ensure URL doesn't end with slash to avoid double slashes
        this.backendUrl = backendUrl.endsWith("/") ? backendUrl.substring(0, backendUrl.length() - 1) : backendUrl;
    }

    public static final String DEFAULT_BACKEND_URL = "https://ordrino-backend.onrender.com";

    // Render's free tier needs a while to wake up, and fiscalization polls A-Cube for up to ~15s.
    private static final int CONNECT_TIMEOUT_MS = 30_000;
    private static final int READ_TIMEOUT_MS = 90_000;
    // Long enough for the server to wake up (the home screen already starts waking it)
    private static final int STATUS_TIMEOUT_MS = 60_000;

    // Must run on a background thread: waits for Firebase to hand out the login token.
    private HttpURLConnection openPost(String path) throws Exception {
        HttpURLConnection conn = open(path, "POST");
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setDoOutput(true);
        return conn;
    }

    private HttpURLConnection open(String path, String method) throws Exception {
        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        if (user == null) throw new Exception(Lang.text(R.string.signed_out));
        // The backend checks this token and only acts for the user's own restaurant
        String idToken = Tasks.await(user.getIdToken(false), 30, TimeUnit.SECONDS).getToken();

        HttpURLConnection conn = (HttpURLConnection) new URL(backendUrl + path).openConnection();
        conn.setRequestMethod(method);
        conn.setRequestProperty("Authorization", "Bearer " + idToken);
        // The backend answers in the app's language
        conn.setRequestProperty("Accept-Language", Lang.tag());
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        return conn;
    }

    private static void writeBody(HttpURLConnection conn, JSONObject body) throws Exception {
        try (OutputStream os = conn.getOutputStream()) {
            os.write(body.toString().getBytes("UTF-8"));
        }
    }

    // Reads the response body; on HTTP errors throws with the backend's own error message
    // so staff see e.g. "Product "Espresso" not found in Stripe" instead of "HTTP 500".
    private static JSONObject readJson(HttpURLConnection conn) throws Exception {
        int responseCode = conn.getResponseCode();
        boolean failed = responseCode >= 400;
        InputStream stream = failed ? conn.getErrorStream() : conn.getInputStream();
        StringBuilder response = new StringBuilder();
        if (stream != null) {
            try (BufferedReader in = new BufferedReader(new InputStreamReader(stream, "UTF-8"))) {
                String line;
                while ((line = in.readLine()) != null) response.append(line);
            }
        }
        if (failed) {
            String message = Lang.text(R.string.server_error_code, responseCode);
            try {
                JSONObject err = new JSONObject(response.toString());
                String detail = optText(err, "details");
                if (detail.isEmpty()) detail = optText(err, "message");
                String error = optText(err, "error");
                if (!error.isEmpty()) message = error;
                if (!detail.isEmpty()) message += ": " + detail;
            } catch (Exception ignored) {
                // Non-JSON error page (e.g. Render while booting) - keep the status code message
            }
            throw new Exception(message);
        }
        return new JSONObject(response.toString());
    }

    // org.json returns the string "null" for JSON nulls; treat that as missing.
    private static String optText(JSONObject json, String key) {
        if (json.isNull(key)) return "";
        return json.optString(key, "");
    }

    // Bill items are stored under their menu item's id
    private static String menuItemIdOf(OrderItem item) {
        return item.getMenuItemId() != null ? item.getMenuItemId() : item.getId();
    }

    // Pulls a readable reason out of a payment response whose fiscal receipt was not issued.
    private static String fiscalErrorOf(JSONObject response) {
        String error = optText(response, "fiscal_error");
        JSONObject fiscal = response.optJSONObject("fiscal_receipt");
        if (error.isEmpty() && fiscal != null) error = optText(fiscal, "error");
        return error.isEmpty() ? Lang.text(R.string.unknown_error) : error;
    }

    @Override
    public void fetchConnectionToken(final ConnectionTokenCallback callback) {
        executor.execute(() -> {
            try {
                HttpURLConnection conn = openPost("/connection_token");

                // Send restaurant_id in the body (Required by your updated Backend)
                JSONObject body = new JSONObject();
                body.put("restaurant_id", restaurantId);
                writeBody(conn, body);

                JSONObject jsonResponse = readJson(conn);

                // Safety check
                if (!jsonResponse.has("secret")) {
                    throw new Exception(Lang.text(R.string.server_bad_answer));
                }

                String secret = jsonResponse.getString("secret");
                Log.d("CustomConnection", "Token fetched successfully");

                mainHandler.post(() -> callback.onSuccess(secret));

            } catch (Exception e) {
                AppLog.e("CustomConnection", "Error fetching token", e);
                mainHandler.post(() -> callback.onFailure(
                        new ConnectionTokenException("Failed to fetch connection token", e)));
            }
        });
    }

    // ✅ Method to create a PaymentIntent
    public void createPaymentIntent(String restaurantId, int amount, String operationId, CreateIntentCallback callback) {
        executor.execute(() -> {
            try {
                HttpURLConnection conn = openPost("/create_payment_intent");

                JSONObject body = new JSONObject();
                body.put("amount", amount);
                body.put("operation_id", operationId);
                body.put("restaurant_id", restaurantId);
                writeBody(conn, body);

                JSONObject jsonResponse = readJson(conn);
                // Paid by an earlier try whose answer got lost: don't take the card again
                if (jsonResponse.optBoolean("already_completed")) {
                    JSONObject result = jsonResponse.optJSONObject("result");
                    String invoiceUrl = result != null ? optText(result, "hosted_invoice_url") : "";
                    String fiscalError = result != null ? fiscalErrorOf(result) : "";
                    mainHandler.post(() -> callback.onAlreadyCompleted(invoiceUrl, fiscalError));
                    return;
                }
                String clientSecret = jsonResponse.getString("client_secret");

                mainHandler.post(() -> callback.onSuccess(clientSecret));

            } catch (Exception e) {
                mainHandler.post(() -> callback.onFailure(e));
            }
        });
    }

    // ✅ Method to capture a PaymentIntent
    public void capturePaymentIntent(int tip, int subTotal,
            String restaurantId, String tableId, List<OrderItem> selectedOrderItems, String paymentIntentId,
            String operationId, CaptureIntentCallback callback
    ) {
        // Initialize Firestore references
        tableDocRef = db.collection("restaurants").document(restaurantId).collection("tables").document(tableId);
        itemsOrderedRef = tableDocRef.collection("currentOrder");
        restaurantDocRef = db.collection("restaurants").document(restaurantId);

        restaurantDocRef.get().addOnCompleteListener(task -> {
            // The card is already authorised here, so never leave the caller waiting silently.
            if (!task.isSuccessful() || !task.getResult().exists()) {
                callback.onFailure(task.getException() != null ? task.getException()
                        : new Exception(Lang.text(R.string.restaurant_not_found)));
                return;
            }
            DocumentSnapshot document = task.getResult();
            String address = document.getString("address");
            String city = document.getString("city");
            String country = document.getString("country");
            String name = document.getString("name");
            String province = document.getString("province");
            String recipientCode = document.getString("recipient_code");
            String vatNumber = document.getString("vat_number");

            // We don't really need GeoPoint here, removed for brevity

            executor.execute(() -> {
                try {
                    HttpURLConnection conn = openPost("/capture_payment_intent");

                    JSONObject body = new JSONObject();
                    body.put("tip_amount_cents", tip);
                    body.put("subtotal_amount_cents", subTotal);
                    body.put("payment_intent_id", paymentIntentId);
                    body.put("operation_id", operationId);
                    body.put("business_address", address);
                    body.put("business_city", city);
                    body.put("business_country", country);
                    body.put("business_name", name);
                    body.put("province", province);
                    body.put("recipient_code", recipientCode);
                    body.put("business_vat", vatNumber);
                    body.put("restaurant_id", restaurantId);
                    body.put("backendUrl", backendUrl);

                    JSONArray itemsArray = new JSONArray();
                    for (OrderItem item : selectedOrderItems) {
                        JSONObject itemJson = new JSONObject();
                        itemJson.put("name", item.getName());
                        itemJson.put("quantity", item.getQuantity());
                        itemJson.put("unit_price", Money.toCents(item.getPrice()));
                        // The backend looks up this item's VAT rate in the menu
                        itemJson.put("menu_item_id", menuItemIdOf(item));
                        itemsArray.put(itemJson);
                    }
                    body.put("items", itemsArray);
                    writeBody(conn, body);

                    // A 200 means the card was captured; the fiscal receipt may still have failed.
                    JSONObject jsonResponse = readJson(conn);
                    String status = jsonResponse.optString("stripe_status", "unknown");
                    String invoiceUrl = optText(jsonResponse, "hosted_invoice_url");
                    String invoicePdfUrl = optText(jsonResponse, "invoice_pdf");
                    String fiscalError = fiscalErrorOf(jsonResponse);

                    mainHandler.post(() -> callback.onSuccess(status, invoiceUrl, invoicePdfUrl, fiscalError));

                } catch (Exception e) {
                    mainHandler.post(() -> callback.onFailure(e));
                }
            });
        });
    }

    public void createCashPayment(int subTotal, int tip, String address, String city, String country,
          String name, String province, String recipientCode, String vatNumber, String restaurantId,
          List<OrderItem> items, String description, String paymentMethod, String operationId, CreateCashCallback callback) {
        executor.execute(() -> {
            try {
                HttpURLConnection conn = openPost("/cash_payment");

                JSONObject body = new JSONObject();
                body.put("tip_amount_cents", tip);
                body.put("subtotal_amount_cents", subTotal);
                body.put("currency", "eur");
                body.put("description", description);
                // "card" = paid on the restaurant's own terminal (e.g. Nexi), receipt as electronic payment
                body.put("payment_method", paymentMethod);
                // Retries of the same payment reuse this id, so no second fiscal receipt is issued
                body.put("operation_id", operationId);
                body.put("business_address", address);
                body.put("business_city", city);
                body.put("business_country", country);
                body.put("business_name", name);
                body.put("province", province);
                body.put("recipient_code", recipientCode);
                body.put("business_vat", vatNumber);
                body.put("restaurant_id", restaurantId);
                body.put("backendUrl", backendUrl);

                JSONArray itemsArray = new JSONArray();
                for (OrderItem item : items) {
                    JSONObject itemJson = new JSONObject();
                    itemJson.put("name", item.getName());
                    itemJson.put("quantity", item.getQuantity());
                    itemJson.put("unit_price", Money.toCents(item.getPrice())); // In cents
                    itemJson.put("menu_item_id", menuItemIdOf(item));
                    itemsArray.put(itemJson);
                }
                body.put("items", itemsArray);
                writeBody(conn, body);

                // A 200 means the cash sale is booked in Stripe; the fiscal receipt may still have failed.
                JSONObject jsonResponse = readJson(conn);
                String invoiceUrl = optText(jsonResponse, "hosted_invoice_url");
                String invoicePdf = optText(jsonResponse, "invoice_pdf");
                String fiscalError = fiscalErrorOf(jsonResponse);

                mainHandler.post(() -> callback.onSuccess(invoiceUrl, invoicePdf, fiscalError));

            } catch (Exception e) {
                mainHandler.post(() -> callback.onFailure(e));
            }
        });
    }

    // ✅ Method to Void a Receipt
    public void voidReceipt(String receiptUuid, String restaurantId, VoidReceiptCallback callback) {
        executor.execute(() -> {
            try {
                HttpURLConnection conn = openPost("/void_receipt");

                // Prepare JSON Body
                JSONObject body = new JSONObject();
                body.put("receipt_uuid", receiptUuid);
                body.put("restaurant_id", restaurantId);
                writeBody(conn, body);

                JSONObject jsonResponse = readJson(conn);

                if (jsonResponse.getBoolean("success")) {
                    String voidUuid = jsonResponse.optString("void_uuid");
                    String status = jsonResponse.optString("status");
                    mainHandler.post(() -> callback.onSuccess(voidUuid, status));
                } else {
                    String errorMsg = jsonResponse.optString("error", "Unknown error");
                    throw new Exception(errorMsg);
                }

            } catch (Exception e) {
                AppLog.e("CustomConnection", "Void Receipt Failed", e);
                mainHandler.post(() -> callback.onFailure(e));
            }
        });
    }

    public void createOrupdateProduct(String restaurantId, MenuItem item, boolean create, CreateUpdateProductCallback callback) {
        executor.execute(() -> {
            try {
                HttpURLConnection conn = openPost("/create-update-product");

                JSONObject body = new JSONObject();
                body.put("create", create);
                body.put("itemName", item.getName());
                body.put("unit_amount", Money.toCents(item.getPrice())); // in cents
                body.put("available", item.isAvailable());
                body.put("description", item.getDescription());
                body.put("tax_code", item.getTaxCode());
                body.put("prod_id", item.getProdId());
                body.put("restaurant_id", restaurantId);
                writeBody(conn, body);

                JSONObject jsonResponse = readJson(conn);
                String status = jsonResponse.getString("prodId");

                mainHandler.post(() -> callback.onSuccess(status));

            } catch (Exception e) {
                mainHandler.post(() -> callback.onFailure(e));
            }
        });
    }

    /** The Stripe Terminal location of this restaurant, which Tap to Pay connects to. */
    public void fetchTerminalLocation(TextCallback callback) {
        executor.execute(() -> {
            try {
                HttpURLConnection conn = openPost("/terminal_location");
                writeBody(conn, new JSONObject());
                String locationId = readJson(conn).getString("location_id");
                mainHandler.post(() -> callback.onSuccess(locationId));
            } catch (Exception e) {
                mainHandler.post(() -> callback.onFailure(e));
            }
        });
    }

    /** Stripe-hosted page where the manager connects the restaurant's Stripe account. */
    public void startCardPaymentSetup(TextCallback callback) {
        executor.execute(() -> {
            try {
                HttpURLConnection conn = openPost("/connect/onboarding");
                writeBody(conn, new JSONObject());
                String url = readJson(conn).getString("url");
                mainHandler.post(() -> callback.onSuccess(url));
            } catch (Exception e) {
                mainHandler.post(() -> callback.onFailure(e));
            }
        });
    }

    /** Whether card payments are ready: "ready", "unfinished" or "not_set_up". */
    /** Wakes the server if it sleeps, so the first payment of the day does not wait. */
    public void wakeUp() {
        executor.execute(() -> {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(backendUrl + "/health").openConnection();
                conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(READ_TIMEOUT_MS);
                conn.getResponseCode();
                conn.disconnect();
            } catch (Exception e) {
                Log.d("CustomConnection", "Wake-up ping failed: " + e.getMessage());
            }
        });
    }

    public void fetchCardPaymentStatus(TextCallback callback) {
        executor.execute(() -> {
            try {
                HttpURLConnection conn = open("/connect/status", "GET");
                // A status check should not keep the screen waiting as long as a payment may
                conn.setConnectTimeout(STATUS_TIMEOUT_MS);
                conn.setReadTimeout(STATUS_TIMEOUT_MS);
                JSONObject status = readJson(conn);
                String result = status.optBoolean("charges_enabled") ? "ready"
                        : status.optBoolean("connected") ? "unfinished" : "not_set_up";
                mainHandler.post(() -> callback.onSuccess(result));
            } catch (Exception e) {
                mainHandler.post(() -> callback.onFailure(e));
            }
        });
    }

    /**
     * Any JSON call to the backend (e.g. staff management). body may be null for GET/DELETE.
     * The callback runs on the main thread.
     */
    public void request(String method, String path, JSONObject body, JsonCallback callback) {
        executor.execute(() -> {
            try {
                HttpURLConnection conn;
                if (body != null) {
                    conn = openPost(path);
                    conn.setRequestMethod(method);
                    writeBody(conn, body);
                } else {
                    conn = open(path, method);
                }
                JSONObject response = readJson(conn);
                mainHandler.post(() -> callback.onSuccess(response));
            } catch (Exception e) {
                mainHandler.post(() -> callback.onFailure(e));
            }
        });
    }

    // 🔹 Callback Interfaces
    public interface JsonCallback {
        void onSuccess(JSONObject response);
        void onFailure(Exception e);
    }

    public interface TextCallback {
        void onSuccess(String value);
        void onFailure(Exception e);
    }

    public interface CreateIntentCallback {
        void onSuccess(String clientSecret);

        /** An earlier try of this payment already went through (its answer was lost). */
        default void onAlreadyCompleted(String invoiceUrl, String fiscalError) {
        }
        void onFailure(Exception e);
    }

    public interface CaptureIntentCallback {
        // invoiceUrl is empty when the card was charged but no fiscal receipt was issued
        void onSuccess(String status, String invoiceUrl, String invoicePdf, String fiscalError);
        void onFailure(Exception e);
    }

    public interface CreateCashCallback {
        // hostedInvoiceUrl is empty when the sale was booked but no fiscal receipt was issued
        void onSuccess(String hostedInvoiceUrl, String invoicePdfUrl, String fiscalError);
        void onFailure(Exception e);
    }

    public interface CreateUpdateProductCallback {
        void onSuccess(String prodId);
        void onFailure(Exception e);
    }

    public interface VoidReceiptCallback {
        void onSuccess(String voidUuid, String status);
        void onFailure(Exception e);
    }
}