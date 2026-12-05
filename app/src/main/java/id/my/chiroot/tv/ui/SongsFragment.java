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
import android.widget.Toast;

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
import id.my.chiroot.tv.data.ChirootApi;
import id.my.chiroot.tv.data.Song;
import id.my.chiroot.tv.ui.adapters.SongAdapter;

/**
 * Songs — the full public catalog ("Semua lagu di Chiroot"). Same query as
 * the website's {@code fetchPublicSongs}: visibility=public, search across
 * title/owner_name, sort newest/oldest/title, pages of 24 with load-more.
 */
public class SongsFragment extends Fragment {

    private static final String[] SORTS = {"newest", "oldest", "title"};
    private static final int[] SORT_LABELS = {
            R.string.sort_newest, R.string.sort_oldest, R.string.sort_title};

    private final Handler handler = new Handler(Looper.getMainLooper());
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

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_songs, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        state = view.findViewById(R.id.songs_state);
        loadMore = view.findViewById(R.id.songs_load_more);
        sortBtn = view.findViewById(R.id.songs_sort_btn);
        searchRow = view.findViewById(R.id.songs_search_row);
        searchInput = view.findViewById(R.id.songs_search_input);

        adapter = new SongAdapter(this::onSongClick, dp(196));
        RecyclerView grid = view.findViewById(R.id.songs_grid);
        grid.setLayoutManager(new GridLayoutManager(requireContext(), 4));
        grid.setAdapter(adapter);

        view.findViewById(R.id.songs_search_btn).setOnClickListener(v -> openSearch());
        view.findViewById(R.id.songs_search_close).setOnClickListener(v -> closeSearch());
        sortBtn.setOnClickListener(v -> cycleSort());
        loadMore.setOnClickListener(v -> load(false));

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

    private void onSongClick(Song song) {
        Toast.makeText(requireContext(), R.string.playback_coming_soon,
                Toast.LENGTH_SHORT).show();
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

    private String bearer() {
        AuthManager auth = AuthManager.get(requireContext());
        return auth.current() == null ? null : auth.current().accessToken;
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
        ChirootApi.fetchPublicSongs(sort, search, offset, bearer(), (rows, message) -> {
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
