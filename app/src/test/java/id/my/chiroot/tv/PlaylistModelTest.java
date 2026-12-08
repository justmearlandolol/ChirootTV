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
    public void fromJson_keepsNullSongItemsAsPlaceholders() throws Exception {
        // E.1 Bug 3: entries whose song embed is null (RLS-hidden) must be
        // kept as unavailable placeholders — dropping them shifts every
        // later index and makes phone/TV counts disagree.
        JSONObject orphan = new JSONObject(
                "{\"id\":\"iX\",\"position\":0,\"song_id\":\"gone\"}");
        JSONObject raw = new JSONObject("{\"id\":\"p2\",\"name\":\"X\","
                + "\"visibility\":\"private\","
                + "\"playlist_items\":[" + orphan + ","
                + item("iA", 1, "Real") + "]}");
        Playlist playlist = Playlist.fromJson(raw);
        assertEquals(2, playlist.trackCount());
        assertEquals("iX", playlist.items.get(0).id);
        assertEquals(null, playlist.items.get(0).song);
        assertEquals("Real", playlist.items.get(1).song.title);
        assertEquals(false, playlist.isPublic());
    }

    @Test
    public void fromJson_preservesEntryIds_forDeletion() throws Exception {
        // E.1 Bug 2: the DELETE needs playlist_items.id — it must survive
        // parsing (PL_SELECT now includes it).
        JSONObject raw = new JSONObject("{\"id\":\"p4\",\"name\":\"X\","
                + "\"visibility\":\"public\","
                + "\"playlist_items\":[" + item("item-uuid-1", 5, "A") + "]}");
        Playlist playlist = Playlist.fromJson(raw);
        assertEquals("item-uuid-1", playlist.items.get(0).id);
        assertEquals("song5", playlist.items.get(0).songId);
    }

    @Test
    public void fromJson_orderingIsDeterministic_acrossRefreshes()
            throws Exception {
        // E.1 Bug 1: shuffled wire order must always sort to the same
        // sequence (position → added_at → id), refresh after refresh.
        String a = item("iC", 2, "Third").toString();
        String b = item("iA", 0, "First").toString();
        String c = item("iB", 1, "Second").toString();
        Playlist first = Playlist.fromJson(new JSONObject(
                "{\"id\":\"p5\",\"name\":\"X\",\"visibility\":\"public\","
                        + "\"playlist_items\":[" + a + "," + b + "," + c + "]}"));
        Playlist second = Playlist.fromJson(new JSONObject(
                "{\"id\":\"p5\",\"name\":\"X\",\"visibility\":\"public\","
                        + "\"playlist_items\":[" + c + "," + a + "," + b + "]}"));
        for (Playlist p : new Playlist[]{first, second}) {
            assertEquals("First", p.items.get(0).song.title);
            assertEquals("Second", p.items.get(1).song.title);
            assertEquals("Third", p.items.get(2).song.title);
        }
    }

    @Test
    public void fromJson_addDeleteAndRefresh_preserveOtherEntryOrder()
            throws Exception {
        // E.1 Bug 1: adding an entry and later deleting a different entry
        // must not reorder the entries that remain, even if the next wire
        // response is shuffled and positions have a gap.
        String first = item("entry-1", 1, "First").toString();
        String second = item("entry-2", 2, "Second").toString();
        String added = item("entry-3", 3, "Added").toString();
        Playlist afterAdd = Playlist.fromJson(new JSONObject(
                "{\"id\":\"p-add-delete\",\"visibility\":\"public\","
                        + "\"playlist_items\":[" + second + "," + added + "," + first + "]}"));
        assertEquals(3, afterAdd.trackCount());
        assertEquals("entry-1", afterAdd.items.get(0).id);
        assertEquals("entry-2", afterAdd.items.get(1).id);
        assertEquals("entry-3", afterAdd.items.get(2).id);

        // Simulated successful server refresh after only entry-2 is deleted.
        Playlist afterDeleteRefresh = Playlist.fromJson(new JSONObject(
                "{\"id\":\"p-add-delete\",\"visibility\":\"public\","
                        + "\"playlist_items\":[" + added + "," + first + "]}"));
        assertEquals(2, afterDeleteRefresh.trackCount());
        assertEquals("entry-1", afterDeleteRefresh.items.get(0).id);
        assertEquals("entry-3", afterDeleteRefresh.items.get(1).id);
    }

    @Test
    public void fromJson_phoneTvEntryIdsAndCounts_matchWhenSongMetadataMissing()
            throws Exception {
        // E.1 Bug 3: the TV response can have a null song embed. It must
        // retain the same playlist entry IDs/count/order as an owner/phone
        // response rather than locally dropping the missing metadata row.
        String first = item("entry-1", 1, "First").toString();
        String third = item("entry-3", 3, "Third").toString();
        String unavailable = "{\"id\":\"entry-2\",\"position\":2,"
                + "\"added_at\":\"2026-01-02T00:00:00Z\",\"song_id\":\"song2\"}";
        String available = item("entry-2", 2, "Second").toString();
        Playlist phone = Playlist.fromJson(new JSONObject(
                "{\"id\":\"p-sync\",\"visibility\":\"public\","
                        + "\"playlist_items\":[" + first + "," + available + "," + third + "]}"));
        Playlist tv = Playlist.fromJson(new JSONObject(
                "{\"id\":\"p-sync\",\"visibility\":\"public\","
                        + "\"playlist_items\":[" + third + "," + unavailable + "," + first + "]}"));
        assertEquals(phone.trackCount(), tv.trackCount());
        for (int i = 0; i < phone.items.size(); i++) {
            assertEquals(phone.items.get(i).id, tv.items.get(i).id);
        }
        assertEquals(null, tv.items.get(1).song);
        assertEquals("entry-3", tv.items.get(2).id);
    }

    @Test
    public void fromJson_equalPositions_tiebreakByAddedAtThenId()
            throws Exception {
        // Defensive: DB enforces UNIQUE(playlist_id, position), but
        // malformed data must still sort deterministically.
        JSONObject late = new JSONObject("{\"id\":\"iB\",\"position\":1,"
                + "\"added_at\":\"2026-02-01T00:00:00Z\",\"song_id\":\"sB\","
                + "\"songs\":{\"id\":\"sB\",\"title\":\"B\"}}");
        JSONObject early = new JSONObject("{\"id\":\"iA\",\"position\":1,"
                + "\"added_at\":\"2026-01-01T00:00:00Z\",\"song_id\":\"sA\","
                + "\"songs\":{\"id\":\"sA\",\"title\":\"A\"}}");
        JSONObject raw = new JSONObject("{\"id\":\"p6\",\"name\":\"X\","
                + "\"visibility\":\"public\","
                + "\"playlist_items\":[" + late + "," + early + "]}");
        Playlist playlist = Playlist.fromJson(raw);
        assertEquals("A", playlist.items.get(0).song.title);
        assertEquals("B", playlist.items.get(1).song.title);
    }

    @Test
    public void fromJson_emptyItemsOk() throws Exception {
        Playlist playlist = Playlist.fromJson(
                new JSONObject("{\"id\":\"p3\",\"name\":\"Empty\","
                        + "\"visibility\":\"public\"}"));
        assertEquals(0, playlist.trackCount());
    }
}
