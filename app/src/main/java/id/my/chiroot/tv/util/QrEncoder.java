package id.my.chiroot.tv.util;

import android.graphics.Bitmap;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import java.util.EnumMap;
import java.util.Map;

/**
 * QR encoder for the TV login screen.
 *
 * <p>Payload format is produced by {@link #buildQrUrl} exactly like
 * {@code ChirootQR.buildQrUrl()} on the website so the phone's existing
 * scanner (settings camera / image upload / deep link) accepts it unchanged:
 * {@code https://chiroot.my.id/Main.html?qr=<session_id>.<scan_code>#/settings}
 */
public final class QrEncoder {

    private QrEncoder() {
    }

    /** Canonical QR payload URL — must stay byte-compatible with the website. */
    public static String buildQrUrl(String sessionId, String scanCode) {
        String pair = sessionId + "." + scanCode;
        return BuildConfigCompat.webBaseUrl() + "/Main.html?qr="
                + urlEncode(pair) + "#/settings";
    }

    private static String urlEncode(String value) {
        try {
            return java.net.URLEncoder.encode(value, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            return value;
        }
    }

    /** Render a crisp QR bitmap (black modules on white, 4-module margin). */
    public static Bitmap encode(String content, int sizePx) {
        Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
        hints.put(EncodeHintType.MARGIN, 4);
        hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
        try {
            BitMatrix matrix = new QRCodeWriter()
                    .encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints);
            int w = matrix.getWidth();
            int h = matrix.getHeight();
            int[] pixels = new int[w * h];
            for (int y = 0; y < h; y++) {
                int offset = y * w;
                for (int x = 0; x < w; x++) {
                    pixels[offset + x] = matrix.get(x, y) ? 0xFF000000 : 0xFFFFFFFF;
                }
            }
            Bitmap bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            bitmap.setPixels(pixels, 0, w, 0, 0, w, h);
            return bitmap;
        } catch (Exception e) {
            return null;
        }
    }

    /** Small indirection so unit tests can stub BuildConfig values. */
    static final class BuildConfigCompat {
        private BuildConfigCompat() {
        }

        static String webBaseUrl() {
            return id.my.chiroot.tv.BuildConfig.WEB_BASE_URL;
        }
    }
}
