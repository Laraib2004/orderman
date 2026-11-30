package com.ordrino.orderman;

import android.os.Bundle;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.Spinner;
import android.widget.Toast;

import com.google.android.gms.tasks.Task;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.firebase.firestore.CollectionReference;
import com.google.firebase.firestore.FirebaseFirestore;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Adds or changes one dish or drink. VAT is chosen here by the manager and the item is saved
 * straight to Firestore. Only restaurants using Stripe Tax (tax_mode "stripe") also keep a
 * Stripe product in sync, which needs their Stripe account.
 */
public class AddEditMenuItemActivity extends BaseActivity {

    private EditText editTextName;
    private EditText editTextDescription;
    private EditText editTextPrice;
    private Spinner spinnerCategory;
    private Spinner spinnerType;
    private Spinner spinnerVatRate;
    private Spinner spinnerTaxCode;
    private CompoundButton switchAvailable;
    private Button buttonSave;
    private ProgressBar progressBar;

    private final FirebaseFirestore db = FirebaseFirestore.getInstance();
    private CollectionReference menuItemsRef;
    private String restaurantId;
    private String backendUrl;
    private boolean usesStripeTax;

    private MenuItem currentMenuItem;

    /** Stripe Tax product categories; only shown for tax_mode "stripe". */
    private static final class StripeTaxCode {
        final int label;
        final String code;

        StripeTaxCode(int label, String code) {
            this.label = label;
            this.code = code;
        }
    }

    private static final List<StripeTaxCode> STRIPE_TAX_CODES = Arrays.asList(
            new StripeTaxCode(R.string.stripe_tax_food, "txcd_40060003"),
            new StripeTaxCode(R.string.stripe_tax_soft_drinks, "txcd_41040002"),
            new StripeTaxCode(R.string.stripe_tax_ice_cream, "txcd_40100004"),
            new StripeTaxCode(R.string.stripe_tax_water, "txcd_41030003"),
            new StripeTaxCode(R.string.stripe_tax_spirits, "txcd_41020002"),
            new StripeTaxCode(R.string.stripe_tax_wine, "txcd_41020003"),
            new StripeTaxCode(R.string.stripe_tax_beer, "txcd_41020001"),
            new StripeTaxCode(R.string.stripe_tax_alcohol_free, "txcd_41052001"),
            new StripeTaxCode(R.string.stripe_tax_coffee, "txcd_41060006"),
            new StripeTaxCode(R.string.stripe_tax_juice_sparkling, "txcd_41040011"),
            new StripeTaxCode(R.string.stripe_tax_juice_still, "txcd_41040024"),
            new StripeTaxCode(R.string.stripe_tax_snacks, "txcd_40070005")
    );

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_add_edit_menu_item);

        restaurantId = getIntent().getStringExtra(LoginActivity.EXTRA_RESTAURANT_ID);
        if (restaurantId == null) {
            Toast.makeText(this, R.string.sign_in_again, Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        menuItemsRef = db.collection("restaurants").document(restaurantId).collection("menuItems");

        editTextName = findViewById(R.id.edit_text_name);
        editTextDescription = findViewById(R.id.edit_text_description);
        editTextPrice = findViewById(R.id.edit_text_price);
        spinnerCategory = findViewById(R.id.spinner_text_category);
        spinnerType = findViewById(R.id.spinner_text_type);
        spinnerVatRate = findViewById(R.id.spinner_vat_rate);
        spinnerTaxCode = findViewById(R.id.spinner_tax_code);
        switchAvailable = findViewById(R.id.checkbox_available);
        buttonSave = findViewById(R.id.button_save_menu_item);
        progressBar = findViewById(R.id.progress_bar_loading);

        ArrayAdapter<CharSequence> categoryAdapter = ArrayAdapter.createFromResource(this,
                R.array.category_item_labels, android.R.layout.simple_spinner_item);
        categoryAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerCategory.setAdapter(categoryAdapter);

        // Where the dish is prepared: its orders go to that station's screen
        String[] stationLabels = new String[Station.ALL.length];
        for (int i = 0; i < Station.ALL.length; i++) stationLabels[i] = getString(Station.label(Station.ALL[i]));
        ArrayAdapter<String> stationAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, stationLabels);
        stationAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerType.setAdapter(stationAdapter);

        ArrayAdapter<String> vatAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, VatRate.labels(this));
        vatAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerVatRate.setAdapter(vatAdapter);
        spinnerVatRate.setSelection(VatRate.indexOf(VatRate.DEFAULT_CODE));

        List<String> taxCodeLabels = new java.util.ArrayList<>();
        for (StripeTaxCode taxCode : STRIPE_TAX_CODES) taxCodeLabels.add(getString(taxCode.label));
        ArrayAdapter<String> taxCodeAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, taxCodeLabels);
        taxCodeAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerTaxCode.setAdapter(taxCodeAdapter);

        currentMenuItem = (MenuItem) getIntent().getSerializableExtra("menuItem");
        if (currentMenuItem != null) {
            setTitle(R.string.title_edit_menu_item);
            editTextName.setText(currentMenuItem.getName());
            editTextDescription.setText(currentMenuItem.getDescription());
            editTextPrice.setText(String.format(Locale.ITALY, "%.2f", currentMenuItem.getPrice()));
            spinnerCategory.setSelection(Math.max(0, categoryKeys().indexOf(currentMenuItem.getCategory())));
            spinnerType.setSelection(Math.max(0, java.util.Arrays.asList(Station.ALL).indexOf(Station.of(currentMenuItem))));
            switchAvailable.setChecked(currentMenuItem.isAvailable());
            if (currentMenuItem.getVatRate() != null) {
                spinnerVatRate.setSelection(VatRate.indexOf(currentMenuItem.getVatRate()));
            }
            for (int i = 0; i < STRIPE_TAX_CODES.size(); i++) {
                if (STRIPE_TAX_CODES.get(i).code.equals(currentMenuItem.getTaxCode())) spinnerTaxCode.setSelection(i);
            }
        } else {
            setTitle(R.string.title_add_menu_item);
        }

        loadRestaurantSettings();
        buttonSave.setOnClickListener(v -> saveMenuItem());

        View deleteButton = findViewById(R.id.button_delete_menu_item);
        deleteButton.setVisibility(currentMenuItem != null && currentMenuItem.getId() != null ? View.VISIBLE : View.GONE);
        deleteButton.setOnClickListener(v -> confirmDelete());
    }

    // Orders already on a bill keep their own copy of name and price, so deleting is safe
    private void confirmDelete() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.menu_delete_title, currentMenuItem.getName()))
                .setMessage(R.string.menu_delete_message)
                .setPositiveButton(R.string.delete, (d, w) -> {
                    setSaving(true);
                    menuItemsRef.document(currentMenuItem.getId()).delete()
                            .addOnSuccessListener(r -> {
                                Toast.makeText(this, getString(R.string.menu_deleted, currentMenuItem.getName()), Toast.LENGTH_SHORT).show();
                                finish();
                            })
                            .addOnFailureListener(e -> {
                                setSaving(false);
                                Toast.makeText(this, getString(R.string.menu_not_deleted, e.getMessage()), Toast.LENGTH_LONG).show();
                            });
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void loadRestaurantSettings() {
        db.collection("restaurants").document(restaurantId).get().addOnSuccessListener(doc -> {
            backendUrl = doc.getString("api_domain");
            usesStripeTax = "stripe".equals(doc.getString("tax_mode"));
            findViewById(R.id.group_stripe_tax).setVisibility(usesStripeTax ? View.VISIBLE : View.GONE);
            // New items start with the restaurant's usual rate
            String defaultVat = doc.getString("default_vat_rate");
            if (currentMenuItem == null && defaultVat != null) spinnerVatRate.setSelection(VatRate.indexOf(defaultVat));
        });
    }

    private void saveMenuItem() {
        String name = editTextName.getText().toString().trim();
        String priceText = editTextPrice.getText().toString().trim();
        if (name.isEmpty()) {
            editTextName.setError(getString(R.string.menu_name_missing));
            editTextName.requestFocus();
            return;
        }
        double price;
        try {
            price = Money.round(Money.parse(priceText));
        } catch (NumberFormatException e) {
            price = -1;
        }
        if (price <= 0) {
            editTextPrice.setError(getString(R.string.menu_price_missing));
            editTextPrice.requestFocus();
            return;
        }

        MenuItem item = currentMenuItem != null ? currentMenuItem : new MenuItem();
        item.setName(name);
        item.setDescription(editTextDescription.getText().toString().trim());
        item.setPrice(price);
        item.setCategory(categoryKeys().get(spinnerCategory.getSelectedItemPosition()));
        String station = Station.ALL[spinnerType.getSelectedItemPosition()];
        item.setStation(station);
        // Older app versions still look at the type
        item.setType(Station.BAR.equals(station) ? "Drink" : "Food");
        item.setAvailable(switchAvailable.isChecked());
        item.setVatRate(VatRate.ALL.get(spinnerVatRate.getSelectedItemPosition()).code);
        if (usesStripeTax) item.setTaxCode(STRIPE_TAX_CODES.get(spinnerTaxCode.getSelectedItemPosition()).code);

        setSaving(true);
        if (!usesStripeTax) {
            writeToMenu(item);
            return;
        }
        new CustomConnectionTokenProvider(restaurantId, backendUrl).createOrupdateProduct(restaurantId, item,
                currentMenuItem == null, new CustomConnectionTokenProvider.CreateUpdateProductCallback() {
                    @Override
                    public void onSuccess(String prodId) {
                        if (prodId != null && !prodId.isEmpty()) item.setProdId(prodId);
                        writeToMenu(item);
                    }

                    @Override
                    public void onFailure(Exception e) {
                        setSaving(false);
                        Toast.makeText(AddEditMenuItemActivity.this, getString(R.string.not_saved, e.getMessage()), Toast.LENGTH_LONG).show();
                    }
                });
    }

    private void writeToMenu(MenuItem item) {
        Task<?> write = item.getId() == null
                ? menuItemsRef.add(item)
                : menuItemsRef.document(item.getId()).set(item);
        write.addOnSuccessListener(r -> {
                    Toast.makeText(this, getString(R.string.saved_item, item.getName()), Toast.LENGTH_SHORT).show();
                    finish();
                })
                .addOnFailureListener(e -> {
                    setSaving(false);
                    Toast.makeText(this, getString(R.string.not_saved, e.getMessage()), Toast.LENGTH_LONG).show();
                });
    }

    // The English category names stored in Firestore, in the order of the spinner's labels
    private List<String> categoryKeys() {
        return Arrays.asList(getResources().getStringArray(R.array.category_item));
    }

    private void setSaving(boolean saving) {
        progressBar.setVisibility(saving ? View.VISIBLE : View.GONE);
        buttonSave.setEnabled(!saving);
    }
}
