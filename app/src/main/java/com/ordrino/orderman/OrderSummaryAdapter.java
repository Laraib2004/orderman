package com.ordrino.orderman;

import android.content.Context;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.ImageButton;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import com.firebase.ui.firestore.FirestoreRecyclerAdapter;
import com.firebase.ui.firestore.FirestoreRecyclerOptions;
import com.google.android.material.card.MaterialCardView;
import com.google.firebase.firestore.DocumentSnapshot;

import java.util.HashMap;
import java.util.Map;

public class OrderSummaryAdapter extends FirestoreRecyclerAdapter<OrderItem, OrderSummaryAdapter.OrderItemHolder> {

    // You can use both listeners if needed, or combine them
    public interface OnItemActionListener {
        void onIncrementClick(OrderItem orderItem);
        void onDecrementClick(OrderItem orderItem);
        void onRemoveClick(OrderItem orderItem);
        void onSelectionChange(OrderItem orderItem, int delta);
    }

    public interface OnSelectionChangedListener {
        void onSelectionChanged(int selectedCount, int totalCount);
    }

    private OnItemActionListener listener;

    private OnSelectionChangedListener selectionListener;
    private Map<String, OrderItem> selectedItems = new HashMap<>();

    private Map<String, Integer> itemsToPay = new HashMap<>();

    public OrderSummaryAdapter(@NonNull FirestoreRecyclerOptions<OrderItem> options, OnItemActionListener listener, OnSelectionChangedListener selectionListener) {
        super(options);
        this.listener = listener;
        this.selectionListener = selectionListener;
    }

    @Override
    protected void onBindViewHolder(@NonNull OrderItemHolder holder, int position, @NonNull OrderItem model) {
        holder.textViewName.setText(model.getQuantity() + " × " + model.getName());
        Context context = holder.itemView.getContext();
        holder.textViewQuantity.setText(context.getString(R.string.bill_line_quantity, model.getQuantity()));
        boolean hasNote = model.getNote() != null && !model.getNote().isEmpty();
        holder.textViewNote.setVisibility(hasNote ? View.VISIBLE : View.GONE);
        if (hasNote) holder.textViewNote.setText(context.getString(R.string.bill_line_note, model.getNote()));
        holder.textViewPrice.setText(Money.format(model.getPrice() * model.getQuantity()));

        // --- SELECTION LOGIC ---
        final int currentTotalQuantity = model.getQuantity();
        final int currentSelectedQuantity = itemsToPay.getOrDefault(model.getId(), 0);

        // "1 of 2" units of this line are being paid now
        holder.textViewSelectedQuantity.setText(context.getString(R.string.bill_line_paying, currentSelectedQuantity, currentTotalQuantity));
        holder.buttonSelectionDecrement.setEnabled(currentSelectedQuantity > 0);
        holder.buttonSelectionIncrement.setEnabled(currentSelectedQuantity < currentTotalQuantity);
        // Lines that are (partly) being paid get a green frame
        holder.card.setStrokeWidth(currentSelectedQuantity > 0
                ? Math.round(3 * holder.itemView.getResources().getDisplayMetrics().density) : 0);

        holder.buttonSelectionIncrement.setOnClickListener(v -> {
            // Only allow increment if selected quantity is less than total quantity
            if (currentSelectedQuantity < currentTotalQuantity) {
                if (listener != null) listener.onSelectionChange(model, 1);
            }
        });

        holder.buttonSelectionDecrement.setOnClickListener(v -> {
            // Only allow decrement if selected quantity is greater than zero
            if (currentSelectedQuantity > 0) {
                if (listener != null) listener.onSelectionChange(model, -1);
            }
        });

        // ... your existing OnClickListener code for buttons
        holder.buttonIncrement.setOnClickListener(v -> {
            if (listener != null) listener.onIncrementClick(model);
        });
        holder.buttonDecrement.setOnClickListener(v -> {
            if (listener != null) listener.onDecrementClick(model);
        });
        holder.buttonRemove.setOnClickListener(v -> {
            if (listener != null) listener.onRemoveClick(model);
        });
    }

    @NonNull
    @Override
    public OrderItemHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_order_summary, parent, false);
        return new OrderItemHolder(view);
    }

    // This method is critical for keeping selected items in sync
    // with database changes
    @Override
    public void onDataChanged() {
        super.onDataChanged();
        Map<String, OrderItem> updatedSelectedItems = new HashMap<>();
        Map<String, Integer> updatedItemsToPay = new HashMap<>();
        for (int i = 0; i < getItemCount(); i++) {
            DocumentSnapshot snapshot = getSnapshots().getSnapshot(i);
            String docId = snapshot.getId();
            if (selectedItems.containsKey(docId)) {
                updatedSelectedItems.put(docId, selectedItems.get(docId));
            }
            // Keep the "x / y" payment selection within the quantity still on the bill
            Integer selected = itemsToPay.get(docId);
            if (selected != null) {
                int stillOnBill = Math.min(selected, getItem(i).getQuantity());
                if (stillOnBill > 0) updatedItemsToPay.put(docId, stillOnBill);
            }
        }
        selectedItems = updatedSelectedItems;
        itemsToPay.clear();
        itemsToPay.putAll(updatedItemsToPay);
        if (selectionListener != null) {
            selectionListener.onSelectionChanged(selectedItems.size(), getItemCount());
        }
    }


    public Map<String, OrderItem> getSelectedItems() {
        return selectedItems;
    }

    public Map<String, Integer> getItemsToPay() {
        return itemsToPay;
    }

    /** "Select everything": the whole remaining bill is paid now. */
    public void selectAllForPayment() {
        itemsToPay.clear();
        for (int i = 0; i < getItemCount(); i++) {
            OrderItem item = getItem(i);
            if (item.getQuantity() > 0) itemsToPay.put(item.getId(), item.getQuantity());
        }
        notifyDataSetChanged();
    }

    /** True when every unit on the bill is already selected for payment. */
    public boolean isEverythingSelected() {
        if (getItemCount() == 0) return false;
        for (int i = 0; i < getItemCount(); i++) {
            OrderItem item = getItem(i);
            if (itemsToPay.getOrDefault(item.getId(), 0) < item.getQuantity()) return false;
        }
        return true;
    }

    // This method handles the logic for the "Select All" checkbox
    public void selectAll(boolean isChecked) {
        selectedItems.clear(); // First, clear the map
        if (isChecked) {
            // If checked, add all items from the current list to the map
            for (int i = 0; i < getItemCount(); i++) {
                OrderItem item = getItem(i);
                selectedItems.put(item.getId(), item);
            }
        }
        // Notify the adapter to refresh all views, updating the checkboxes
        notifyDataSetChanged();
        if (selectionListener != null) {
            selectionListener.onSelectionChanged(selectedItems.size(), getItemCount());
        }
    }

    // This is a crucial setter to connect the adapter to the Activity's checkbox
    public void setOnSelectionChangedListener(OnSelectionChangedListener selectionListener) {
        this.selectionListener = selectionListener;
    }

    public OnSelectionChangedListener getSelectionListener() {
        return selectionListener;
    }

    // --- End of New Methods ---

    public void clearSelectedItems() {
        selectedItems.clear();
    }

    public void setOnItemActionListener(OnItemActionListener listener) {
        this.listener = listener;
    }

    class OrderItemHolder extends RecyclerView.ViewHolder {
        MaterialCardView card;
        TextView textViewName;
        TextView textViewQuantity;
        TextView textViewPrice;
        View buttonIncrement;
        View buttonDecrement;
        View buttonRemove;
        View buttonSelectionIncrement;
        View buttonSelectionDecrement;
        TextView textViewSelectedQuantity;
        TextView textViewNote;

        public OrderItemHolder(@NonNull View itemView) {
            super(itemView);
            card = itemView.findViewById(R.id.bill_item_card);
            textViewNote = itemView.findViewById(R.id.text_view_order_item_note);
            textViewName = itemView.findViewById(R.id.text_view_order_item_name);
            textViewQuantity = itemView.findViewById(R.id.text_view_order_item_quantity);
            textViewPrice = itemView.findViewById(R.id.text_view_order_item_price);
            buttonIncrement = itemView.findViewById(R.id.button_increment);
            buttonDecrement = itemView.findViewById(R.id.button_decrement);
            buttonRemove = itemView.findViewById(R.id.button_remove);
            buttonSelectionIncrement = itemView.findViewById(R.id.button_selection_increment);
            buttonSelectionDecrement = itemView.findViewById(R.id.button_selection_decrement);
            textViewSelectedQuantity = itemView.findViewById(R.id.text_view_selected_quantity);
        }
    }
}