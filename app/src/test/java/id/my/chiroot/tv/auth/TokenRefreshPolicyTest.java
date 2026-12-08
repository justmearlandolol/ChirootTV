package id.my.chiroot.tv.auth;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * Long-session token-refresh policy — controlled expiration with a
 * simulated clock (no waiting real hours in CI). Covers the bug report's
 * matrix: playback after 1h / 2h, rotation, concurrent single-flight,
 * network interruption during refresh, and auth-error detection.
 */
public class TokenRefreshPolicyTest {

    private static final long T0 = 1_700_000_000_000L;
    private static final long HOUR = 3_600_000L;

    private static Session sessionExpiringAt(long expiresAtMs) {
        return new Session("at-old", "rt-old", expiresAtMs, "user-1", "a@b.c");
    }

    // --- shouldRefresh / isExpired (simulated clock) ----------------------

    @Test
    public void freshToken_notRefreshed() {
        Session s = sessionExpiringAt(T0 + HOUR);
        assertFalse(TokenRefreshPolicy.shouldRefresh(s, T0));
        assertFalse(TokenRefreshPolicy.isExpired(s, T0));
    }

    @Test
    public void withinMargin_refreshedBeforeExpiry() {
        // 30s left: inside the 60s margin → refresh now, not after expiry.
        Session s = sessionExpiringAt(T0 + 30_000L);
        assertTrue(TokenRefreshPolicy.shouldRefresh(s, T0));
        assertFalse(TokenRefreshPolicy.isExpired(s, T0));
    }

    @Test
    public void exactlyAtMarginBoundary_refreshed() {
        Session s = sessionExpiringAt(T0 + Session.REFRESH_MARGIN_MS);
        assertTrue(TokenRefreshPolicy.shouldRefresh(s, T0));
    }

    @Test
    public void justOutsideMargin_notRefreshed() {
        Session s = sessionExpiringAt(T0 + Session.REFRESH_MARGIN_MS + 1);
        assertFalse(TokenRefreshPolicy.shouldRefresh(s, T0));
    }

    @Test
    public void afterOneHour_expiredAndRefreshed() {
        // Bug report: "works, then fails after ~1 hour".
        Session issued = sessionExpiringAt(T0 + HOUR);
        long oneHourLater = T0 + HOUR;
        assertTrue(TokenRefreshPolicy.isExpired(issued, oneHourLater));
        assertTrue(TokenRefreshPolicy.shouldRefresh(issued, oneHourLater));
    }

    @Test
    public void afterTwoHours_stillExpiredAndRefreshed() {
        Session issued = sessionExpiringAt(T0 + HOUR);
        long twoHoursLater = T0 + 2 * HOUR;
        assertTrue(TokenRefreshPolicy.isExpired(issued, twoHoursLater));
        assertTrue(TokenRefreshPolicy.shouldRefresh(issued, twoHoursLater));
    }

    @Test
    public void noExpiryRecorded_neverProactivelyRefreshed() {
        Session s = sessionExpiringAt(0);
        assertFalse(TokenRefreshPolicy.shouldRefresh(s, T0 + 10 * HOUR));
        assertFalse(TokenRefreshPolicy.isExpired(s, T0 + 10 * HOUR));
        assertFalse(TokenRefreshPolicy.shouldRefresh(null, T0));
    }

    // --- mergeRefresh (rotation) ------------------------------------------

    @Test
    public void mergeRefresh_rotatesBothTokens() throws Exception {
        Session previous = sessionExpiringAt(T0 + HOUR);
        JSONObject body = new JSONObject()
                .put("access_token", "at-new")
                .put("refresh_token", "rt-new")
                .put("expires_in", 3600)
                .put("user", new JSONObject()
                        .put("id", "user-1").put("email", "new@b.c"));
        Session merged = TokenRefreshPolicy.mergeRefresh(previous, body, T0);
        assertEquals("at-new", merged.accessToken);
        // Rotation: the NEW refresh token replaces the old one.
        assertEquals("rt-new", merged.refreshToken);
        assertEquals(T0 + HOUR, merged.expiresAtMs);
        assertEquals("user-1", merged.userId);
        assertEquals("new@b.c", merged.email);
    }

    @Test
    public void mergeRefresh_missingRefreshToken_keepsPrevious() throws Exception {
        Session previous = sessionExpiringAt(T0 + HOUR);
        JSONObject body = new JSONObject()
                .put("access_token", "at-new")
                .put("expires_in", 3600);
        Session merged = TokenRefreshPolicy.mergeRefresh(previous, body, T0);
        assertEquals("at-new", merged.accessToken);
        assertEquals("rt-old", merged.refreshToken);
    }

    @Test
    public void mergeRefresh_expiresAtSeconds_normalizedToMs() throws Exception {
        Session previous = sessionExpiringAt(T0 + HOUR);
        long seconds = (T0 + HOUR) / 1000L;
        JSONObject body = new JSONObject()
                .put("access_token", "at-new")
                .put("refresh_token", "rt-new")
                .put("expires_at", seconds);
        Session merged = TokenRefreshPolicy.mergeRefresh(previous, body, T0);
        assertEquals(T0 + HOUR, merged.expiresAtMs);
    }

    @Test
    public void mergeRefresh_expiresAtMs_keptAsIs() throws Exception {
        Session previous = sessionExpiringAt(T0 + HOUR);
        JSONObject body = new JSONObject()
                .put("access_token", "at-new")
                .put("refresh_token", "rt-new")
                .put("expires_at", T0 + 2 * HOUR);
        Session merged = TokenRefreshPolicy.mergeRefresh(previous, body, T0);
        assertEquals(T0 + 2 * HOUR, merged.expiresAtMs);
    }

    @Test
    public void mergeRefresh_foreignUser_keepsIdentity() throws Exception {
        Session previous = sessionExpiringAt(T0 + HOUR);
        JSONObject body = new JSONObject()
                .put("access_token", "at-new")
                .put("refresh_token", "rt-new")
                .put("expires_in", 3600)
                .put("user", new JSONObject()
                        .put("id", "someone-else").put("email", "x@y.z"));
        Session merged = TokenRefreshPolicy.mergeRefresh(previous, body, T0);
        assertEquals("user-1", merged.userId);
        assertEquals("a@b.c", merged.email);
    }

    // --- classifyRefreshFailure -------------------------------------------

    @Test
    public void classify_transportError_isNetwork() {
        assertEquals(TokenRefreshPolicy.RefreshFailure.NETWORK,
                TokenRefreshPolicy.classifyRefreshFailure(0, "timeout"));
        assertEquals(TokenRefreshPolicy.RefreshFailure.NETWORK,
                TokenRefreshPolicy.classifyRefreshFailure(0, null));
    }

    @Test
    public void classify_rejectedRefreshToken_isInvalidGrant() {
        assertEquals(TokenRefreshPolicy.RefreshFailure.INVALID_GRANT,
                TokenRefreshPolicy.classifyRefreshFailure(400, null));
        assertEquals(TokenRefreshPolicy.RefreshFailure.INVALID_GRANT,
                TokenRefreshPolicy.classifyRefreshFailure(401, null));
        assertEquals(TokenRefreshPolicy.RefreshFailure.INVALID_GRANT,
                TokenRefreshPolicy.classifyRefreshFailure(403, null));
    }

    @Test
    public void classify_serverError_isServer() {
        assertEquals(TokenRefreshPolicy.RefreshFailure.SERVER,
                TokenRefreshPolicy.classifyRefreshFailure(500, null));
        assertEquals(TokenRefreshPolicy.RefreshFailure.SERVER,
                TokenRefreshPolicy.classifyRefreshFailure(503, null));
    }

    // --- isAuthError --------------------------------------------------------

    @Test
    public void authError_expiredJwt() throws Exception {
        JSONObject body = new JSONObject().put("msg", "Expired JWT");
        assertTrue(TokenRefreshPolicy.isAuthError(401, body));
    }

    @Test
    public void authError_jwtNotFound() throws Exception {
        JSONObject body = new JSONObject().put("message", "JWT not found");
        assertTrue(TokenRefreshPolicy.isAuthError(401, body));
        assertTrue(TokenRefreshPolicy.isAuthError(403, body));
    }

    @Test
    public void authError_invalidJwtAndGrant() throws Exception {
        assertTrue(TokenRefreshPolicy.isAuthError(401,
                new JSONObject().put("error", "invalid JWT")));
        assertTrue(TokenRefreshPolicy.isAuthError(400,
                new JSONObject().put("error", "invalid_grant")));
    }

    @Test
    public void authError_bare401WithoutBody() {
        assertTrue(TokenRefreshPolicy.isAuthError(401, null));
        assertTrue(TokenRefreshPolicy.isAuthError(403, null));
    }

    @Test
    public void authError_nonAuthResponses_rejected() throws Exception {
        assertFalse(TokenRefreshPolicy.isAuthError(200, null));
        assertFalse(TokenRefreshPolicy.isAuthError(404,
                new JSONObject().put("msg", "Not Found")));
        assertFalse(TokenRefreshPolicy.isAuthError(500,
                new JSONObject().put("msg", "Internal Server Error")));
        assertFalse(TokenRefreshPolicy.isAuthError(401,
                new JSONObject().put("msg", "Rate limited")));
    }

    // --- Flight (single-flight) ---------------------------------------------

    @Test
    public void flight_firstCallerStarts_restJoin() {
        TokenRefreshPolicy.Flight<String> flight =
                new TokenRefreshPolicy.Flight<>();
        assertTrue(flight.join("first"));
        assertTrue(flight.isInFlight());
        assertFalse(flight.join("second"));
        assertFalse(flight.join("third"));
        assertEquals(3, flight.waiterCount());
        List<String> drained = flight.drain();
        assertEquals(3, drained.size());
        assertFalse(flight.isInFlight());
        assertEquals(0, flight.waiterCount());
    }

    @Test
    public void flight_concurrentCallers_shareOneGrant() {
        // Simulates N simultaneous authenticated requests after expiry:
        // exactly one starter, all waiters drained with the same result.
        TokenRefreshPolicy.Flight<Integer> flight =
                new TokenRefreshPolicy.Flight<>();
        int starters = 0;
        List<Integer> all = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            if (flight.join(i)) {
                starters++;
            }
            all.add(i);
        }
        assertEquals(1, starters);
        assertEquals(all, flight.drain());
    }

    @Test
    public void flight_afterCompletion_newFlightCanStart() {
        TokenRefreshPolicy.Flight<String> flight =
                new TokenRefreshPolicy.Flight<>();
        assertTrue(flight.join("a"));
        flight.drain();
        assertTrue(flight.join("b"));
        assertEquals(1, flight.drain().size());
    }

    @Test
    public void flight_drainWithoutJoin_isEmpty() {
        TokenRefreshPolicy.Flight<String> flight =
                new TokenRefreshPolicy.Flight<>();
        assertNotNull(flight.drain());
        assertEquals(0, flight.drain().size());
    }
}
