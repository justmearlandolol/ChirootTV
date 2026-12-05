package id.my.chiroot.tv.ui;

import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import java.util.Locale;

import id.my.chiroot.tv.R;
import id.my.chiroot.tv.auth.AuthManager;
import id.my.chiroot.tv.auth.GoogleLogin;
import id.my.chiroot.tv.auth.QrLoginManager;
import id.my.chiroot.tv.auth.SessionStore;
import id.my.chiroot.tv.util.QrEncoder;

/**
 * Login — QR Code session (same flow & payload as website welcome.html)
 * plus Google sign-in via Supabase OAuth PKCE. Fully D-pad navigable:
 * focus defaults to the Google button, the lime focus ring is the visual
 * anchor, and BACK exits the app predictably.
 */
public class LoginActivity extends AppCompatActivity {

    public static final String EXTRA_AUTH_ERROR = "auth_error";

    private final Handler handler = new Handler(Looper.getMainLooper());

    private QrLoginManager qrManager;
    private ImageView qrImage;
    private View overlay;
    private ProgressBar overlayProgress;
    private TextView overlayText;
    private TextView pairCode;
    private TextView timer;
    private TextView status;
    private Button reloadButton;
    private Button googleButton;

    private Runnable tickRunnable;
    private long expiresAtMs;
    private QrLoginManager.Phase phase = QrLoginManager.Phase.CREATING;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_login);

        qrImage = findViewById(R.id.login_qr_image);
        overlay = findViewById(R.id.login_qr_overlay);
        overlayProgress = findViewById(R.id.login_qr_progress);
        overlayText = findViewById(R.id.login_qr_overlay_text);
        pairCode = findViewById(R.id.login_pair_code);
        timer = findViewById(R.id.login_timer);
        status = findViewById(R.id.login_status);
        reloadButton = findViewById(R.id.login_reload);
        googleButton = findViewById(R.id.login_google);

        qrManager = new QrLoginManager(this);
        qrManager.setListener(this::applyState);

        reloadButton.setOnClickListener(v -> {
            resetQrUi();
            qrManager.start();
        });
        googleButton.setOnClickListener(v -> startGoogleLogin());

        String authError = getIntent().getStringExtra(EXTRA_AUTH_ERROR);
        if (authError != null && !authError.isEmpty()) {
            status.setText(authError);
        }

        findViewById(R.id.login_guest).setOnClickListener(v -> {
            // Browse the public catalog without a session (RLS-enforced).
            startActivity(new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            finish();
        });

        googleButton.requestFocus();
    }

    @Override
    protected void onStart() {
        super.onStart();
        resetQrUi();
        qrManager.start();
    }

    @Override
    protected void onStop() {
        stopTicker();
        qrManager.stop();
        super.onStop();
    }

    private void resetQrUi() {
        stopTicker();
        phase = QrLoginManager.Phase.CREATING;
        expiresAtMs = 0;
        qrImage.setVisibility(View.INVISIBLE);
        overlay.setVisibility(View.VISIBLE);
        overlayProgress.setVisibility(View.VISIBLE);
        overlayText.setText(R.string.login_qr_creating);
        pairCode.setText("----");
        timer.setText("--:--");
        status.setText(R.string.login_qr_creating);
    }

    private void applyState(QrLoginManager.State state) {
        if (isFinishing()) {
            return;
        }
        phase = state.phase;
        switch (state.phase) {
            case CREATING:
                overlay.setVisibility(View.VISIBLE);
                overlayProgress.setVisibility(View.VISIBLE);
                overlayText.setText(R.string.login_qr_creating);
                status.setText(R.string.login_qr_creating);
                break;

            case READY: {
                expiresAtMs = state.expiresAtMs;
                pairCode.setText(state.pairCode);
                if (state.qrUrl != null) {
                    Bitmap bitmap = QrEncoder.encode(state.qrUrl, 768);
                    if (bitmap != null) {
                        qrImage.setImageBitmap(bitmap);
                        qrImage.setVisibility(View.VISIBLE);
                    }
                }
                overlay.setVisibility(View.GONE);
                status.setText(R.string.login_qr_pending_status);
                startTicker();
                break;
            }

            case SCANNED:
                status.setText(R.string.login_qr_scanned);
                // keep QR + pair code visible for the on-screen confirmation
                break;

            case EXPIRED:
                stopTicker();
                overlay.setVisibility(View.VISIBLE);
                overlayProgress.setVisibility(View.GONE);
                overlayText.setText(R.string.login_qr_expired);
                status.setText(R.string.login_qr_expired);
                reloadButton.requestFocus();
                break;

            case CANCELLED:
                overlay.setVisibility(View.VISIBLE);
                overlayProgress.setVisibility(View.GONE);
                overlayText.setText(R.string.login_qr_cancelled);
                status.setText(R.string.login_qr_cancelled);
                reloadButton.requestFocus();
                break;

            case ERROR:
                overlay.setVisibility(View.VISIBLE);
                overlayProgress.setVisibility(View.GONE);
                overlayText.setText(state.message);
                status.setText(state.message);
                reloadButton.requestFocus();
                break;

            case SUCCESS:
                stopTicker();
                status.setText(R.string.login_success);
                overlay.setVisibility(View.VISIBLE);
                overlayProgress.setVisibility(View.VISIBLE);
                overlayText.setText(R.string.login_success);
                startActivity(new Intent(this, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                                | Intent.FLAG_ACTIVITY_CLEAR_TASK));
                finish();
                break;
        }
    }

    private void startTicker() {
        stopTicker();
        tickRunnable = new Runnable() {
            @Override
            public void run() {
                long remaining = expiresAtMs - System.currentTimeMillis();
                if (remaining <= 0) {
                    timer.setText("00:00");
                    return;
                }
                long totalSec = (remaining + 999) / 1000;
                long m = totalSec / 60;
                long s = totalSec % 60;
                timer.setText(String.format(Locale.US, "%02d:%02d", m, s));
                handler.postDelayed(this, 1_000L);
            }
        };
        handler.postDelayed(tickRunnable, 0L);
    }

    private void stopTicker() {
        if (tickRunnable != null) {
            handler.removeCallbacks(tickRunnable);
            tickRunnable = null;
        }
    }

    private void startGoogleLogin() {
        status.setText(R.string.login_google_preparing);
        googleButton.setEnabled(false);
        GoogleLogin.start(this, SessionStore.get(this), error -> {
            if (googleButton != null) {
                googleButton.setEnabled(true);
            }
            if (error != null) {
                status.setText(error);
            } else {
                status.setText(R.string.login_google_preparing);
            }
        });
    }
}
