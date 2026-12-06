package id.my.chiroot.tv.ui.adapters;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import id.my.chiroot.tv.R;
import id.my.chiroot.tv.data.Playlist;
import id.my.chiroot.tv.data.Song;

/** Track rows inside playlist detail. Focusable. */
public class TrackAdapter extends RecyclerView.Adapter<TrackAdapter.VH> {

    public interface Listener {
        void onTrackClick(Playlist.Item item, int position);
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
        return items.get(position).id.hashCode();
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
        holder.itemView.setOnClickListener(v -> {
            if (listener != null) {
                listener.onTrackClick(item, position);
            }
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

        VH(@NonNull View itemView) {
            super(itemView);
            index = itemView.findViewById(R.id.track_index);
            title = itemView.findViewById(R.id.track_title);
            artist = itemView.findViewById(R.id.track_artist);
            duration = itemView.findViewById(R.id.track_duration);
        }
    }
}
