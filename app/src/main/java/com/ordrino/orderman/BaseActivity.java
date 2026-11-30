package com.ordrino.orderman;

import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

/**
 * Common behaviour of every screen after login:
 * - a title bar with a back arrow, so staff who don't know Android's back gesture can always
 *   find their way back;
 * - when the internet is gone, the title bar turns orange and says so, so nobody thinks an
 *   order reached the kitchen or a card payment can go through.
 */
public abstract class BaseActivity extends AppCompatActivity {

    private ConnectivityManager connectivity;
    private ConnectivityManager.NetworkCallback networkCallback;
    private boolean online = true;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ActionBar actionBar = getSupportActionBar();
        if (actionBar != null) {
            actionBar.setDisplayHomeAsUpEnabled(true);
            actionBar.setHomeActionContentDescription(R.string.back);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        connectivity = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (connectivity == null) return;
        showOnline(hasInternet());
        networkCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onCapabilitiesChanged(@NonNull Network network, @NonNull NetworkCapabilities caps) {
                runOnUiThread(() -> showOnline(hasInternet()));
            }

            @Override
            public void onLost(@NonNull Network network) {
                runOnUiThread(() -> showOnline(hasInternet()));
            }
        };
        connectivity.registerDefaultNetworkCallback(networkCallback);
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (connectivity != null && networkCallback != null) {
            try {
                connectivity.unregisterNetworkCallback(networkCallback);
            } catch (IllegalArgumentException ignored) {
                // already unregistered
            }
        }
        networkCallback = null;
    }

    /** True when the phone has a working internet connection right now. */
    protected boolean hasInternet() {
        if (connectivity == null) return true;
        NetworkCapabilities caps = connectivity.getNetworkCapabilities(connectivity.getActiveNetwork());
        return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    private void showOnline(boolean nowOnline) {
        if (nowOnline == online) return;
        online = nowOnline;
        ActionBar actionBar = getSupportActionBar();
        if (actionBar == null) return;
        actionBar.setSubtitle(nowOnline ? null : getString(R.string.offline_banner));
        actionBar.setBackgroundDrawable(new ColorDrawable(ContextCompat.getColor(this,
                nowOnline ? R.color.brand : R.color.warning)));
    }

    @Override
    public boolean onSupportNavigateUp() {
        // Screens get their restaurant and table from the intent, so recreating the parent
        // screen would lose them: going "up" is the same as going back.
        getOnBackPressedDispatcher().onBackPressed();
        return true;
    }

    /** Shows a friendly message instead of a list when there is nothing to show yet. */
    protected void showEmptyState(View list, TextView emptyView, boolean empty) {
        if (list != null) list.setVisibility(empty ? View.GONE : View.VISIBLE);
        if (emptyView != null) emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
    }
}
