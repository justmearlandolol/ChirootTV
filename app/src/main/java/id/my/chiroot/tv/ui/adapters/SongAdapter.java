package id.my.chiroot.tv.ui.adapters;

import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import id.my.chiroot.tv.R;
import id.my.chiroot.tv.data.Song;
import id.my.chiroot.tv.net.Supabase;
import id.my.chiroot.tv.util.CoverLoader;

/**
 * Song tile adapter used by the Songs grid (all modes incl. My Songs liked /
 * uploads), the Discover row, and other catalog lists.
 *
 * <p>Milestone D refinement — two independent D-pad targets per card:</p>
 * <ul>
 *   <li>card root — ENTER plays the song immediately (no popup);</li>
 *   <li>{@code song_menu_dot} (⋮) — ENTER opens the existing options sheet.</li>
 * </ul>
 * Focus chain inside the grid: card(p) →RIGHT→ dot(p) →RIGHT→ card(p+1),
 * and back LEFT; UP/DOWN keep the natural geometric row movement.
 */
public class SongAdapter extends RecyclerView.Adapter<SongAdapter.VH> {

    public interface Listener {
        /** Card ENTER — immediate playback of {@code song}. */
        void onSongPlay(Song song);

        /** Overflow ⋮ ENTER — open the existing song options sheet. */
        void onSongMenu(Song song);
    }

    private final List<Song> items = new ArrayList<>();
    private final Listener listener;
    private final int cardWidthPx; // 0 = match parent (grid)

    public SongAdapter(Listener listener, int cardWidthPx) {
        this.listener = listener;
        this.cardWidthPx = cardWidthPx;
        setHasStableIds(true);
    }

    public void replace(List<Song> songs) {
        items.clear();
        if (songs != null) {
            items.addAll(songs);
        }
        notifyDataSetChanged();
    }

    /** Snapshot of the currently displayed songs (player queue context). */
    public java.util.List<Song> songs() {
        return new java.util.ArrayList<>(items);
    }

    public void append(List<Song> songs) {
        if (songs == null || songs.isEmpty()) {
            return;
        }
        int start = items.size();
        items.addAll(songs);
        notifyItemRangeInserted(start, songs.size());
    }

    public int size() {
        return items.size();
    }

    @Override
    public long getItemId(int position) {
        return items.get(position).id.hashCode();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_song_card, parent, false);
        if (cardWidthPx > 0) {
            RecyclerView.LayoutParams lp =
                    (RecyclerView.LayoutParams) view.getLayoutParams();
            lp.width = cardWidthPx;
            view.setLayoutParams(lp);
        }
        return new VH(view);
    }

    @Override
    public void onBindViewHolder(@NonNull VH holder, int position) {
        Song song = items.get(position);
        holder.title.setText(song.title.isEmpty() ? "—" : song.title);
        String sub = song.artist != null && !song.artist.isEmpty()
                ? song.artist : song.ownerName;
        holder.artist.setText(sub);
        String duration = song.durationLabel();
        holder.duration.setVisibility(duration.isEmpty() ? View.GONE : View.VISIBLE);
        holder.duration.setText(duration);

        String url = song.coverUrl(Supabase.baseUrl());
        if (url != null) {
            CoverLoader.load(url, holder.cover);
        }

        // Target A: the whole card = play immediately.
        holder.itemView.setOnClickListener(v -> {
            if (listener != null) {
                listener.onSongPlay(song);
            }
        });
        // Target B: ⋮ = existing options sheet (never starts playback).
        holder.dot.setOnClickListener(v -> {
            if (listener != null) {
                listener.onSongMenu(song);
            }
        });

        // Deterministic LEFT/RIGHT chain (geometry alone is ambiguous when
        // the ⋮ sits inside the card bounds).
        holder.itemView.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) {
                return false;
            }
            int pos = holder.getBindingAdapterPosition();
            if (pos == RecyclerView.NO_POSITION) {
                return false;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                // card(p) → its own ⋮
                return holder.dot.requestFocus();
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && pos > 0) {
                // card(p) → previous card's ⋮ (pos 0 keeps default → rail)
                VH prev = findVH(v, pos - 1);
                return prev != null && prev.dot.requestFocus();
            }
            return false;
        });
        holder.dot.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) {
                return false;
            }
            int pos = holder.getBindingAdapterPosition();
            if (pos == RecyclerView.NO_POSITION) {
                return false;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                // ⋮(p) → its own card
                return holder.itemView.requestFocus();
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                // ⋮(p) → next card (end of list keeps default)
                VH next = findVH(v, pos + 1);
                return next != null && next.itemView.requestFocus();
            }
            return false;
        });
    }

    /** Walk up from any child view to the RecyclerView, then find a holder. */
    private static VH findVH(View from, int position) {
        View p = from;
        while (p != null && !(p instanceof RecyclerView)) {
            View parent = p.getParent() instanceof View
                    ? (View) p.getParent() : null;
            p = parent;
        }
        if (!(p instanceof RecyclerView)) {
            return null;
        }
        RecyclerView.ViewHolder h =
                ((RecyclerView) p).findViewHolderForAdapterPosition(position);
        return h instanceof VH ? (VH) h : null;
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class VH extends RecyclerView.ViewHolder {
        final ImageView cover;
        final TextView title;
        final TextView artist;
        final TextView duration;
        final ImageButton dot;

        VH(@NonNull View itemView) {
            super(itemView);
            cover = itemView.findViewById(R.id.song_cover);
            title = itemView.findViewById(R.id.song_title);
            artist = itemView.findViewById(R.id.song_artist);
            duration = itemView.findViewById(R.id.song_duration);
            dot = itemView.findViewById(R.id.song_menu_dot);
        }
    }
}
