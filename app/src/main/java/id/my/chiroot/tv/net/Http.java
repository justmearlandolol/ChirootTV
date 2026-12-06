package id.my.chiroot.tv.net;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Minimal HTTP layer (OkHttp). All callbacks are delivered on the main
 * thread. {@code code == 0} means a transport/network failure; HTTP
 * responses carry their status code plus the parsed JSON body.
 */
public final class Http {

    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build();

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public interface Callback2 {
        /** Runs on the main thread. {@code transportError != null} → no HTTP response. */
        void onResult(int code, JSONObject body, String transportError);
    }

    /**
     * Generic callback for endpoints that return either a JSON array
     * (PostgREST list/DELETE/PATCH with representation) or a JSON object
     * (errors, single-row POST, RPC). {@code json} is a
     * {@link JSONArray} or {@link JSONObject}, or {@code null} on parse
     * failure / transport error.
     */
    public interface RawCallback {
        void onResult(int code, Object json, String transportError);
    }

    private Http() {
    }

    public static void postJson(String url, Map<String, String> headers,
                                JSONObject body, Callback2 cb) {
        RequestBody payload = RequestBody.create(body == null ? "{}" : body.toString(), JSON);
        Request.Builder builder = new Request.Builder().url(url).post(payload);
        applyHeaders(builder, headers);
        enqueue(builder.build(), cb);
    }

    public static void get(String url, Map<String, String> headers, Callback2 cb) {
        Request.Builder builder = new Request.Builder().url(url).get();
        applyHeaders(builder, headers);
        enqueue(builder.build(), cb);
    }

    /** Generic request with optional JSON body; parses arrays AND objects. */
    public static void request(String method, String url, Map<String, String> headers,
                               JSONObject body, RawCallback cb) {
        Request.Builder builder = new Request.Builder().url(url);
        if (body == null && ("POST".equalsIgnoreCase(method) || "PUT".equalsIgnoreCase(method))) {
            body = new JSONObject();
        }
        if (body != null) {
            builder.method(method.toUpperCase(),
                    RequestBody.create(body.toString(), JSON));
        } else {
            builder.method(method.toUpperCase(), null);
        }
        applyHeaders(builder, headers);
        enqueueRaw(builder.build(), cb);
    }

    private static void applyHeaders(Request.Builder builder, Map<String, String> headers) {
        if (headers != null) {
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                builder.header(entry.getKey(), entry.getValue());
            }
        }
    }

    private static void enqueue(Request request, Callback2 cb) {
        CLIENT.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                MAIN.post(() -> cb.onResult(0, null,
                        e.getMessage() == null ? "Jaringan bermasalah" : e.getMessage()));
            }

            @Override
            public void onResponse(Call call, Response response) {
                String text = null;
                try {
                    text = response.body() != null ? response.body().string() : null;
                } catch (IOException ignored) {
                    // fall through to null body
                }
                JSONObject json = null;
                if (text != null && !text.isEmpty()) {
                    try {
                        json = new JSONObject(text);
                    } catch (Exception ignored) {
                        // non-JSON body (rare) — leave null
                    }
                }
                final int code = response.code();
                final JSONObject body = json;
                MAIN.post(() -> cb.onResult(code, body, null));
                response.close();
            }
        });
    }

    private static void enqueueRaw(Request request, RawCallback cb) {
        CLIENT.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                MAIN.post(() -> cb.onResult(0, null,
                        e.getMessage() == null ? "Jaringan bermasalah" : e.getMessage()));
            }

            @Override
            public void onResponse(Call call, Response response) {
                String text = null;
                try {
                    text = response.body() != null ? response.body().string() : null;
                } catch (IOException ignored) {
                    // fall through to null body
                }
                Object parsed = null;
                if (text != null && !text.isEmpty()) {
                    String trimmed = text.trim();
                    try {
                        if (trimmed.startsWith("[")) {
                            parsed = new JSONArray(trimmed);
                        } else {
                            parsed = new JSONObject(trimmed);
                        }
                    } catch (Exception ignored) {
                        // non-JSON body — leave null
                    }
                }
                final int code = response.code();
                final Object result = parsed;
                MAIN.post(() -> cb.onResult(code, result, null));
                response.close();
            }
        });
    }
}
