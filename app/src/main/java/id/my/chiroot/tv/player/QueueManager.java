package id.my.chiroot.tv.player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import id.my.chiroot.tv.data.Song;

/**
 * Pure queue bookkeeping for the player (unit-testable, no Android deps).
 * The Media3 timeline mirrors this order; the TV stays authoritative.
 */
public final class QueueManager {

    private final ArrayList<Song> items = new ArrayList<>();
    private int index = -1;

    /** Replace the queue and point it at {@code startIndex}. */
    public void setQueue(List<Song> queue, int startIndex) {
        items.clear();
        if (queue != null) {
            for (Song s : queue) {
                if (s != null) {
                    items.add(s);
                }
            }
        }
        if (items.isEmpty()) {
            index = -1;
        } else {
            int i = Math.max(0, Math.min(startIndex, items.size() - 1));
            // startIndex may point at a song not present (single play) —
            // caller passes the resolved index; clamp only.
            index = i;
        }
    }

    /** Point the queue at an already-loaded song (single-track play). */
    public void setSingle(Song song) {
        items.clear();
        if (song != null) {
            items.add(song);
            index = 0;
        } else {
            index = -1;
        }
    }

    /** Append to the end of the queue. */
    public void addLast(Song song) {
        if (song != null) {
            items.add(song);
        }
    }

    /** Insert right after the current track. */
    public void addNext(Song song) {
        if (song == null) {
            return;
        }
        int at = index < 0 ? 0 : index + 1;
        items.add(Math.min(at, items.size()), song);
    }

    /** Sync the current index after a media transition (by song id). */
    public int indexOfTrack(String songId) {
        if (songId == null) {
            return -1;
        }
        for (int i = 0; i < items.size(); i++) {
            Song s = items.get(i);
            if (s != null && songId.equals(s.id)) {
                return i;
            }
        }
        return -1;
    }

    public void setIndex(int index) {
        this.index = index;
    }

    public Song current() {
        return index >= 0 && index < items.size() ? items.get(index) : null;
    }

    public Song get(int i) {
        return i >= 0 && i < items.size() ? items.get(i) : null;
    }

    public int size() {
        return items.size();
    }

    public int index() {
        return index;
    }

    public boolean isEmpty() {
        return items.isEmpty();
    }

    public List<Song> snapshot() {
        return Collections.unmodifiableList(new ArrayList<>(items));
    }
}
