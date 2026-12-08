package id.my.chiroot.tv.ui;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

import id.my.chiroot.tv.R;
import id.my.chiroot.tv.auth.AuthManager;
import id.my.chiroot.tv.auth.Session;
import id.my.chiroot.tv.data.ChirootApi;
import id.my.chiroot.tv.data.Song;
import id.my.chiroot.tv.ui.adapters.SongAdapter;

/**
 * Songs — three modes (website parity):
 * <ul>
 *   <li>{@code all} — the full public catalog ("Semua lagu di Chiroot"):
 *       visibility=public, search title/owner_name, sort, pages of 24.</li>
 *   <li>{@code liked} — the signed-in user's Liked Songs (song_likes join).</li>
 *   <li>{@code uploads} — the signed-in user's uploads (owner_id query).</li>
 * </ul>
 * Modes {@code liked}/{@code uploads} show a Kembali button back to My Songs.
 */
public class SongsFragment extends Fragment {

    public static final String MODE_ALL = "all";
    public static final String MODE_LIKED = "liked";
    public static final String MODE_UPLOADS = "uploads";

    private static final String ARG_MODE = "mode";
    private static final String[] SORTS = {"newest", "oldest", "title"};
    private static final int[] SORT_LABELS = {
            R.string.sort_newest, R.string.sort_oldest, R.string.sort_title};

    private final Handler handler = new Handler(Looper.getMainLooper());
    private String mode = MODE_ALL;
    private String sort = "newest";
    private String search = "";
    private int offset;
    private boolean loading;
    private int generation;

    private SongAdapter adapter;
    private TextView state;
    private TextView loadMore;
    private TextView sortBtn;
    private EditText searchInput;
    private View searchRow;

    public static SongsFragment newInstance(String mode) {
        SongsFragment fragment = new SongsFragment();
        Bundle args = new Bundle();
        args.putString(ARG_MODE, mode);
        fragment.setArguments(args);
        return fragment;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_songs, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        if (getArguments() != null) {
            mode = getArguments().getString(ARG_MODE, MODE_ALL);
        }
        state = view.findViewById(R.id.songs_state);
        loadMore = view.findViewById(R.id.songs_load_more);
        sortBtn = view.findViewById(R.id.songs_sort_btn);
        searchRow = view.findViewById(R.id.songs_search_row);
        searchInput = view.findViewById(R.id.songs_search_input);

        // 0 = match_parent: cards fill each grid cell; SpaceItemDecoration
        // provides consistent 14dp gaps (owner: 12–16dp, keep it dense).
        // Milestone D refinement: card = play now, ⋮ = options sheet.
        adapter = new SongAdapter(new SongAdapter.Listener() {
            @Override
            public void onSongPlay(Song song) {
                playNow(song);
            }

            @Override
            public void onSongMenu(Song song) {
                SongActions.show(SongsFragment.this, song, null, null, null,
                        adapter == null ? null : adapter.songs());
            }
        }, 0);
        RecyclerView grid = view.findViewById(R.id.songs_grid);
        grid.setLayoutManager(new GridLayoutManager(requireContext(), 4));
        grid.addItemDecoration(SpaceItemDecoration.grid(dp(14), 4));
        grid.setAdapter(adapter);

        view.findViewById(R.id.songs_search_btn).setOnClickListener(v -> openSearch());
        view.findViewById(R.id.songs_search_close).setOnClickListener(v -> closeSearch());
        sortBtn.setOnClickListener(v -> cycleSort());
        loadMore.setOnClickListener(v -> load(false));

        if (!MODE_ALL.equals(mode)) {
            // Liked / Uploads: fixed list, no sort/search/paging.
            TextView title = view.findViewById(R.id.songs_title);
            TextView sub = view.findViewById(R.id.songs_sub);
            title.setText(MODE_LIKED.equals(mode)
                    ? R.string.liked_title : R.string.uploads_title);
            sub.setText(MODE_LIKED.equals(mode)
                    ? R.string.liked_sub : R.string.uploads_sub);
            view.findViewById(R.id.songs_back).setVisibility(View.VISIBLE);
            view.findViewById(R.id.songs_back)
                    .setOnClickListener(v -> getParentFragmentManager().popBackStack());
            view.findViewById(R.id.songs_search_btn).setVisibility(View.GONE);
            sortBtn.setVisibility(View.GONE);
            loadMore.setVisibility(View.GONE);
        }

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                handler.removeCallbacksAndMessages(null);
                handler.postDelayed(() -> {
                    String q = s.toString().trim();
                    if (!q.equals(search)) {
                        search = q;
                        load(true);
                    }
                }, 350); // website debounce
            }
        });

        load(true);
    }

    /** Card ENTER — immediate playback with this list as the queue. */
    private void playNow(Song song) {
        id.my.chiroot.tv.player.MusicPlayerManager.get(requireContext())
                .play(song, adapter == null ? null : adapter.songs());
    }

    private void openSearch() {
        searchRow.setVisibility(View.VISIBLE);
        searchInput.requestFocus();
    }

    private void closeSearch() {
        searchRow.setVisibility(View.GONE);
        searchInput.setText("");
        View btn = requireView().findViewById(R.id.songs_search_btn);
        if (btn != null) {
            btn.requestFocus();
        }
    }

    private void cycleSort() {
        int idx = 0;
        for (int i = 0; i < SORTS.length; i++) {
            if (SORTS[i].equals(sort)) {
                idx = (i + 1) % SORTS.length;
                break;
            }
        }
        sort = SORTS[idx];
        sortBtn.setText(SORT_LABELS[idx]);
        load(true);
    }

    private void load(final boolean reset) {
        if (loading) {
            return;
        }
        if (reset) {
            offset = 0;
        }
        loading = true;
        final int gen = ++generation;
        if (adapter.size() == 0) {
            state.setVisibility(View.VISIBLE);
            state.setText(R.string.songs_loading);
        }
        // Proactive freshness: never issue an authenticated request with a
        // token that is about to expire (long-session Expired JWT fix).
        // Guests complete immediately with no network call.
        AuthManager.get(requireContext()).ensureFreshToken((fresh, error) -> {
            if (gen != generation || !isAdded()) {
                return;
            }
            if (error != null && fresh != null) {
                // Refresh failed (offline/5xx) — do not send the stale token.
                loading = false;
                state.setVisibility(View.VISIBLE);
                state.setText(getString(R.string.songs_error)
                        + " — " + error);
                return;
            }
            loadWithSession(reset, gen, fresh);
        });
    }

    private void loadWithSession(final boolean reset, final int gen,
                                 final Session session) {
        if (!MODE_ALL.equals(mode)) {
            if (session == null) {
                loading = false;
                state.setVisibility(View.VISIBLE);
                state.setText(R.string.mysongs_need_account);
                return;
            }
            ChirootApi.ListCallback rowsCb = (rows, message) -> {
                if (gen != generation || !isAdded()) {
                    return;
                }
                loading = false;
                if (rows == null) {
                    state.setVisibility(View.VISIBLE);
                    state.setText(getString(R.string.songs_error)
                            + (message == null ? "" : " — " + message));
                    return;
                }
                List<Song> songs = new ArrayList<>();
                for (JSONObject row : rows) {
                    JSONObject source = row;
                    if (MODE_LIKED.equals(mode)) {
                        // song_likes join: {added_at, songs:{…}}
                        source = row.optJSONObject("songs");
                    }
                    if (source == null) {
                        continue;
                    }
                    Song song = Song.fromJson(source);
                    if (song != null) {
                        songs.add(song);
                    }
                }
                adapter.replace(songs);
                state.setVisibility(songs.isEmpty() ? View.VISIBLE : View.GONE);
                if (songs.isEmpty()) {
                    state.setText(MODE_LIKED.equals(mode)
                            ? R.string.liked_empty : R.string.uploads_empty);
                }
                loadMore.setVisibility(View.GONE);
            };
            if (MODE_LIKED.equals(mode)) {
                ChirootApi.fetchLikedSongs(session.userId, session.accessToken, rowsCb);
            } else {
                ChirootApi.fetchMySongs(session.userId, session.accessToken, rowsCb);
            }
            return;
        }

        String bearer = session == null ? null : session.accessToken;
        ChirootApi.fetchPublicSongs(sort, search, offset, bearer, (rows, message) -> {
            if (gen != generation || !isAdded()) {
                return;
            }
            loading = false;
            if (rows == null) {
                if (adapter.size() == 0) {
                    state.setVisibility(View.VISIBLE);
                    state.setText(getString(R.string.songs_error)
                            + (message == null ? "" : " — " + message));
                }
                return;
            }
            List<Song> songs = new ArrayList<>();
            for (JSONObject row : rows) {
                Song song = Song.fromJson(row);
                if (song != null) {
                    songs.add(song);
                }
            }
            if (reset) {
                adapter.replace(songs);
            } else {
                adapter.append(songs);
            }
            offset += songs.size();
            state.setVisibility(adapter.size() == 0 ? View.VISIBLE : View.GONE);
            if (adapter.size() == 0) {
                state.setText(R.string.songs_empty);
            }
            // website: show "more" only while full pages come back
            loadMore.setVisibility(songs.size() >= ChirootApi.PAGE_SIZE
                    || (reset && songs.size() >= ChirootApi.PAGE_SIZE)
                    ? View.VISIBLE : View.GONE);
            if (!reset && songs.size() < ChirootApi.PAGE_SIZE) {
                loadMore.setVisibility(View.GONE);
            }
        });
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
