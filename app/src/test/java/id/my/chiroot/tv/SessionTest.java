package id.my.chiroot.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import id.my.chiroot.tv.auth.Session;

/**
 * Session JSON must stay byte-compatible with the website's
 * {@code localStorage["chiroot_auth_v1"]} shape.
 */
public class SessionTest {

    @Test
    public void parsesWebsiteShapedSession() throws Exception {
        JSONObject raw = new JSONObject()
                .put("access_token", "at-123")
                .put("refresh_token", "rt-456")
                .put("expires_at", System.currentTimeMillis() + 3_600_000L)
                .put("user", new JSONObject()
                        .put("id", "11111111-2222-3333-4444-555555555555")
                        .put("email", "arlando@chiroot.my.id"));
        Session session = Session.fromJson(raw);
        assertNotNull(session);
        assertEquals("at-123", session.accessToken);
        assertEquals("rt-456", session.refreshToken);
        assertEquals("arlando@chiroot.my.id", session.email);
        assertFalse(session.isExpiringSoon());
        assertFalse(session.isExpired());
    }

    @Test
    public void normalizesSecondsBasedExpiry() throws Exception {
        long seconds = (System.currentTimeMillis() + 3_600_000L) / 1000L;
        JSONObject raw = new JSONObject()
                .put("access_token", "at")
                .put("refresh_token", "rt")
                .put("expires_at", seconds)
                .put("user", new JSONObject().put("id", "u1"));
        Session session = Session.fromJson(raw);
        assertNotNull(session);
        assertTrue("seconds must be scaled to ms",
                session.expiresAtMs > 1_000_000_000_000L);
    }

    @Test
    public void rejectsMissingTokenOrUser() throws Exception {
        assertNull(Session.fromJson(null));
        assertNull(Session.fromJson(new JSONObject()
                .put("refresh_token", "rt")
                .put("user", new JSONObject().put("id", "u1"))));
        assertNull(Session.fromJson(new JSONObject()
                .put("access_token", "at")));
    }

    @Test
    public void roundTripsThroughJson() throws Exception {
        Session original = new Session("at", "rt",
                System.currentTimeMillis() + 60_000L,
                "user-1", "a@b.c");
        Session parsed = Session.fromJson(original.toJson());
        assertNotNull(parsed);
        assertEquals(original.accessToken, parsed.accessToken);
        assertEquals(original.refreshToken, parsed.refreshToken);
        assertEquals(original.userId, parsed.userId);
        assertEquals(original.email, parsed.email);
        assertEquals(original.expiresAtMs, parsed.expiresAtMs);
    }

    @Test
    public void expiringSoonMarginMatchesWebsite() {
        Session soon = new Session("at", "rt",
                System.currentTimeMillis() + 30_000L, "u", "");
        assertTrue(soon.isExpiringSoon());

        Session fresh = new Session("at", "rt",
                System.currentTimeMillis() + 3_600_000L, "u", "");
        assertFalse(fresh.isExpiringSoon());
        assertEquals(60_000L, Session.REFRESH_MARGIN_MS);
    }
}
