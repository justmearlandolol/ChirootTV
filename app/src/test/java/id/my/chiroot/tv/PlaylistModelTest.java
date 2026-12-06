package id.my.chiroot.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import id.my.chiroot.tv.data.Playlist;

public class PlaylistModelTest {

    private static JSONObject item(String id, long pos, String title) throws Exception {
        return new JSONObject("{\"id\":\"" + id + "\",\"position\":" + pos
                + ",\"added_at\":\"2026-01-0" + (pos + 1) + "T00:00:00Z\","
                + "\"song_id\":\"song" + pos + "\","
                + "\"songs\":{\"id\":\"song" + pos + "\",\"title\":\"" + title
                + "\",\"artist\":\"X\"}}");
    }

    @Test
    public void fromJson_sortsItemsByPosition_andCounts() throws Exception {
        JSONObject raw = new JSONObject("{\"id\":\"p1\",\"owner_id\":\"u1\","
                + "\"name\":\"Chill\",\"visibility\":\"public\","
                + "\"creator_name\":\"Arlando\","
                + "\"playlist_items\":[" + item("iB", 1, "Second") + ","
                + item("iA", 0, "First") + "]}");
        Playlist playlist = Playlist.fromJson(raw);
        assertEquals(2, playlist.trackCount());
        assertEquals("First", playlist.items.get(0).song.title);
        assertEquals("Second", playlist.items.get(1).song.title);
        assertTrue(playlist.isPublic());
        assertEquals("Arlando", playlist.creatorName);
    }

    @Test
    public void fromJson_dropsItemsWithoutSongEmbed() throws Exception {
        JSONObject orphan = new JSONObject(
                "{\"id\":\"iX\",\"position\":0,\"song_id\":\"gone\"}");
        JSONObject raw = new JSONObject("{\"id\":\"p2\",\"name\":\"X\","
                + "\"visibility\":\"private\","
                + "\"playlist_items\":[" + orphan + ","
                + item("iA", 1, "Real") + "]}");
        Playlist playlist = Playlist.fromJson(raw);
        assertEquals(1, playlist.trackCount());
        assertEquals("Real", playlist.items.get(0).song.title);
        assertEquals(false, playlist.isPublic());
    }

    @Test
    public void fromJson_emptyItemsOk() throws Exception {
        Playlist playlist = Playlist.fromJson(
                new JSONObject("{\"id\":\"p3\",\"name\":\"Empty\","
                        + "\"visibility\":\"public\"}"));
        assertEquals(0, playlist.trackCount());
    }
}
