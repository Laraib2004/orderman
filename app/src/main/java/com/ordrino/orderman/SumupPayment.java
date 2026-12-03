package com.ordrino.orderman;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.json.JSONObject;

/**
 * Card payment on the restaurant's SumUp Solo (card_mode "sumup"): the backend shows the amount
 * on the terminal, then the app asks every two seconds how it ended. Only SumUp's answer, checked
 * by the backend, marks the bill as paid; staff can't tap "approved" by mistake.
 */
final class SumupPayment {

    interface Callback {
        /** The guest paid: close the bill like any card payment. */
        void onPaid();

        /**
         * Nothing was paid. declined: SumUp says so (declined or cancelled), the next try is a new
         * payment; otherwise the answer is unknown (e.g. no internet) and a retry must reuse the
         * same operation id, so the amount never reaches the terminal twice.
         */
        void onNotPaid(String reason, boolean declined);
    }

    private static final long POLL_MS = 2000;

    private final Activity activity;
    private final CustomConnectionTokenProvider backend;
    private final String operationId;
    private final Callback callback;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private AlertDialog dialog;
    private boolean finished;

    private SumupPayment(Activity activity, CustomConnectionTokenProvider backend, String operationId, Callback callback) {
        this.activity = activity;
        this.backend = backend;
        this.operationId = operationId;
        this.callback = callback;
    }

    static void start(Activity activity, CustomConnectionTokenProvider backend, double amount, String operationId,
                      Callback callback) {
        new SumupPayment(activity, backend, operationId, callback).begin(amount);
    }

    private void begin(double amount) {
        dialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(activity.getString(R.string.sumup_paying_title, Money.format(amount)))
                .setMessage(R.string.sumup_sending)
                .setCancelable(false)
                .setNegativeButton(R.string.sumup_cancel_payment, null)
                .show();
        // Keep the dialog open after "Cancel": it closes once SumUp reports the cancelled payment
        Button cancel = dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
        cancel.setOnClickListener(v -> cancelOnTerminal(cancel));

        JSONObject body = new JSONObject();
        try {
            body.put("amount", Money.toCents(amount));
            body.put("operation_id", operationId);
        } catch (Exception ignored) {
            // put() only fails for non-finite numbers
        }
        backend.request("POST", "/sumup/checkout", body, new CustomConnectionTokenProvider.JsonCallback() {
            @Override
            public void onSuccess(JSONObject response) {
                if (finished) return;
                dialog.setMessage(activity.getString(R.string.sumup_waiting_for_card));
                handle(response.optString("status"));
            }

            @Override
            public void onFailure(Exception e) {
                end(false, e.getMessage(), false);
            }
        });
    }

    private void poll() {
        if (finished) return;
        backend.request("GET", "/sumup/checkout/" + operationId, null, new CustomConnectionTokenProvider.JsonCallback() {
            @Override
            public void onSuccess(JSONObject response) {
                handle(response.optString("status"));
            }

            @Override
            public void onFailure(Exception e) {
                // No internet for a moment: the payment goes on at the terminal, keep asking
                if (!finished) dialog.setMessage(activity.getString(R.string.sumup_no_answer, e.getMessage()));
                handler.postDelayed(SumupPayment.this::poll, POLL_MS);
            }
        });
    }

    private void handle(String status) {
        if (finished) return;
        if ("successful".equals(status)) end(true, null, false);
        else if ("failed".equals(status)) end(false, activity.getString(R.string.sumup_not_paid), true);
        else handler.postDelayed(this::poll, POLL_MS);
    }

    private void cancelOnTerminal(Button cancel) {
        cancel.setEnabled(false);
        dialog.setMessage(activity.getString(R.string.sumup_cancelling));
        backend.request("POST", "/sumup/checkout/" + operationId + "/cancel", new JSONObject(),
                new CustomConnectionTokenProvider.JsonCallback() {
                    @Override
                    public void onSuccess(JSONObject response) {
                        // The terminal reports the cancelled payment; poll() picks it up
                    }

                    @Override
                    public void onFailure(Exception e) {
                        if (finished) return;
                        cancel.setEnabled(true);
                        dialog.setMessage(activity.getString(R.string.sumup_cancel_failed, e.getMessage()));
                    }
                });
    }

    private void end(boolean paid, String reason, boolean declined) {
        if (finished) return;
        finished = true;
        handler.removeCallbacksAndMessages(null);
        if (!activity.isFinishing() && dialog.isShowing()) dialog.dismiss();
        if (paid) callback.onPaid();
        else callback.onNotPaid(reason, declined);
    }
}
