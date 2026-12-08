package id.my.chiroot.tv.auth;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure token-refresh policy — no Android, no network, no logging of tokens.
 * Every decision here is unit-testable on the JVM with a simulated clock,
 * which is how the 1-hour / 2-hour long-session cases are covered without
 * waiting real hours in CI.
 *
 * <p>Supabase project facts (read-only auth config, project
 * {@code astuagdezahmuuwjoghf}): {@code jwt_exp = 3600}s, refresh-token
 * rotation enabled, reuse interval 10s. The client must therefore treat the
 * access token as short-lived and rotate the refresh token on every grant —
 * never reuse a rotated refresh token from a second concurrent request.</p>
 */
public final class TokenRefreshPolicy {

    private TokenRefreshPolicy() {
    }

    /** Classification of a refresh attempt's outcome. */
    public enum RefreshFailure {
        /** No HTTP response (offline, DNS, timeout) — session must be kept. */
        NETWORK,
        /** Server rejected the refresh token (revoked/expired/reused). */
        INVALID_GRANT,
        /** Anything else (5xx, malformed body) — session must be kept. */
        SERVER
    }

    /**
     * True when {@code session} should be refreshed at {@code nowMs}.
     * Sessions with no recorded expiry ({@code expiresAtMs <= 0}) are never
     * proactively refreshed — the reactive 401 path handles those.
     */
    public static boolean shouldRefresh(Session session, long nowMs) {
        if (session == null || session.expiresAtMs <= 0) {
            return false;
        }
        return nowMs >= session.expiresAtMs - Session.REFRESH_MARGIN_MS;
    }

    /** True when the access token is already expired at {@code nowMs}. */
    public static boolean isExpired(Session session, long nowMs) {
        return session != null && session.expiresAtMs > 0
                && nowMs >= session.expiresAtMs;
    }

    /**
     * Merge a successful {@code POST /auth/v1/token?grant_type=refresh_token}
     * response into a new {@link Session}. Supabase rotates the refresh
     * token on every grant: the returned {@code refresh_token} <em>replaces</em>
     * the old one. The old value is kept only when the server omits the field
     * (defensive fallback — never invent a token).
     *
     * <p>{@code expires_at} may arrive in seconds or milliseconds;
     * {@code expires_in} is relative to {@code nowMs}.</p>
     */
    public static Session mergeRefresh(Session previous, JSONObject data,
                                       long nowMs) {
        String accessToken = data.optString("access_token", previous.accessToken);
        String refreshToken = data.optString("refresh_token", "");
        if (refreshToken.isEmpty()) {
            refreshToken = previous.refreshToken;
        }
        long expiresAtMs = data.optLong("expires_at", 0L);
        if (expiresAtMs == 0) {
            long expiresIn = data.optLong("expires_in", 3600L);
            expiresAtMs = nowMs + expiresIn * 1000L;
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

    /**
     * Classify a failed refresh. Transport failures and 5xx keep the stored
     * session untouched (offline launch must not log the user out); only an
     * explicit server rejection of the refresh token clears it.
     */
    public static RefreshFailure classifyRefreshFailure(int httpCode,
                                                        String transportError) {
        if (transportError != null || httpCode == 0) {
            return RefreshFailure.NETWORK;
        }
        if (httpCode == 400 || httpCode == 401 || httpCode == 403) {
            return RefreshFailure.INVALID_GRANT;
        }
        return RefreshFailure.SERVER;
    }

    /**
     * True when an HTTP response means "your access token is no longer
     * accepted" — the signal to refresh once and retry. Covers GoTrue's
     * {@code Expired JWT} / {@code invalid JWT} and PostgREST/Storage's
     * {@code JWT not found} (missing/empty bearer). Matching is
     * case-insensitive substring on the server's error fields only — never
     * on token material.
     */
    public static boolean isAuthError(int httpCode, JSONObject body) {
        if (httpCode != 401 && httpCode != 403) {
            return false;
        }
        if (body == null) {
            // Bare 401/403 with no body is still an auth rejection.
            return true;
        }
        String text = (body.optString("error_description", "") + " "
                + body.optString("msg", "") + " "
                + body.optString("message", "") + " "
                + body.optString("error", "") + " "
                + body.optString("hint", "") + " "
                + body.optString("details", "")).toLowerCase(java.util.Locale.US);
        return text.contains("expired jwt")
                || text.contains("jwt not found")
                || text.contains("invalid jwt")
                || text.contains("invalid_grant")
                || text.contains("invalid grant")
                || text.contains("unauthorized")
                || text.contains("not authenticated")
                || text.contains("permission denied");
    }

    /**
     * Single-flight coordinator for refresh-token rotation. While one
     * refresh is in flight, every additional caller joins the same flight
     * instead of issuing a second grant with the same (soon-to-be-rotated)
     * refresh token — a second concurrent grant would either fail or, worse,
     * invalidate the first grant's rotated token.
     *
     * <p>Thread-safe; callbacks are drained outside the lock so a callback
     * that re-enters {@code ensureFreshToken} cannot deadlock.</p>
     */
    public static final class Flight<T> {
        private boolean inFlight;
        private final List<T> waiters = new ArrayList<>();

        /** @return true when the caller should start the network refresh. */
        public synchronized boolean join(T waiter) {
            waiters.add(waiter);
            if (inFlight) {
                return false;
            }
            inFlight = true;
            return true;
        }

        /** Drain all waiters (including the flight starter) after completion. */
        public synchronized List<T> drain() {
            List<T> out = new ArrayList<>(waiters);
            waiters.clear();
            inFlight = false;
            return out;
        }

        public synchronized boolean isInFlight() {
            return inFlight;
        }

        public synchronized int waiterCount() {
            return waiters.size();
        }
    }
}
