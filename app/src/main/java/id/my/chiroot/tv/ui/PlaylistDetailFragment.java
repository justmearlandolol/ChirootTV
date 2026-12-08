package id.my.chiroot.tv.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONObject;

import java.util.Locale;

import id.my.chiroot.tv.R;
import id.my.chiroot.tv.auth.AuthManager;
import id.my.chiroot.tv.auth.Session;
import id.my.chiroot.tv.data.ChirootApi;
import id.my.chiroot.tv.data.Playlist;
import id.my.chiroot.tv.ui.adapters.TrackAdapter;

/**
 * Playlist detail — embedded track list (website {@code PL_SELECT} /
 * {@code refreshPlaylistDetail}), plus owner delete.
 */
public class PlaylistDetailFragment extends Fragment {

    private static final String ARG_ID = "playlist_id";

    private int generation;
    private String playlistId;
    private Playlist current;
    private TrackAdapter adapter;
    private TextView name;
    private TextView meta;
    private TextView state;
    private TextView deleteBtn;

    public static PlaylistDetailFragment newInstance(String playlistId) {
        PlaylistDetailFragment fragment = new PlaylistDetailFragment();
        Bundle args = new Bundle();
        args.putString(ARG_ID, playlistId);
        fragment.setArguments(args);
        return fragment;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_playlist_detail, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        playlistId = getArguments() == null ? "" : getArguments().getString(ARG_ID, "");
        name = view.findViewById(R.id.pl_detail_name);
        meta = view.findViewById(R.id.pl_detail_meta);
        state = view.findViewById(R.id.pl_detail_state);
        deleteBtn = view.findViewById(R.id.pl_detail_delete);

        // Milestone D refinement: row = play now, ⋮ = options sheet.
        adapter = new TrackAdapter(new TrackAdapter.Listener() {
            @Override
            public void onTrackPlay(Playlist.Item item, int position) {
                if (item != null && item.song != null) {
                    id.my.chiroot.tv.player.MusicPlayerManager
                            .get(requireContext())
                            .play(item.song,
                                    adapter == null ? null : adapter.songs());
                }
            }

            @Override
            public void onTrackMenu(Playlist.Item item, int position) {
                if (item != null && item.song != null) {
                    SongActions.show(PlaylistDetailFragment.this, item.song,
                            item, current, PlaylistDetailFragment.this::load,
                            adapter == null ? null : adapter.songs());
                }
            }
        });
        RecyclerView tracks = view.findViewById(R.id.pl_detail_tracks);
        tracks.setLayoutManager(new LinearLayoutManager(requireContext()));
        tracks.addItemDecoration(SpaceItemDecoration.linear(
                (int) (8 * getResources().getDisplayMetrics().density + 0.5f)));
        tracks.setAdapter(adapter);

        view.findViewById(R.id.pl_detail_back).setOnClickListener(v -> {
            MainActivity host = host();
            if (host != null) {
                host.closePlaylistDetail();
            }
        });
        deleteBtn.setOnClickListener(v -> confirmDelete());

        load();
    }

    private MainActivity host() {
        return getActivity() instanceof MainActivity ? (MainActivity) getActivity() : null;
    }

    private void load() {
        final int gen = ++generation;
        state.setVisibility(View.VISIBLE);
        state.setText(R.string.playlist_detail_loading);
        AuthManager.get(requireContext()).ensureFreshToken((fresh, error) -> {
            if (gen != generation || !isAdded()) {
                return;
            }
            if (error != null && fresh != null) {
                state.setVisibility(View.VISIBLE);
                state.setText(error);
                return;
            }
            String bearer = fresh == null ? null : fresh.accessToken;
            fetchWithBearer(gen, bearer);
        });
    }

    private void fetchWithBearer(final int gen, String bearer) {
        ChirootApi.fetchPlaylistDetail(playlistId, bearer, (row, message) -> {
            if (gen != generation || !isAdded()) {
                return;
            }
            if (row == null) {
                state.setVisibility(View.VISIBLE);
                state.setText(message != null ? message
                        : getString(R.string.playlist_not_found));
                return;
            }
            current = Playlist.fromJson(row);
            if (current == null) {
                state.setVisibility(View.VISIBLE);
                state.setText(R.string.playlist_not_found);
                return;
            }
            render(current);
        });
    }

    private void render(Playlist playlist) {
        name.setText(playlist.name);
        String by = playlist.creatorName == null || playlist.creatorName.isEmpty()
                ? "?" : playlist.creatorName;
        meta.setText(String.format(Locale.US, "%1$s · %2$d lagu · %3$s",
                getString(R.string.playlist_by, by),
                playlist.trackCount(),
                playlist.isPublic() ? "Publik" : "Privat"));
        adapter.replace(playlist.items);
        if (playlist.items.isEmpty()) {
            state.setVisibility(View.VISIBLE);
            state.setText(R.string.playlist_detail_empty);
        } else {
            state.setVisibility(View.GONE);
        }
        Session session = AuthManager.get(requireContext()).current();
        boolean owner = session != null && session.userId.equals(playlist.ownerId);
        deleteBtn.setVisibility(owner ? View.VISIBLE : View.GONE);
    }

    private void confirmDelete() {
        Session session = AuthManager.get(requireContext()).current();
        if (session == null || current == null) {
            return;
        }
        new android.app.AlertDialog.Builder(requireContext())
                .setTitle(R.string.playlist_delete)
                .setMessage(current.name)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.playlist_delete, (d, w) ->
                        ChirootApi.deletePlaylist(current.id, session.userId,
                                session.accessToken, (ok, message) -> {
                                    if (!isAdded()) {
                                        return;
                                    }
                                    if (ok) {
                                        Toast.makeText(requireContext(),
                                                R.string.playlist_deleted,
                                                Toast.LENGTH_SHORT).show();
                                        closeToMine();
                                    } else {
                                        Toast.makeText(requireContext(),
                                                message == null ? "Gagal" : message,
                                                Toast.LENGTH_LONG).show();
                                    }
                                }))
                .show();
    }

    private void closeToMine() {
        MainActivity host = host();
        if (host != null) {
            host.closePlaylistDetail();
            host.selectPlaylistsMine();
        }
    }
}
