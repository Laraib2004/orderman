package com.ordrino.orderman;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.Toast;

import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;

import java.util.HashMap;
import java.util.Map;

/**
 * Business details printed on fiscal receipts, and the VAT rate used for menu items that have
 * none of their own. Managers only; the Firestore rules allow exactly these fields.
 */
public class RestaurantSettingsActivity extends BaseActivity {

    private DocumentReference restaurantRef;
    private EditText name, address, postalCode, city, province, vatNumber;
    private String backendUrl;
    private String restaurantId;
    private boolean retryStatusOnClick;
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
        defaultVat = findViewById(R.id.spinner_settings_default_vat);
        save = findViewById(R.id.button_save_settings);

        ArrayAdapter<VatRate> vatAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, VatRate.ALL);
        vatAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        defaultVat.setAdapter(vatAdapter);

        save.setEnabled(false);
        restaurantRef.get()
                .addOnSuccessListener(this::show)
                .addOnFailureListener(e -> Toast.makeText(this, "Could not load: " + e.getMessage(), Toast.LENGTH_LONG).show());
        save.setOnClickListener(v -> saveSettings());
        findViewById(R.id.button_card_payments).setOnClickListener(v -> {
            if (retryStatusOnClick) loadCardPaymentStatus();
            else openCardPaymentSetup();
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Coming back from the Stripe page: show the new state
        if (backendUrl != null) loadCardPaymentStatus();
    }

    private void loadCardPaymentStatus() {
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
        save.setEnabled(true);
        backendUrl = doc.getString("api_domain");
        loadCardPaymentStatus();
    }

    private void saveSettings() {
        if (text(name).isEmpty()) {
            name.setError("Please type the restaurant name");
            name.requestFocus();
            return;
        }
        Map<String, Object> updates = new HashMap<>();
        updates.put("name", text(name));
        updates.put("address", text(address));
        updates.put("postal_code", text(postalCode));
        updates.put("city", text(city));
        updates.put("province", text(province).toUpperCase());
        updates.put("vat_number", text(vatNumber).toUpperCase().replace(" ", ""));
        updates.put("default_vat_rate", ((VatRate) defaultVat.getSelectedItem()).code);

        save.setEnabled(false);
        restaurantRef.update(updates)
                .addOnSuccessListener(v -> {
                    Toast.makeText(this, R.string.settings_saved, Toast.LENGTH_SHORT).show();
                    finish();
                })
                .addOnFailureListener(e -> {
                    save.setEnabled(true);
                    Toast.makeText(this, "Not saved: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
    }

    private static String text(EditText field) {
        return field.getText().toString().trim();
    }
}
