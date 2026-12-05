package id.my.chiroot.tv.realtime;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;

/**
 * Supabase Realtime client — a faithful Java port of the raw Phoenix
 * WebSocket protocol proven in the website's {@code js/qr.js}:
 *
 * <ul>
 *   <li>URL: {@code wss://<proj>/realtime/v1/websocket?apikey=…&vsn=1.0.0}</li>
 *   <li>join with {@code postgres_changes} UPDATE on {@code qr_login_sessions}</li>
 *   <li>heartbeat {@code topic:"phoenix", event:"heartbeat"} every 25s</li>
 *   <li>reconnect backoff 900ms · 2^n (n ≤ 5)</li>
 *   <li>record at {@code payload.data.record} OR {@code payload.record}</li>
 * </ul>
 *
 * Deliberately dependency-free beyond OkHttp so the app stays pure Java.
 */
public final class PhoenixRealtime {

    private static final String TAG = "ChirootRealtime";
    private static final long HEARTBEAT_MS = 25_000L;
    private static final long BASE_BACKOFF_MS = 900L;

    public interface StatusListener {
        /** postgres_changes record status (pending/scanned/approved/…). */
        void onStatus(String status, JSONObject record);

        void onTransportClosed();
    }

    private final String wsUrl;
    private final String topic;
    private final String table;
    private final String filter;
    private final StatusListener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final OkHttpClient client;
    private final AtomicInteger refs = new AtomicInteger();

    private WebSocket webSocket;
    private String joinRef;
    private Runnable heartbeat;
    private Runnable reconnect;
    private int attempts;
    private volatile boolean closedByUser;

    private PhoenixRealtime(OkHttpClient client, String wsUrl, String topic,
                            String table, String filter, StatusListener listener) {
        this.client = client;
        this.wsUrl = wsUrl;
        this.topic = topic;
        this.table = table;
        this.filter = filter;
        this.listener = listener;
    }

    /**
     * Subscribe to status changes of one QR-login session row.
     * Mirrors {@code ChirootQR.subscribeSession(baseUrl, apiKey, sessionId, cb)}.
     */
    public static PhoenixRealtime subscribeSession(String projectUrl, String apiKey,
                                                   String sessionId,
                                                   StatusListener listener) {
        String base = projectUrl.trim().replaceAll("/+$", "");
        String ws = base.replaceFirst("(?i)^http", "ws")
                + "/realtime/v1/websocket?apikey=" + apiKey + "&vsn=1.0.0";
        String topic = "realtime:qr-login-" + sessionId;
        OkHttpClient client = new OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.SECONDS) // long-lived socket
                .pingInterval(30, TimeUnit.SECONDS)
                .build();
        PhoenixRealtime rt = new PhoenixRealtime(client, ws, topic,
                "qr_login_sessions", "id=eq." + sessionId, listener);
        rt.connect();
        return rt;
    }

    private void connect() {
        if (closedByUser) {
            return;
        }
        Request request = new Request.Builder().url(wsUrl).build();
        webSocket = client.newWebSocket(request, new WebSocketListener() {
            @Override
            public void onOpen(WebSocket ws, Response response) {
                attempts = 0;
                joinRef = String.valueOf(refs.incrementAndGet());
                send(topic, "phx_join", joinRef, buildJoinPayload());
                scheduleHeartbeat();
            }

            @Override
            public void onMessage(WebSocket ws, String text) {
                handleMessage(text);
            }

            @Override
            public void onMessage(WebSocket ws, ByteString bytes) {
                handleMessage(bytes.utf8());
            }

            @Override
            public void onFailure(WebSocket ws, Throwable t, Response response) {
                Log.d(TAG, "WebSocket failure: " + t);
                teardownSocket();
                scheduleReconnect();
            }

            @Override
            public void onClosed(WebSocket ws, int code, String reason) {
                teardownSocket();
                if (!closedByUser) {
                    scheduleReconnect();
                }
            }
        });
    }

    private JSONObject buildJoinPayload() {
        JSONObject pg = new JSONObject();
        try {
            pg.put("event", "UPDATE");
            pg.put("schema", "public");
            pg.put("table", table);
            pg.put("filter", filter);
            JSONArray arr = new JSONArray();
            arr.put(pg);
            JSONObject broadcast = new JSONObject();
            broadcast.put("self", false);
            broadcast.put("ack", false);
            JSONObject presence = new JSONObject();
            presence.put("key", "");
            presence.put("enabled", false);
            JSONObject config = new JSONObject();
            config.put("broadcast", broadcast);
            config.put("presence", presence);
            config.put("postgres_changes", arr);
            config.put("private", false);
            JSONObject payload = new JSONObject();
            payload.put("config", config);
            return payload;
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private void handleMessage(String text) {
        try {
            JSONObject msg = new JSONObject(text);
            if (!topic.equals(msg.optString("topic"))) {
                return;
            }
            if (!"postgres_changes".equals(msg.optString("event"))) {
                return;
            }
            JSONObject payload = msg.optJSONObject("payload");
            if (payload == null) {
                return;
            }
            JSONObject record = null;
            JSONObject data = payload.optJSONObject("data");
            if (data != null) {
                record = data.optJSONObject("record");
            }
            if (record == null) {
                record = payload.optJSONObject("record");
            }
            if (record != null) {
                String status = record.optString("status", "");
                if (!status.isEmpty()) {
                    listener.onStatus(status, record);
                }
            }
        } catch (Exception e) {
            Log.d(TAG, "payload tidak terbaca: " + e);
        }
    }

    private void scheduleHeartbeat() {
        cancelHeartbeat();
        heartbeat = new Runnable() {
            @Override
            public void run() {
                if (closedByUser || webSocket == null) {
                    return;
                }
                send("phoenix", "heartbeat", String.valueOf(refs.incrementAndGet()),
                        new JSONObject());
                handler.postDelayed(this, HEARTBEAT_MS);
            }
        };
        handler.postDelayed(heartbeat, HEARTBEAT_MS);
    }

    private void scheduleReconnect() {
        if (closedByUser || reconnect != null) {
            return;
        }
        attempts = Math.min(attempts + 1, 5);
        long delay = BASE_BACKOFF_MS * (1L << (attempts - 1));
        reconnect = new Runnable() {
            @Override
            public void run() {
                reconnect = null;
                connect();
            }
        };
        handler.postDelayed(reconnect, delay);
    }

    private void teardownSocket() {
        cancelHeartbeat();
        webSocket = null;
    }

    private void cancelHeartbeat() {
        if (heartbeat != null) {
            handler.removeCallbacks(heartbeat);
            heartbeat = null;
        }
    }

    private void send(String topic, String event, String ref, JSONObject payload) {
        WebSocket ws = webSocket;
        if (ws == null) {
            return;
        }
        try {
            JSONObject msg = new JSONObject();
            msg.put("topic", topic);
            msg.put("event", event);
            msg.put("payload", payload);
            msg.put("ref", ref);
            if (topic.equals(this.topic) && joinRef != null) {
                msg.put("join_ref", joinRef);
            }
            ws.send(msg.toString());
        } catch (Exception ignored) {
        }
    }

    /** Leave the channel and close the socket; no reconnects afterwards. */
    public void close() {
        closedByUser = true;
        if (reconnect != null) {
            handler.removeCallbacks(reconnect);
            reconnect = null;
        }
        cancelHeartbeat();
        WebSocket ws = webSocket;
        if (ws != null) {
            send(topic, "phx_leave", String.valueOf(refs.incrementAndGet()),
                    new JSONObject());
            ws.close(1000, "client close");
            webSocket = null;
        }
    }
}
