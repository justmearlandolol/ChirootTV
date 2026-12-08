package id.my.chiroot.tv.player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import id.my.chiroot.tv.data.Song;

/**
 * Pure queue bookkeeping for the player (unit-testable, no Android deps).
 * The Media3 timeline mirrors this order 1:1 (same size, same positions);
 * the TV stays authoritative.
 *
 * <p>Milestone E: entries carry stable ids (see {@link QueueEntry}) so the
 * same song can appear multiple times; every mutation bumps
 * {@link #revision()} which UI surfaces observe to rebuild.</p>
 */
public final class QueueManager {

    private final ArrayList<QueueEntry> items = new ArrayList<>();
    private int index = -1;
    private long revision;
    private long seq;

    /** Replace the queue and point it at {@code startIndex}. */
    public void setQueue(List<Song> queue, int startIndex) {
        items.clear();
        if (queue != null) {
            for (Song s : queue) {
                if (s != null) {
                    items.add(newEntry(s));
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
        revision++;
    }

    /** Point the queue at an already-loaded song (single-track play). */
    public void setSingle(Song song) {
        items.clear();
        if (song != null) {
            items.add(newEntry(song));
            index = 0;
        } else {
            index = -1;
        }
        revision++;
    }

    /** Append to the end of the queue. @return the new entry id (or null). */
    public String addLast(Song song) {
        if (song == null) {
            return null;
        }
        QueueEntry e = newEntry(song);
        items.add(e);
        revision++;
        return e.entryId;
    }

    /**
     * Insert right after the current track. Repeated calls stack immediately
     * after the current track (first-requested plays last — deterministic
     * LIFO for consecutive Play Next presses). @return new entry id or null.
     */
    public String addNext(Song song) {
        if (song == null) {
            return null;
        }
        QueueEntry e = newEntry(song);
        int at = index < 0 ? 0 : index + 1;
        items.add(Math.min(at, items.size()), e);
        revision++;
        return e.entryId;
    }

    /** First queue position of a song id (legacy lookup; duplicates → first). */
    public int indexOfTrack(String songId) {
        if (songId == null) {
            return -1;
        }
        for (int i = 0; i < items.size(); i++) {
            QueueEntry e = items.get(i);
            if (e != null && e.song != null && songId.equals(e.song.id)) {
                return i;
            }
        }
        return -1;
    }

    /** Exact queue position of a stable entry id (-1 when absent). */
    public int indexOfEntry(String entryId) {
        if (entryId == null) {
            return -1;
        }
        for (int i = 0; i < items.size(); i++) {
            QueueEntry e = items.get(i);
            if (e != null && entryId.equals(e.entryId)) {
                return i;
            }
        }
        return -1;
    }

    public void setIndex(int index) {
        this.index = index;
    }

    /**
     * Remove a slot and keep index semantics sane.
     * Before current → index shifts left; AT current → index advances to the
     * incoming neighbour (defensive — UI ops only target upcoming slots);
     * after current → index untouched.
     * @return the removed entry, or null when out of range.
     */
    public QueueEntry removeAt(int pos) {
        if (pos < 0 || pos >= items.size()) {
            return null;
        }
        QueueEntry removed = items.remove(pos);
        if (pos < index) {
            index--;
        } else if (pos == index) {
            index = items.isEmpty() ? -1
                    : Math.min(index, items.size() - 1);
        }
        revision++;
        return removed;
    }

    /** Remove by exact entry id. @return removed entry or null. */
    public QueueEntry removeEntry(String entryId) {
        int i = indexOfEntry(entryId);
        return i < 0 ? null : removeAt(i);
    }

    /**
     * Move an UPCOMING slot (strictly after current) by {@code delta}
     * (−1 up / +1 down). Refuses to touch the current track or leave the
     * upcoming range — the Media3 current index therefore never shifts.
     * @return true when the queue changed.
     */
    public boolean moveEntry(String entryId, int delta) {
        int from = indexOfEntry(entryId);
        if (from < 0 || delta == 0) {
            return false;
        }
        if (from <= index) {
            return false; // current (or before) must never be reordered
        }
        int to = from + delta;
        if (to <= index || to >= items.size()) {
            return false;
        }
        QueueEntry e = items.remove(from);
        items.add(to, e);
        revision++;
        return true;
    }

    /** Move an upcoming slot to an absolute position (also > current). */
    public boolean moveEntryTo(String entryId, int to) {
        int from = indexOfEntry(entryId);
        if (from < 0 || from <= index) {
            return false;
        }
        if (to <= index || to >= items.size() || to == from) {
            return false;
        }
        QueueEntry e = items.remove(from);
        items.add(to, e);
        revision++;
        return true;
    }

    /** Drop every slot after the current track. @return count removed. */
    public int clearUpcoming() {
        if (index < 0 || index >= items.size() - 1) {
            return 0;
        }
        int n = items.size() - (index + 1);
        while (items.size() > index + 1) {
            items.remove(items.size() - 1);
        }
        revision++;
        return n;
    }

    /** Bumped on every mutation — UI change signal (Milestone F event hook). */
    public long revision() {
        return revision;
    }

    public Song current() {
        return index >= 0 && index < items.size()
                ? items.get(index).song : null;
    }

    /** Stable id of the current slot, or null when idle. */
    public String currentEntryId() {
        return index >= 0 && index < items.size()
                ? items.get(index).entryId : null;
    }

    public Song get(int i) {
        return i >= 0 && i < items.size() ? items.get(i).song : null;
    }

    public QueueEntry entryAt(int i) {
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

    /** Songs in queue order (compat for UI + existing tests). */
    public List<Song> snapshot() {
        ArrayList<Song> out = new ArrayList<>(items.size());
        for (QueueEntry e : items) {
            out.add(e.song);
        }
        return Collections.unmodifiableList(out);
    }

    /** Full entries in queue order (mediaId + song together). */
    public List<QueueEntry> entries() {
        return Collections.unmodifiableList(new ArrayList<>(items));
    }

    /** Ordered stable entry ids (Milestone F payload). */
    public List<String> entryIds() {
        ArrayList<String> out = new ArrayList<>(items.size());
        for (QueueEntry e : items) {
            out.add(e.entryId);
        }
        return Collections.unmodifiableList(out);
    }

    private QueueEntry newEntry(Song song) {
        seq++;
        return new QueueEntry("qe-" + seq + "-" + song.id, song);
    }
}
