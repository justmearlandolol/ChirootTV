package id.my.chiroot.tv.net;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

import id.my.chiroot.tv.BuildConfig;

/**
 * Supabase REST/Auth endpoints used by Chiroot TV — same base URL and
 * publishable (client-side) key as the website. Never holds a service-role
 * key. All calls are asynchronous with main-thread callbacks.
 */
public final class Supabase {

    private Supabase() {
    }

    public static String baseUrl() {
        return BuildConfig.SUPABASE_URL;
    }

    public static String publishableKey() {
        return BuildConfig.SUPABASE_PUBLISHABLE_KEY;
    }

    private static Map<String, String> apiHeaders(String bearer) {
        Map<String, String> headers = new HashMap<>();
        headers.put("Content-Type", "application/json");
        headers.put("apikey", publishableKey());
        headers.put("Authorization", "Bearer " + (bearer == null ? publishableKey() : bearer));
        return headers;
    }

    /** POST /rest/v1/rpc/&lt;name&gt; — bearer null = anonymous (publishable key). */
    public static void rpc(String name, JSONObject params, String bearer,
                           Http.Callback2 cb) {
        Http.postJson(baseUrl() + "/rest/v1/rpc/" + name,
                apiHeaders(bearer), params == null ? new JSONObject() : params, cb);
    }

    /** GET &lt;path&gt; (path includes /rest/v1/... + query) — JSON array responses. */
    public static void getRaw(String path, String bearer, Http.RawCallback cb) {
        Http.request("GET", baseUrl() + path, apiHeaders(bearer), null, cb);
    }

    /** Generic REST verb (GET/POST/PATCH/DELETE) with optional body — raw JSON. */
    public static void sendRaw(String method, String path, JSONObject body,
                               String bearer, Http.RawCallback cb) {
        Http.request(method, baseUrl() + path, apiHeaders(bearer), body, cb);
    }

    /**
     * Exchange the one-time magic-link token returned by
     * {@code qr_login_client_claim} for a real session — website:
     * {@code POST /auth/v1/verify {type:"magiclink", token_hash}}.
     */
    public static void verifyMagicLink(String tokenHash, Http.Callback2 cb) {
        JSONObject body = new JSONObject();
        try {
            body.put("type", "magiclink");
            body.put("token_hash", tokenHash);
        } catch (JSONException ignored) {
        }
        Map<String, String> headers = new HashMap<>();
        headers.put("Content-Type", "application/json");
        headers.put("apikey", publishableKey());
        Http.postJson(baseUrl() + "/auth/v1/verify", headers, body, cb);
    }

    /** PKCE exchange — website: {@code {auth_code, code_verifier}}. */
    public static void exchangePkce(String authCode, String codeVerifier,
                                    Http.Callback2 cb) {
        JSONObject body = new JSONObject();
        try {
            body.put("auth_code", authCode);
            body.put("code_verifier", codeVerifier);
        } catch (JSONException ignored) {
        }
        tokenRequest("pkce", body, cb);
    }

    /** Refresh-token grant — website: {@code {refresh_token}}. */
    public static void refresh(String refreshToken, Http.Callback2 cb) {
        JSONObject body = new JSONObject();
        try {
            body.put("refresh_token", refreshToken);
        } catch (JSONException ignored) {
        }
        tokenRequest("refresh_token", body, cb);
    }

    private static void tokenRequest(String grantType, JSONObject body,
                                     Http.Callback2 cb) {
        Map<String, String> headers = new HashMap<>();
        headers.put("Content-Type", "application/json");
        headers.put("apikey", publishableKey());
        Http.postJson(baseUrl() + "/auth/v1/token?grant_type=" + grantType,
                headers, body, cb);
    }

    /** Best-effort sign-out on the server (website: caSignOut). */
    public static void logout(String accessToken, Http.Callback2 cb) {
        Map<String, String> headers = apiHeaders(accessToken);
        Http.postJson(baseUrl() + "/auth/v1/logout", headers, new JSONObject(), cb);
    }

    /**
     * Extract a human-readable error message from a Supabase/GoTrue error
     * body (website: caErrorFrom).
     */
    public static String errorMessage(JSONObject body, int httpCode) {
        if (body != null) {
            for (String key : new String[]{"error_description", "msg", "message",
                    "error", "hint", "details"}) {
                String value = body.optString(key, "");
                if (!value.isEmpty()) {
                    return value;
                }
            }
        }
        return "HTTP " + httpCode;
    }

    /** Merge two JSON objects (used to enrich RPC responses). */
    public static JSONObject merge(JSONObject base, JSONObject extra) {
        JSONObject out = new JSONObject();
        try {
            Iterator<String> a = base.keys();
            while (a.hasNext()) {
                String k = a.next();
                out.put(k, base.get(k));
            }
            if (extra != null) {
                Iterator<String> b = extra.keys();
                while (b.hasNext()) {
                    String k = b.next();
                    out.put(k, extra.get(k));
                }
            }
        } catch (JSONException ignored) {
        }
        return out;
    }
}
