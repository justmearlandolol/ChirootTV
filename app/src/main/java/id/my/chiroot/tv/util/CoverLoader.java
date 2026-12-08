package id.my.chiroot.tv.util;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import id.my.chiroot.tv.R;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Bounded asynchronous cover-art loader.
 *
 * Artwork is untrusted remote input. Every request shares one HTTP client,
 * caps compressed input, and samples decoded bitmaps before they can enter
 * the memory cache or a recycled ImageView. A failed/oversize image simply
 * leaves the caller's placeholder visible.
 */
public final class CoverLoader {

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService IO = Executors.newFixedThreadPool(2);
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build();

    private static final LruCache<String, Bitmap> CACHE =
            new LruCache<>(8 * 1024 * 1024) {
                @Override
                protected int sizeOf(String key, Bitmap value) {
                    return value.getByteCount();
                }
            };

    private CoverLoader() {
    }

    public static void loadAvatar(final String value, final ImageView target) {
        if (target == null) {
            return;
        }
        if (value == null || value.isEmpty()) {
            target.setImageDrawable(null);
            return;
        }
        if (!value.startsWith("data:")) {
            load(value, target);
            return;
        }
        final int comma = value.indexOf(',');
        final String b64 = comma >= 0 ? value.substring(comma + 1) : value;
        // Base64 expands source bytes ~4/3; reject before allocating a huge array.
        if (b64.length() > CoverArtPolicy.MAX_DOWNLOAD_BYTES * 4 / 3) {
            return;
        }
        IO.execute(() -> {
            try {
                byte[] bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
                final Bitmap bmp = decodeSampled(bytes);
                if (bmp != null) {
                    CACHE.put(value, bmp);
                    MAIN.post(() -> target.setImageBitmap(bmp));
                }
            } catch (IllegalArgumentException ignored) {
                // Invalid image data leaves the profile placeholder intact.
            }
        });
    }

    /** Loads {@code url} into {@code target}; keeps the current placeholder on failure. */
    public static void load(final String url, final ImageView target) {
        if (url == null || url.isEmpty() || target == null) {
            return;
        }
        Bitmap cached = CACHE.get(url);
        if (cached != null && !cached.isRecycled()) {
            target.setImageBitmap(cached);
            return;
        }
        // Use an actual app resource id, not a data-derived integer, to bind a
        // result to this recycled view deterministically.
        target.setTag(R.id.cover_loader_request_url, url);
        Request request = new Request.Builder().url(url).build();
        HTTP.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                // Keep caller placeholder.
            }

            @Override
            public void onResponse(Call call, Response response) {
                try (Response ignored = response) {
                    if (!response.isSuccessful() || response.body() == null
                            || !CoverArtPolicy.canRead(response.body().contentLength())) {
                        return;
                    }
                    byte[] bytes = readBounded(response.body().byteStream());
                    if (bytes == null) {
                        return;
                    }
                    final Bitmap bmp = decodeSampled(bytes);
                    if (bmp == null) {
                        return;
                    }
                    CACHE.put(url, bmp);
                    MAIN.post(() -> {
                        Object current = target.getTag(R.id.cover_loader_request_url);
                        if (url.equals(current)) {
                            target.setImageBitmap(bmp);
                        }
                    });
                } catch (IOException ignored) {
                    // Keep caller placeholder.
                }
            }
        });
    }

    private static byte[] readBounded(InputStream in) throws IOException {
        try (InputStream source = in;
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] chunk = new byte[8192];
            int total = 0;
            int read;
            while ((read = source.read(chunk)) != -1) {
                total += read;
                if (!CoverArtPolicy.canKeep(total)) {
                    return null;
                }
                out.write(chunk, 0, read);
            }
            return out.toByteArray();
        }
    }

    private static Bitmap decodeSampled(byte[] bytes) {
        if (bytes == null || !CoverArtPolicy.canKeep(bytes.length)) {
            return null;
        }
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null;
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = CoverArtPolicy.sampleSize(bounds.outWidth, bounds.outHeight);
        options.inPreferredConfig = Bitmap.Config.RGB_565;
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
    }
}
