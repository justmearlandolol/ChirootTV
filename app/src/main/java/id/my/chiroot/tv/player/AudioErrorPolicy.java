package id.my.chiroot.tv.player;

import androidx.media3.common.PlaybackException;
import androidx.media3.datasource.HttpDataSource;

/**
 * Pure playback-error policy — decides, from a Media3 error, whether a
 * single fresh-URL retry is worthwhile. No Android views, no logging of
 * URLs or tokens; unit-testable on the JVM with plain ints.
 *
 * <p><b>Why this exists.</b> The previous handler retried <em>every</em>
 * error once by rebuilding the same MediaItems — pointless for decoder
 * failures, and it reset the position to 0. It also never refreshed the
 * session, so an auth rejection could never recover. This policy separates
 * the cases:</p>
 * <ul>
 *   <li>401/403 from the storage endpoint → refresh the session first,
 *       then rebuild once (fresh URL resolution + fresh token for any
 *       subsequent authenticated call).</li>
 *   <li>404/410/5xx and other I/O failures → rebuild once with a freshly
 *       resolved URL (transient / stale-path recovery).</li>
 *   <li>Decoder / audio-track failures → no URL retry (rebuilding the same
 *       bytes cannot help); surface the friendly error immediately.</li>
 * </ul>
 *
 * <p>All retries preserve the playback position and never touch the queue
 * (no duplicate entries). Signed URLs are never generated: every playable
 * song resolves to Supabase's <em>public</em> object endpoint
 * ({@code /storage/v1/object/public/<bucket>/<path>}), which has no expiry —
 * regenerating signed URLs would be unnecessary work with no benefit.</p>
 */
public final class AudioErrorPolicy {

    /** What the player should do after a {@link PlaybackException}. */
    public enum Action {
        /** Refresh the session, then rebuild the current item once. */
        REFRESH_THEN_RETRY,
        /** Rebuild the current item once with a freshly resolved URL. */
        RETRY_FRESH_URL,
        /** Do not retry — show the friendly error. */
        NO_RETRY
    }

    private AudioErrorPolicy() {
    }

    /** Sentinel when no HTTP status could be extracted from the error. */
    public static final int NO_HTTP_CODE = -1;

    /**
     * Extract the HTTP response code from a Media3 error's cause chain
     * ({@link HttpDataSource.InvalidResponseCodeException#responseCode}),
     * or {@link #NO_HTTP_CODE} when the failure was not an HTTP response.
     * Only codes are returned — never URLs, headers, or bodies.
     */
    public static int extractHttpCode(Throwable error) {
        Throwable t = error;
        while (t != null) {
            if (t instanceof HttpDataSource.InvalidResponseCodeException) {
                return ((HttpDataSource.InvalidResponseCodeException) t)
                        .responseCode;
            }
            t = t.getCause();
        }
        return NO_HTTP_CODE;
    }

    /** True for HTTP statuses that mean "not authorized" (401/403). */
    public static boolean isAuthHttpCode(int httpCode) {
        return httpCode == 401 || httpCode == 403;
    }

    /**
     * Classify a playback failure.
     *
     * @param errorCode   {@link PlaybackException#getErrorCode()}
     * @param httpCode    {@link #extractHttpCode} result ({@link #NO_HTTP_CODE}
     *                    when the failure carried no HTTP response)
     * @param retriesUsed how many URL retries have already been spent on the
     *                    current item (retry budget is exactly one)
     */
    public static Action classify(int errorCode, int httpCode, int retriesUsed) {
        if (retriesUsed >= 1) {
            return Action.NO_RETRY;
        }
        if (isAuthHttpCode(httpCode)) {
            return Action.REFRESH_THEN_RETRY;
        }
        if (errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
                || errorCode == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED
                || errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED
                || errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED) {
            // Same bytes, same failure — a fresh URL cannot help.
            return Action.NO_RETRY;
        }
        if (errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
                || errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED
                || errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
                || errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
                || errorCode == PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE
                || httpCode == 404 || httpCode == 410
                || (httpCode >= 500 && httpCode < 600)) {
            return Action.RETRY_FRESH_URL;
        }
        return Action.NO_RETRY;
    }
}
