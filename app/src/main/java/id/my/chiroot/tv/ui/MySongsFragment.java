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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import id.my.chiroot.tv.R;
import id.my.chiroot.tv.auth.AuthManager;
import id.my.chiroot.tv.auth.Session;
import id.my.chiroot.tv.data.ChirootApi;
import id.my.chiroot.tv.data.Playlist;
import id.my.chiroot.tv.data.Song;
import id.my.chiroot.tv.ui.adapters.PlaylistAdapter;

/**
 * My Songs — account collection (website parity): real Liked count, real
 * Uploads count, and the "Playlist Kamu" strip. Guests get the website's
 * honest "My Songs butuh akun" state with a sign-in action.
 */
public class MySongsFragment extends Fragment {

    private int generation;
    private int pending;
    private int likedCount;
    private int uploadsCount;

    private View stats;
    private View playlistHeader;
    private TextView likedCountView;
    private TextView uploadsCountView;
    private TextView state;
    private TextView stateAction;
    private RecyclerView playlistsRow;
    private PlaylistAdapter playlistAdapter;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_my_songs, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        stats = view.findViewById(R.id.mysongs_stats);
        playlistHeader = view.findViewById(R.id.mysongs_playlist_header);
        likedCountView = view.findViewById(R.id.mysongs_liked_count);
        uploadsCountView = view.findViewById(R.id.mysongs_uploads_count);
        state = view.findViewById(R.id.mysongs_state);
        stateAction = view.findViewById(R.id.mysongs_state_action);
        playlistsRow = view.findViewById(R.id.mysongs_playlists);

        playlistAdapter = new PlaylistAdapter(playlist -> {
            MainActivity host = host();
            if (host != null) {
                host.openPlaylistDetail(playlist.id);
            }
        }, Math.round(200 * getResources().getDisplayMetrics().density));
        playlistsRow.setLayoutManager(new LinearLayoutManager(requireContext(),
                RecyclerView.HORIZONTAL, false));
        playlistsRow.addItemDecoration(SpaceItemDecoration.linear(
                (int) (14 * getResources().getDisplayMetrics().density + 0.5f)));
        playlistsRow.setAdapter(playlistAdapter);

        view.findViewById(R.id.mysongs_liked_card).setOnClickListener(v -> {
            MainActivity host = host();
            if (host != null) {
                host.openSongsMode(SongsFragment.MODE_LIKED);
            }
        });
        view.findViewById(R.id.mysongs_uploads_card).setOnClickListener(v -> {
            MainActivity host = host();
            if (host != null) {
                host.openSongsMode(SongsFragment.MODE_UPLOADS);
            }
        });
        view.findViewById(R.id.mysongs_see_all).setOnClickListener(v -> {
            MainActivity host = host();
            if (host != null) {
                host.selectPlaylistsMine();
            }
        });
        stateAction.setOnClickListener(v -> {
            MainActivity host = host();
            if (host != null) {
                host.goLogin();
            }
        });

        AuthManager.get(requireContext()).ensureFreshToken((fresh, error) -> {
            if (!isAdded()) {
                return;
            }
            if (error != null && fresh != null) {
                stats.setVisibility(View.GONE);
                playlistHeader.setVisibility(View.GONE);
                playlistsRow.setVisibility(View.GONE);
                stateAction.setVisibility(View.VISIBLE);
                state.setVisibility(View.VISIBLE);
                state.setText(error);
                return;
            }
            if (fresh == null) {
                // Website refreshSongs() parity: My Songs requires an account.
                stats.setVisibility(View.GONE);
                playlistHeader.setVisibility(View.GONE);
                playlistsRow.setVisibility(View.GONE);
                stateAction.setVisibility(View.VISIBLE);
                state.setVisibility(View.VISIBLE);
                state.setText(R.string.mysongs_need_account);
                return;
            }
            load(fresh);
        });
    }

    private MainActivity host() {
        return getActivity() instanceof MainActivity ? (MainActivity) getActivity() : null;
    }

    private void load(Session session) {
        final int gen = ++generation;
        pending = 3;
        likedCount = 0;
        uploadsCount = 0;
        state.setVisibility(View.VISIBLE);
        state.setText(R.string.mysongs_loading);
        String bearer = session.accessToken;

        ChirootApi.fetchLikedSongs(session.userId, bearer, (rows, message) -> {
            if (gen != generation || !isAdded()) {
                return;
            }
            if (rows != null) {
                likedCount = rows.size();
            }
            done(gen);
        });
        ChirootApi.fetchMySongs(session.userId, bearer, (rows, message) -> {
            if (gen != generation || !isAdded()) {
                return;
            }
            if (rows != null) {
                uploadsCount = rows.size();
            }
            done(gen);
        });
        ChirootApi.fetchMyPlaylists(session.userId, bearer, (rows, message) -> {
            if (gen != generation || !isAdded()) {
                return;
            }
            List<Playlist> playlists = new ArrayList<>();
            if (rows != null) {
                for (JSONObject row : rows) {
                    Playlist playlist = Playlist.fromJson(row);
                    if (playlist != null) {
                        playlists.add(playlist);
                    }
                }
            }
            playlistAdapter.replace(playlists);
            done(gen);
        });
    }

    private void done(int gen) {
        if (gen != generation) {
            return;
        }
        pending--;
        if (pending > 0) {
            return;
        }
        likedCountView.setText(getString(R.string.count_songs, likedCount));
        uploadsCountView.setText(getString(R.string.count_songs, uploadsCount));
        stats.setVisibility(View.VISIBLE);
        playlistHeader.setVisibility(View.VISIBLE);
        playlistsRow.setVisibility(View.VISIBLE);
        state.setVisibility(View.GONE);
        stateAction.setVisibility(View.GONE);
    }

    /** Unused but keeps Song import parity for future liked-song rendering. */
    @SuppressWarnings("unused")
    private static Song firstSong(List<Song> songs) {
        return songs == null || songs.isEmpty() ? null : songs.get(0);
    }

    @SuppressWarnings("unused")
    private static String countLabel(int n) {
        return String.format(Locale.US, "%d lagu", n);
    }
}
