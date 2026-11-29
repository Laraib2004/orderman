package com.ordrino.orderman;

import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;

/**
 * Common behaviour of every screen after login: a title bar with a back arrow, so staff who
 * don't know Android's back gesture can always find their way back.
 */
public abstract class BaseActivity extends AppCompatActivity {

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ActionBar actionBar = getSupportActionBar();
        if (actionBar != null) {
            actionBar.setDisplayHomeAsUpEnabled(true);
            actionBar.setHomeActionContentDescription("Back");
        }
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
