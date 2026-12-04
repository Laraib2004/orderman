package com.ordrino.orderman;

import android.app.Activity;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/**
 * Card payment on the restaurant's Nexi terminal over the local network (card_mode "nexi_ecr"):
 * the amount goes to the terminal by itself, the guest pays there, and the terminal's answer
 * closes the bill. If the answer gets lost, the terminal's last result decides; only when the
 * terminal can't be reached at all do staff confirm what the terminal showed.
 */
final class NexiPayment {

    interface Callback {
        /** The guest paid: close the bill like any card payment. */
        void onPaid();

        /** Nothing was charged. */
        void onNotPaid(String reason);
    }

    private final Activity activity;
    private final NexiEcr terminal;
    private final Callback callback;
    private AlertDialog dialog;
    // STAN of the terminal's last transaction before this payment: a different one afterwards
    // means this payment happened. Null when the terminal had no result to report.
    private String stanBefore;
    private boolean finished;

    private NexiPayment(Activity activity, NexiEcr terminal, Callback callback) {
        this.activity = activity;
        this.terminal = terminal;
        this.callback = callback;
    }

    static void start(Activity activity, PaymentSettings settings, double amount, Callback callback) {
        NexiEcr terminal = new NexiEcr(settings.nexiIp, settings.nexiPort, settings.nexiTerminalId, null);
        new NexiPayment(activity, terminal, callback).begin(amount);
    }

    private void begin(double amount) {
        dialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(activity.getString(R.string.nexi_paying_title, Money.format(amount)))
                .setMessage(R.string.nexi_sending)
                .setCancelable(false)
                .show();
        int cents = Money.toCents(amount);
        new Thread(() -> {
            try {
                stanBefore = terminal.lastResult(NexiEcr.QUICK_RESULT_TIMEOUT_MS).stan;
            } catch (NexiEcr.EcrException e) {
                stanBefore = null; // a new terminal may have nothing to report yet
            }
            ui(() -> dialog.setMessage(activity.getString(R.string.nexi_waiting)));
            try {
                NexiEcr.Result result = terminal.pay(cents);
                ui(() -> decide(result));
            } catch (NexiEcr.EcrException e) {
                if (!e.mayHavePaid) ui(() -> notPaid(activity.getString(R.string.nexi_unreachable)));
                else checkLastResult();
            }
        }).start();
    }

    // The payment reached the terminal but its answer didn't reach us
    private void checkLastResult() {
        ui(() -> {
            if (!dialog.isShowing()) dialog.show();
            dialog.setMessage(activity.getString(R.string.nexi_checking));
        });
        new Thread(() -> {
            try {
                NexiEcr.Result last = terminal.lastResult();
                if (stanBefore == null) ui(this::askStaff);
                else if (stanBefore.equals(last.stan)) ui(() -> notPaid(activity.getString(R.string.nexi_not_completed)));
                else ui(() -> decide(last));
            } catch (NexiEcr.EcrException e) {
                ui(this::askStaff);
            }
        }).start();
    }

    private void decide(NexiEcr.Result result) {
        if (result.approved()) paid();
        else notPaid(activity.getString(R.string.nexi_declined,
                result.description.isEmpty() ? result.code : result.description));
    }

    // Nobody can tell what happened except the terminal's screen or receipt
    private void askStaff() {
        if (finished) return;
        dialog.dismiss();
        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.nexi_unknown_title)
                .setMessage(R.string.nexi_unknown_message)
                .setCancelable(false)
                .setPositiveButton(R.string.nexi_check_again, (d, w) -> checkLastResult())
                .setNeutralButton(R.string.nexi_approved_on_terminal, (d, w) -> paid())
                .setNegativeButton(R.string.nexi_not_paid, (d, w) -> notPaid(activity.getString(R.string.nexi_not_completed)))
                .show();
    }

    private void paid() {
        if (finished) return;
        finished = true;
        if (dialog.isShowing()) dialog.dismiss();
        callback.onPaid();
    }

    private void notPaid(String reason) {
        if (finished) return;
        finished = true;
        if (dialog.isShowing()) dialog.dismiss();
        callback.onNotPaid(reason);
    }

    private void ui(Runnable action) {
        activity.runOnUiThread(() -> {
            if (!activity.isFinishing()) action.run();
        });
    }
}
