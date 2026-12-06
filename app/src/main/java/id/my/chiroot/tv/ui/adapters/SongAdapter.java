package id.my.chiroot.tv.ui.adapters;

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
import id.my.chiroot.tv.data.Song;
import id.my.chiroot.tv.net.Supabase;
import id.my.chiroot.tv.util.CoverLoader;

/**
 * Song tile adapter used by the Songs grid, Discover row, and liked list.
 * Cards are D-pad focusable with a visible lime ring (item_card selector).
 */
public class SongAdapter extends RecyclerView.Adapter<SongAdapter.VH> {

    public interface Listener {
        void onSongClick(Song song);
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
        holder.itemView.setOnClickListener(v -> {
            if (listener != null) {
                listener.onSongClick(song);
            }
        });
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

        VH(@NonNull View itemView) {
            super(itemView);
            cover = itemView.findViewById(R.id.song_cover);
            title = itemView.findViewById(R.id.song_title);
            artist = itemView.findViewById(R.id.song_artist);
            duration = itemView.findViewById(R.id.song_duration);
        }
    }
}
