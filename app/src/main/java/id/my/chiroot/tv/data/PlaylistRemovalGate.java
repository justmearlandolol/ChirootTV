package id.my.chiroot.tv.data;

import java.util.HashSet;
import java.util.Set;

/**
 * Small, Android-free in-flight guard for playlist-entry deletion.
 *
 * A playlist screen intentionally keeps a row intact until its DELETE has
 * succeeded. Without this guard, opening its action sheet twice while the
 * first request is in flight can send a duplicate DELETE. The key is the
 * immutable {@code playlist_items.id}, never a UI list position or song id.
 */
public final class PlaylistRemovalGate {
    private final Set<String> pendingItemIds = new HashSet<>();

    /** Starts one deletion for a real playlist-entry id. */
    public synchronized boolean tryStart(String playlistItemId) {
        if (playlistItemId == null || playlistItemId.isEmpty()
                || pendingItemIds.contains(playlistItemId)) {
            return false;
        }
        pendingItemIds.add(playlistItemId);
        return true;
    }

    /** Releases the id after either success or failure, allowing a retry. */
    public synchronized void finish(String playlistItemId) {
        if (playlistItemId != null) {
            pendingItemIds.remove(playlistItemId);
        }
    }
}
