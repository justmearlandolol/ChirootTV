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
import java.util.Locale;

import id.my.chiroot.tv.R;
import id.my.chiroot.tv.data.Playlist;
import id.my.chiroot.tv.net.Supabase;
import id.my.chiroot.tv.util.CoverLoader;

/** Playlist tile adapter (grid). Focusable with lime ring. */
public class PlaylistAdapter extends RecyclerView.Adapter<PlaylistAdapter.VH> {

    public interface Listener {
        void onPlaylistClick(Playlist playlist);
    }

    private final List<Playlist> items = new ArrayList<>();
    private final Listener listener;
    private final int cardWidthPx; // 0 = match parent (grid cells)

    public PlaylistAdapter(Listener listener) {
        this(listener, 0);
    }

    public PlaylistAdapter(Listener listener, int cardWidthPx) {
        this.listener = listener;
        this.cardWidthPx = cardWidthPx;
        setHasStableIds(true);
    }

    public void replace(List<Playlist> playlists) {
        items.clear();
        if (playlists != null) {
            items.addAll(playlists);
        }
        notifyDataSetChanged();
    }

    @Override
    public long getItemId(int position) {
        return items.get(position).id.hashCode();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_playlist_card, parent, false);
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
        Playlist playlist = items.get(position);
        holder.name.setText(playlist.name.isEmpty() ? "—" : playlist.name);

        String by = playlist.creatorName == null || playlist.creatorName.isEmpty()
                ? "?" : playlist.creatorName;
        holder.meta.setText(String.format(Locale.US, "%1$d lagu · %2$s · %3$s",
                playlist.trackCount(), by,
                playlist.isPublic() ? "Publik" : "Privat"));

        if (playlist.coverPath != null && !playlist.coverPath.isEmpty()) {
            String path = playlist.coverPath.replaceFirst("^/+", "");
            String url = (path.startsWith("http://") || path.startsWith("https://"))
                    ? path
                    : Supabase.baseUrl() + "/storage/v1/object/public/chiroot-crate/" + path;
            CoverLoader.load(url, holder.cover);
        }
        holder.itemView.setOnClickListener(v -> {
            if (listener != null) {
                listener.onPlaylistClick(playlist);
            }
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class VH extends RecyclerView.ViewHolder {
        final ImageView cover;
        final TextView name;
        final TextView meta;

        VH(@NonNull View itemView) {
            super(itemView);
            cover = itemView.findViewById(R.id.pl_cover);
            name = itemView.findViewById(R.id.pl_name);
            meta = itemView.findViewById(R.id.pl_meta);
        }
    }
}
