package id.my.chiroot.tv.auth;

import android.content.Context;
import android.text.TextUtils;
import android.util.Log;

import org.json.JSONObject;

import id.my.chiroot.tv.net.Http;
import id.my.chiroot.tv.net.Supabase;

/**
 * Session lifecycle: restore on launch, proactive refresh (60s margin —
 * same as the website's {@code caEnsureFreshToken}), PKCE exchange,
 * QR magic-link verification, and sign-out.
 */
public final class AuthManager {

    private static final String TAG = "ChirootAuth";

    public enum RestoreResult {
        /** Valid (or freshly refreshed) session. */
        OK,
        /** No session, or the stored session is no longer acceptable. */
        NO_SESSION,
        /** Network failure — session kept, user may retry. */
        NETWORK_ERROR
    }

    public interface RestoreCallback {
        void onDone(RestoreResult result, Session session, String message);
    }

    public interface SessionCallback {
        void onDone(Session session, String error);
    }

    private static volatile AuthManager instance;

    private final SessionStore store;
    private Session current;

    private AuthManager(Context context) {
        store = SessionStore.get(context.getApplicationContext());
        current = store.load();
    }

    public static AuthManager get(Context context) {
        if (instance == null) {
            synchronized (AuthManager.class) {
                if (instance == null) {
                    instance = new AuthManager(context);
                }
            }
        }
        return instance;
    }

    public Session current() {
        return current;
    }

    public boolean isSignedIn() {
        return current != null && !TextUtils.isEmpty(current.userId);
    }

    /**
     * Restore the stored session for the splash screen. Proactively refreshes
     * when the access token expires within 60 seconds (website parity).
     */
    public void restore(final RestoreCallback cb) {
        Session session = store.load();
        current = session;
        if (session == null) {
            cb.onDone(RestoreResult.NO_SESSION, null, null);
            return;
        }
        if (!session.isExpiringSoon()) {
            cb.onDone(RestoreResult.OK, session, null);
            return;
        }
        if (TextUtils.isEmpty(session.refreshToken)) {
            store.clear();
            current = null;
            cb.onDone(RestoreResult.NO_SESSION, null, null);
            return;
        }
        Supabase.refresh(session.refreshToken, (code, body, transportError) -> {
            if (transportError != null) {
                // Keep the session — offline launch should not log the user out.
                cb.onDone(RestoreResult.NETWORK_ERROR, session, transportError);
                return;
            }
            if (code >= 200 && code < 300 && body != null
                    && !body.optString("access_token").isEmpty()) {
                Session refreshed = mergeRefresh(session, body);
                current = refreshed;
                store.save(refreshed);
                cb.onDone(RestoreResult.OK, refreshed, null);
            } else if (code == 400 || code == 401 || code == 403) {
                // Refresh token invalid/expired/revoked → clean slate.
                store.clear();
                current = null;
                cb.onDone(RestoreResult.NO_SESSION, null,
                        Supabase.errorMessage(body, code));
            } else {
                cb.onDone(RestoreResult.NETWORK_ERROR, session,
                        Supabase.errorMessage(body, code));
            }
        });
    }

    private static Session mergeRefresh(Session previous, JSONObject data) {
        String accessToken = data.optString("access_token", previous.accessToken);
        String refreshToken = data.optString("refresh_token", "");
        if (refreshToken.isEmpty()) {
            refreshToken = previous.refreshToken;
        }
        long expiresAtMs = data.optLong("expires_at", 0L);
        if (expiresAtMs == 0) {
            long expiresIn = data.optLong("expires_in", 3600L);
            expiresAtMs = System.currentTimeMillis() + expiresIn * 1000L;
        } else if (expiresAtMs < 1_000_000_000_000L) {
            expiresAtMs *= 1000L;
        }
        JSONObject user = data.optJSONObject("user");
        String userId = previous.userId;
        String email = previous.email;
        if (user != null && !user.optString("id").isEmpty()
                && user.optString("id").equals(previous.userId)) {
            if (!user.optString("email").isEmpty()) {
                email = user.optString("email");
            }
        }
        return new Session(accessToken, refreshToken, expiresAtMs, userId, email);
    }

    /** Persist a session produced by the QR flow or the Google PKCE callback. */
    public void saveSession(Session session) {
        current = session;
        store.save(session);
    }

    /** QR flow: exchange the one-time token_hash from qr_login_client_claim. */
    public void verifyMagicLink(String tokenHash, SessionCallback cb) {
        Supabase.verifyMagicLink(tokenHash, (code, body, transportError) -> {
            if (transportError != null) {
                cb.onDone(null, transportError);
                return;
            }
            Session session = body == null ? null : Session.fromJson(body);
            if (code >= 200 && code < 300 && session != null) {
                saveSession(session);
                cb.onDone(session, null);
            } else {
                cb.onDone(null, Supabase.errorMessage(body, code));
            }
        });
    }

    /** Google flow: exchange the OAuth authorization code (PKCE). */
    public void exchangePkce(String authCode, String codeVerifier,
                             SessionCallback cb) {
        Supabase.exchangePkce(authCode, codeVerifier, (code, body, transportError) -> {
            if (transportError != null) {
                cb.onDone(null, transportError);
                return;
            }
            Session session = body == null ? null : Session.fromJson(body);
            if (code >= 200 && code < 300 && session != null) {
                saveSession(session);
                store.clearPkceVerifier();
                cb.onDone(session, null);
            } else {
                Log.w(TAG, "PKCE exchange gagal: HTTP " + code);
                cb.onDone(null, Supabase.errorMessage(body, code));
            }
        });
    }

    /** Sign out: server logout (best effort) + wipe local secure storage. */
    public void logout(final Runnable done) {
        Session session = current;
        current = null;
        store.clear();
        if (session == null || session.accessToken.isEmpty()) {
            if (done != null) {
                done.run();
            }
            return;
        }
        Supabase.logout(session.accessToken, (code, body, transportError) -> {
            if (done != null) {
                done.run();
            }
        });
    }
}
