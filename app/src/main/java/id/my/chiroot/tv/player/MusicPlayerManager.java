package id.my.chiroot.tv.player;

import android.content.ComponentName;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;

import com.google.common.util.concurrent.ListenableFuture;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import id.my.chiroot.tv.R;
import id.my.chiroot.tv.auth.AuthManager;
import id.my.chiroot.tv.data.Song;
import id.my.chiroot.tv.net.Supabase;

/**
 * Central, process-wide playback façade (the Milestone D "MusicPlayerManager").
 * Owns ONE {@link MediaController} bound to {@link PlaybackService}, keeps
 * the authoritative {@link QueueManager}, and translates player events into
 * {@link PlaybackState} snapshots for every UI surface (mini-player, Now
 * Playing, later the phone remote). The TV stays the playback authority.
 *
 * <p>All public methods must run on the main thread.</p>
 */
public final class MusicPlayerManager {

    private static final String TAG = "MusicPlayerManager";

    public interface Listener {
        void onPlaybackStateChanged(PlaybackState state);
    }

    private static volatile MusicPlayerManager instance;

    private final Context appContext;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final QueueManager queue = new QueueManager();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();

    @Nullable private MediaController controller;
    @Nullable private ListenableFuture<MediaController> controllerFuture;
    @Nullable private Runnable pendingWhenReady;
    private boolean connecting;
    private boolean preparedOnce;

    private PlaybackState last = PlaybackState.idle();
    @Nullable private String pendingError;
    private int urlRetries;

    private final Player.Listener playerListener = new Player.Listener() {
        @Override
        public void onEvents(Player player, Player.Events events) {
            syncIndexFromPlayer(player);
            publish();
        }

        @Override
        public void onPlayerError(PlaybackException error) {
            handleError(error);
        }

        @Override
        public void onMediaItemTransition(@Nullable MediaItem item, int reason) {
            if (item != null) {
                int i = queue.indexOfEntry(item.mediaId);
                if (i < 0) {
                    i = queue.indexOfTrack(item.mediaId);
                }
                if (i >= 0) {
                    queue.setIndex(i);
                }
            }
            pendingError = null;
            urlRetries = 0;
            publish();
        }
    };

    private MusicPlayerManager(Context appContext) {
        this.appContext = appContext;
    }

    public static MusicPlayerManager get(Context context) {
        if (instance == null) {
            synchronized (MusicPlayerManager.class) {
                if (instance == null) {
                    instance = new MusicPlayerManager(
                            context.getApplicationContext());
                }
            }
        }
        return instance;
    }

    // --- listeners -------------------------------------------------------

    public void addListener(Listener l) {
        if (l == null) {
            return;
        }
        listeners.add(l);
        l.onPlaybackStateChanged(liveState());
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    // --- playback commands ----------------------------------------------

    private long lastPlayAtMs;
    private String lastPlaySongId;

    /** Play {@code song}; {@code context} becomes the queue (null = single). */
    public void play(Song song, @Nullable List<Song> context) {
        if (song == null) {
            return;
        }
        // Long-session warm-up: audio itself is a public (unauthenticated)
        // URL, so playback never waits on auth — but an expiring token is
        // refreshed in the background so the next authenticated call
        // (likes, playlists, My Songs) does not hit Expired JWT.
        AuthManager.get(appContext).ensureFreshToken((fresh, error) -> {
            // Fire-and-forget: failures surface on the next real request.
        });
        // Card-ENTER refinement: debounce accidental double activations and
        // never issue a duplicate start for the already-active track.
        long now = android.os.SystemClock.elapsedRealtime();
        if (song.id.equals(lastPlaySongId) && now - lastPlayAtMs < 700) {
            return;
        }
        if (song.id.equals(last.trackId)) {
            if (last.status == PlaybackState.Status.PLAYING
                    || last.status == PlaybackState.Status.BUFFERING) {
                return; // already running — no duplicate request
            }
            if (last.status == PlaybackState.Status.PAUSED) {
                lastPlaySongId = song.id;
                lastPlayAtMs = now;
                togglePlayPause(); // resume the paused track
                return;
            }
            // ENDED / ERROR / IDLE → fall through and (re)start.
        }
        lastPlaySongId = song.id;
        lastPlayAtMs = now;
        List<Song> source = (context == null || context.isEmpty())
                ? Collections.singletonList(song) : context;
        // Queue and Media3 timeline must stay identical → drop unplayable.
        java.util.ArrayList<Song> playable = new java.util.ArrayList<>();
        for (Song s : source) {
            if (s != null && s.audioUrl(Supabase.baseUrl()) != null) {
                playable.add(s);
            }
        }
        int start = playable.indexOf(song);
        if (start < 0 && song.audioUrl(Supabase.baseUrl()) != null) {
            playable.add(0, song);
            start = 0;
        }
        Log.d(TAG, "play(" + song.id + ") source=" + source.size()
                + " playable=" + playable.size() + " start=" + start);
        if (playable.isEmpty()) {
            pendingError = appContext.getString(R.string.playback_error_no_audio);
            publish();
            return;
        }
        final int startIndex = start; // effectively final for the lambda
        queue.setQueue(playable, startIndex);
        urlRetries = 0;
        preparedOnce = false;
        pendingError = null;
        runWhenReady(() -> {
            // Build from the live queue (not the captured list) so any
            // add/play-next issued while connecting is not lost — the
            // controller timeline must mirror QueueManager exactly.
            List<MediaItem> items = MediaItemFactory.fromEntries(
                    queue.entries(), Supabase.baseUrl());
            if (items.isEmpty()) {
                pendingError = appContext.getString(
                        R.string.playback_error_no_audio);
                publish();
                return;
            }
            controller.setMediaItems(items, startIndex, 0);
            controller.prepare();
            controller.setPlayWhenReady(true);
            preparedOnce = true;
            publish();
        });
    }

    public void togglePlayPause() {
        if (controller == null || queue.isEmpty()) {
            return;
        }
        if (last.status == PlaybackState.Status.ENDED) {
            controller.seekTo(0);
            controller.prepare();
            controller.setPlayWhenReady(true);
        } else if (controller.getPlayWhenReady()) {
            controller.pause();
        } else {
            controller.prepare();
            controller.setPlayWhenReady(true);
        }
        publish();
    }

    public void pause() {
        if (controller != null) {
            controller.pause();
            publish();
        }
    }

    public void resume() {
        if (controller != null && !queue.isEmpty()) {
            controller.prepare();
            controller.setPlayWhenReady(true);
            publish();
        }
    }

    public void next() {
        if (controller == null || queue.isEmpty()) {
            return;
        }
        if (controller.hasNextMediaItem()) {
            controller.seekToNextMediaItem();
        } else if (controller.getRepeatMode() == Player.REPEAT_MODE_ALL
                && controller.getMediaItemCount() > 0) {
            controller.seekTo(0);
        }
        publish();
    }

    public void previous() {
        if (controller == null || queue.isEmpty()) {
            return;
        }
        // Standard transport behavior: restart unless near the start.
        if (controller.getCurrentPosition() > 3000) {
            controller.seekTo(0);
        } else if (controller.hasPreviousMediaItem()) {
            controller.seekToPreviousMediaItem();
        } else {
            controller.seekTo(0);
        }
        publish();
    }

    public void seekTo(long positionMs) {
        if (controller == null || queue.isEmpty()) {
            return;
        }
        long dur = controller.getDuration();
        long max = (dur == C.TIME_UNSET || dur <= 0) ? Long.MAX_VALUE : dur;
        controller.seekTo(Math.max(0, Math.min(positionMs, max)));
        publish();
    }

    public void seekBy(long deltaMs) {
        if (controller == null) {
            return;
        }
        seekTo(controller.getCurrentPosition() + deltaMs);
    }

    public void setShuffle(boolean enabled) {
        if (controller != null) {
            controller.setShuffleModeEnabled(enabled);
            publish();
        }
    }

    /** Cycle repeat: off → all → one → off. */
    public void cycleRepeat() {
        if (controller == null) {
            return;
        }
        int mode = controller.getRepeatMode();
        int next = mode == Player.REPEAT_MODE_OFF ? Player.REPEAT_MODE_ALL
                : mode == Player.REPEAT_MODE_ALL ? Player.REPEAT_MODE_ONE
                : Player.REPEAT_MODE_OFF;
        controller.setRepeatMode(next);
        publish();
    }

    // --- queue mutation ops (Milestone E) -------------------------------
    // Result codes for sheet/queue-screen feedback.
    public static final int OP_OK = 0;
    public static final int OP_DEBOUNCED = 1;
    public static final int OP_INACTIVE = 2;
    public static final int OP_NO_AUDIO = 3;
    public static final int OP_NOT_FOUND = 4;
    public static final int OP_IS_CURRENT = 5;

    private long lastAddAtMs;
    private String lastAddSongId;
    private long lastNextAtMs;
    private String lastNextSongId;

    /**
     * Append at the end of the queue (plays after everything else).
     * Never interrupts playback; duplicate ENTER presses within 700 ms are
     * debounced, while deliberately adding the same song twice stays allowed.
     * @return one of the OP_* codes.
     */
    public int addToQueue(Song song) {
        if (song == null) {
            return OP_NO_AUDIO;
        }
        if (song.audioUrl(Supabase.baseUrl()) == null) {
            return OP_NO_AUDIO;
        }
        if (!hasActiveSession()) {
            return OP_INACTIVE;
        }
        long now = android.os.SystemClock.elapsedRealtime();
        if (song.id.equals(lastAddSongId) && now - lastAddAtMs < 700) {
            return OP_DEBOUNCED;
        }
        lastAddSongId = song.id;
        lastAddAtMs = now;
        String entryId = queue.addLast(song);
        if (entryId == null) {
            return OP_NO_AUDIO;
        }
        if (controller != null && preparedOnce) {
            // The queue just grew by one, so the timeline must still hold
            // the PRE-add size. Comparing against the post-add size would
            // always "detect" a desync and rebuild (setMediaItems +
            // prepare) — pausing playback on every add. Only a genuine
            // mismatch rebuilds.
            if (controller.getMediaItemCount() != queue.size() - 1) {
                ensureTimelineAligned();
                return OP_OK; // rebuilt from queue inside; already published
            }
            MediaItem item = MediaItemFactory.fromEntry(entryId, song,
                    Supabase.baseUrl());
            if (item != null) {
                controller.addMediaItem(item);
            }
        }
        publish();
        return OP_OK;
    }

    /**
     * Insert right after the current track (immediately next). Repeated
     * presses stack right after the current track — first pressed plays last
     * (deterministic LIFO). Debounced like {@link #addToQueue(Song)}.
     * @return one of the OP_* codes.
     */
    public int playNext(Song song) {
        if (song == null) {
            return OP_NO_AUDIO;
        }
        if (song.audioUrl(Supabase.baseUrl()) == null) {
            return OP_NO_AUDIO;
        }
        if (!hasActiveSession()) {
            return OP_INACTIVE;
        }
        long now = android.os.SystemClock.elapsedRealtime();
        if (song.id.equals(lastNextSongId) && now - lastNextAtMs < 700) {
            return OP_DEBOUNCED;
        }
        lastNextSongId = song.id;
        lastNextAtMs = now;
        String entryId = queue.addNext(song);
        if (entryId == null) {
            return OP_NO_AUDIO;
        }
        if (controller != null && preparedOnce) {
            // Same pre-add-size rule as addToQueue: a normal Play Next
            // must never rebuild (and thereby interrupt) playback.
            if (controller.getMediaItemCount() != queue.size() - 1) {
                ensureTimelineAligned();
                return OP_OK;
            }
            MediaItem item = MediaItemFactory.fromEntry(entryId, song,
                    Supabase.baseUrl());
            if (item != null) {
                int at = Math.min(queue.index() + 1,
                        controller.getMediaItemCount());
                controller.addMediaItem(at, item);
            }
        }
        publish();
        return OP_OK;
    }

    /**
     * Remove one UPCOMING slot by entry id. The current track can never be
     * removed through queue operations (existing Chiroot behavior: the
     * playing row has no remove affordance; queue ops target upcoming only).
     * @return true when both QueueManager and the Media3 timeline changed.
     */
    public boolean removeFromQueue(String entryId) {
        int pos = queue.indexOfEntry(entryId);
        if (pos < 0 || pos <= queue.index()) {
            return false; // unknown or current/absent
        }
        // Mutate the controller FIRST while both timelines still have the
        // same size — mutating the queue first makes ensureTimelineAligned()
        // see a bogus count mismatch and do a full (rebuffering) rebuild.
        if (controller != null && preparedOnce) {
            int cur = controller.getCurrentMediaItemIndex();
            if (pos < controller.getMediaItemCount() && pos != cur) {
                controller.removeMediaItem(pos);
            } else if (controller.getMediaItemCount() != queue.size()) {
                ensureTimelineAligned();
            }
        }
        queue.removeAt(pos);
        publish();
        return true;
    }

    /**
     * Move an upcoming slot one step up/down (delta −1/+1). Refuses to
     * touch the current track — Media3's current index never shifts.
     * @return true when the queue changed.
     */
    public boolean moveQueueEntry(String entryId, int delta) {
        int from = queue.indexOfEntry(entryId);
        if (from <= queue.index()) {
            return false;
        }
        int to = from + delta;
        if (!queue.moveEntry(entryId, delta)) {
            return false;
        }
        if (controller != null && preparedOnce) {
            if (!ensureTimelineAligned()) {
                return true;
            }
            if (from < controller.getMediaItemCount()
                    && to < controller.getMediaItemCount()) {
                controller.moveMediaItem(from, to);
            }
        }
        publish();
        return true;
    }

    /**
     * Move an upcoming slot to an absolute queue position (reorder-mode
     * cancel restores the original spot this way).
     */
    public boolean moveQueueEntryTo(String entryId, int to) {
        int from = queue.indexOfEntry(entryId);
        if (from <= queue.index()) {
            return false;
        }
        if (!queue.moveEntryTo(entryId, to)) {
            return false;
        }
        if (controller != null && preparedOnce) {
            if (!ensureTimelineAligned()) {
                return true;
            }
            if (from < controller.getMediaItemCount()
                    && to < controller.getMediaItemCount()) {
                controller.moveMediaItem(from, to);
            }
        }
        publish();
        return true;
    }

    /** Full queue entries (stable id + song) in order. */
    public List<QueueEntry> getQueueEntries() {
        return queue.entries();
    }

    /**
     * Clear every upcoming slot; the current track and playback are kept.
     * @return number of removed upcoming entries (0 when nothing to clear).
     */
    public int clearUpcoming() {
        if (queue.index() < 0 || queue.index() >= queue.size() - 1) {
            return 0;
        }
        // Controller first (same count on both sides), then the queue —
        // avoids the count-mismatch false positive in ensureTimelineAligned.
        if (controller != null && preparedOnce) {
            int cur = controller.getCurrentMediaItemIndex();
            if (cur + 1 < controller.getMediaItemCount()) {
                controller.removeMediaItems(cur + 1,
                        controller.getMediaItemCount());
            } else if (controller.getMediaItemCount() != queue.size()) {
                ensureTimelineAligned();
            }
        }
        int n = queue.clearUpcoming();
        if (n <= 0) {
            return 0;
        }
        publish();
        return n;
    }

    /** Jump playback to an existing queue slot (keeps entry ids intact). */
    public boolean seekToQueueEntry(String entryId) {
        int pos = queue.indexOfEntry(entryId);
        if (pos < 0 || controller == null) {
            return false;
        }
        if (pos == queue.index()) {
            return true; // already there
        }
        controller.seekTo(pos); // Player.seekTo(index) jumps the playlist slot
        queue.setIndex(pos);
        publish();
        return true;
    }

    /** True when a song/session is loaded (not IDLE). */
    public boolean hasActiveSession() {
        return last.status != PlaybackState.Status.IDLE && !queue.isEmpty()
                && queue.index() >= 0;
    }

    /**
     * Defensive: if controller timeline and QueueManager ever diverge
     * (should not happen — every op mirrors both), rebuild the timeline
     * from the queue at the same position. Returns false after rebuilding.
     */
    private boolean ensureTimelineAligned() {
        if (controller == null) {
            return true;
        }
        if (controller.getMediaItemCount() == queue.size()) {
            return true;
        }
        Log.e(TAG, "timeline desync controller="
                + controller.getMediaItemCount() + " queue=" + queue.size()
                + " — rebuilding from QueueManager");
        long pos = controller.getCurrentPosition();
        boolean pwr = controller.getPlayWhenReady();
        List<MediaItem> items = MediaItemFactory.fromEntries(
                queue.entries(), Supabase.baseUrl());
        int idx = Math.max(0, Math.min(queue.index(), items.size() - 1));
        controller.setMediaItems(items, idx, Math.max(0, pos));
        controller.setPlayWhenReady(pwr);
        if (pwr) {
            controller.prepare();
        }
        preparedOnce = true;
        publish();
        return false;
    }

    /** Error recovery: rebuild current item with a fresh URL and prepare. */
    public void retry() {
        if (controller == null || queue.isEmpty()) {
            return;
        }
        urlRetries = 0;
        pendingError = null;
        prepareCurrentFresh();
        publish();
    }

    // --- state -----------------------------------------------------------

    public PlaybackState getState() {
        return liveState();
    }

    public List<Song> getQueue() {
        return queue.snapshot();
    }

    /** Stable entry ids in queue order (Milestone F payload). */
    public List<String> getQueueEntryIds() {
        return queue.entryIds();
    }

    /** Current queue mutation counter (UI rebuild signal). */
    public long getQueueRevision() {
        return queue.revision();
    }

    /**
     * Media3 timeline size (-1 when not connected) — CI asserts this equals
     * {@link PlaybackState#queueSize} so the UI can never disagree with the
     * actual player playlist.
     */
    public int getTimelineCount() {
        return controller == null ? -1 : controller.getMediaItemCount();
    }

    // --- internals -------------------------------------------------------

    private void runWhenReady(Runnable r) {
        ensureConnected();
        if (controller != null) {
            r.run();
        } else {
            Log.d(TAG, "runWhenReady deferred (connecting=" + connecting + ")");
            pendingWhenReady = r;
        }
    }

    private void ensureConnected() {
        if (controller != null || connecting) {
            return;
        }
        connecting = true;
        // Bind only: Media3's MediaController binds the session service.
        // Never startForegroundService() with a plain intent — media3's
        // onStartCommand only raises the FGS notification for its own
        // self-intents, so a plain start kills the process ~5s later.
        SessionToken token = new SessionToken(appContext,
                new ComponentName(appContext, PlaybackService.class));
        ListenableFuture<MediaController> future =
                new MediaController.Builder(appContext, token).buildAsync();
        controllerFuture = future;
        // ListenableFuture#addListener needs no Guava runtime — direct executor.
        future.addListener(() -> {
            try {
                MediaController c = future.get();
                if (controllerFuture != future) {
                    // Already released/superseded.
                    MediaController.releaseFuture(future);
                    return;
                }
                controller = c;
                controller.addListener(playerListener);
                connecting = false;
                Runnable pending = pendingWhenReady;
                pendingWhenReady = null;
                Log.d(TAG, "MediaController connected (pending="
                        + (pending != null) + ")");
                if (pending != null) {
                    pending.run();
                }
                publish();
            } catch (Exception e) {
                Log.e(TAG, "MediaController connect failed", e);
                connecting = false;
                controllerFuture = null;
                pendingError = appContext.getString(
                        R.string.playback_error_init);
                publish();
            }
        }, Runnable::run);
    }

    /**
     * Rebuild the timeline from the queue (fresh URL resolution) at the
     * <em>current position</em>. Never mutates the queue — no duplicate
     * entries, no index drift. Used by the single error-retry and by the
     * manual retry button.
     */
    private void prepareCurrentFresh() {
        if (controller == null || queue.isEmpty()) {
            return;
        }
        long positionMs = Math.max(0, controller.getCurrentPosition());
        List<MediaItem> items = MediaItemFactory.fromEntries(
                queue.entries(), Supabase.baseUrl());
        if (items.isEmpty()) {
            pendingError = appContext.getString(
                    R.string.playback_error_no_audio);
            publish();
            return;
        }
        int index = Math.max(0, Math.min(queue.index(), items.size() - 1));
        controller.setMediaItems(items, index, positionMs);
        controller.prepare();
        controller.setPlayWhenReady(true);
        preparedOnce = true;
    }

    private void handleError(PlaybackException error) {
        int httpCode = AudioErrorPolicy.extractHttpCode(error);
        AudioErrorPolicy.Action action = AudioErrorPolicy.classify(
                error.errorCode, httpCode, urlRetries);
        // Sanitized log: codes only — never URLs, headers, or tokens.
        Log.e(TAG, "player error code=" + error.errorCode
                + " http=" + httpCode + " action=" + action);
        if (queue.isEmpty()) {
            pendingError = friendlyError(error, httpCode);
            publish();
            return;
        }
        switch (action) {
            case REFRESH_THEN_RETRY:
                // 401/403 from storage: refresh the session first, then
                // rebuild once. The retry budget is spent up-front so a
                // second failure surfaces instead of looping.
                urlRetries++;
                pendingError = null;
                publish();
                AuthManager.get(appContext).ensureFreshToken(true,
                        (fresh, refreshError) -> {
                            if (fresh != null && refreshError == null) {
                                prepareCurrentFresh();
                                publish();
                            } else if (fresh == null && refreshError == null) {
                                // Refresh token rejected → session cleared.
                                pendingError = appContext.getString(
                                        R.string.playback_error_session);
                                publish();
                            } else {
                                // Offline mid-refresh: keep the session,
                                // surface a network error (no silent retry
                                // with a known-stale token).
                                pendingError = appContext.getString(
                                        R.string.playback_error_network);
                                publish();
                            }
                        });
                return;
            case RETRY_FRESH_URL:
                urlRetries++;
                pendingError = null;
                prepareCurrentFresh();
                publish();
                return;
            case NO_RETRY:
            default:
                pendingError = friendlyError(error, httpCode);
                publish();
        }
    }

    private String friendlyError(PlaybackException error, int httpCode) {
        int code = error.errorCode;
        if (AudioErrorPolicy.isAuthHttpCode(httpCode)) {
            return appContext.getString(R.string.playback_error_session);
        }
        if (code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
                || code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
                || code == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS) {
            return appContext.getString(R.string.playback_error_network);
        }
        if (code == PlaybackException.ERROR_CODE_IO_UNSPECIFIED) {
            return appContext.getString(R.string.playback_error_network);
        }
        if (code == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
                || code == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED
                || code == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED
                || code == PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED) {
            return appContext.getString(R.string.playback_error_player);
        }
        return appContext.getString(R.string.playback_error_generic);
    }

    private void syncIndexFromPlayer(Player player) {
        MediaItem item = player.getCurrentMediaItem();
        if (item != null) {
            int i = queue.indexOfEntry(item.mediaId);
            if (i < 0) {
                i = queue.indexOfTrack(item.mediaId);
            }
            if (i >= 0) {
                queue.setIndex(i);
            }
        }
    }

    private void publish() {
        last = liveState();
        for (Listener l : listeners) {
            l.onPlaybackStateChanged(last);
        }
    }

    private PlaybackState liveState() {
        if (controller == null || queue.isEmpty()) {
            PlaybackState s = PlaybackState.idle()
                    .withMeta("", "", "", null, -1, 0, false, 0, "",
                            queue.revision());
            if (pendingError != null) {
                s = s.withError(pendingError);
            }
            return s;
        }
        PlaybackState.Status status;
        if (pendingError != null) {
            status = PlaybackState.Status.ERROR;
        } else {
            switch (controller.getPlaybackState()) {
                case Player.STATE_BUFFERING:
                    status = PlaybackState.Status.BUFFERING;
                    break;
                case Player.STATE_ENDED:
                    status = PlaybackState.Status.ENDED;
                    break;
                case Player.STATE_READY:
                    status = controller.getPlayWhenReady()
                            ? PlaybackState.Status.PLAYING
                            : PlaybackState.Status.PAUSED;
                    break;
                default:
                    status = PlaybackState.Status.PAUSED;
            }
        }
        Song current = queue.current();
        long pos = Math.max(0, controller.getCurrentPosition());
        long dur = controller.getDuration();
        if (dur == C.TIME_UNSET || dur < 0) {
            dur = 0;
        }
        PlaybackState s = PlaybackState.idle()
                .withMeta(
                        current != null ? current.id : "",
                        current != null ? current.title : "",
                        current != null ? current.artist : "",
                        current != null
                                ? current.coverUrl(Supabase.baseUrl()) : null,
                        queue.index(), queue.size(),
                        controller.getShuffleModeEnabled(),
                        repeatCode(controller.getRepeatMode()),
                        queue.currentEntryId(), queue.revision())
                .withPosition(pos, dur)
                .withStatus(status);
        if (pendingError != null) {
            s = s.withError(pendingError);
        }
        return s;
    }

    private static int repeatCode(int playerRepeatMode) {
        if (playerRepeatMode == Player.REPEAT_MODE_ONE) {
            return 1;
        }
        if (playerRepeatMode == Player.REPEAT_MODE_ALL) {
            return 2;
        }
        return 0;
    }
}
