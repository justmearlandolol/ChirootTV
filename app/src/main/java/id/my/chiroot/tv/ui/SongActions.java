package id.my.chiroot.tv.ui;

import android.app.AlertDialog;
import android.widget.Toast;

import androidx.fragment.app.Fragment;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import id.my.chiroot.tv.R;
import id.my.chiroot.tv.auth.AuthManager;
import id.my.chiroot.tv.auth.Session;
import id.my.chiroot.tv.data.ChirootApi;
import id.my.chiroot.tv.data.Playlist;
import id.my.chiroot.tv.data.PlaylistRemovalGate;
import id.my.chiroot.tv.data.Song;
import id.my.chiroot.tv.player.MusicPlayerManager;

/**
 * Song action sheet (website parity, D-pad friendly):
 * like / unlike (song_likes), add to playlist (RPC playlist_add_song),
 * and — when opened from a playlist the user owns — remove from playlist
 * (DELETE playlist_items?id=…&playlist_id=…). Guests get a sign-in prompt.
 */
final class SongActions {

    // One DELETE at a time per immutable playlist_items.id. The screen does
    // not optimistically remove a row, so this prevents repeated D-pad
    // ENTER actions from issuing duplicate requests while it remains shown.
    private static final PlaylistRemovalGate PLAYLIST_REMOVAL_GATE =
            new PlaylistRemovalGate();

    private SongActions() {
    }

    /**
     * @param song         target song
     * @param item         playlist item when opened from a playlist detail, else null
     * @param playlist     playlist context when opened from a playlist detail, else null
     * @param onChanged    refresh hook after a mutation (may be null)
     * @param queueContext visible song list that becomes the player queue (nullable)
     */
    static void show(Fragment fragment, Song song,
                     final Playlist.Item item, final Playlist playlist,
                     final Runnable onChanged, final List<Song> queueContext) {
        if (song == null) {
            return;
        }
        // Proactive freshness before the first authenticated call; the
        // sheet's mutations are covered by Supabase's reactive 401 retry.
        AuthManager.get(fragment.requireContext()).ensureFreshToken(
                (fresh, error) -> {
                    if (!fragment.isAdded()) {
                        return;
                    }
                    if (fresh == null) {
                        // Guests can still play the public catalog (real
                        // Media3 playback); account actions stay behind the
                        // sign-in entry.
                        build(fragment, song, item, playlist, onChanged,
                                null, false, queueContext);
                        return;
                    }
                    // Resolve like state first so the toggle label is correct.
                    ChirootApi.fetchLikedIds(fresh.userId, fresh.accessToken,
                            (ids, fetchError) -> {
                                if (!fragment.isAdded()) {
                                    return;
                                }
                                build(fragment, song, item, playlist, onChanged,
                                        fresh, ids != null && ids.contains(song.id),
                                        queueContext);
                            });
                });
    }

    private static void build(final Fragment fragment, final Song song,
                              final Playlist.Item item, final Playlist playlist,
                              final Runnable onChanged,
                              final Session session, final boolean liked,
                              final List<Song> queueContext) {
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();

        // --- Milestone D: real playback controls (work for guests too) ---
        MusicPlayerManager player =
                MusicPlayerManager.get(fragment.requireContext());
        labels.add(fragment.getString(R.string.action_play));
        actions.add(() -> {
            android.util.Log.d("SongActions",
                    "Putar clicked id=" + song.id);
            player.play(song, queueContext);
        });
        labels.add(fragment.getString(R.string.action_play_next));
        actions.add(() -> feedback(fragment,
                player.playNext(song), R.string.toast_queue_next));
        labels.add(fragment.getString(R.string.action_add_queue));
        actions.add(() -> feedback(fragment,
                player.addToQueue(song), R.string.toast_queue_added));
        labels.add(fragment.getString(R.string.action_open_queue));
        actions.add(() -> QueueActivity.open(fragment.requireContext()));

        if (session == null) {
            labels.add(fragment.getString(R.string.action_sign_in));
            actions.add(() -> {
                MainActivity host = host(fragment);
                if (host != null) {
                    host.goLogin();
                }
            });
            labels.add(fragment.getString(R.string.action_cancel));
            actions.add(() -> { });
            new AlertDialog.Builder(fragment.requireContext())
                    .setTitle(song.title)
                    .setItems(labels.toArray(new String[0]),
                            (d, which) -> actions.get(which).run())
                    .show();
            return;
        }

        labels.add(liked
                ? fragment.getString(R.string.action_like_remove)
                : fragment.getString(R.string.action_like_add));
        actions.add(() -> {
            ChirootApi.DoneCallback done = (ok, message) -> fragment
                    .requireActivity().runOnUiThread(() -> {
                        if (!fragment.isAdded()) {
                            return;
                        }
                        if (ok) {
                            toast(fragment, liked
                                    ? R.string.toast_liked_removed
                                    : R.string.toast_liked_added);
                        } else {
                            toastStr(fragment, fail(fragment, message));
                        }
                        if (ok && onChanged != null) {
                            onChanged.run();
                        }
                    });
            if (liked) {
                ChirootApi.unlikeSong(session.userId, song.id,
                        session.accessToken, done);
            } else {
                ChirootApi.likeSong(session.userId, song.id,
                        session.accessToken, done);
            }
        });

        labels.add(fragment.getString(R.string.action_add_playlist));
        actions.add(() -> pickPlaylist(fragment, song, session, onChanged));

        // Remove needs the entry's database id (never a UI position) —
        // without it the DELETE would carry a malformed filter.
        if (item != null && playlist != null
                && item.id != null && !item.id.isEmpty()
                && session.userId.equals(playlist.ownerId)) {
            labels.add(fragment.getString(R.string.action_remove_playlist));
            actions.add(() -> {
                if (!PLAYLIST_REMOVAL_GATE.tryStart(item.id)) {
                    return; // request already in flight; never double-delete
                }
                ChirootApi.removePlaylistItem(item.id, playlist.id,
                        session.accessToken, (ok, message) -> {
                            // Release for retry before any UI work, even if
                            // the fragment was detached while the request ran.
                            PLAYLIST_REMOVAL_GATE.finish(item.id);
                            if (!fragment.isAdded()) {
                                return;
                            }
                            fragment.requireActivity().runOnUiThread(() -> {
                                if (!fragment.isAdded()) {
                                    return;
                                }
                                if (ok) {
                                    toast(fragment, R.string.toast_removed_playlist);
                                } else {
                                    toastStr(fragment, fail(fragment, message));
                                }
                                // No optimistic list mutation: reload only
                                // after success. Failure leaves every row and
                                // the player queue untouched.
                                if (ok && onChanged != null) {
                                    onChanged.run();
                                }
                            });
                        });
            });
        }

        labels.add(fragment.getString(R.string.action_cancel));
        actions.add(() -> { });

        new AlertDialog.Builder(fragment.requireContext())
                .setTitle(song.title)
                .setItems(labels.toArray(new String[0]),
                        (d, which) -> actions.get(which).run())
                .show();
    }

    private static void pickPlaylist(final Fragment fragment, final Song song,
                                     final Session session,
                                     final Runnable onChanged) {
        ChirootApi.fetchMyPlaylists(session.userId, session.accessToken,
                (rows, message) -> fragment.requireActivity().runOnUiThread(() -> {
                    if (!fragment.isAdded()) {
                        return;
                    }
                    if (rows == null) {
                        toastStr(fragment, fail(fragment, message));
                        return;
                    }
                    final List<Playlist> playlists = new ArrayList<>();
                    final String[] names = new String[rows.size()];
                    for (int i = 0; i < rows.size(); i++) {
                        Playlist p = Playlist.fromJson(rows.get(i));
                        if (p == null) {
                            continue;
                        }
                        playlists.add(p);
                        names[i] = p.name;
                    }
                    if (playlists.isEmpty()) {
                        toast(fragment, R.string.action_no_playlists);
                        return;
                    }
                    new AlertDialog.Builder(fragment.requireContext())
                            .setTitle(R.string.action_pick_playlist)
                            .setItems(names, (d, which) -> {
                                Playlist target = playlists.get(which);
                                ChirootApi.addSongToPlaylist(
                                        target.id, song.id, session.accessToken,
                                        (ok, err) -> fragment.requireActivity()
                                                .runOnUiThread(() -> {
                                                    if (!fragment.isAdded()) {
                                                        return;
                                                    }
                                                    if (ok) {
                                                        toast(fragment, R.string.toast_added_playlist);
                                                    } else {
                                                        toastStr(fragment, fail(fragment, err));
                                                    }
                                                    if (ok && onChanged != null) {
                                                        onChanged.run();
                                                    }
                                                }));
                            })
                            .show();
                }));
    }

    private static MainActivity host(Fragment fragment) {
        return fragment.getActivity() instanceof MainActivity
                ? (MainActivity) fragment.getActivity() : null;
    }

    /**
     * Queue-op feedback: success shows the given confirmation; "nothing
     * playing" shows the honest idle toast; debounce/no-audio are silent
     * (accidental double-ENTER must not spam the screen).
     */
    private static void feedback(Fragment fragment, int code, int okRes) {
        if (code == MusicPlayerManager.OP_OK) {
            toast(fragment, okRes);
        } else if (code == MusicPlayerManager.OP_INACTIVE) {
            toast(fragment, R.string.toast_queue_none_active);
        }
    }

    private static void toast(Fragment fragment, int res) {
        Toast.makeText(fragment.requireContext(), res, Toast.LENGTH_SHORT).show();
    }

    private static void toastStr(Fragment fragment, String message) {
        Toast.makeText(fragment.requireContext(), message, Toast.LENGTH_SHORT).show();
    }

    private static String fail(Fragment fragment, String message) {
        return fragment.getString(R.string.action_failed)
                + (message == null || message.isEmpty() ? "" : ": " + message);
    }
}
