package com.ordrino.orderman;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button; // Import Button
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import com.firebase.ui.common.ChangeEventType;
import com.firebase.ui.firestore.FirestoreRecyclerAdapter;
import com.firebase.ui.firestore.FirestoreRecyclerOptions;

import com.google.android.material.card.MaterialCardView;
import com.google.firebase.firestore.DocumentSnapshot;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MenuItemAdapter extends FirestoreRecyclerAdapter<MenuItem, MenuItemAdapter.MenuItemHolder> {

    // Change the listener interface
    private OnItemQuantityChangeListener listener;
    // Map to store quantities for each menu item, keyed by MenuItemId
    private Map<String, Integer> itemQuantities = new HashMap<>();
    private String searchText = "";
    // menuItemId -> notes of the units being added, e.g. "1 × lactose intolerant"
    private final Map<String, String> notes = new HashMap<>();
    private Runnable onDataChanged;
    // Display position -> position in the loaded menu: only items matching the search, sorted
    // (see showItems)
    private final List<Integer> order = new ArrayList<>();

    /** Order of the categories while taking an order: main dishes first, drinks last. */
    static final List<String> CATEGORY_ORDER = Arrays.asList(
            "Main Course", "Appetizer", "Snack", "Dessert", "Ice cream", "Soda", "Water", "Beer", "Wine");

    static int categoryRank(String category) {
        int rank = CATEGORY_ORDER.indexOf(category);
        return rank >= 0 ? rank : CATEGORY_ORDER.size();
    }

    public MenuItemAdapter(@NonNull FirestoreRecyclerOptions<MenuItem> options) {
        super(options);
        setHasStableIds(true); // Crucial for "Inconsistency detected" errors
    }

    /** The items matching the search, by category (see CATEGORY_ORDER), then by name. */
    private void showItems() {
        order.clear();
        for (int i = 0; i < getSnapshots().size(); i++) {
            if (matchesSearch(getSnapshots().get(i))) order.add(i);
        }
        order.sort((a, b) -> {
            MenuItem first = getSnapshots().get(a), second = getSnapshots().get(b);
            int byCategory = categoryRank(first.getCategory()) - categoryRank(second.getCategory());
            if (byCategory != 0) return byCategory;
            String firstName = first.getName() != null ? first.getName() : "";
            String secondName = second.getName() != null ? second.getName() : "";
            return firstName.compareToIgnoreCase(secondName);
        });
        notifyDataSetChanged();
    }

    // FirebaseUI empties the loaded menu when listening stops, so the positions in `order` are
    // stale until the menu loads again
    @Override
    public void startListening() {
        order.clear();
        super.startListening();
    }

    @Override
    public void stopListening() {
        super.stopListening();
        order.clear();
        notifyDataSetChanged();
    }

    @Override
    public int getItemCount() {
        return getSnapshots().isListening(this) ? order.size() : 0;
    }

    @NonNull
    @Override
    public MenuItem getItem(int position) {
        return getSnapshots().get(order.get(position));
    }

    @Override
    public void onChildChanged(@NonNull ChangeEventType type, @NonNull DocumentSnapshot snapshot, int newIndex, int oldIndex) {
        // Shown in our own order, so any change sorts the list again
        showItems();
    }

    @Override
    public long getItemId(int position) {
        if (position < 0 || position >= getItemCount()) {
            return RecyclerView.NO_ID;
        }
        MenuItem item = getItem(position);
        if (item != null && item.getId() != null) {
            return item.getId().hashCode();
        }
        return RecyclerView.NO_ID;
    }

    @Override
    protected void onBindViewHolder(@NonNull MenuItemHolder holder, int position, @NonNull MenuItem model) {
        holder.textViewName.setText(model.getName());
        holder.textViewPrice.setText(String.format("€%.2f", model.getPrice()));
        String description = model.getDescription();
        holder.textViewDescription.setText(description);
        holder.textViewDescription.setVisibility(description == null || description.isEmpty() ? View.GONE : View.VISIBLE);

        Integer stored = itemQuantities.get(model.getId());
        int quantity = stored != null ? stored : 0;
        holder.textViewItemQuantity.setText(String.valueOf(quantity));
        holder.buttonMinus.setEnabled(quantity > 0);
        String itemNotes = notes.get(model.getId());
        holder.textViewNotes.setText(itemNotes);
        holder.textViewNotes.setVisibility(itemNotes == null || itemNotes.isEmpty() ? View.GONE : View.VISIBLE);
        // Items being added stand out with a blue frame
        holder.card.setStrokeWidth(quantity > 0 ? dp(holder.itemView, 3) : 0);
    }

    private static int dp(View view, int value) {
        return Math.round(value * view.getResources().getDisplayMetrics().density);
    }

    private boolean matchesSearch(MenuItem item) {
        if (searchText.isEmpty()) return true;
        String name = item.getName() != null ? item.getName().toLowerCase(Locale.ROOT) : "";
        String description = item.getDescription() != null ? item.getDescription().toLowerCase(Locale.ROOT) : "";
        return name.contains(searchText) || description.contains(searchText);
    }

    /** Filters the list by name or description; an empty text shows everything. */
    public void setSearchText(String text) {
        searchText = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
        showItems();
        if (onDataChanged != null) onDataChanged.run();
    }

    /** Number of items currently shown, after the search filter. */
    public int getVisibleCount() {
        return getItemCount();
    }

    public void setOnDataChangedListener(Runnable onDataChanged) {
        this.onDataChanged = onDataChanged;
    }

    @Override
    public void onDataChanged() {
        super.onDataChanged();
        if (onDataChanged != null) onDataChanged.run();
    }

    @NonNull
    @Override
    public MenuItemHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_menu_item,
                parent, false);
        return new MenuItemHolder(view);
    }

    // New interface for quantity changes
    public interface OnItemQuantityChangeListener {
        void onPlusClick(MenuItem menuItem, int position, int currentQuantity);
        void onMinusClick(MenuItem menuItem, int position, int currentQuantity);
        void onNoteClick(MenuItem menuItem);
    }

    public void setOnItemQuantityChangeListener(OnItemQuantityChangeListener listener) {
        this.listener = listener;
    }

    // Method to update a specific item's quantity in the adapter's internal map
    public void updateItemQuantity(String menuItemId, int quantity) {
        itemQuantities.put(menuItemId, quantity);
        // Find the position of the item and notify adapter to re-bind it
        // This is not efficient for large lists, but acceptable for typical menu sizes.
        // For better performance, consider diffing utilities or more targeted updates.
        int position = -1;
        for (int i = 0; i < getItemCount(); i++) {
            if (getItem(i).getId().equals(menuItemId)) {
                position = i;
                break;
            }
        }
        if (position != -1) {
            notifyItemChanged(position);
        }
    }

    /** Notes of the units being added, shown on the dish's card. */
    public void setNotes(String menuItemId, String text) {
        if (text == null || text.isEmpty()) notes.remove(menuItemId);
        else notes.put(menuItemId, text);
        for (int i = 0; i < getItemCount(); i++) {
            if (menuItemId.equals(getItem(i).getId())) notifyItemChanged(i);
        }
    }

    // Method to get all currently selected items and their quantities
    // This will be called when "Send Order" is clicked
    public Map<String, Integer> getSelectedItemsWithQuantities() {
        // Return a copy to prevent external modification
        return new HashMap<>(itemQuantities);
    }

    class MenuItemHolder extends RecyclerView.ViewHolder {
        MaterialCardView card;
        TextView textViewName;
        TextView textViewDescription;
        TextView textViewPrice;
        TextView textViewItemQuantity;
        Button buttonPlus;
        Button buttonMinus;
        TextView textViewNotes;

        public MenuItemHolder(@NonNull View itemView) {
            super(itemView);
            card = itemView.findViewById(R.id.menu_item_card);
            textViewName = itemView.findViewById(R.id.text_view_name);
            textViewDescription = itemView.findViewById(R.id.text_view_description);
            textViewPrice = itemView.findViewById(R.id.text_view_price);
            textViewItemQuantity = itemView.findViewById(R.id.text_view_item_quantity);
            buttonPlus = itemView.findViewById(R.id.button_plus);
            buttonMinus = itemView.findViewById(R.id.button_minus);
            textViewNotes = itemView.findViewById(R.id.text_view_item_notes);
            itemView.findViewById(R.id.button_note).setOnClickListener(v -> {
                int position = getBindingAdapterPosition();
                if (position != RecyclerView.NO_POSITION && listener != null) listener.onNoteClick(getItem(position));
            });

            // Set up click listeners for the new buttons
            buttonPlus.setOnClickListener(v -> {
                int position = getBindingAdapterPosition();
                if (position != RecyclerView.NO_POSITION && listener != null) {
                    MenuItem menuItem = getItem(position);
                    int currentQuantity = itemQuantities.containsKey(menuItem.getId())
                            ? itemQuantities.get(menuItem.getId())
                            : 0;
                    listener.onPlusClick(menuItem, position, currentQuantity);
                }
            });

            buttonMinus.setOnClickListener(v -> {
                int position = getBindingAdapterPosition();
                if (position != RecyclerView.NO_POSITION && listener != null) {
                    MenuItem menuItem = getItem(position);
                    int currentQuantity = itemQuantities.containsKey(menuItem.getId())
                            ? itemQuantities.get(menuItem.getId())
                            : 0;
                    listener.onMinusClick(menuItem, position, currentQuantity);
                }
            });
            // Remove the old itemView.setOnClickListener if it was here, as it's no longer used for adding items.
        }
    }
}