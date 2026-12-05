package id.my.chiroot.tv.ui;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import id.my.chiroot.tv.R;
import id.my.chiroot.tv.auth.AuthManager;

/**
 * Splash / Preloader — restores the Chiroot session, then routes to
 * {@link MainActivity} (signed in) or {@link LoginActivity}. Network
 * failures surface a retry panel; the user is never stuck on an endless
 * loading screen.
 */
public class SplashActivity extends AppCompatActivity {

    private static final long RESTORE_TIMEOUT_MS = 15_000L;
    /** Always show the splash for at least this long (no jarring flash). */
    private static final long MIN_SPLASH_MS = 1_500L;

    /** Keystore init must never touch the main thread. */
    private static final ExecutorService BG = Executors.newCachedThreadPool();

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean settled;
    private long startedAtMs;

    private View loading;
    private View errorPanel;
    private TextView status;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        startedAtMs = android.os.SystemClock.uptimeMillis();
        setContentView(R.layout.activity_splash);

        loading = findViewById(R.id.splash_loading);
        errorPanel = findViewById(R.id.splash_error);
        status = findViewById(R.id.splash_status);

        ImageView logo = findViewById(R.id.splash_logo);
        logo.setAlpha(0f);
        logo.setScaleX(0.92f);
        logo.setScaleY(0.92f);
        logo.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(550).start();

        Button retry = findViewById(R.id.splash_retry);
        retry.setOnClickListener(v -> {
            errorPanel.setVisibility(View.GONE);
            loading.setVisibility(View.VISIBLE);
            runRestore();
        });

        runRestore();
    }

    private void runRestore() {
        settled = false;
        status.setText(R.string.splash_restoring);

        handler.postDelayed(() -> {
            if (!settled) {
                showError(getString(R.string.splash_error_network));
            }
        }, RESTORE_TIMEOUT_MS);

        // AuthManager.get → SessionStore → EncryptedSharedPreferences/Keystore:
        // first use can block (seconds to forever on broken keystores).
        // Run it off the main thread; hop back for UI decisions.
        BG.execute(() -> AuthManager.get(getApplicationContext())
                .restore((result, session, message) -> handler.post(() -> {
                    if (settled || isFinishing()) {
                        return;
                    }
                    settled = true;
                    // Respect the minimum splash display time before routing.
                    long elapsed = android.os.SystemClock.uptimeMillis() - startedAtMs;
                    long wait = Math.max(0L, MIN_SPLASH_MS - elapsed);
                    handler.postDelayed(() -> {
                        if (isFinishing()) {
                            return;
                        }
                        switch (result) {
                            case OK:
                                openMain();
                                break;
                            case NO_SESSION:
                                openLogin(null);
                                break;
                            case NETWORK_ERROR:
                                showError(message == null
                                        ? getString(R.string.splash_error_network)
                                        : message);
                                break;
                        }
                    }, wait);
                })));
    }

    private void showError(String message) {
        settled = true;
        loading.setVisibility(View.GONE);
        errorPanel.setVisibility(View.VISIBLE);
        TextView msg = findViewById(R.id.splash_error_msg);
        msg.setText(message);
        Button retry = findViewById(R.id.splash_retry);
        retry.requestFocus();
    }

    private void openMain() {
        startActivity(new Intent(this, MainActivity.class));
        finish();
    }

    private void openLogin(String authError) {
        Intent intent = new Intent(this, LoginActivity.class);
        if (authError != null) {
            intent.putExtra(LoginActivity.EXTRA_AUTH_ERROR, authError);
        }
        startActivity(intent);
        finish();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
