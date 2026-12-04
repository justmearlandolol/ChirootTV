package id.my.chiroot.tv.ui;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import id.my.chiroot.tv.R;
import id.my.chiroot.tv.auth.AuthManager;
import id.my.chiroot.tv.auth.SessionStore;

/**
 * Hosts the Supabase OAuth redirect {@code chiroottv://auth-callback}.
 * Parses {@code ?code=} / {@code ?error=}, exchanges the code with the
 * stored PKCE verifier (website: {@code caHandleAuthCallback}), then routes
 * to Main (success) or back to Login with a message (failure).
 */
public class AuthCallbackActivity extends AppCompatActivity {

    private static final String TAG = "ChirootAuthCallback";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Uri data = getIntent() != null ? getIntent().getData() : null;
        if (data == null) {
            finish();
            return;
        }

        String error = data.getQueryParameter("error");
        String errorDescription = data.getQueryParameter("error_description");
        String code = data.getQueryParameter("code");

        if (error != null && !error.isEmpty()) {
            String combined = error + " " + (errorDescription == null
                    ? "" : errorDescription);
            boolean cancelled = java.util.regex.Pattern
                    .compile("access_denied|cancelled",
                            java.util.regex.Pattern.CASE_INSENSITIVE)
                    .matcher(combined).find();
            String msg = cancelled
                    ? "Login dibatalkan. Silakan coba lagi."
                    : ("Login gagal: " + (errorDescription != null
                    ? errorDescription : error));
            goLogin(msg);
            return;
        }

        if (code == null || code.isEmpty()) {
            Toast.makeText(this, R.string.auth_callback_failed,
                    Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        // Keystore init (SessionStore) can block — run off the main thread.
        Thread bg = new Thread(() -> {
            SessionStore store = SessionStore.get(getApplicationContext());
            String verifier = store.getPkceVerifier();
            if (verifier == null || verifier.isEmpty()) {
                Log.w(TAG, "PKCE verifier hilang (kemungkinan proses dibunuh)");
                runOnUiThread(() -> goLogin(
                        "Sesi login tidak ditemukan. Silakan login ulang."));
                return;
            }
            AuthManager.get(getApplicationContext())
                    .exchangePkce(code, verifier, (session, err) ->
                            runOnUiThread(() -> {
                                if (isFinishing()) {
                                    return;
                                }
                                if (session != null) {
                                    startActivity(new Intent(
                                            AuthCallbackActivity.this,
                                            MainActivity.class)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                                                    | Intent.FLAG_ACTIVITY_CLEAR_TASK));
                                    finish();
                                } else {
                                    goLogin(err == null
                                            ? getString(R.string.auth_callback_failed)
                                            : err);
                                }
                            }));
        }, "chiroot-auth-callback");
        bg.start();
    }

    private void goLogin(String message) {
        Intent intent = new Intent(this, LoginActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        intent.putExtra(LoginActivity.EXTRA_AUTH_ERROR, message);
        startActivity(intent);
        finish();
    }
}
