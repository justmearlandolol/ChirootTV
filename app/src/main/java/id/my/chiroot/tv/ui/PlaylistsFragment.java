package id.my.chiroot.tv.ui;

import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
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
import id.my.chiroot.tv.auth.Session;
import id.my.chiroot.tv.data.ChirootApi;
import id.my.chiroot.tv.data.Playlist;
import id.my.chiroot.tv.ui.adapters.PlaylistAdapter;

/**
 * Playlists — public playlists (anon-readable, website
 * {@code refreshPublicPlaylists}) and "Saya" (own playlists, website
 * {@code refreshMyPlaylists}), with real search + create/delete operations.
 */
public class PlaylistsFragment extends Fragment {

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean mine;
    private String search = "";
    private int generation;

    private PlaylistAdapter adapter;
    private TextView state;
    private TextView stateAction;
    private TextView tabPublic;
    private TextView tabMine;
    private TextView createBtn;
    private EditText searchInput;
    private View searchRow;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_playlists, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        state = view.findViewById(R.id.playlists_state);
        stateAction = view.findViewById(R.id.playlists_state_action);
        tabPublic = view.findViewById(R.id.playlists_tab_public);
        tabMine = view.findViewById(R.id.playlists_tab_mine);
        createBtn = view.findViewById(R.id.playlists_create_btn);
        searchRow = view.findViewById(R.id.playlists_search_row);
        searchInput = view.findViewById(R.id.playlists_search_input);

        adapter = new PlaylistAdapter(playlist -> {
            MainActivity host = host();
            if (host != null) {
                host.openPlaylistDetail(playlist.id);
            }
        });
        RecyclerView grid = view.findViewById(R.id.playlists_grid);
        grid.setLayoutManager(new GridLayoutManager(requireContext(), 4));
        grid.addItemDecoration(SpaceItemDecoration.grid(
                (int) (14 * getResources().getDisplayMetrics().density + 0.5f), 4));
        grid.setAdapter(adapter);

        tabPublic.setOnClickListener(v -> switchTab(false));
        tabMine.setOnClickListener(v -> switchTab(true));
        view.findViewById(R.id.playlists_search_btn).setOnClickListener(v -> openSearch());
        view.findViewById(R.id.playlists_search_close).setOnClickListener(v -> closeSearch());
        createBtn.setOnClickListener(v -> onCreateClicked());
        stateAction.setOnClickListener(v -> {
            MainActivity host = host();
            if (host != null) {
                host.goLogin();
            }
        });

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
                        load();
                    }
                }, 350);
            }
        });

        if (getArguments() != null && getArguments().getString("tab", "public").equals("mine")) {
            mine = true;
        }
        applyTabs();
        load();
    }

    private MainActivity host() {
        return getActivity() instanceof MainActivity ? (MainActivity) getActivity() : null;
    }

    private void switchTab(boolean toMine) {
        if (mine == toMine) {
            return;
        }
        mine = toMine;
        if (mine) {
            closeSearch();
        }
        applyTabs();
        load();
    }

    void showMine() {
        mine = true;
        if (isAdded()) {
            closeSearch();
            applyTabs();
            load();
        }
    }

    private void applyTabs() {
        tabPublic.setSelected(!mine);
        tabMine.setSelected(mine);
        // selected tab gets lime pill via state_selected; keep text readable
        tabPublic.setTextColor(getResources().getColor(
                mine ? R.color.text_primary : R.color.star_dark, null));
        tabMine.setTextColor(getResources().getColor(
                mine ? R.color.star_dark : R.color.text_primary, null));
        createBtn.setVisibility(View.VISIBLE);
        searchRow.setVisibility(View.GONE);
        search = "";
        searchInput.setText("");
    }

    private void openSearch() {
        if (mine) {
            return; // website search lives on the public playlist view
        }
        searchRow.setVisibility(View.VISIBLE);
        searchInput.requestFocus();
    }

    private void closeSearch() {
        searchRow.setVisibility(View.GONE);
        searchInput.setText("");
        search = "";
    }

    private void load() {
        final int gen = ++generation;
        AuthManager.get(requireContext()).ensureFreshToken((fresh, error) -> {
            if (gen != generation || !isAdded()) {
                return;
            }
            if (error != null && fresh != null) {
                state.setVisibility(View.VISIBLE);
                state.setText(getString(R.string.playlists_error)
                        + " — " + error);
                return;
            }
            loadWithSession(gen, fresh);
        });
    }

    private void loadWithSession(final int gen, final Session session) {
        if (mine && session == null) {
            adapter.replace(new ArrayList<>());
            state.setVisibility(View.VISIBLE);
            state.setText(R.string.playlists_need_account);
            stateAction.setVisibility(View.VISIBLE);
            return;
        }
        stateAction.setVisibility(View.GONE);
        state.setVisibility(View.VISIBLE);
        state.setText(R.string.playlists_loading);

        ChirootApi.ListCallback callback = (rows, message) -> {
            if (gen != generation || !isAdded()) {
                return;
            }
            if (rows == null) {
                state.setVisibility(View.VISIBLE);
                state.setText(getString(R.string.playlists_error)
                        + (message == null ? "" : " — " + message));
                adapter.replace(new ArrayList<>());
                return;
            }
            List<Playlist> playlists = new ArrayList<>();
            for (JSONObject row : rows) {
                Playlist playlist = Playlist.fromJson(row);
                if (playlist != null) {
                    playlists.add(playlist);
                }
            }
            adapter.replace(playlists);
            if (playlists.isEmpty()) {
                state.setVisibility(View.VISIBLE);
                state.setText(mine ? R.string.playlists_empty_mine
                        : R.string.playlists_empty_public);
            } else {
                state.setVisibility(View.GONE);
            }
        };

        if (mine) {
            ChirootApi.fetchMyPlaylists(session.userId, session.accessToken, callback);
        } else {
            String bearer = session == null ? null : session.accessToken;
            ChirootApi.fetchPublicPlaylists("newest", search, bearer, callback);
        }
    }

    private void onCreateClicked() {
        Session session = AuthManager.get(requireContext()).current();
        if (session == null) {
            MainActivity host = host();
            if (host != null) {
                host.goLogin();
            }
            return;
        }
        View form = LayoutInflater.from(requireContext())
                .inflate(R.layout.dialog_playlist_create, null, false);
        EditText nameInput = form.findViewById(R.id.pl_create_name);
        TextView priv = form.findViewById(R.id.pl_create_private);
        TextView pub = form.findViewById(R.id.pl_create_public);
        final String[] visibility = {"private"};

        AlertDialog dialog = new AlertDialog.Builder(requireContext())
                .setTitle(R.string.action_create_playlist)
                .setView(form)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.action_save, null)
                .create();

        dialog.setOnShowListener(d -> {
            priv.setOnClickListener(v -> {
                visibility[0] = "private";
                priv.setSelected(true);
                pub.setSelected(false);
            });
            pub.setOnClickListener(v -> {
                visibility[0] = "public";
                pub.setSelected(true);
                priv.setSelected(false);
            });
            priv.setSelected(true);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String name = nameInput.getText().toString().trim();
                if (name.isEmpty()) {
                    nameInput.setError(getString(R.string.playlist_name_hint));
                    return;
                }
                ChirootApi.createPlaylist(session.userId, name, visibility[0],
                        session.accessToken, (ok, message) -> {
                            if (!isAdded()) {
                                return;
                            }
                            if (ok) {
                                Toast.makeText(requireContext(), R.string.playlist_created,
                                        Toast.LENGTH_SHORT).show();
                                switchTab(true);
                            } else {
                                Toast.makeText(requireContext(),
                                        getString(R.string.playlist_create_failed)
                                                + (message == null ? "" : ": " + message),
                                        Toast.LENGTH_LONG).show();
                            }
                        });
                dialog.dismiss();
            });
        });
        dialog.show();
    }

    @Override
    public void onDestroyView() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroyView();
    }
}
