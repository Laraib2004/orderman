package com.ordrino.orderman;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.widget.Toast;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.DateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Since 2026 every device that takes card payments must be linked to the restaurant's receipts in
 * the Agenzia delle Entrate portal (POS-RT link). The manager needs Stripe's details and the
 * serial number of each Tap to Pay phone, which Stripe shows nowhere else in the app: this dialog
 * lists them, ready to copy.
 */
public final class PosLink {

    private static final String PREFS = "card_reader";
    private static final String THIS_PHONE = "serial_number";

    private PosLink() {
    }

    /** Called when this phone's Tap to Pay reader connects: every install gets its own number. */
    static void rememberThisPhone(Context context, String serialNumber) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(THIS_PHONE, serialNumber).apply();
    }

    /** receiptDevice: text naming where the receipts are stored (Epson printer, own register, A-Cube). */
    static void show(Activity activity, String restaurantId, String backendUrl, boolean ownTerminal, int receiptDevice) {
        new CustomConnectionTokenProvider(restaurantId, backendUrl).request("GET", "/connect/pos_link", null,
                new CustomConnectionTokenProvider.JsonCallback() {
                    @Override
                    public void onSuccess(JSONObject response) {
                        if (!activity.isFinishing()) showText(activity, text(activity, response, ownTerminal, receiptDevice));
                    }

                    @Override
                    public void onFailure(Exception e) {
                        if (!activity.isFinishing()) {
                            Toast.makeText(activity, activity.getString(R.string.pos_link_failed, e.getMessage()),
                                    Toast.LENGTH_LONG).show();
                        }
                    }
                });
    }

    private static String text(Activity activity, JSONObject response, boolean ownTerminal, int receiptDevice) {
        StringBuilder text = new StringBuilder(activity.getString(R.string.pos_link_intro)).append("\n\n");
        text.append(activity.getString(receiptDevice)).append("\n\n");
        if (response.optBoolean("stripe")) {
            text.append(activity.getString(R.string.pos_link_acquirer,
                    response.optString("acquirer"), response.optString("acquirer_tax_code"))).append("\n\n");
            text.append(activity.getString(R.string.pos_link_account, response.optString("account_id"))).append("\n\n");
            text.append(activity.getString(R.string.pos_link_phones)).append("\n");
            String thisPhone = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(THIS_PHONE, null);
            JSONArray readers = response.optJSONArray("readers");
            DateFormat dates = DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.getDefault());
            if (readers == null || readers.length() == 0) {
                text.append(activity.getString(R.string.pos_link_no_phones)).append("\n");
            }
            for (int i = 0; readers != null && i < readers.length(); i++) {
                JSONObject reader = readers.optJSONObject(i);
                String serial = reader.optString("serial_number");
                long lastSeen = reader.optLong("last_seen_at", 0);
                String line = activity.getString(R.string.pos_link_phone_line, serial,
                        lastSeen > 0 ? dates.format(new Date(lastSeen)) : "-");
                text.append(line);
                if (serial.equals(thisPhone)) text.append(' ').append(activity.getString(R.string.pos_link_this_phone));
                text.append("\n");
            }
            text.append("\n").append(activity.getString(R.string.pos_link_new_phone)).append("\n\n");
        }
        // Restaurants may use their own terminal (Nexi, SumUp...) as well as, or instead of, Tap to Pay
        if (ownTerminal || !response.optBoolean("stripe")) {
            text.append(activity.getString(R.string.pos_link_own_terminal)).append("\n\n");
        }
        // The portal's fields and deadlines can change: Ordrino only collects the details
        text.append(activity.getString(R.string.pos_link_check));
        return text.toString().trim();
    }

    private static void showText(Activity activity, String text) {
        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.pos_link_title)
                .setMessage(text)
                .setPositiveButton(R.string.ok, null)
                .setNeutralButton(R.string.pos_link_copy, (d, w) -> {
                    ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                    clipboard.setPrimaryClip(ClipData.newPlainText(activity.getString(R.string.pos_link_title), text));
                    Toast.makeText(activity, R.string.pos_link_copied, Toast.LENGTH_SHORT).show();
                })
                .show();
    }
}
