package com.ordrino.orderman;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.firestore.FirebaseFirestore;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Managers add and remove their own waiters, kitchen and bar staff. The backend creates the
 * logins, so every account is tied to this restaurant (public sign-up is switched off).
 */
public class StaffActivity extends BaseActivity {

    private String restaurantId;
    private String backendUrl;
    private String myUid;
    private LinearLayout list;
    private View progress;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_staff);
        setTitle(R.string.title_staff);

        restaurantId = getIntent().getStringExtra(LoginActivity.EXTRA_RESTAURANT_ID);
        myUid = FirebaseAuth.getInstance().getUid();
        if (restaurantId == null || myUid == null) {
            finish();
            return;
        }
        list = findViewById(R.id.list_staff);
        progress = findViewById(R.id.progress_staff);
        findViewById(R.id.button_add_staff).setOnClickListener(v -> showAddDialog());

        FirebaseFirestore.getInstance().collection("restaurants").document(restaurantId).get()
                .addOnSuccessListener(doc -> {
                    backendUrl = doc.getString("api_domain");
                    loadStaff();
                })
                .addOnFailureListener(e -> showError(e));
    }

    private CustomConnectionTokenProvider backend() {
        return new CustomConnectionTokenProvider(restaurantId, backendUrl);
    }

    private void loadStaff() {
        progress.setVisibility(View.VISIBLE);
        backend().request("GET", "/staff", null, new CustomConnectionTokenProvider.JsonCallback() {
            @Override
            public void onSuccess(JSONObject response) {
                progress.setVisibility(View.GONE);
                showStaff(response.optJSONArray("staff"));
            }

            @Override
            public void onFailure(Exception e) {
                progress.setVisibility(View.GONE);
                showError(e);
            }
        });
    }

    private void showStaff(JSONArray staff) {
        list.removeAllViews();
        if (staff == null) return;
        LayoutInflater inflater = LayoutInflater.from(this);
        for (int i = 0; i < staff.length(); i++) {
            JSONObject person = staff.optJSONObject(i);
            String uid = person.optString("uid");
            String name = person.optString("name");
            String role = person.optString("role");

            View row = inflater.inflate(R.layout.item_staff, list, false);
            ((TextView) row.findViewById(R.id.text_staff_name))
                    .setText(name.isEmpty() ? person.optString("email") : name);
            ((TextView) row.findViewById(R.id.text_staff_details))
                    .setText(roleLabel(role) + " · " + person.optString("email"));
            View remove = row.findViewById(R.id.button_remove_staff);
            // Managers (including yourself) can only be changed by Ordrino support
            remove.setVisibility("admin".equals(role) || uid.equals(myUid) ? View.GONE : View.VISIBLE);
            remove.setOnClickListener(v -> confirmRemove(uid, name));
            list.addView(row);
        }
    }

    private String roleLabel(String role) {
        switch (role) {
            case "admin": return getString(R.string.role_admin);
            case "waiter": return getString(R.string.role_waiter);
            case "barkeeper_preparer": return getString(R.string.role_bar);
            case "pizzeria_preparer": return getString(R.string.role_pizzeria);
            default: return getString(R.string.role_kitchen);
        }
    }

    private void showAddDialog() {
        View form = LayoutInflater.from(this).inflate(R.layout.dialog_add_staff, null);
        EditText name = form.findViewById(R.id.edit_staff_name);
        EditText email = form.findViewById(R.id.edit_staff_email);
        EditText password = form.findViewById(R.id.edit_staff_password);
        RadioGroup role = form.findViewById(R.id.radio_staff_role);

        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.staff_add)
                .setView(form)
                .setPositiveButton(R.string.save, null)
                .setNegativeButton(R.string.cancel, null)
                .show();
        // Replace the default click so the form stays open when something is missing
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String n = name.getText().toString().trim();
            String e = email.getText().toString().trim();
            String p = password.getText().toString();
            if (n.isEmpty()) { name.setError(getString(R.string.menu_name_missing)); return; }
            if (!android.util.Patterns.EMAIL_ADDRESS.matcher(e).matches()) { email.setError(getString(R.string.staff_email_invalid)); return; }
            if (p.length() < 8) { password.setError(getString(R.string.staff_password_short)); return; }

            String roleValue = role.getCheckedRadioButtonId() == R.id.radio_role_kitchen ? "kitchen_preparer"
                    : role.getCheckedRadioButtonId() == R.id.radio_role_bar ? "barkeeper_preparer"
                    : role.getCheckedRadioButtonId() == R.id.radio_role_pizzeria ? "pizzeria_preparer" : "waiter";
            JSONObject body = new JSONObject();
            try {
                body.put("name", n).put("email", e).put("password", p).put("role", roleValue);
            } catch (JSONException ignored) {
                return;
            }
            v.setEnabled(false);
            backend().request("POST", "/staff", body, new CustomConnectionTokenProvider.JsonCallback() {
                @Override
                public void onSuccess(JSONObject response) {
                    dialog.dismiss();
                    new MaterialAlertDialogBuilder(StaffActivity.this)
                            .setTitle(getString(R.string.staff_added, n))
                            .setMessage(getString(R.string.staff_added_message, e, p))
                            .setPositiveButton(android.R.string.ok, null)
                            .show();
                    loadStaff();
                }

                @Override
                public void onFailure(Exception error) {
                    v.setEnabled(true);
                    Toast.makeText(StaffActivity.this, error.getMessage(), Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private void confirmRemove(String uid, String name) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.staff_remove_title, name))
                .setMessage(R.string.staff_remove_message)
                .setPositiveButton(R.string.staff_remove, (d, w) ->
                        backend().request("DELETE", "/staff/" + uid, null, new CustomConnectionTokenProvider.JsonCallback() {
                            @Override
                            public void onSuccess(JSONObject response) {
                                loadStaff();
                            }

                            @Override
                            public void onFailure(Exception e) {
                                showError(e);
                            }
                        }))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showError(Exception e) {
        Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
    }
}
