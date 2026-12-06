package id.my.chiroot.tv.ui.adapters;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import id.my.chiroot.tv.R;
import id.my.chiroot.tv.data.Song;

/** Queue rows for the Now Playing side panel (D-pad focusable rows). */
public class QueueAdapter extends RecyclerView.Adapter<QueueAdapter.Holder> {

    public interface Listener {
        void onQueueItemClick(int position, Song song);
    }

    private final List<Song> items = new ArrayList<>();
    private int currentIndex = -1;
    private final Listener listener;

    public QueueAdapter(Listener listener) {
        this.listener = listener;
        setHasStableIds(true);
    }

    public void submit(List<Song> queue, int currentIndex) {
        items.clear();
        if (queue != null) {
            items.addAll(queue);
        }
        this.currentIndex = currentIndex;
        notifyDataSetChanged();
    }

    @Override
    public long getItemId(int position) {
        Song s = items.get(position);
        return s == null || s.id == null ? position : s.id.hashCode();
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
        Song s = items.get(position);
        if (s == null) {
            return;
        }
        h.title.setText(s.title);
        h.meta.setText(position == currentIndex
                ? h.itemView.getContext().getString(R.string.np_state_playing)
                : (s.artist == null ? "" : s.artist));
        h.itemView.setSelected(position == currentIndex);
        h.itemView.setOnClickListener(v -> {
            if (listener != null) {
                listener.onQueueItemClick(position, s);
            }
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final TextView title;
        final TextView meta;

        Holder(@NonNull View itemView) {
            super(itemView);
            title = itemView.findViewById(R.id.queue_row_title);
            meta = itemView.findViewById(R.id.queue_row_meta);
        }
    }
}
