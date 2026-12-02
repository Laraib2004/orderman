package com.ordrino.orderman;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.google.firebase.FirebaseNetworkException;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException;
import com.google.firebase.auth.FirebaseAuthInvalidUserException;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;

public class LoginActivity extends AppCompatActivity {

    private static final String TAG = "LoginActivity";
    private FirebaseAuth mAuth;
    private FirebaseFirestore db;
    private EditText emailEditText;
    private EditText passwordEditText;
    private Button loginButton;
    private ProgressBar progressBar;

    // Key for passing restaurant ID through intents
    public static final String EXTRA_RESTAURANT_ID = "EXTRA_RESTAURANT_ID";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_login);


        mAuth = FirebaseAuth.getInstance();
        db = FirebaseFirestore.getInstance();

        emailEditText = findViewById(R.id.et_email);
        passwordEditText = findViewById(R.id.et_password);
        loginButton = findViewById(R.id.btn_login);
        progressBar = findViewById(R.id.progressBar);

        loginButton.setOnClickListener(v -> loginUser());
        findViewById(R.id.button_language).setOnClickListener(v -> Lang.choose(this));
        ((TextView) findViewById(R.id.text_version)).setText(
                getString(R.string.version_label, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE));
        // "Done" on the keyboard signs in, so nobody has to find the button behind the keyboard
        passwordEditText.setOnEditorActionListener((v, actionId, event) -> {
            loginUser();
            return true;
        });
    }

    @Override
    public void onStart() {
        super.onStart();
        FirebaseUser currentUser = mAuth.getCurrentUser();
        if (currentUser != null) {
            // User is already logged in, fetch their restaurantId and role, then redirect
            showProgressBar();
            emailEditText.setText(currentUser.getEmail());
            fetchUserRestaurantAndRole(currentUser.getUid());
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
    }

    private void loginUser() {
        String email = emailEditText.getText().toString().trim();
        String password = passwordEditText.getText().toString().trim();

        if (email.isEmpty() || password.isEmpty()) {
            Toast.makeText(LoginActivity.this, R.string.login_missing, Toast.LENGTH_SHORT).show();
            return;
        }

        showProgressBar();

        mAuth.signInWithEmailAndPassword(email, password)
                .addOnCompleteListener(this, task -> {
                    if (task.isSuccessful()) {
                        Log.d(TAG, "signInWithEmail:success");
                        FirebaseUser user = mAuth.getCurrentUser();
                        if (user != null) {
                            fetchUserRestaurantAndRole(user.getUid());
                        } else {
                            hideProgressBar();
                            Toast.makeText(LoginActivity.this, getString(R.string.login_failed, ""),
                                    Toast.LENGTH_SHORT).show();
                        }
                    } else {
                        hideProgressBar();
                        Log.w(TAG, "signInWithEmail:failure", task.getException());
                        Toast.makeText(LoginActivity.this, loginErrorMessage(task.getException()),
                                Toast.LENGTH_LONG).show();
                    }
                });
    }

    // Firebase's own messages ("There is no user record corresponding to this identifier...")
    // mean nothing to restaurant staff.
    private String loginErrorMessage(Exception e) {
        if (e instanceof FirebaseAuthInvalidUserException) {
            return getString(R.string.login_no_account);
        }
        if (e instanceof FirebaseAuthInvalidCredentialsException) {
            return getString(R.string.login_wrong_password);
        }
        if (e instanceof FirebaseNetworkException) {
            return getString(R.string.no_internet);
        }
        return getString(R.string.login_failed, e != null ? e.getMessage() : getString(R.string.unknown_error));
    }

    private void fetchUserRestaurantAndRole(String userId) {
        db.collection("users").document(userId).get()
                .addOnCompleteListener(task -> {
                    hideProgressBar();
                    if (task.isSuccessful()) {
                        DocumentSnapshot document = task.getResult();
                        if (document.exists()) {
                            String role = document.getString("role");
                            String restaurantId = document.getString("restaurantId"); // Fetch restaurantId

                            if (role != null && restaurantId != null) {
                                AppLog.setUser(userId, restaurantId, role);
                                redirectBasedOnRole(role, restaurantId); // Pass restaurantId
                            } else {
                                Toast.makeText(LoginActivity.this, R.string.login_no_restaurant, Toast.LENGTH_LONG).show();
                                AppLog.e(TAG, "User role (" + role + ") or restaurantId (" + restaurantId + ") is null for UID: " + userId);
                                mAuth.signOut();
                            }
                        } else {
                            Toast.makeText(LoginActivity.this, R.string.login_no_restaurant, Toast.LENGTH_LONG).show();
                            AppLog.e(TAG, "User document does not exist in Firestore for UID: " + userId);
                            mAuth.signOut();
                        }
                    } else {
                        AppLog.e(TAG, "Error getting user document: ", task.getException());
                        Toast.makeText(LoginActivity.this, R.string.login_load_failed, Toast.LENGTH_SHORT).show();
                        mAuth.signOut();
                    }
                });
    }

    private void redirectBasedOnRole(String role, String restaurantId) {
        switch (role) {
            case "admin":
            case "waiter":
            case "kitchen_preparer":
            case "barkeeper_preparer":
            case "pizzeria_preparer":
                break;
            default:
                Toast.makeText(LoginActivity.this, R.string.login_no_role, Toast.LENGTH_LONG).show();
                mAuth.signOut();
                return;
        }
        Intent intent = new Intent(LoginActivity.this, HomeActivity.class);
        intent.putExtra(EXTRA_RESTAURANT_ID, restaurantId);
        intent.putExtra(HomeActivity.EXTRA_ROLE, role);
        startActivity(intent);
        finish();
    }

    private void showProgressBar() {
        if (progressBar != null) {
            progressBar.setVisibility(View.VISIBLE);
            loginButton.setEnabled(false);
        }
    }

    private void hideProgressBar() {
        if (progressBar != null) {
            progressBar.setVisibility(View.GONE);
            loginButton.setEnabled(true);
        }
    }
}