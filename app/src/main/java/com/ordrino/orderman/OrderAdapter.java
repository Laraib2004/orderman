package com.ordrino.orderman;

import android.content.Context;
import android.content.res.ColorStateList;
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

        holder.tvTableNumber.setText(context.getString(R.string.table_number, model.getTableNr()));

        StringBuilder itemsList = new StringBuilder();
        if (model.getOrderedItems() != null) {
            for (OrderItem item : model.getOrderedItems()) {
                itemsList.append(item.getQuantity()).append(" × ").append(item.getName()).append("\n");
            }
        }
        holder.tvOrderItems.setText(itemsList.toString().trim());

        if (model.getTimestamp() != null) {
            String time = new SimpleDateFormat("HH:mm", Locale.getDefault()).format(model.getTimestamp());
            holder.tvOrderTimestamp.setText("Ordered at " + time);
        } else {
            holder.tvOrderTimestamp.setText("");
        }

        // Each step has its own colour AND its own word
        String status = model.getStatus() != null ? model.getStatus() : "New";
        int color;
        String label;
        String nextAction;
        switch (status) {
            case "Preparing":
                color = R.color.warning;
                label = "BEING PREPARED";
                nextAction = "It is ready";
                break;
            case "Ready":
                color = R.color.free;
                label = "READY TO SERVE";
                nextAction = "It has been served";
                break;
            case "Served":
                color = R.color.outline;
                label = "SERVED";
                nextAction = null;
                break;
            default:
                color = R.color.busy;
                label = "NEW";
                nextAction = "Start preparing";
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
