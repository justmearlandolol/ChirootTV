package id.my.chiroot.tv.ui.adapters;

import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import id.my.chiroot.tv.R;
import id.my.chiroot.tv.data.Playlist;
import id.my.chiroot.tv.data.Song;

/**
 * Track rows inside playlist detail — two independent D-pad targets:
 * row root = play immediately, ⋮ = existing options sheet. LEFT keeps the
 * default (rail) behavior; RIGHT toggles row ↔ ⋮; UP/DOWN walk rows.
 */
public class TrackAdapter extends RecyclerView.Adapter<TrackAdapter.VH> {

    public interface Listener {
        /** Row ENTER — immediate playback of the row's song. */
        void onTrackPlay(Playlist.Item item, int position);

        /** Overflow ⋮ ENTER — open the existing song options sheet. */
        void onTrackMenu(Playlist.Item item, int position);
    }

    private final List<Playlist.Item> items = new ArrayList<>();
    private final Listener listener;

    public TrackAdapter(Listener listener) {
        this.listener = listener;
        setHasStableIds(true);
    }

    public void replace(List<Playlist.Item> tracks) {
        items.clear();
        if (tracks != null) {
            items.addAll(tracks);
        }
        notifyDataSetChanged();
    }

    /** Underlying songs in display order (player queue context). */
    public List<Song> songs() {
        List<Song> out = new ArrayList<>();
        for (Playlist.Item item : items) {
            if (item != null && item.song != null) {
                out.add(item.song);
            }
        }
        return out;
    }

    @Override
    public long getItemId(int position) {
        Playlist.Item item = items.get(position);
        // E.1 Bug 2: an old/malformed response without playlist_items.id
        // must not make every row return 0 (RecyclerView stable-ID
        // collision). The normal path is the entry UUID selected by
        // PL_SELECT; the fallback is display identity only, never a DB id
        // and never used for DELETE.
        if (item != null && item.id != null && !item.id.isEmpty()) {
            return item.id.hashCode();
        }
        String songId = item == null || item.songId == null ? "" : item.songId;
        String addedAt = item == null || item.addedAt == null ? "" : item.addedAt;
        long playlistPosition = item == null ? position : item.position;
        return ("unidentified:" + songId + ':' + addedAt + ':' + playlistPosition)
                .hashCode();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_track_row, parent, false);
        return new VH(view);
    }

    @Override
    public void onBindViewHolder(@NonNull VH holder, int position) {
        Playlist.Item item = items.get(position);
        holder.index.setText(String.format(Locale.US, "%d", position + 1));
        if (item.song != null) {
            holder.title.setText(item.song.title.isEmpty() ? "—" : item.song.title);
            String sub = item.song.artist != null && !item.song.artist.isEmpty()
                    ? item.song.artist : item.song.ownerName;
            holder.artist.setText(sub);
            String duration = item.song.durationLabel();
            holder.duration.setVisibility(duration.isEmpty() ? View.GONE : View.VISIBLE);
            holder.duration.setText(duration);
        } else {
            holder.title.setText("—");
            holder.artist.setText("");
            holder.duration.setVisibility(View.GONE);
        }

        // Target A: the whole row = play immediately.
        holder.itemView.setOnClickListener(v -> {
            if (listener != null) {
                listener.onTrackPlay(item, position);
            }
        });
        // Target B: ⋮ = existing options sheet (never starts playback).
        holder.dot.setOnClickListener(v -> {
            if (listener != null) {
                listener.onTrackMenu(item, position);
            }
        });

        holder.itemView.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) {
                return false;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                return holder.dot.requestFocus();
            }
            return false;
        });
        holder.dot.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) {
                return false;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                return holder.itemView.requestFocus();
            }
            return false;
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class VH extends RecyclerView.ViewHolder {
        final TextView index;
        final TextView title;
        final TextView artist;
        final TextView duration;
        final ImageButton dot;

        VH(@NonNull View itemView) {
            super(itemView);
            index = itemView.findViewById(R.id.track_index);
            title = itemView.findViewById(R.id.track_title);
            artist = itemView.findViewById(R.id.track_artist);
            duration = itemView.findViewById(R.id.track_duration);
            dot = itemView.findViewById(R.id.track_menu_dot);
        }
    }
}
