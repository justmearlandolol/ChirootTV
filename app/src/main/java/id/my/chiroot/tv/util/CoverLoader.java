package id.my.chiroot.tv.util;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Tiny async cover-art loader (OkHttp + memory cache). Deliberately minimal:
 * no Glide/Coil dependency, callbacks on the main thread, placeholders stay
 * until the bitmap arrives.
 */
public final class CoverLoader {

    private static final ExecutorService IO = Executors.newFixedThreadPool(3);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static final LruCache<String, Bitmap> CACHE =
            new LruCache<>(8 * 1024 * 1024) {
                @Override
                protected int sizeOf(String key, Bitmap value) {
                    return value.getByteCount();
                }
            };

    private CoverLoader() {
    }

    /** Loads {@code url} into {@code target}; keeps current drawable on failure. */
    public static void load(final String url, final ImageView target) {
        if (url == null || url.isEmpty() || target == null) {
            return;
        }
        final Bitmap cached = CACHE.get(url);
        if (cached != null && !cached.isRecycled()) {
            target.setImageBitmap(cached);
            return;
        }
        final Object tag = target.getTag(url.hashCode());
        target.setTag(url.hashCode(), url);
        Request request = new Request.Builder().url(url).build();
        okhttp3.OkHttpClient client = new okhttp3.OkHttpClient();
        client.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                // keep placeholder
            }

            @Override
            public void onResponse(Call call, Response response) {
                try {
                    if (!response.isSuccessful() || response.body() == null) {
                        return;
                    }
                    byte[] bytes = response.body().bytes();
                    final Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                    if (bmp == null) {
                        return;
                    }
                    CACHE.put(url, bmp);
                    MAIN.post(() -> {
                        Object current = target.getTag(url.hashCode());
                        if (url.equals(current)) {
                            target.setImageBitmap(bmp);
                        }
                    });
                } catch (IOException ignored) {
                    // keep placeholder
                } finally {
                    response.close();
                }
            }
        });
    }
}
