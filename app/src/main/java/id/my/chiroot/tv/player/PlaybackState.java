package id.my.chiroot.tv.player;

/**
 * Immutable snapshot of the playback session — the single source of truth
 * every UI surface (mini-player, Now Playing, future phone remote) renders.
 * Fields mirror what Milestone F will expose over Supabase Realtime:
 * track id, status, position, duration, queue state.
 */
public final class PlaybackState {

    public enum Status {
        IDLE, BUFFERING, PLAYING, PAUSED, ENDED, ERROR
    }

    public final Status status;
    public final String trackId;
    public final String title;
    public final String artist;
    public final String artworkUrl;
    public final long positionMs;
    public final long durationMs;
    public final int queueIndex;
    public final int queueSize;
    public final boolean shuffle;
    /** ExoPlayer repeat modes mapped: 0 = off, 1 = one, 2 = all. */
    public final int repeatMode;
    public final String errorMessage;
    /** Stable id of the CURRENT queue slot (empty when idle). */
    public final String entryId;
    /** Bumped on every queue mutation — UI rebuild signal. */
    public final long queueRevision;

    private PlaybackState(Status status, String trackId, String title,
                          String artist, String artworkUrl, long positionMs,
                          long durationMs, int queueIndex, int queueSize,
                          boolean shuffle, int repeatMode, String errorMessage,
                          String entryId, long queueRevision) {
        this.status = status;
        this.trackId = trackId;
        this.title = title;
        this.artist = artist;
        this.artworkUrl = artworkUrl;
        this.positionMs = positionMs;
        this.durationMs = durationMs;
        this.queueIndex = queueIndex;
        this.queueSize = queueSize;
        this.shuffle = shuffle;
        this.repeatMode = repeatMode;
        this.errorMessage = errorMessage;
        this.entryId = entryId;
        this.queueRevision = queueRevision;
    }

    public static PlaybackState idle() {
        return new PlaybackState(Status.IDLE, "", "", "", null,
                0, 0, -1, 0, false, 0, null, "", 0);
    }

    public PlaybackState withStatus(Status s) {
        return new PlaybackState(s, trackId, title, artist, artworkUrl,
                positionMs, durationMs, queueIndex, queueSize, shuffle,
                repeatMode, errorMessage, entryId, queueRevision);
    }

    public PlaybackState withPosition(long pos, long dur) {
        return new PlaybackState(status, trackId, title, artist, artworkUrl,
                pos, dur, queueIndex, queueSize, shuffle, repeatMode,
                errorMessage, entryId, queueRevision);
    }

    public PlaybackState withError(String message) {
        return new PlaybackState(Status.ERROR, trackId, title, artist,
                artworkUrl, positionMs, durationMs, queueIndex, queueSize,
                shuffle, repeatMode, message, entryId, queueRevision);
    }

    public PlaybackState withMeta(String id, String t, String a, String art,
                                  int index, int size, boolean sh, int repeat) {
        return new PlaybackState(status, id, t, a, art, positionMs,
                durationMs, index, size, sh, repeat, errorMessage,
                entryId, queueRevision);
    }

    /** Milestone E: meta + stable entry id + queue revision in one step. */
    public PlaybackState withMeta(String id, String t, String a, String art,
                                  int index, int size, boolean sh, int repeat,
                                  String currentEntryId, long revision) {
        return new PlaybackState(status, id, t, a, art, positionMs,
                durationMs, index, size, sh, repeat, errorMessage,
                currentEntryId == null ? "" : currentEntryId, revision);
    }

    public PlaybackState withQueue(int index, int size) {
        return new PlaybackState(status, trackId, title, artist, artworkUrl,
                positionMs, durationMs, index, size, shuffle, repeatMode,
                errorMessage, entryId, queueRevision);
    }

    public PlaybackState withShuffleRepeat(boolean sh, int repeat) {
        return new PlaybackState(status, trackId, title, artist, artworkUrl,
                positionMs, durationMs, queueIndex, queueSize, sh, repeat,
                errorMessage, entryId, queueRevision);
    }

    public boolean isActive() {
        return status != Status.IDLE;
    }

    public boolean isPlaying() {
        return status == Status.PLAYING;
    }

    public String positionLabel() {
        return mmss(positionMs);
    }

    public String durationLabel() {
        return durationMs > 0 ? mmss(durationMs) : "--:--";
    }

    private static String mmss(long ms) {
        long total = Math.max(0, ms) / 1000;
        return String.format(java.util.Locale.US, "%d:%02d",
                total / 60, total % 60);
    }
}
