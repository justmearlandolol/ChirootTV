package id.my.chiroot.tv.auth;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;

import java.nio.charset.StandardCharsets;

import id.my.chiroot.tv.BuildConfig;
import id.my.chiroot.tv.util.Crypto;

/**
 * Google sign-in through the EXISTING Supabase OAuth configuration —
 * identical PKCE flow to the website's {@code startLogin()} in welcome.js:
 *
 * <pre>
 * GET {base}/auth/v1/authorize
 *   ?provider=google
 *   &code_challenge=&lt;S256&gt;
 *   &code_challenge_method=S256
 *   &redirect_to=chiroottv://auth-callback
 * </pre>
 *
 * The authorization code comes back through the manifest intent-filter and
 * is exchanged by {@link AuthManager#exchangePkce}. NOTE: the callback URI
 * must be registered in Supabase Auth → Redirect URLs by the owner
 * (documented in README "Configuration needed").
 */
public final class GoogleLogin {

    private static final String TAG = "ChirootGoogleLogin";

    public interface Callback {
        /** {@code error == null} → browser launched; otherwise a user message. */
        void onLaunchResult(String error);
    }

    private GoogleLogin() {
    }

    public static void start(Activity activity, SessionStore store, Callback cb) {
        // PKCE pair — website: pkcePair() (48 random bytes, S256 challenge).
        String verifier = Crypto.randomBase64Url(48);
        String challenge = Crypto.b64url(
                sha256(verifier.getBytes(StandardCharsets.UTF_8)));
        store.savePkceVerifier(verifier);

        String url = BuildConfig.SUPABASE_URL + "/auth/v1/authorize"
                + "?provider=google"
                + "&code_challenge=" + Uri.encode(challenge)
                + "&code_challenge_method=S256"
                + "&redirect_to=" + Uri.encode(BuildConfig.AUTH_CALLBACK_URI);

        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(intent);
            cb.onLaunchResult(null);
        } catch (ActivityNotFoundException e) {
            Log.w(TAG, "Tidak ada browser untuk OAuth", e);
            store.clearPkceVerifier();
            cb.onLaunchResult("Tidak ada browser di TV untuk melanjutkan login Google.");
        }
    }

    private static byte[] sha256(byte[] input) {
        try {
            return java.security.MessageDigest.getInstance("SHA-256").digest(input);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
