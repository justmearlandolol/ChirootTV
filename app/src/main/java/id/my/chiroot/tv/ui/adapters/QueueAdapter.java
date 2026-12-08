package id.my.chiroot.tv.ui.adapters;

import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import id.my.chiroot.tv.R;
import id.my.chiroot.tv.player.QueueEntry;
import id.my.chiroot.tv.util.CoverLoader;

/**
 * Milestone E queue-screen rows: UPCOMING entries only (the current track
 * renders as the Now Playing header, so it can never be removed or
 * reordered by accident). Identity = stable {@link QueueEntry#entryId} —
 * duplicates are first-class.
 */
public class QueueAdapter extends RecyclerView.Adapter<QueueAdapter.Holder> {

    public interface Listener {
        /** Row gained D-pad focus. */
        void onRowFocus(String entryId);

        /** ENTER on a row — play this slot now. */
        void onRowPlay(String entryId);

        /** Reorder mode consumed UP/DOWN on this row. */
        void onRowMove(String entryId, int delta);

        /** Reorder mode consumed ENTER on this row. */
        void onRowConfirm(String entryId);

        /** LEFT on a focused row (normal mode) → jump to the action rail. */
        void onRowLeft();
    }

    private final List<QueueEntry> items = new ArrayList<>();
    /** Global queue index of the first upcoming row (current + 1). */
    private int globalStart;
    private String reorderEntryId;
    private boolean reorderMode;
    private final Listener listener;

    public QueueAdapter(Listener listener) {
        this.listener = listener;
        setHasStableIds(true);
    }

    public void submit(List<QueueEntry> upcoming, int globalStart,
                       boolean reorderMode, String reorderEntryId) {
        items.clear();
        if (upcoming != null) {
            items.addAll(upcoming);
        }
        this.globalStart = globalStart;
        this.reorderMode = reorderMode;
        this.reorderEntryId = reorderEntryId;
        notifyDataSetChanged();
    }

    public String entryIdAt(int position) {
        return position >= 0 && position < items.size()
                ? items.get(position).entryId : null;
    }

    public int positionOf(String entryId) {
        if (entryId == null) {
            return -1;
        }
        for (int i = 0; i < items.size(); i++) {
            QueueEntry e = items.get(i);
            if (e != null && entryId.equals(e.entryId)) {
                return i;
            }
        }
        return -1;
    }

    @Override
    public long getItemId(int position) {
        QueueEntry e = items.get(position);
        return e == null || e.entryId == null
                ? position : e.entryId.hashCode();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_queue_row, parent, false);
        return new Holder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder h, int position) {
        QueueEntry e = items.get(position);
        if (e == null || e.song == null) {
            return;
        }
        h.index.setText(String.valueOf(globalStart + position + 1));
        h.title.setText(e.song.title);
        h.artist.setText(e.song.artist == null ? "" : e.song.artist);
        String art = e.song.coverUrl(
                id.my.chiroot.tv.net.Supabase.baseUrl());
        if (art != null) {
            CoverLoader.load(art, h.art);
        } else {
            h.art.setImageResource(R.mipmap.ic_launcher);
        }

        boolean moving = reorderMode
                && e.entryId.equals(reorderEntryId);
        h.itemView.setSelected(moving);
        // nav_item's selected state is a solid lime pill — switch text to
        // the dark background colour so it stays readable while selected.
        int titleColor = h.itemView.getContext().getColor(
                moving ? R.color.bg : R.color.text_primary);
        int metaColor = h.itemView.getContext().getColor(
                moving ? R.color.bg : R.color.text_secondary);
        h.title.setTextColor(titleColor);
        h.artist.setTextColor(metaColor);
        h.index.setTextColor(metaColor);
        h.badge.setVisibility(moving ? View.VISIBLE : View.GONE);

        h.itemView.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus && listener != null) {
                listener.onRowFocus(e.entryId);
            }
        });
        h.itemView.setOnClickListener(v -> {
            if (listener != null) {
                listener.onRowPlay(e.entryId);
            }
        });
        h.itemView.setOnKeyListener((v, keyCode, event) -> {
            if (listener == null || event.getAction() != KeyEvent.ACTION_DOWN) {
                return false;
            }
            if (!reorderMode) {
                if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT
                        && listener != null) {
                    listener.onRowLeft();
                    return true;
                }
                return false; // normal navigation (geometry handles UP/DOWN)
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                listener.onRowMove(e.entryId, -1);
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                listener.onRowMove(e.entryId, +1);
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER
                    || keyCode == KeyEvent.KEYCODE_ENTER) {
                listener.onRowConfirm(e.entryId);
                return true;
            }
            return false;
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    /** Scroll + focus the row holding {@code entryId} (focus restoration). */
    public void requestFocusOn(RecyclerView rv, String entryId) {
        int p = positionOf(entryId);
        if (p < 0 || rv == null) {
            return;
        }
        rv.scrollToPosition(p);
        // A notify-driven rebuild re-creates holders on the next layout
        // pass; rv.post can run BEFORE that pass, in which case the holder
        // is null and focus would be dropped. Retry once after layout.
        rv.post(() -> {
            RecyclerView.ViewHolder vh = rv.findViewHolderForAdapterPosition(p);
            if (vh != null) {
                vh.itemView.requestFocus();
                return;
            }
            rv.postDelayed(() -> {
                RecyclerView.ViewHolder vh2 =
                        rv.findViewHolderForAdapterPosition(p);
                if (vh2 != null) {
                    vh2.itemView.requestFocus();
                } else {
                    rv.requestFocus();
                }
            }, 120);
        });
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final TextView index;
        final ImageView art;
        final TextView title;
        final TextView artist;
        final TextView badge;

        Holder(@NonNull View itemView) {
            super(itemView);
            index = itemView.findViewById(R.id.queue_row_index);
            art = itemView.findViewById(R.id.queue_row_art);
            title = itemView.findViewById(R.id.queue_row_title);
            artist = itemView.findViewById(R.id.queue_row_artist);
            badge = itemView.findViewById(R.id.queue_row_badge);
        }
    }
}
