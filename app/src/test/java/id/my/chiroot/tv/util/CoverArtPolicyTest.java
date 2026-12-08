package id.my.chiroot.tv.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class CoverArtPolicyTest {

    @Test
    public void boundedDownload_acceptsUnknownAndAtLimit_rejectsOversize() {
        assertTrue(CoverArtPolicy.canRead(-1));
        assertTrue(CoverArtPolicy.canRead(CoverArtPolicy.MAX_DOWNLOAD_BYTES));
        assertFalse(CoverArtPolicy.canRead(CoverArtPolicy.MAX_DOWNLOAD_BYTES + 1L));
        assertTrue(CoverArtPolicy.canKeep(CoverArtPolicy.MAX_DOWNLOAD_BYTES));
        assertFalse(CoverArtPolicy.canKeep(CoverArtPolicy.MAX_DOWNLOAD_BYTES + 1));
    }

    @Test
    public void sampleSize_preservesSmallArt_andBoundsLargeArt() {
        assertEquals(1, CoverArtPolicy.sampleSize(640, 640));
        assertEquals(2, CoverArtPolicy.sampleSize(2048, 1024));
        assertEquals(4, CoverArtPolicy.sampleSize(4096, 2048));
        assertEquals(8, CoverArtPolicy.sampleSize(8192, 4096));
    }
}
