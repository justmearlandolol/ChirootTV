package id.my.chiroot.tv.auth;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Log;

import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKeys;

import org.json.JSONObject;

/**
 * Persists the Chiroot session (and the PKCE verifier pending callback)
 * in secure platform storage: EncryptedSharedPreferences with a graceful
 * fallback to private SharedPreferences if the Keystore fails on exotic
 * devices — never plaintext in logs, never world-readable.
 */
public final class SessionStore {

    private static final String TAG = "ChirootSessionStore";
    private static final String SECURE_PREFS = "chiroot_auth_v1_secure";
    private static final String PLAIN_PREFS = "chiroot_auth_v1";
    private static final String KEY_SESSION = "session_json";
    private static final String KEY_PKCE = "pkce_verifier";

    private final SharedPreferences prefs;

    private SessionStore(SharedPreferences prefs) {
        this.prefs = prefs;
    }

    public static SessionStore get(Context context) {
        Context app = context.getApplicationContext();
        try {
            // security-crypto 1.0.0 API: MasterKeys.getOrCreate(spec).
            KeyGenParameterSpec masterKeySpec = new KeyGenParameterSpec.Builder(
                    "chiroot_tv_master_key",
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build();
            String masterKeyAlias = MasterKeys.getOrCreate(masterKeySpec);
            SharedPreferences secure = EncryptedSharedPreferences.create(
                    SECURE_PREFS,
                    masterKeyAlias,
                    app,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM);
            return new SessionStore(secure);
        } catch (Exception e) {
            Log.w(TAG, "EncryptedSharedPreferences gagal, fallback ke private prefs", e);
            return new SessionStore(
                    app.getSharedPreferences(PLAIN_PREFS, Context.MODE_PRIVATE));
        }
    }

    public Session load() {
        try {
            String raw = prefs.getString(KEY_SESSION, null);
            if (raw == null || raw.isEmpty()) {
                return null;
            }
            return Session.fromJson(new JSONObject(raw));
        } catch (Exception e) {
            Log.w(TAG, "Sesi tersimpan tidak valid, dibuang", e);
            return null;
        }
    }

    /**
     * Persist the whole session as ONE JSON string in ONE edit — the access
     * token and the rotated refresh token land atomically (never one without
     * the other). Uses {@code commit()} (synchronous) so the rotated pair is
     * durable on disk before any caller starts using the new access token;
     * a crash between refresh and persist must not strand the old refresh
     * token (Supabase rotation would reject it on the next grant).
     *
     * @return true when the write reached disk.
     */
    public boolean save(Session session) {
        try {
            return prefs.edit()
                    .putString(KEY_SESSION, session.toJson().toString())
                    .commit();
        } catch (Exception e) {
            Log.w(TAG, "Gagal menyimpan sesi", e);
            return false;
        }
    }

    public void clear() {
        prefs.edit().remove(KEY_SESSION).remove(KEY_PKCE).apply();
    }

    public void savePkceVerifier(String verifier) {
        prefs.edit().putString(KEY_PKCE, verifier).apply();
    }

    public String getPkceVerifier() {
        return prefs.getString(KEY_PKCE, null);
    }

    public void clearPkceVerifier() {
        prefs.edit().remove(KEY_PKCE).apply();
    }
}
