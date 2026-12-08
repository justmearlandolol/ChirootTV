package id.my.chiroot.tv.auth;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.net.URLEncoder;

import id.my.chiroot.tv.BuildConfig;
import id.my.chiroot.tv.net.Http;
import id.my.chiroot.tv.net.Supabase;
import id.my.chiroot.tv.realtime.PhoenixRealtime;
import id.my.chiroot.tv.util.Crypto;

/**
 * TV side of the Chiroot cross-device QR login — a1:1 replication of the
 * website's {@code js/welcome.js} state machine:
 *
 * <pre>
 * create (claim_secret hash) → READY(QR + pair code + 180s TTL)
 *   ├─ Realtime: qr_login_sessions UPDATE  (instant)
 *   └─ Polling fallback: qr_login_client_claim every 3.2s
 * scanned → approved → claim returns token_hash (single use)
 *   → POST /auth/v1/verify (magiclink) → session saved → SUCCESS
 * </pre>
 */
public final class QrLoginManager {

    private static final String TAG = "ChirootQrLogin";
    private static final long POLL_MS = 3_200L;

    public enum Phase {
        CREATING, READY, SCANNED, EXPIRED, CANCELLED, ERROR, SUCCESS
    }

    public static final class State {
        public final Phase phase;
        public final String pairCode;
        public final String qrUrl;
        public final String message;
        public final long expiresAtMs;

        State(Phase phase, String pairCode, String qrUrl, String message,
              long expiresAtMs) {
            this.phase = phase;
            this.pairCode = pairCode;
            this.qrUrl = qrUrl;
            this.message = message;
            this.expiresAtMs = expiresAtMs;
        }
    }

    public interface Listener {
        void onState(State state);
    }

    private final WeakReference<Context> contextRef;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private Listener listener;
    private String sessionId = "";
    private String scanCode = "";
    private String claimSecret = "";
    private String pairCode = "";
    private long expiresAtMs;
    private boolean claiming;
    private boolean active;
    private int runId;

    private PhoenixRealtime realtime;
    private Runnable pollRunnable;
    private Runnable tickRunnable;

    public QrLoginManager(Context context) {
        this.contextRef = new WeakReference<>(context.getApplicationContext());
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    /** Start (or restart) a fresh QR session. */
    public void start() {
        stopWatchers(false);
        final int myRun = ++runId;
        active = true;
        emit(new State(Phase.CREATING, "----", null,
                "Menyiapkan QR Code aman…", 0L));

        claimSecret = Crypto.randomBase64Url(32);
        String claimHash = Crypto.sha256Hex(claimSecret);

        JSONObject params = new JSONObject();
        try {
            params.put("p_claim_secret_hash", claimHash);
            params.put("p_device_label", BuildConfig.DEVICE_LABEL);
        } catch (Exception ignored) {
        }

        Supabase.rpc("qr_login_client_create", params, null,
                (code, body, transportError) -> {
                    if (!active || myRun != runId) {
                        return;
                    }
                    if (transportError != null || body == null
                            || !body.optBoolean("ok", false)) {
                        String msg = transportError != null
                                ? transportError
                                : Supabase.errorMessage(body, code);
                        Log.w(TAG, "create gagal: " + msg);
                        emit(new State(Phase.ERROR, "----", null,
                                "Gagal membuat QR Code: " + msg, 0L));
                        return;
                    }
                    sessionId = body.optString("session_id", "");
                    scanCode = body.optString("scan_code", "");
                    pairCode = body.optString("pair_code", "----");
                    expiresAtMs = parseExpiry(body);
                    if (sessionId.isEmpty() || scanCode.isEmpty()) {
                        emit(new State(Phase.ERROR, "----", null,
                                "Respons QR tidak lengkap.", 0L));
                        return;
                    }
                    String qrUrl;
                    try {
                        String pair = URLEncoder.encode(
                                sessionId + "." + scanCode, "UTF-8");
                        qrUrl = BuildConfig.WEB_BASE_URL
                                + "/Main.html?qr=" + pair + "#/settings";
                    } catch (Exception e) {
                        qrUrl = BuildConfig.WEB_BASE_URL + "/Main.html?qr="
                                + sessionId + "." + scanCode + "#/settings";
                    }
                    emit(new State(Phase.READY, pairCode, qrUrl,
                            "Menunggu dipindai dari HP…", expiresAtMs));
                    startWatchers(myRun);
                });
    }

    private static long parseExpiry(JSONObject body) {
        String iso = body.optString("expires_at", "");
        try {
            long ms = java.time.Instant.parse(iso).toEpochMilli();
            if (ms > 0) {
                return ms;
            }
        } catch (Exception ignored) {
        }
        long ttl = body.optLong("ttl_seconds", 180L);
        return System.currentTimeMillis() + ttl * 1000L;
    }

    private void startWatchers(final int myRun) {
        // 1. Realtime listener (instant on scan/approve — website parity).
        Context ctx = contextRef.get();
        if (ctx != null) {
            realtime = PhoenixRealtime.subscribeSession(
                    Supabase.baseUrl(),
                    Supabase.publishableKey(),
                    sessionId,
                    new PhoenixRealtime.StatusListener() {
                        @Override
                        public void onStatus(String status, JSONObject record) {
                            handleRemoteStatus(status, myRun);
                        }

                        @Override
                        public void onTransportClosed() {
                            // polling fallback keeps the flow alive
                        }
                    });
        }

        // 2. Polling fallback (WebSocket blocked networks — website parity).
        pollRunnable = new Runnable() {
            @Override
            public void run() {
                if (!active || myRun != runId) {
                    return;
                }
                claim(myRun);
                handler.postDelayed(this, POLL_MS);
            }
        };
        handler.postDelayed(pollRunnable, POLL_MS);

        // 3. Countdown ticker → EXPIRED at TTL end.
        tickRunnable = new Runnable() {
            @Override
            public void run() {
                if (!active || myRun != runId) {
                    return;
                }
                if (expiresAtMs > 0 && System.currentTimeMillis() >= expiresAtMs) {
                    emit(new State(Phase.EXPIRED, pairCode, null,
                            "QR Code kedaluwarsa demi keamanan.", expiresAtMs));
                    stopWatchers(false);
                    return;
                }
                handler.postDelayed(this, 1_000L);
            }
        };
        handler.postDelayed(tickRunnable, 1_000L);
    }

    private void handleRemoteStatus(String status, int myRun) {
        if (!active || myRun != runId) {
            return;
        }
        switch (status) {
            case "scanned":
                emit(new State(Phase.SCANNED, pairCode, null,
                        "QR terpindai! Cocokkan kode keamanan & ketuk Setujui di HP…",
                        expiresAtMs));
                break;
            case "approved":
                claim(myRun);
                break;
            case "cancelled":
                emit(new State(Phase.CANCELLED, pairCode, null,
                        "Permintaan login ditolak atau dibatalkan di HP.",
                        expiresAtMs));
                stopWatchers(false);
                break;
            case "expired":
                emit(new State(Phase.EXPIRED, pairCode, null,
                        "QR Code kedaluwarsa demi keamanan.", expiresAtMs));
                stopWatchers(false);
                break;
            default:
                break;
        }
    }

    private void claim(final int myRun) {
        if (claiming || !active || myRun != runId) {
            return;
        }
        claiming = true;
        JSONObject params = new JSONObject();
        try {
            params.put("p_session_id", sessionId);
            params.put("p_claim_secret", claimSecret);
        } catch (Exception ignored) {
        }
        Supabase.rpc("qr_login_client_claim", params, null,
                (code, body, transportError) -> {
                    claiming = false;
                    if (!active || myRun != runId || body == null) {
                        return;
                    }
                    String status = body.optString("status", "");
                    if ("claimed".equals(status)) {
                        String tokenHash = body.optString("token_hash", "");
                        if (!tokenHash.isEmpty()) {
                            finishLogin(tokenHash, myRun);
                        }
                        return;
                    }
                    handleRemoteStatus(status, myRun);
                });
    }

    private void finishLogin(String tokenHash, final int myRun) {
        Context ctx = contextRef.get();
        if (ctx == null) {
            return;
        }
        AuthManager.get(ctx).verifyMagicLink(tokenHash, (session, error) -> {
            if (!active || myRun != runId) {
                return;
            }
            if (session != null) {
                emit(new State(Phase.SUCCESS, pairCode, null,
                        "Berhasil masuk! Membuka Chiroot…", expiresAtMs));
                stopWatchers(false);
            } else {
                emit(new State(Phase.ERROR, pairCode, null,
                        "Verifikasi sesi gagal: " + error, expiresAtMs));
            }
        });
    }

    /**
     * Stop everything. When a session is still waiting/scanned, tell the
     * server to cancel it (website qrStopWatchers(cancelRemote=true)) so the
     * phone sees a clean "cancelled" instead of hanging until TTL.
     */
    public void stop() {
        stopWatchers(true);
        active = false;
        runId++;
    }

    private void stopWatchers(boolean cancelRemote) {
        if (realtime != null) {
            realtime.close();
            realtime = null;
        }
        if (pollRunnable != null) {
            handler.removeCallbacks(pollRunnable);
            pollRunnable = null;
        }
        if (tickRunnable != null) {
            handler.removeCallbacks(tickRunnable);
            tickRunnable = null;
        }
        if (cancelRemote && !sessionId.isEmpty() && !claimSecret.isEmpty()) {
            JSONObject params = new JSONObject();
            try {
                params.put("p_session_id", sessionId);
                params.put("p_claim_secret", claimSecret);
                params.put("p_scan_code", JSONObject.NULL);
            } catch (Exception ignored) {
            }
            Supabase.rpc("qr_login_client_cancel", params, null,
                    (code, body, transportError) -> { /* best effort */ });
        }
        sessionId = "";
        scanCode = "";
        claimSecret = "";
        claiming = false;
    }

    private void emit(State state) {
        Listener l = listener;
        if (l != null) {
            handler.post(() -> l.onState(state));
        }
    }
}
