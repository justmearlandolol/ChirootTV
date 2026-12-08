package id.my.chiroot.tv.auth;

import android.content.Context;
import android.text.TextUtils;
import android.util.Log;

import org.json.JSONObject;

import java.util.List;

import id.my.chiroot.tv.net.Supabase;

/**
 * Session lifecycle: restore on launch, proactive + reactive refresh
 * (60s margin — same as the website's {@code caEnsureFreshToken}), PKCE
 * exchange, QR magic-link verification, and sign-out.
 *
 * <p><b>Long-session fix.</b> Supabase access tokens live {@code jwt_exp =
 * 3600}s (1 hour). Previously the token was only refreshed once, at splash
 * restore; every later authenticated request reused the in-memory token
 * until the server rejected it with {@code Expired JWT} / {@code JWT not
 * found} (~1–2h into a session). Now every authenticated request path goes
 * through {@link #ensureFreshToken} (proactive) and {@link Supabase} retries
 * once after a forced refresh on a 401/403 auth rejection (reactive).</p>
 *
 * <p><b>Rotation safety.</b> Refresh-token rotation is enabled server-side:
 * each grant returns a new refresh token and invalidates the old one. All
 * refreshes are single-flight ({@link TokenRefreshPolicy.Flight}) — concurrent
 * callers join one network grant instead of racing the same refresh token.
 * The new pair is persisted as one atomic {@link SessionStore#save} before
 * any waiter is released, and a refresh result is discarded when the stored
 * session changed underneath it (logout / fresh login).</p>
 *
 * <p><b>Failure handling.</b> Network/5xx refresh failures keep the stored
 * session untouched (offline must not log the user out); only an explicit
 * server rejection of the refresh token clears it. Tokens are never logged —
 * only HTTP codes and outcome kinds.</p>
 */
public final class AuthManager implements Supabase.AuthRefresher {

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

    /**
     * Result of {@link #ensureFreshToken}. {@code session == null} means no
     * usable session (guest, or refresh token rejected). {@code error != null}
     * means the refresh attempt failed for a non-fatal reason (network/5xx):
     * the stored session was kept, but callers must NOT treat its access
     * token as fresh — surface the error instead of issuing the request
     * with a known-stale token.
     */
    public interface FreshCallback {
        void onDone(Session session, String error);
    }

    private static volatile AuthManager instance;

    private final SessionStore store;
    private volatile Session current;

    /** Single-flight: concurrent ensureFreshToken callers share one grant. */
    private final TokenRefreshPolicy.Flight<FreshCallback> flight =
            new TokenRefreshPolicy.Flight<>();
    /** Refresh-token snapshot of the in-flight grant (rotation guard). */
    private String flightRefreshToken;
    /**
     * Monotonic flight generation. A late completion from a superseded
     * flight (e.g. logout drained it, a new flight started) must not drain
     * the new flight's waiters — it is discarded instead.
     */
    private int flightGeneration;

    private AuthManager(Context context) {
        store = SessionStore.get(context.getApplicationContext());
        current = store.load();
        // Reactive path: Supabase retries a 401/403 auth rejection once
        // after a forced refresh through this manager.
        Supabase.setAuthRefresher(this);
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
        Session s = current;
        return s != null && !TextUtils.isEmpty(s.userId);
    }

    /**
     * Return a session whose access token is fresh (not expiring within the
     * 60s margin), refreshing first when necessary. Guests (no session)
     * complete immediately with {@code session == null} and no network call,
     * so public-catalog loads never pay for auth.
     */
    public void ensureFreshToken(final FreshCallback cb) {
        ensureFreshToken(false, cb);
    }

    /**
     * @param force refresh even when the token is not expiring soon — used
     *               after a server-side 401/403 rejection, where the local
     *               expiry estimate may be wrong (clock skew, server-side
     *               revocation).
     */
    public void ensureFreshToken(final boolean force, final FreshCallback cb) {
        Session session = current;
        if (session == null) {
            cb.onDone(null, null);
            return;
        }
        if (!force && !TokenRefreshPolicy.shouldRefresh(
                session, System.currentTimeMillis())) {
            cb.onDone(session, null);
            return;
        }
        if (TextUtils.isEmpty(session.refreshToken)) {
            // Cannot refresh — drop the unusable session rather than
            // sending a doomed token on every request.
            store.clear();
            current = null;
            cb.onDone(null, null);
            return;
        }
        boolean starter = flight.join(cb);
        if (!starter) {
            return; // joined the in-flight grant; drained on completion
        }
        flightRefreshToken = session.refreshToken;
        final String refreshToken = session.refreshToken;
        final int generation = ++flightGeneration;
        Log.d(TAG, "refreshing access token (force=" + force + ")");
        Supabase.refresh(refreshToken, (code, body, transportError) -> {
            onRefreshResult(session, refreshToken, generation, code, body,
                    transportError);
        });
    }

    private void onRefreshResult(Session previous, String usedRefreshToken,
                                 int generation, int code, JSONObject body,
                                 String transportError) {
        if (generation != flightGeneration) {
            // Superseded flight (logout / newer flight): never drain the
            // current flight's waiters with a stale result.
            Log.w(TAG, "stale refresh completion discarded");
            return;
        }
        List<FreshCallback> waiters = flight.drain();
        boolean rotated = flightRefreshToken != null
                && flightRefreshToken.equals(usedRefreshToken);
        flightRefreshToken = null;

        if (transportError != null || code == 0) {
            // Offline mid-refresh: keep the stored session untouched.
            Log.w(TAG, "refresh network failure HTTP " + code
                    + " — session kept");
            Session kept = current;
            for (FreshCallback cb : waiters) {
                cb.onDone(kept, transportError);
            }
            return;
        }
        if (code >= 200 && code < 300 && body != null
                && !body.optString("access_token").isEmpty()) {
            Session refreshed = TokenRefreshPolicy.mergeRefresh(
                    previous, body, System.currentTimeMillis());
            // Rotation guard: if logout / a fresh login replaced the
            // session while the grant was in flight, discard this result
            // instead of resurrecting the old account's tokens.
            Session now = current;
            if (!rotated || now == null
                    || !usedRefreshToken.equals(now.refreshToken)) {
                Log.w(TAG, "refresh result discarded (session changed)");
                for (FreshCallback cb : waiters) {
                    cb.onDone(now, null);
                }
                return;
            }
            // Atomic persist BEFORE releasing waiters: the new pair is
            // durable before any request uses the new access token.
            boolean persisted = store.save(refreshed);
            current = refreshed;
            Log.d(TAG, "access token refreshed (persisted=" + persisted + ")");
            for (FreshCallback cb : waiters) {
                cb.onDone(refreshed, null);
            }
            return;
        }
        TokenRefreshPolicy.RefreshFailure failure =
                TokenRefreshPolicy.classifyRefreshFailure(code, null);
        if (failure == TokenRefreshPolicy.RefreshFailure.INVALID_GRANT) {
            // Refresh token revoked/expired/reused → clean slate. Only
            // clear when the stored session is still the one we refreshed.
            Session now = current;
            if (rotated && now != null
                    && usedRefreshToken.equals(now.refreshToken)) {
                store.clear();
                current = null;
            }
            Log.w(TAG, "refresh rejected HTTP " + code + " — session cleared");
            String message = Supabase.errorMessage(body, code);
            for (FreshCallback cb : waiters) {
                cb.onDone(null, message);
            }
        } else {
            // 5xx / malformed: keep the session; caller surfaces the error.
            Log.w(TAG, "refresh server failure HTTP " + code
                    + " — session kept");
            Session kept = current;
            String message = Supabase.errorMessage(body, code);
            for (FreshCallback cb : waiters) {
                cb.onDone(kept, message);
            }
        }
    }

    /**
     * Reactive hook for {@link Supabase}: an authenticated request was
     * rejected with an auth error using {@code failedBearer}. Refresh once
     * (forced) and hand the new bearer to the retry — unless another caller
     * already refreshed (the failed bearer is no longer current), in which
     * case retry immediately with the current token. Guests (no session)
     * never trigger a refresh.
     */
    @Override
    public void onAuthError(String failedBearer, Supabase.AuthRetryCallback cb) {
        Session session = current;
        if (session == null || TextUtils.isEmpty(session.accessToken)) {
            cb.onFailed();
            return;
        }
        if (!session.accessToken.equals(failedBearer)) {
            // Already refreshed by a concurrent caller — retry with the
            // current token, no second grant.
            cb.onRefreshed(session.accessToken);
            return;
        }
        ensureFreshToken(true, (fresh, error) -> {
            if (fresh != null && error == null) {
                cb.onRefreshed(fresh.accessToken);
            } else {
                cb.onFailed();
            }
        });
    }

    /**
     * Restore the stored session for the splash screen. Delegates to
     * {@link #ensureFreshToken} so launch and long-session refresh share
     * one code path (and one single-flight).
     */
    public void restore(final RestoreCallback cb) {
        Session stored = store.load();
        current = stored;
        if (stored == null) {
            cb.onDone(RestoreResult.NO_SESSION, null, null);
            return;
        }
        ensureFreshToken((fresh, error) -> {
            if (fresh != null) {
                cb.onDone(RestoreResult.OK, fresh, null);
            } else if (error != null) {
                // Network/5xx: session kept, user may retry (splash panel).
                cb.onDone(RestoreResult.NETWORK_ERROR, stored, error);
            } else {
                cb.onDone(RestoreResult.NO_SESSION, null, null);
            }
        });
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
        // Release any refresh waiters so they cannot hang on a dead session.
        // Bump the generation so the in-flight grant's late completion is
        // discarded instead of draining a future flight.
        flightGeneration++;
        List<FreshCallback> waiters = flight.drain();
        flightRefreshToken = null;
        for (FreshCallback cb : waiters) {
            cb.onDone(null, null);
        }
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
