package id.my.chiroot.tv.data;

import org.json.JSONObject;

import java.util.Locale;

/**
 * Resolves the user's display identity from real backend sources only —
 * never invents data and never shows an email address as the primary name.
 *
 * <p>Name priority (owner requirement):
 * <ol>
 *   <li>{@code profiles.display_name} — the actual Chiroot username</li>
 *   <li>Auth {@code user_metadata} display fields (Google name/full_name…)</li>
 *   <li>Fallback {@code "Chiroot User"}</li>
 * </ol>
 *
 * <p>Avatar priority:
 * <ol>
 *   <li>{@code profiles.pfp} — may be an {@code data:image/…;base64,} URL or a
 *       public storage {@code https://} URL</li>
 *   <li>Auth {@code user_metadata.picture} / {@code avatar_url} (https only)</li>
 *   <li>{@code null} → caller keeps the default avatar</li>
 * </ol>
 */
public final class ProfileInfo {

    public static final String FALLBACK_NAME = "Chiroot User";

    private ProfileInfo() {
    }

    /**
     * @param displayName {@code profiles.display_name} (may be null/empty)
     * @param metadata    auth {@code user_metadata} object (may be null)
     * @param fallback    caller-provided fallback (may be null → built-in)
     * @return non-empty display name; never an email address
     */
    public static String resolveName(String displayName, JSONObject metadata,
                                     String fallback) {
        if (displayName != null) {
            String v = displayName.trim();
            if (!v.isEmpty()) {
                return v;
            }
        }
        if (metadata != null) {
            // Deliberately NO "email" key here — email is never the primary name.
            String[] keys = {"name", "full_name", "user_name", "username",
                    "preferred_username"};
            for (String key : keys) {
                String v = metadata.optString(key, "").trim();
                if (!v.isEmpty()) {
                    return v;
                }
            }
        }
        if (fallback != null && !fallback.trim().isEmpty()) {
            return fallback.trim();
        }
        return FALLBACK_NAME;
    }

    /**
     * @return avatar value: {@code data:…} / {@code http(s)://…} URL, or null
     */
    public static String resolveAvatar(String pfp, JSONObject metadata) {
        if (pfp != null) {
            String v = pfp.trim();
            if (!v.isEmpty()) {
                return v;
            }
        }
        if (metadata != null) {
            String[] keys = {"picture", "avatar_url"};
            for (String key : keys) {
                String v = metadata.optString(key, "").trim();
                if (v.startsWith("http://") || v.startsWith("https://")) {
                    return v;
                }
            }
        }
        return null;
    }

    /** First letter/digit of the resolved name (for the default avatar). */
    public static String initial(String name) {
        if (name != null) {
            for (char c : name.trim().toCharArray()) {
                if (Character.isLetterOrDigit(c)) {
                    return String.valueOf(c).toUpperCase(Locale.ROOT);
                }
            }
        }
        return "C";
    }
}
