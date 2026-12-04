package id.my.chiroot.tv.auth;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Auth session — JSON shape is identical to the website's
 * {@code localStorage["chiroot_auth_v1"]} so both ecosystems stay compatible:
 * <pre>{"access_token":"…","refresh_token":"…","expires_at":<ms>,"user":{"id":"…","email":"…"}}</pre>
 */
public final class Session {

    /** Refresh this many ms before expiry (website: 60_000). */
    public static final long REFRESH_MARGIN_MS = 60_000L;

    public final String accessToken;
    public final String refreshToken;
    public final long expiresAtMs;
    public final String userId;
    public final String email;

    public Session(String accessToken, String refreshToken, long expiresAtMs,
                   String userId, String email) {
        this.accessToken = accessToken;
        this.refreshToken = refreshToken;
        this.expiresAtMs = expiresAtMs;
        this.userId = userId;
        this.email = email == null ? "" : email;
    }

    /** Parse the website-compatible session JSON. Returns null when malformed. */
    public static Session fromJson(JSONObject raw) {
        if (raw == null) {
            return null;
        }
        String accessToken = raw.optString("access_token", "");
        if (accessToken.isEmpty()) {
            return null;
        }
        JSONObject user = raw.optJSONObject("user");
        String userId = user == null ? "" : user.optString("id", "");
        if (userId.isEmpty()) {
            return null;
        }
        long expiresAtMs = raw.optLong("expires_at", 0L);
        if (expiresAtMs > 0 && expiresAtMs < 1_000_000_000_000L) {
            // website stores seconds in some legacy entries — normalize to ms
            expiresAtMs *= 1000L;
        }
        return new Session(
                accessToken,
                raw.optString("refresh_token", ""),
                expiresAtMs,
                userId,
                user == null ? "" : user.optString("email", ""));
    }

    public JSONObject toJson() throws JSONException {
        JSONObject user = new JSONObject();
        user.put("id", userId);
        user.put("email", email);
        JSONObject out = new JSONObject();
        out.put("access_token", accessToken);
        out.put("refresh_token", refreshToken);
        out.put("expires_at", expiresAtMs);
        out.put("user", user);
        return out;
    }

    public boolean isExpired() {
        return expiresAtMs > 0 && System.currentTimeMillis() >= expiresAtMs;
    }

    /** True when the token should be refreshed proactively (website behavior). */
    public boolean isExpiringSoon() {
        return expiresAtMs > 0
                && System.currentTimeMillis() >= expiresAtMs - REFRESH_MARGIN_MS;
    }
}
