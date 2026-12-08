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
 * This initially reproduces the production failure: CoverLoader used
 * url.hashCode() as a keyed View tag id. View#setTag(int, Object) requires
 * an application resource id, so particular artwork URLs throw on the UI
 * thread before their request is even sent.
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
            // Baseline failure: IllegalArgumentException is thrown here from
            // View.setTag(url.hashCode(), url) in CoverLoader.load().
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
