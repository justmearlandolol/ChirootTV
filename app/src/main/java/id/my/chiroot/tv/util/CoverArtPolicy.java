package id.my.chiroot.tv.util;

/** Pure limits for safe, TV-sized artwork decoding. */
public final class CoverArtPolicy {
    /** Compressed payload ceiling; oversized art keeps the existing placeholder. */
    public static final int MAX_DOWNLOAD_BYTES = 1 * 1024 * 1024;
    /** Decoded bitmaps are sampled to this maximum edge before caching/display. */
    public static final int MAX_DECODE_EDGE_PX = 1024;

    private CoverArtPolicy() {
    }

    public static boolean canRead(long declaredBytes) {
        return declaredBytes < 0 || declaredBytes <= MAX_DOWNLOAD_BYTES;
    }

    public static boolean canKeep(int actualBytes) {
        return actualBytes >= 0 && actualBytes <= MAX_DOWNLOAD_BYTES;
    }

    /** Largest power-of-two sample that keeps a decoded edge near the limit. */
    public static int sampleSize(int width, int height) {
        int largest = Math.max(width, height);
        int sample = 1;
        while (largest > MAX_DECODE_EDGE_PX) {
            sample *= 2;
            largest /= 2;
        }
        return sample;
    }
}
