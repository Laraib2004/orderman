package com.ordrino.orderman;

import android.content.Context;
import android.util.Log;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

/**
 * Grid version of WrapContentLinearLayoutManager. FirebaseUI adapters refill their list item by
 * item when a screen comes back to the front, and RecyclerView can lay out in between and throw
 * "Inconsistency detected". The next change notification lays the grid out correctly again.
 */
public class SafeGridLayoutManager extends GridLayoutManager {

    public SafeGridLayoutManager(Context context, int spanCount) {
        super(context, spanCount);
    }

    @Override
    public void onLayoutChildren(RecyclerView.Recycler recycler, RecyclerView.State state) {
        try {
            super.onLayoutChildren(recycler, state);
        } catch (IndexOutOfBoundsException e) {
            Log.w("SafeGridLayoutManager", "RecyclerView inconsistency while the list reloads", e);
        }
    }

    @Override
    public boolean supportsPredictiveItemAnimations() {
        return false;
    }
}
