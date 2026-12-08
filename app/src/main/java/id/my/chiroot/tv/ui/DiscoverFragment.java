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
import id.my.chiroot.tv.data.ChirootApi;
import id.my.chiroot.tv.data.Song;
import id.my.chiroot.tv.ui.adapters.SongAdapter;

/**
 * Discover — newest public songs as recommendations ("Rekomendasi Untuk
 * Kamu"), exactly the website Discover data source ({@code fetchPublicSongs}
 * sorted newest). Hero count reflects the real catalog size.
 */
public class DiscoverFragment extends Fragment {

    private int generation;
    private SongAdapter adapter;
    private TextView state;
    private TextView heroCount;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_discover, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        state = view.findViewById(R.id.discover_state);
        heroCount = view.findViewById(R.id.discover_hero_count);

        // Milestone D refinement: card = play now, ⋮ = options sheet.
        adapter = new SongAdapter(new SongAdapter.Listener() {
            @Override
            public void onSongPlay(Song song) {
                playNow(song);
            }

            @Override
            public void onSongMenu(Song song) {
                SongActions.show(DiscoverFragment.this, song, null, null, null,
                        adapter == null ? null : adapter.songs());
            }
        }, dp(190));
        RecyclerView row = view.findViewById(R.id.discover_row);
        row.setLayoutManager(new LinearLayoutManager(requireContext(),
                RecyclerView.HORIZONTAL, false));
        row.addItemDecoration(SpaceItemDecoration.linear(dp(14)));
        row.setAdapter(adapter);

        view.findViewById(R.id.discover_hero).setOnClickListener(v ->
                NowPlayingActivity.open(requireContext()));

        load();
    }

    /** Card ENTER — immediate playback with this row as the queue. */
    private void playNow(Song song) {
        id.my.chiroot.tv.player.MusicPlayerManager.get(requireContext())
                .play(song, adapter == null ? null : adapter.songs());
    }

    private void load() {
        final int gen = ++generation;
        state.setVisibility(View.VISIBLE);
        state.setText(R.string.discover_loading);
        AuthManager.get(requireContext()).ensureFreshToken((fresh, error) -> {
            if (gen != generation || !isAdded()) {
                return;
            }
            if (error != null && fresh != null) {
                state.setVisibility(View.VISIBLE);
                state.setText(getString(R.string.discover_error)
                        + " — " + error);
                return;
            }
            String bearer = fresh == null ? null : fresh.accessToken;
            fetchWithBearer(gen, bearer);
        });
    }

    private void fetchWithBearer(final int gen, String bearer) {
        ChirootApi.fetchPublicSongs("newest", "", 0, bearer, (rows, message) -> {
            if (gen != generation || !isAdded()) {
                return;
            }
            if (rows == null) {
                state.setVisibility(View.VISIBLE);
                state.setText(getString(R.string.discover_error)
                        + (message == null ? "" : " — " + message));
                return;
            }
            List<Song> songs = new ArrayList<>();
            for (JSONObject row : rows) {
                Song song = Song.fromJson(row);
                if (song != null) {
                    songs.add(song);
                }
            }
            adapter.replace(songs);
            // Halaman penuh = batas bawah; jumlah total tidak diambil di sini.
            heroCount.setText(String.format(Locale.US,
                    songs.size() >= ChirootApi.PAGE_SIZE ? "%1$d+ lagu publik"
                            : "%1$d lagu publik",
                    songs.size()));
            if (songs.isEmpty()) {
                state.setVisibility(View.VISIBLE);
                state.setText(R.string.discover_empty);
            } else {
                state.setVisibility(View.GONE);
            }
        });
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
