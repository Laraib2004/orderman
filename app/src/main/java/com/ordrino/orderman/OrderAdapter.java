package com.ordrino.orderman;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.card.MaterialCardView;
import com.google.firebase.firestore.DocumentReference;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Kitchen / bar tickets, for the live queue and for the list of served orders. */
public class OrderAdapter extends RecyclerView.Adapter<OrderAdapter.OrderViewHolder> {

    private final List<Order> orderList = new ArrayList<>();
    private final Context context;
    // null for the read-only list of served orders
    private final OnItemClickListener listener;

    public interface OnItemClickListener {
        void onItemClick(DocumentReference documentReference, String currentStatus);
    }

    public OrderAdapter(Context context, OnItemClickListener listener) {
        this.context = context;
        this.listener = listener;
    }

    @NonNull
    @Override
    public OrderViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_preparer_order, parent, false);
        return new OrderViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull OrderViewHolder holder, int position) {
        Order model = orderList.get(position);

        String title = context.getString(R.string.table_number, model.getTableNr());
        if (model.getStation() != null) title += " · " + context.getString(Station.label(model.getStation()));
        holder.tvTableNumber.setText(title);

        // Notes are what the cook must not miss: own line, bold, in warning colour
        SpannableStringBuilder itemsList = new SpannableStringBuilder();
        if (model.getOrderedItems() != null) {
            for (OrderItem item : model.getOrderedItems()) {
                if (itemsList.length() > 0) itemsList.append("\n");
                itemsList.append(item.getQuantity() + " × " + item.getName());
                if (item.getNote() != null && !item.getNote().isEmpty()) {
                    int start = itemsList.length();
                    itemsList.append("\n   ⚠ ").append(item.getNote());
                    itemsList.setSpan(new ForegroundColorSpan(ContextCompat.getColor(context, R.color.busy)),
                            start, itemsList.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    itemsList.setSpan(new StyleSpan(Typeface.BOLD), start, itemsList.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
        }
        holder.tvOrderItems.setText(itemsList);

        if (model.getTimestamp() != null) {
            String time = new SimpleDateFormat("HH:mm", Locale.getDefault()).format(model.getTimestamp());
            holder.tvOrderTimestamp.setText(context.getString(R.string.ticket_ordered_at, time));
        } else {
            holder.tvOrderTimestamp.setText("");
        }

        // Each step has its own colour AND its own word
        String status = model.getStatus() != null ? model.getStatus() : "New";
        int color;
        int label;
        Integer nextAction;
        switch (status) {
            case "Preparing":
                color = R.color.warning;
                label = R.string.ticket_preparing;
                nextAction = R.string.ticket_mark_ready;
                break;
            case "Ready":
                color = R.color.free;
                label = R.string.ticket_ready;
                nextAction = R.string.ticket_mark_served;
                break;
            case "Served":
                color = R.color.outline;
                label = R.string.ticket_served;
                nextAction = null;
                break;
            default:
                color = R.color.busy;
                label = R.string.ticket_new;
                nextAction = R.string.ticket_start;
                break;
        }
        int stateColor = ContextCompat.getColor(context, color);
        holder.tvOrderStatus.setText(label);
        holder.tvOrderStatus.setBackgroundTintList(ColorStateList.valueOf(stateColor));
        holder.card.setStrokeColor(stateColor);

        if (listener == null || nextAction == null) {
            holder.buttonNext.setVisibility(View.GONE);
        } else {
            holder.buttonNext.setVisibility(View.VISIBLE);
            holder.buttonNext.setText(nextAction);
            holder.buttonNext.setBackgroundTintList(ColorStateList.valueOf(stateColor));
            holder.buttonNext.setOnClickListener(v -> {
                // Stop a double tap from skipping a step
                holder.buttonNext.setEnabled(false);
                listener.onItemClick(model.getDocumentReference(), status);
            });
            holder.buttonNext.setEnabled(true);
        }
    }

    @Override
    public int getItemCount() {
        return orderList.size();
    }

    public void updateData(List<Order> newOrders) {
        orderList.clear();
        orderList.addAll(newOrders);
        notifyDataSetChanged();
    }

    public static class OrderViewHolder extends RecyclerView.ViewHolder {
        MaterialCardView card;
        TextView tvTableNumber;
        TextView tvOrderStatus;
        TextView tvOrderItems;
        TextView tvOrderTimestamp;
        Button buttonNext;

        public OrderViewHolder(@NonNull View itemView) {
            super(itemView);
            card = itemView.findViewById(R.id.ticket_card);
            tvTableNumber = itemView.findViewById(R.id.tv_table_number);
            tvOrderStatus = itemView.findViewById(R.id.tv_order_status);
            tvOrderItems = itemView.findViewById(R.id.tv_order_items);
            tvOrderTimestamp = itemView.findViewById(R.id.tv_order_timestamp);
            buttonNext = itemView.findViewById(R.id.button_next_status);
        }
    }
}
