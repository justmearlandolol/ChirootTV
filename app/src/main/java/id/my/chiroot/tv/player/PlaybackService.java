package id.my.chiroot.tv.player;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;

/**
 * Central Media3 playback service — owns the single ExoPlayer instance and
 * MediaSession (audio focus, becoming-noisy, wake mode configured here).
 * UI talks to it through {@link MusicPlayerManager}'s MediaController, so
 * playback survives navigation and app backgrounding.
 */
public class PlaybackService extends MediaSessionService {

    private MediaSession mediaSession;
    private ExoPlayer player;

    private static final String TAG = "PlaybackService";

    @Override
    public void onCreate() {
        super.onCreate();
        android.util.Log.d(TAG, "onCreate");
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .setUsage(C.USAGE_MEDIA)
                .build();
        player = new ExoPlayer.Builder(this)
                .setAudioAttributes(attrs, true /* handle audio focus */)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_LOCAL)
                .build();
        // Never autoplay without an explicit user action.
        player.setPlayWhenReady(false);

        // Notification/session tap → Now Playing screen.
        PendingIntent sessionActivity = PendingIntent.getActivity(
                this, 0,
                new android.content.Intent(this,
                        id.my.chiroot.tv.ui.NowPlayingActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        mediaSession = new MediaSession.Builder(this, player)
                .setSessionActivity(sessionActivity)
                .build();
    }

    @Override
    public MediaSession onGetSession(MediaSession.ControllerInfo controllerInfo) {
        android.util.Log.d(TAG, "onGetSession session="
                + (mediaSession != null));
        return mediaSession;
    }

    @Override
    public void onTaskRemoved(android.content.Intent rootIntent) {
        // Keep playing only while audio is actually running; otherwise stop
        // so a restarted app never surprises the user with autoplay.
        if (player == null || !player.getPlayWhenReady()
                || player.getPlaybackState() == Player.STATE_ENDED) {
            stopSelf();
        }
    }

    @Override
    public void onDestroy() {
        android.util.Log.d(TAG, "onDestroy");
        if (mediaSession != null) {
            mediaSession.release();
            mediaSession = null;
        }
        if (player != null) {
            player.release();
            player = null;
        }
        super.onDestroy();
    }

    /** Service component for SessionToken construction. */
    public static ComponentName component(Context context) {
        return new ComponentName(context, PlaybackService.class);
    }
}
