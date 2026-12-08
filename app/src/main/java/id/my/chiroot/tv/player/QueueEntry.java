package id.my.chiroot.tv.player;

import id.my.chiroot.tv.data.Song;

/**
 * One slot in the play queue: a stable {@code entryId} plus its song.
 *
 * <p>Milestone E/F contract: the SAME song may appear multiple times, so
 * identity must be the entry — never the song id. {@code entryId} format is
 * {@code qe-<seq>-<songId>} (process-unique, debuggable). Media3
 * {@code MediaItem.mediaId} carries this entry id, which makes index sync,
 * remove and reorder exact even with duplicates.</p>
 */
public final class QueueEntry {

    /** Stable, unique-per-queue-slot identifier. */
    public final String entryId;
    /** The Chiroot song data for this slot (never null in practice). */
    public final Song song;

    public QueueEntry(String entryId, Song song) {
        this.entryId = entryId;
        this.song = song;
    }

    @Override
    public String toString() {
        return "QueueEntry{" + entryId + "}";
    }
}
