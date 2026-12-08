package id.my.chiroot.tv.util;

import static org.junit.Assert.assertNotNull;

import android.content.Context;
import android.widget.ImageView;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Runs on a real Android framework View, not the JVM android.jar stubs.
 *
 * This rules out URL hash values as a process-crash source on the API 29 TV
 * runtime and keeps that platform behavior covered while CoverLoader uses a
 * stable app-resource key for request identity.
 */
@RunWith(AndroidJUnit4.class)
public class CoverLoaderRuntimeTest {

    @Test
    public void artworkLoad_acceptsAUrlWhoseHashIsNotAValidViewTagId()
            throws Throwable {
        String url = urlWithInvalidViewTagKey();
        assertNotNull(url);

        final Context context = InstrumentationRegistry.getInstrumentation()
                .getTargetContext();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            ImageView view = new ImageView(context);
            // Must remain safe for a URL whose Java hash has a low package
            // byte; the request is asynchronous and the host is intentionally
            // unreachable, so no remote image is required for this test.
            CoverLoader.load(url, view);
        });
    }

    private static String urlWithInvalidViewTagKey() {
        for (int i = 0; i < 100_000; i++) {
            String candidate = "https://example.invalid/chiroot-cover-" + i + ".jpg";
            // Framework validation rejects resource ids whose package byte is
            // below 0x02. This is exactly how arbitrary String hashes fail.
            if ((candidate.hashCode() >>> 24) < 2) {
                return candidate;
            }
        }
        throw new AssertionError("Could not construct invalid View tag key");
    }
}
