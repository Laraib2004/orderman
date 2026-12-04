package com.ordrino.orderman;

import android.annotation.SuppressLint;
import android.os.Handler;
import android.os.Looper;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

/**
 * Holding a button down repeats its click: slowly at first so a single extra unit is easy to hit,
 * then faster for larger amounts (e.g. 20 waters). Stops when the finger lifts or slides off, or
 * when the button gets disabled (minus at 0). A short tap stays a normal click.
 */
final class HoldToRepeat implements View.OnTouchListener {

    private static final long FIRST_REPEAT_MS = 400;
    private static final long START_INTERVAL_MS = 200;
    private static final long FASTEST_INTERVAL_MS = 100;
    private static final double SPEED_UP = 0.9;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private View button;
    private long interval;
    private boolean repeated;

    private final Runnable repeat = new Runnable() {
        @Override
        public void run() {
            if (button == null || !button.isEnabled() || !button.isPressed()) return;
            repeated = true;
            button.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            button.performClick();
            interval = Math.max(FASTEST_INTERVAL_MS, (long) (interval * SPEED_UP));
            handler.postDelayed(this, interval);
        }
    };

    private HoldToRepeat() {
    }

    @SuppressLint("ClickableViewAccessibility") // the click listener still handles taps and accessibility
    static void attach(View button) {
        button.setOnTouchListener(new HoldToRepeat());
    }

    @Override
    public boolean onTouch(View view, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                button = view;
                repeated = false;
                interval = START_INTERVAL_MS;
                handler.postDelayed(repeat, FIRST_REPEAT_MS);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                handler.removeCallbacks(repeat);
                if (repeated) {
                    // The held clicks already counted: lifting the finger adds no extra one
                    view.setPressed(false);
                    return true;
                }
                break;
            default:
                break;
        }
        return false;
    }
}
