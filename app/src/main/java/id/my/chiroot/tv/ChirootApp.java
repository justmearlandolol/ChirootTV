package id.my.chiroot.tv;

import android.app.Application;

import java.util.concurrent.Executors;

import id.my.chiroot.tv.auth.AuthManager;

/**
 * Pre-warms the auth/Keystore stack on a background thread the moment the
 * process starts. EncryptedSharedPreferences + AndroidKeyStore first-use
 * key generation can block for seconds (or deadlock on exotic devices);
 * doing it off the main thread guarantees every Activity reaches its first
 * frame immediately.
 */
public class ChirootApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                AuthManager.get(this);
            } catch (Throwable t) {
                // Fallback lives in SessionStore — never crash the process here.
            }
        });
    }
}
