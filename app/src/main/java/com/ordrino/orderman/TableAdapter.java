package com.ordrino.orderman;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.firebase.ui.firestore.FirestoreRecyclerAdapter;
import com.firebase.ui.firestore.FirestoreRecyclerOptions;
import com.google.android.material.card.MaterialCardView;

public class TableAdapter extends FirestoreRecyclerAdapter<Table, TableAdapter.TableHolder> {

    private OnItemClickListener listener;
    private Runnable onDataChanged;

    public TableAdapter(@NonNull FirestoreRecyclerOptions<Table> options) {
        super(options);
    }

    @Override
    protected void onBindViewHolder(@NonNull TableHolder holder, int position, @NonNull Table model) {
        Context context = holder.itemView.getContext();
        boolean free = "Available".equalsIgnoreCase(model.getStatus());
        int stateColor = ContextCompat.getColor(context, free ? R.color.free : R.color.busy);

        holder.textViewNumber.setText(context.getString(R.string.table_number, model.getNumber()));
        // State is spelled out, not only shown by colour (colour-blind staff, bright sunlight)
        holder.textViewStatus.setText(free ? R.string.table_free : R.string.table_busy);
        holder.textViewStatus.setBackgroundTintList(ColorStateList.valueOf(stateColor));
        holder.card.setStrokeColor(stateColor);
        holder.card.setCardBackgroundColor(ContextCompat.getColor(context, free ? R.color.surface : R.color.busy_light));

        if (model.getTotalPrice() > 0) {
            holder.textViewTotalPrice.setVisibility(View.VISIBLE);
            holder.textViewTotalPrice.setText(context.getString(R.string.table_open_bill, model.getTotalPrice()));
        } else {
            holder.textViewTotalPrice.setVisibility(View.GONE);
        }

        StringBuilder details = new StringBuilder();
        if (model.getCapacity() > 0) details.append(context.getString(R.string.table_seats, model.getCapacity()));
        if (model.getSection() != null && !model.getSection().isEmpty()) {
            if (details.length() > 0) details.append(" · ");
            details.append(Lang.label(context, R.array.table_section, R.array.table_section_labels, model.getSection()));
        }
        holder.textViewDetails.setText(details);
        holder.textViewDetails.setVisibility(details.length() > 0 ? View.VISIBLE : View.GONE);
    }

    @Override
    public void onDataChanged() {
        super.onDataChanged();
        if (onDataChanged != null) onDataChanged.run();
    }

    @NonNull
    @Override
    public TableHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_table, parent, false);
        return new TableHolder(v);
    }

    public void setOnItemClickListener(OnItemClickListener listener) {
        this.listener = listener;
    }

    /** Called whenever the list was (re)loaded, e.g. to show the "no tables yet" message. */
    public void setOnDataChangedListener(Runnable onDataChanged) {
        this.onDataChanged = onDataChanged;
    }

    public interface OnItemClickListener {
        void onItemClick(Table table, int position);
    }

    class TableHolder extends RecyclerView.ViewHolder {
        MaterialCardView card;
        TextView textViewNumber;
        TextView textViewStatus;
        TextView textViewTotalPrice;
        TextView textViewDetails;

        public TableHolder(@NonNull View itemView) {
            super(itemView);
            card = itemView.findViewById(R.id.table_card);
            textViewNumber = itemView.findViewById(R.id.text_view_table_number);
            textViewStatus = itemView.findViewById(R.id.text_view_table_status);
            textViewTotalPrice = itemView.findViewById(R.id.text_view_table_total_price);
            textViewDetails = itemView.findViewById(R.id.text_view_table_details);

            itemView.setOnClickListener(v -> {
                int position = getBindingAdapterPosition();
                if (listener != null && position != RecyclerView.NO_POSITION) {
                    listener.onItemClick(getItem(position), position);
                }
            });
        }
    }
}
