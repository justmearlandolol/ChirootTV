package id.my.chiroot.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import id.my.chiroot.tv.data.Song;

public class SongModelTest {

    private static JSONObject sample() throws Exception {
        return new JSONObject("{\"id\":\"s1\",\"owner_id\":\"u1\","
                + "\"owner_name\":\"Arlando\",\"title\":\"After Hour\","
                + "\"artist\":\"Kudasai\",\"duration_seconds\":232.0,"
                + "\"audio_path\":\"https://x/a.mp3\","
                + "\"cover_path\":\"covers/after.jpg\","
                + "\"source_bucket\":\"chiroot-shared\","
                + "\"visibility\":\"public\","
                + "\"published_at\":\"2026-01-01T00:00:00Z\","
                + "\"created_at\":\"2025-12-31T00:00:00Z\"}");
    }

    @Test
    public void fromJson_parsesContractFields() throws Exception {
        Song song = Song.fromJson(sample());
        assertEquals("s1", song.id);
        assertEquals("Arlando", song.ownerName);
        assertEquals("After Hour", song.title);
        assertEquals("Kudasai", song.artist);
        assertEquals(232.0, song.durationSeconds, 0.001);
        assertEquals("public", song.visibility);
    }

    @Test
    public void coverUrl_resolvesSharedBucketPath() throws Exception {
        Song song = Song.fromJson(sample());
        assertEquals("https://astuagdezahmuuwjoghf.supabase.co"
                        + "/storage/v1/object/public/chiroot-shared/covers/after.jpg",
                song.coverUrl("https://astuagdezahmuuwjoghf.supabase.co"));
    }

    @Test
    public void coverUrl_crateBucketUsesCrateBucket() throws Exception {
        JSONObject raw = sample();
        raw.put("source_bucket", "chiroot-crate");
        Song song = Song.fromJson(raw);
        assertTrue(song.coverUrl("https://base")
                .contains("/storage/v1/object/public/chiroot-crate/covers/after.jpg"));
    }

    @Test
    public void coverUrl_httpPassthrough() throws Exception {
        JSONObject raw = sample();
        raw.put("cover_path", "https://cdn.example/art.png");
        Song song = Song.fromJson(raw);
        assertEquals("https://cdn.example/art.png",
                song.coverUrl("https://base"));
    }

    @Test
    public void coverUrl_emptyIsNull() {
        Song song = Song.fromJson(new JSONObject());
        assertNull(song.coverUrl("https://base"));
    }

    @Test
    public void durationLabel_formatsMinutesSeconds() throws Exception {
        assertEquals("3:52", Song.fromJson(sample()).durationLabel());
        assertEquals("", Song.fromJson(new JSONObject()).durationLabel());
    }
}
