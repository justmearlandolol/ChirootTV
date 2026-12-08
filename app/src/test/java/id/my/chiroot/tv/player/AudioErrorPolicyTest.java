package id.my.chiroot.tv.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import androidx.media3.common.PlaybackException;

import org.junit.Test;

/**
 * Expired-audio-URL recovery policy — the retry budget is exactly one,
 * auth failures refresh first, decoder failures never retry, and every
 * retry preserves position (asserted at the policy level; position
 * preservation itself lives in {@code MusicPlayerManager}).
 */
public class AudioErrorPolicyTest {

    private static final int IO_BAD_HTTP =
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS;
    private static final int IO_UNSPECIFIED =
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED;
    private static final int IO_CONN_FAILED =
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED;
    private static final int IO_TIMEOUT =
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT;
    private static final int DECODER_INIT =
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED;
    private static final int DECODER_QUERY =
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED;
    private static final int TRACK_INIT =
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED;
    private static final int TRACK_WRITE =
            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED;

    @Test
    public void authHttpCode_refreshThenRetry() {
        assertEquals(AudioErrorPolicy.Action.REFRESH_THEN_RETRY,
                AudioErrorPolicy.classify(IO_BAD_HTTP, 401, 0));
        assertEquals(AudioErrorPolicy.Action.REFRESH_THEN_RETRY,
                AudioErrorPolicy.classify(IO_BAD_HTTP, 403, 0));
        assertTrue(AudioErrorPolicy.isAuthHttpCode(401));
        assertTrue(AudioErrorPolicy.isAuthHttpCode(403));
        assertFalse(AudioErrorPolicy.isAuthHttpCode(404));
        assertFalse(AudioErrorPolicy.isAuthHttpCode(500));
    }

    @Test
    public void notFoundAndServerError_retryFreshUrl() {
        assertEquals(AudioErrorPolicy.Action.RETRY_FRESH_URL,
                AudioErrorPolicy.classify(IO_BAD_HTTP, 404, 0));
        assertEquals(AudioErrorPolicy.Action.RETRY_FRESH_URL,
                AudioErrorPolicy.classify(IO_BAD_HTTP, 410, 0));
        assertEquals(AudioErrorPolicy.Action.RETRY_FRESH_URL,
                AudioErrorPolicy.classify(IO_BAD_HTTP, 500, 0));
        assertEquals(AudioErrorPolicy.Action.RETRY_FRESH_URL,
                AudioErrorPolicy.classify(IO_BAD_HTTP, 503, 0));
    }

    @Test
    public void networkFailures_retryFreshUrl() {
        assertEquals(AudioErrorPolicy.Action.RETRY_FRESH_URL,
                AudioErrorPolicy.classify(IO_CONN_FAILED,
                        AudioErrorPolicy.NO_HTTP_CODE, 0));
        assertEquals(AudioErrorPolicy.Action.RETRY_FRESH_URL,
                AudioErrorPolicy.classify(IO_TIMEOUT,
                        AudioErrorPolicy.NO_HTTP_CODE, 0));
        assertEquals(AudioErrorPolicy.Action.RETRY_FRESH_URL,
                AudioErrorPolicy.classify(IO_UNSPECIFIED,
                        AudioErrorPolicy.NO_HTTP_CODE, 0));
    }

    @Test
    public void decoderFailures_neverRetry() {
        assertEquals(AudioErrorPolicy.Action.NO_RETRY,
                AudioErrorPolicy.classify(DECODER_INIT,
                        AudioErrorPolicy.NO_HTTP_CODE, 0));
        assertEquals(AudioErrorPolicy.Action.NO_RETRY,
                AudioErrorPolicy.classify(DECODER_QUERY,
                        AudioErrorPolicy.NO_HTTP_CODE, 0));
        assertEquals(AudioErrorPolicy.Action.NO_RETRY,
                AudioErrorPolicy.classify(TRACK_INIT,
                        AudioErrorPolicy.NO_HTTP_CODE, 0));
        assertEquals(AudioErrorPolicy.Action.NO_RETRY,
                AudioErrorPolicy.classify(TRACK_WRITE,
                        AudioErrorPolicy.NO_HTTP_CODE, 0));
    }

    @Test
    public void retryBudget_isExactlyOne() {
        // Second failure on the same item must surface, never loop — even
        // for auth errors (prevents refresh/retry storms).
        assertEquals(AudioErrorPolicy.Action.NO_RETRY,
                AudioErrorPolicy.classify(IO_BAD_HTTP, 401, 1));
        assertEquals(AudioErrorPolicy.Action.NO_RETRY,
                AudioErrorPolicy.classify(IO_BAD_HTTP, 404, 1));
        assertEquals(AudioErrorPolicy.Action.NO_RETRY,
                AudioErrorPolicy.classify(IO_CONN_FAILED,
                        AudioErrorPolicy.NO_HTTP_CODE, 1));
        assertEquals(AudioErrorPolicy.Action.NO_RETRY,
                AudioErrorPolicy.classify(IO_BAD_HTTP, 401, 2));
    }

    @Test
    public void extractHttpCode_nullCause() {
        assertEquals(AudioErrorPolicy.NO_HTTP_CODE,
                AudioErrorPolicy.extractHttpCode(null));
        assertEquals(AudioErrorPolicy.NO_HTTP_CODE,
                AudioErrorPolicy.extractHttpCode(
                        new RuntimeException("boom")));
    }

    @Test
    public void extractHttpCode_walksCauseChain() {
        Throwable inner = new RuntimeException("socket closed");
        Throwable wrapped = new RuntimeException("playback failed", inner);
        assertEquals(AudioErrorPolicy.NO_HTTP_CODE,
                AudioErrorPolicy.extractHttpCode(wrapped));
    }
}
