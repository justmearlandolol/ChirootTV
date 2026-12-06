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
                int i = queue.indexOfTrack(item.mediaId);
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
            List<MediaItem> items =
                    MediaItemFactory.fromQueue(playable, Supabase.baseUrl());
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

    /** Append at the end of the queue (plays after the current track). */
    public void addToQueue(Song song) {
        if (song == null || song.audioUrl(Supabase.baseUrl()) == null) {
            return;
        }
        queue.addLast(song);
        if (controller != null && preparedOnce) {
            MediaItem item = MediaItemFactory.fromSong(song, Supabase.baseUrl());
            if (item != null) {
                controller.addMediaItem(item);
            }
        }
        publish();
    }

    /** Insert right after the current track. */
    public void playNext(Song song) {
        if (song == null || song.audioUrl(Supabase.baseUrl()) == null) {
            return;
        }
        queue.addNext(song);
        if (controller != null && preparedOnce) {
            MediaItem item = MediaItemFactory.fromSong(song, Supabase.baseUrl());
            if (item != null) {
                int at = Math.min(controller.getCurrentMediaItemIndex() + 1,
                        controller.getMediaItemCount());
                controller.addMediaItem(at, item);
            }
        }
        publish();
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

    private void prepareCurrentFresh() {
        if (controller == null || queue.isEmpty()) {
            return;
        }
        List<MediaItem> items =
                MediaItemFactory.fromQueue(queue.snapshot(), Supabase.baseUrl());
        int index = Math.max(0, Math.min(queue.index(), items.size() - 1));
        controller.setMediaItems(items, index, 0);
        controller.prepare();
        controller.setPlayWhenReady(true);
        preparedOnce = true;
    }

    private void handleError(PlaybackException error) {
        Log.e(TAG, "player error code=" + error.errorCode
                + " msg=" + error.getMessage());
        if (urlRetries < 1 && !queue.isEmpty()) {
            // Expired/broken URL: rebuild once from the source of truth.
            urlRetries++;
            pendingError = null;
            prepareCurrentFresh();
            publish();
            return;
        }
        pendingError = friendlyError(error);
        publish();
    }

    private String friendlyError(PlaybackException error) {
        int code = error.errorCode;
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
            int i = queue.indexOfTrack(item.mediaId);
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
            PlaybackState s = PlaybackState.idle();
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
                        repeatCode(controller.getRepeatMode()))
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
