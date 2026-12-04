package com.ordrino.orderman;

import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button; // Import Button
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.firebase.ui.common.ChangeEventType;
import com.firebase.ui.firestore.FirestoreRecyclerAdapter;
import com.firebase.ui.firestore.FirestoreRecyclerOptions;

import com.google.android.material.card.MaterialCardView;
import com.google.firebase.firestore.DocumentSnapshot;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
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
    // Display position -> position in the loaded menu: first the dishes in this order, then the
    // other items matching the search, sorted (see showItems)
    private final List<Integer> order = new ArrayList<>();
    // How many of the first rows are dishes in this order
    private int orderedCount;
    // Rows matching the search, for "nothing found"
    private int matchingCount;
    private RecyclerView recyclerView;
    // A finger is on the list: rows must not move under it (holding + would slide off the button),
    // so a dish added meanwhile goes to the top when the finger lifts
    private boolean touching;
    private boolean showItemsOnRelease;
    private final RecyclerView.OnItemTouchListener releaseWatcher = new RecyclerView.SimpleOnItemTouchListener() {
        @Override
        public boolean onInterceptTouchEvent(@NonNull RecyclerView view, @NonNull MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                touching = true;
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                touching = false;
                if (showItemsOnRelease) {
                    showItemsOnRelease = false;
                    view.post(MenuItemAdapter.this::showItems);
                }
            }
            return false;
        }
    };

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

    /**
     * The dishes in this order at the top, then the other items matching the search, both by
     * category (see CATEGORY_ORDER), then by name. A dish moves to the top when it is added and
     * back to its place when it goes back to 0.
     */
    private void showItems() {
        // The rows on screen, to keep the waiter's place in the list when a dish moves
        LinearLayoutManager layout = recyclerView != null && recyclerView.getLayoutManager() instanceof LinearLayoutManager
                ? (LinearLayoutManager) recyclerView.getLayoutManager() : null;
        List<long[]> onScreen = new ArrayList<>(); // item id, top, was in this order (1/0)
        if (layout != null && recyclerView.getChildCount() > 0) {
            View first = recyclerView.getChildAt(0);
            // At the very top a dish added should come into view, so nothing to keep
            if (recyclerView.getChildAdapterPosition(first) > 0 || first.getTop() < recyclerView.getPaddingTop()) {
                for (int i = 0; i < recyclerView.getChildCount(); i++) {
                    View child = recyclerView.getChildAt(i);
                    int position = recyclerView.getChildAdapterPosition(child);
                    if (position == RecyclerView.NO_POSITION) continue;
                    onScreen.add(new long[]{recyclerView.getChildItemId(child),
                            child.getTop() - recyclerView.getPaddingTop(), position < orderedCount ? 1 : 0});
                }
            }
        }

        List<Integer> ordered = new ArrayList<>();
        List<Integer> matching = new ArrayList<>();
        matchingCount = 0;
        for (int i = 0; i < getSnapshots().size(); i++) {
            MenuItem item = getSnapshots().get(i);
            Integer quantity = itemQuantities.get(item.getId());
            boolean matches = matchesSearch(item);
            if (matches) matchingCount++;
            if (quantity != null && quantity > 0) ordered.add(i);
            else if (matches) matching.add(i);
        }
        Comparator<Integer> byMenu = (a, b) -> {
            MenuItem first = getSnapshots().get(a), second = getSnapshots().get(b);
            int byCategory = categoryRank(first.getCategory()) - categoryRank(second.getCategory());
            if (byCategory != 0) return byCategory;
            String firstName = first.getName() != null ? first.getName() : "";
            String secondName = second.getName() != null ? second.getName() : "";
            return firstName.compareToIgnoreCase(secondName);
        };
        ordered.sort(byMenu);
        matching.sort(byMenu);
        order.clear();
        order.addAll(ordered);
        order.addAll(matching);
        orderedCount = ordered.size();
        notifyDataSetChanged();

        // Keep the first row on screen that didn't move (the dish just added or removed did)
        for (long[] row : onScreen) {
            int position = positionOf(row[0]);
            if (position >= 0 && (position < orderedCount) == (row[2] == 1)) {
                layout.scrollToPositionWithOffset(position, (int) row[1]);
                break;
            }
        }
    }

    private int positionOf(long itemId) {
        for (int position = 0; position < order.size(); position++) {
            if (getItemId(position) == itemId) return position;
        }
        return -1;
    }

    @Override
    public void onAttachedToRecyclerView(@NonNull RecyclerView recyclerView) {
        super.onAttachedToRecyclerView(recyclerView);
        this.recyclerView = recyclerView;
        recyclerView.addOnItemTouchListener(releaseWatcher);
    }

    @Override
    public void onDetachedFromRecyclerView(@NonNull RecyclerView recyclerView) {
        super.onDetachedFromRecyclerView(recyclerView);
        recyclerView.removeOnItemTouchListener(releaseWatcher);
        this.recyclerView = null;
        touching = false;
    }

    // FirebaseUI empties the loaded menu when listening stops, so the positions in `order` are
    // stale until the menu loads again
    @Override
    public void startListening() {
        order.clear();
        orderedCount = 0;
        matchingCount = 0;
        super.startListening();
    }

    @Override
    public void stopListening() {
        super.stopListening();
        order.clear();
        orderedCount = 0;
        matchingCount = 0;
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

    /** Number of items matching the search (the dishes in this order are shown anyway). */
    public int getVisibleCount() {
        return getItemCount() > 0 ? matchingCount : 0;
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
        Integer before = itemQuantities.get(menuItemId);
        itemQuantities.put(menuItemId, quantity);
        if ((before != null && before > 0) != (quantity > 0)) {
            // Added to or gone from this order: the dish moves to the top or back to its place
            if (!touching) {
                showItems();
                return;
            }
            showItemsOnRelease = true;
        }
        for (int i = 0; i < getItemCount(); i++) {
            if (getItem(i).getId().equals(menuItemId)) {
                notifyItemChanged(i);
                break;
            }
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
            // Holding + or - keeps adding or removing
            HoldToRepeat.attach(buttonPlus);
            HoldToRepeat.attach(buttonMinus);
            // Remove the old itemView.setOnClickListener if it was here, as it's no longer used for adding items.
        }
    }
}