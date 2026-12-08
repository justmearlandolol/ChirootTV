package id.my.chiroot.tv.ui;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import id.my.chiroot.tv.R;
import id.my.chiroot.tv.player.MusicPlayerManager;
import id.my.chiroot.tv.player.PlaybackState;
import id.my.chiroot.tv.util.CoverLoader;

/**
 * Full Now Playing screen (Milestone D): large artwork, title/artist,
 * bottom transport row with a D-pad-friendly seek bar, shuffle/repeat.
 * The queue button opens the dedicated {@link QueueActivity} (Milestone E).
 * Renders ONLY {@link PlaybackState} from {@link MusicPlayerManager} —
 * never fakes progress.
 */
public class NowPlayingActivity extends AppCompatActivity {

    /** Open Now Playing when something is active; honest toast otherwise. */
    public static void open(android.content.Context context) {
        if (MusicPlayerManager.get(context).getState().isActive()) {
            context.startActivity(new android.content.Intent(
                    context, NowPlayingActivity.class));
        } else {
            android.widget.Toast.makeText(context,
                    R.string.playback_idle, android.widget.Toast.LENGTH_SHORT)
                    .show();
        }
    }

    private MusicPlayerManager manager;
    private ImageView art;
    private TextView stateView;
    private TextView titleView;
    private TextView artistView;
    private TextView queueSummary;
    private View errorPanel;
    private TextView errorText;
    private Button retryBtn;
    private TextView posView;
    private TextView durView;
    private SeekBar seek;
    private ImageButton shuffleBtn;
    private ImageButton prevBtn;
    private ImageButton playBtn;
    private ImageButton nextBtn;
    private ImageButton repeatBtn;
    private ImageButton queueBtn;

    private final Handler tick = new Handler(Looper.getMainLooper());
    private boolean userSeeking;

    private final MusicPlayerManager.Listener stateListener = this::render;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            PlaybackState st = manager.getState();
            if (!userSeeking) {
                render(st);
            }
            if (st.isActive()) {
                // CI reads real position/status from logcat (uiautomator
                // cannot dump a hierarchy whose text changes every tick).
                android.util.Log.d("PlaybackTick",
                        "pos=" + (st.positionMs / 1000)
                                + " status=" + st.status
                                + " cqsize=" + manager.getTimelineCount()
                                + " qsize=" + st.queueSize
                                + " title=" + st.title);
            }
            tick.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_now_playing);
        manager = MusicPlayerManager.get(this);

        art = findViewById(R.id.np_art);
        stateView = findViewById(R.id.np_state);
        titleView = findViewById(R.id.np_title_text);
        artistView = findViewById(R.id.np_artist);
        queueSummary = findViewById(R.id.np_queue_summary);
        errorPanel = findViewById(R.id.np_error_panel);
        errorText = findViewById(R.id.np_error_text);
        retryBtn = findViewById(R.id.np_retry);
        posView = findViewById(R.id.np_pos);
        durView = findViewById(R.id.np_dur);
        seek = findViewById(R.id.np_seek);
        shuffleBtn = findViewById(R.id.np_shuffle);
        prevBtn = findViewById(R.id.np_prev);
        playBtn = findViewById(R.id.np_play);
        nextBtn = findViewById(R.id.np_next);
        repeatBtn = findViewById(R.id.np_repeat);
        queueBtn = findViewById(R.id.np_queue_btn);

        playBtn.setOnClickListener(v -> manager.togglePlayPause());
        prevBtn.setOnClickListener(v -> manager.previous());
        nextBtn.setOnClickListener(v -> manager.next());
        shuffleBtn.setOnClickListener(v -> {
            PlaybackState s = manager.getState();
            manager.setShuffle(!s.shuffle);
        });
        repeatBtn.setOnClickListener(v -> manager.cycleRepeat());
        retryBtn.setOnClickListener(v -> manager.retry());
        // Milestone E: the queue button opens the dedicated queue screen.
        queueBtn.setOnClickListener(v -> QueueActivity.open(this));

        seek.setMax(1000);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress,
                                          boolean fromUser) {
                if (fromUser && !userSeeking) {
                    // Live seek only — never touches play/pause state.
                    PlaybackState s = manager.getState();
                    if (s.durationMs > 0) {
                        manager.seekTo(s.durationMs * progress / 1000);
                    }
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                userSeeking = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                userSeeking = false;
                PlaybackState s = manager.getState();
                if (s.durationMs > 0) {
                    manager.seekTo(s.durationMs * bar.getProgress() / 1000);
                }
            }
        });

        // D-pad relationships: controls row ↔ seek bar. Queue button focus
        // resolves by geometry; hidden queue panel views are skipped.
        seek.setNextFocusUpId(R.id.np_play);
        playBtn.setNextFocusDownId(R.id.np_seek);

        // Deterministic entry focus: play/pause.
        playBtn.requestFocus();
    }

    @Override
    protected void onStart() {
        super.onStart();
        manager.addListener(stateListener);
        tick.post(ticker);
    }

    @Override
    protected void onStop() {
        manager.removeListener(stateListener);
        tick.removeCallbacks(ticker);
        super.onStop();
    }

    // Dedupe caches: re-setting identical text/icons every tick fires
    // accessibility events that make uiautomator dumps fail with
    // "could not get idle state" while playback runs.
    private PlaybackState.Status lastStatus;
    private String lastTitle;
    private String lastArtist;
    private String lastArtwork;
    private int lastRepeatRes = -1;
    private String lastQueueSummary;
    private int lastQueueSize = -1;
    private int lastQueueIndex = -1;
    private String lastDurLabel;
    private String lastPosLabel;
    private String lastErrorText;

    private void render(PlaybackState s) {
        if (s == null) {
            return;
        }
        // Metadata (only when actually changed)
        String title = s.title.isEmpty()
                ? getString(R.string.playback_idle) : s.title;
        if (!title.equals(lastTitle)) {
            lastTitle = title;
            titleView.setText(title);
        }
        String artist = s.artist == null ? "" : s.artist;
        if (!artist.equals(lastArtist)) {
            lastArtist = artist;
            artistView.setText(artist);
        }
        String artwork = s.artworkUrl == null ? "" : s.artworkUrl;
        if (!artwork.equals(lastArtwork)) {
            lastArtwork = artwork;
            if (!artwork.isEmpty()) {
                CoverLoader.load(artwork, art);
            } else {
                art.setImageResource(R.mipmap.ic_launcher);
            }
        }

        // State label + play icon (only on real state transitions)
        if (s.status != lastStatus) {
            lastStatus = s.status;
            switch (s.status) {
                case PLAYING:
                    stateView.setText(R.string.np_state_playing);
                    playBtn.setImageResource(android.R.drawable.ic_media_pause);
                    break;
                case BUFFERING:
                    stateView.setText(R.string.np_state_buffering);
                    playBtn.setImageResource(android.R.drawable.ic_media_pause);
                    break;
                case PAUSED:
                    stateView.setText(R.string.np_state_paused);
                    playBtn.setImageResource(android.R.drawable.ic_media_play);
                    break;
                case ENDED:
                    stateView.setText(R.string.np_state_ended);
                    playBtn.setImageResource(android.R.drawable.ic_media_play);
                    break;
                case ERROR:
                    stateView.setText(R.string.np_state_error);
                    playBtn.setImageResource(android.R.drawable.ic_media_play);
                    break;
                case IDLE:
                default:
                    stateView.setText(R.string.np_state_paused);
                    playBtn.setImageResource(android.R.drawable.ic_media_play);
                    break;
            }
        }

        // Error panel with real retry — focus the retry so D-pad users can
        // recover without hunting (only when entering the error state).
        if (s.status == PlaybackState.Status.ERROR) {
            boolean fresh = errorPanel.getVisibility() != View.VISIBLE;
            errorPanel.setVisibility(View.VISIBLE);
            String err = s.errorMessage != null
                    ? s.errorMessage : getString(R.string.playback_error_generic);
            if (fresh || !err.equals(lastErrorText)) {
                lastErrorText = err;
                errorText.setText(err);
            }
            if (fresh) {
                retryBtn.requestFocus();
            }
        } else {
            errorPanel.setVisibility(View.GONE);
            lastErrorText = null;
        }

        // Progress (only real player position)
        if (!userSeeking) {
            int p = s.durationMs > 0
                    ? (int) (s.positionMs * 1000 / s.durationMs) : 0;
            seek.setProgress(Math.max(0, Math.min(1000, p)));
            String pos = s.positionLabel();
            if (!pos.equals(lastPosLabel)) {
                lastPosLabel = pos;
                posView.setText(pos);
            }
            String dur = s.durationLabel();
            if (!dur.equals(lastDurLabel)) {
                lastDurLabel = dur;
                durView.setText(dur);
            }
        }

        // Toggles
        shuffleBtn.setAlpha(s.shuffle ? 1f : 0.55f);
        int repeatRes;
        float repeatAlpha;
        if (s.repeatMode == 1) {
            repeatRes = R.drawable.ic_repeat_one;
            repeatAlpha = 1f;
        } else if (s.repeatMode == 2) {
            repeatRes = R.drawable.ic_repeat;
            repeatAlpha = 1f;
        } else {
            repeatRes = R.drawable.ic_repeat;
            repeatAlpha = 0.55f;
        }
        repeatBtn.setAlpha(repeatAlpha);
        if (repeatRes != lastRepeatRes) {
            lastRepeatRes = repeatRes;
            repeatBtn.setImageResource(repeatRes);
        }

        // Queue panel (rebuild only when queue/index actually changed —
        // submitting every 500ms keeps the view hierarchy never-idle)
        String qSummary = getString(R.string.np_queue_count,
                Math.max(0, s.queueIndex + 1), s.queueSize);
        if (!qSummary.equals(lastQueueSummary)) {
            lastQueueSummary = qSummary;
            queueSummary.setText(qSummary);
        }
        if (s.queueSize != lastQueueSize || s.queueIndex != lastQueueIndex) {
            lastQueueSize = s.queueSize;
            lastQueueIndex = s.queueIndex;
        }
    }
}
