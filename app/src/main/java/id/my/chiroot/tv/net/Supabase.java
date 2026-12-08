package id.my.chiroot.tv.net;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

import id.my.chiroot.tv.BuildConfig;
import id.my.chiroot.tv.auth.TokenRefreshPolicy;

/**
 * Supabase REST/Auth endpoints used by Chiroot TV — same base URL and
 * publishable (client-side) key as the website. Never holds a service-role
 * key. All calls are asynchronous with main-thread callbacks.
 *
 * <p><b>Reactive auth retry.</b> Proactive freshness is enforced by callers
 * via {@code AuthManager.ensureFreshToken}, but a token can still expire
 * between the check and the request (or the local clock can skew). When an
 * authenticated request is rejected with a 401/403 auth error
 * ({@link TokenRefreshPolicy#isAuthError}), the request is retried <b>once</b>
 * after a forced refresh through the registered {@link AuthRefresher}. Guest
 * requests (publishable key) and token-endpoint calls never trigger a
 * refresh. The retry is bounded — a second auth rejection is delivered to
 * the caller as-is, never looped.</p>
 */
public final class Supabase {

    /** Callback for the single reactive retry after a forced refresh. */
    public interface AuthRetryCallback {
        void onRefreshed(String newBearer);

        void onFailed();
    }

    /** Registered by {@code AuthManager} (the only refresher). */
    public interface AuthRefresher {
        void onAuthError(String failedBearer, AuthRetryCallback cb);
    }

    private static volatile AuthRefresher authRefresher;

    public static void setAuthRefresher(AuthRefresher refresher) {
        authRefresher = refresher;
    }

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

    /** True for a user access token (not null/empty, not the publishable key). */
    static boolean isUserBearer(String bearer) {
        return bearer != null && !bearer.isEmpty()
                && !bearer.equals(publishableKey());
    }

    /** POST /rest/v1/rpc/&lt;name&gt; — bearer null = anonymous (publishable key). */
    public static void rpc(String name, JSONObject params, String bearer,
                           Http.Callback2 cb) {
        rpcInternal(name, params, bearer, cb, false);
    }

    private static void rpcInternal(String name, JSONObject params,
                                    String bearer, Http.Callback2 cb,
                                    boolean retried) {
        Http.postJson(baseUrl() + "/rest/v1/rpc/" + name,
                apiHeaders(bearer), params == null ? new JSONObject() : params,
                (code, body, transportError) -> {
                    if (!retried && transportError == null
                            && isUserBearer(bearer)
                            && TokenRefreshPolicy.isAuthError(code, body)) {
                        retryAfterRefresh(bearer,
                                fresh -> rpcInternal(name, params, fresh, cb, true),
                                () -> cb.onResult(code, body, null));
                        return;
                    }
                    cb.onResult(code, body, transportError);
                });
    }

    /** GET &lt;path&gt; (path includes /rest/v1/... + query) — JSON array responses. */
    public static void getRaw(String path, String bearer, Http.RawCallback cb) {
        getRawInternal(path, bearer, cb, false);
    }

    private static void getRawInternal(String path, String bearer,
                                       Http.RawCallback cb, boolean retried) {
        Http.request("GET", baseUrl() + path, apiHeaders(bearer), null,
                (code, json, transportError) -> {
                    JSONObject body = json instanceof JSONObject
                            ? (JSONObject) json : null;
                    if (!retried && transportError == null
                            && isUserBearer(bearer)
                            && TokenRefreshPolicy.isAuthError(code, body)) {
                        retryAfterRefresh(bearer,
                                fresh -> getRawInternal(path, fresh, cb, true),
                                () -> cb.onResult(code, json, null));
                        return;
                    }
                    cb.onResult(code, json, transportError);
                });
    }

    /** Generic REST verb (GET/POST/PATCH/DELETE) with optional body — raw JSON. */
    public static void sendRaw(String method, String path, JSONObject body,
                               String bearer, Http.RawCallback cb) {
        sendRawInternal(method, path, body, bearer, cb, false);
    }

    private static void sendRawInternal(String method, String path,
                                        JSONObject body, String bearer,
                                        Http.RawCallback cb, boolean retried) {
        Http.request(method, baseUrl() + path, apiHeaders(bearer), body,
                (code, json, transportError) -> {
                    JSONObject jsonBody = json instanceof JSONObject
                            ? (JSONObject) json : null;
                    if (!retried && transportError == null
                            && isUserBearer(bearer)
                            && TokenRefreshPolicy.isAuthError(code, jsonBody)) {
                        retryAfterRefresh(bearer,
                                fresh -> sendRawInternal(method, path, body,
                                        fresh, cb, true),
                                () -> cb.onResult(code, json, null));
                        return;
                    }
                    cb.onResult(code, json, transportError);
                });
    }

    private interface Retry {
        void run(String freshBearer);
    }

    private static void retryAfterRefresh(String failedBearer, Retry retry,
                                          Runnable giveUp) {
        AuthRefresher refresher = authRefresher;
        if (refresher == null) {
            giveUp.run();
            return;
        }
        refresher.onAuthError(failedBearer, new AuthRetryCallback() {
            @Override
            public void onRefreshed(String newBearer) {
                retry.run(newBearer);
            }

            @Override
            public void onFailed() {
                giveUp.run();
            }
        });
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
