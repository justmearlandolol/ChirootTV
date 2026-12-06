package id.my.chiroot.tv.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import id.my.chiroot.tv.data.Song;

/**
 * Milestone D — audio URL resolution must match the website's
 * {@code songAudioUrl()} exactly (no invented buckets/endpoints), and the
 * queue must behave predictably for the player.
 */
public class PlaybackDataTest {

    private static final String BASE = "https://example.supabase.co";

    private static Song song(String audioPath, String bucket) throws JSONException {
        JSONObject raw = new JSONObject();
        raw.put("id", "s1");
        raw.put("title", "Telepatia");
        raw.put("artist", "Kali uchis");
        raw.put("audio_path", audioPath);
        raw.put("source_bucket", bucket);
        return Song.fromJson(raw);
    }

    // --- Song.audioUrl (website songAudioUrl parity) ---------------------

    @Test
    public void directHttpUrl_passesThrough() throws JSONException {
        assertEquals("https://cdn.example/x.mp3",
                song("https://cdn.example/x.mp3", "chiroot-shared")
                        .audioUrl(BASE));
    }

    @Test
    public void storagePath_resolvesAgainstSharedBucket() throws JSONException {
        assertEquals(BASE + "/storage/v1/object/public/chiroot-shared/"
                        + "755eac3d/a0dc988d.mp3",
                song("755eac3d/a0dc988d.mp3", "chiroot-shared").audioUrl(BASE));
    }

    @Test
    public void crateBucket_usedWhenSourceBucketSaysSo() throws JSONException {
        assertEquals(BASE + "/storage/v1/object/public/chiroot-crate/"
                        + "p/a.mp3",
                song("p/a.mp3", "chiroot-crate").audioUrl(BASE));
    }

    @Test
    public void leadingSlashes_stripped() throws JSONException {
        assertEquals(BASE + "/storage/v1/object/public/chiroot-shared/a.mp3",
                song("/a.mp3", "chiroot-shared").audioUrl(BASE));
    }

    @Test
    public void emptyAudioPath_returnsNull_neverFakeUrl() throws JSONException {
        assertNull(song("", "chiroot-shared").audioUrl(BASE));
        assertNull(song(null, null).audioUrl(BASE));
    }

    // --- MediaItemFactory -------------------------------------------------

    @Test
    public void mediaItem_carriesSongIdTitleArtistAndUrl() throws JSONException {
        Song s = song("755eac3d/a0dc988d.mp3", "chiroot-shared");
        androidx.media3.common.MediaItem item =
                MediaItemFactory.fromSong(s, BASE);
        assertEquals("s1", item.getMediaId());
        assertEquals(BASE + "/storage/v1/object/public/chiroot-shared/"
                + "755eac3d/a0dc988d.mp3", item.localConfiguration.uri.toString());
        assertEquals("Telepatia", item.mediaMetadata.title.toString());
        assertEquals("Kali uchis", item.mediaMetadata.artist.toString());
    }

    @Test
    public void mediaItemWithoutAudio_isSkipped() throws JSONException {
        assertNull(MediaItemFactory.fromSong(song("", "chiroot-shared"), BASE));
        List<androidx.media3.common.MediaItem> items = MediaItemFactory.fromQueue(
                Arrays.asList(song("a.mp3", "chiroot-shared"),
                        song("", "chiroot-shared")), BASE);
        assertEquals(1, items.size());
    }

    // --- QueueManager -----------------------------------------------------

    @Test
    public void queue_setQueueClampsAndTracksIndex() throws JSONException {
        QueueManager q = new QueueManager();
        Song a = song("a.mp3", "chiroot-shared");
        Song b = song("b.mp3", "chiroot-shared");
        q.setQueue(Arrays.asList(a, b), 99);
        assertEquals(1, q.index());
        assertEquals("b.mp3", q.current().audioPath);
    }

    @Test
    public void queue_addNextInsertsAfterCurrent_addLastAppends()
            throws JSONException {
        QueueManager q = new QueueManager();
        Song a = song("a.mp3", "chiroot-shared");
        Song b = song("b.mp3", "chiroot-shared");
        Song c = song("c.mp3", "chiroot-shared");
        q.setQueue(Arrays.asList(a, b), 0);
        q.addNext(c);
        assertEquals(3, q.size());
        assertEquals("c.mp3", q.get(1).audioPath);
        q.addLast(a);
        assertEquals(4, q.size());
        assertEquals("a.mp3", q.get(3).audioPath);
    }

    @Test
    public void queue_indexOfTrack_bySongId() throws JSONException {
        QueueManager q = new QueueManager();
        Song a = song("a.mp3", "chiroot-shared");
        a = Song.fromJson(new JSONObject()
                .put("id", "track-9").put("audio_path", "a.mp3"));
        q.setSingle(a);
        assertEquals(0, q.indexOfTrack("track-9"));
        assertEquals(-1, q.indexOfTrack("nope"));
        assertEquals("track-9", q.current().id);
    }

    // --- PlaybackState ----------------------------------------------------

    @Test
    public void state_labelsAndIsActive() {
        PlaybackState idle = PlaybackState.idle();
        assertTrue(!idle.isActive());
        PlaybackState playing = idle.withMeta("t1", "Title", "Artist", null,
                0, 3, false, 0).withPosition(61_000, 185_000)
                .withStatus(PlaybackState.Status.PLAYING);
        assertTrue(playing.isActive());
        assertEquals("1:01", playing.positionLabel());
        assertEquals("3:05", playing.durationLabel());
        assertEquals("--:--", PlaybackState.idle().durationLabel());
    }
}
