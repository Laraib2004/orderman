package com.ordrino.orderman;

import android.os.Bundle;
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
    private EditText name, address, city, province, vatNumber;
    private Spinner defaultVat;
    private Button save;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_restaurant_settings);
        setTitle(R.string.title_settings);

        String restaurantId = getIntent().getStringExtra(LoginActivity.EXTRA_RESTAURANT_ID);
        if (restaurantId == null) {
            finish();
            return;
        }
        restaurantRef = FirebaseFirestore.getInstance().collection("restaurants").document(restaurantId);

        name = findViewById(R.id.edit_settings_name);
        address = findViewById(R.id.edit_settings_address);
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
    }

    private void show(DocumentSnapshot doc) {
        name.setText(doc.getString("name"));
        address.setText(doc.getString("address"));
        city.setText(doc.getString("city"));
        province.setText(doc.getString("province"));
        vatNumber.setText(doc.getString("vat_number"));
        defaultVat.setSelection(VatRate.indexOf(doc.getString("default_vat_rate")));
        save.setEnabled(true);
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
