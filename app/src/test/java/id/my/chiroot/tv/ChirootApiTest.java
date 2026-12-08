package id.my.chiroot.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import id.my.chiroot.tv.data.ChirootApi;

/**
 * Pins the PostgREST query contract to the website's js/app.js builders
 * (fetchPublicSongs / fetchMySongs / playlist refreshers).
 */
public class ChirootApiTest {

    @Test
    public void publicSongs_default_isNewestPublicPage() {
        String q = ChirootApi.publicSongsQuery("newest", "", 24, 0);
        assertEquals("/rest/v1/songs?select=" + ChirootApi.SONG_SELECT
                + "&visibility=eq.public"
                + "&order=published_at.desc.nullslast"
                + "&limit=24", q);
    }

    @Test
    public void publicSongs_search_buildsTitleOrOwnerIlike() {
        String q = ChirootApi.publicSongsQuery("newest", "neon sky", 24, 0);
        assertTrue(q.contains("&or=(title.ilike.*neon%20sky*"
                + ",owner_name.ilike.*neon%20sky*)"));
    }

    @Test
    public void publicSongs_sorts_matchWebsite() {
        assertTrue(ChirootApi.publicSongsQuery("oldest", "", 24, 0)
                .contains("&order=published_at.asc.nullslast"));
        assertTrue(ChirootApi.publicSongsQuery("title", "", 24, 0)
                .contains("&order=title.asc"));
    }

    @Test
    public void publicSongs_offset_onlyWhenPositive() {
        assertTrue(ChirootApi.publicSongsQuery("newest", "", 24, 24)
                .contains("&offset=24"));
        assertTrue(!ChirootApi.publicSongsQuery("newest", "", 24, 0)
                .contains("&offset="));
    }

    @Test
    public void mySongs_filtersOwnerNewestFirst() {
        String q = ChirootApi.mySongsQuery("abc-123");
        assertEquals("/rest/v1/songs?select=" + ChirootApi.SONG_SELECT
                + "&owner_id=eq.abc-123&order=created_at.desc", q);
    }

    @Test
    public void likedSongs_usesSongLikesEmbed() {
        String q = ChirootApi.likedSongsQuery("u1");
        assertEquals("/rest/v1/song_likes?select=added_at,songs("
                + ChirootApi.SONG_SELECT + ")"
                + "&user_id=eq.u1&order=added_at.desc", q);
    }

    @Test
    public void publicPlaylists_ordersAndSearch() {
        assertEquals("/rest/v1/playlists?select=" + ChirootApi.PL_SELECT
                + "&visibility=eq.public&order=created_at.desc,id.desc"
                + "&playlist_items.order=position.asc,added_at.asc,id.asc",
                ChirootApi.publicPlaylistsQuery("newest", ""));
        assertTrue(ChirootApi.publicPlaylistsQuery("oldest", "")
                .contains("&order=created_at.asc,id.asc"));
        assertTrue(ChirootApi.publicPlaylistsQuery("name", "")
                .contains("&order=name.asc,id.asc"));
        assertTrue(ChirootApi.publicPlaylistsQuery("newest", "lo fi")
                .contains("&or=(name.ilike.*lo%20fi*,creator_name.ilike.*lo%20fi*)"));
    }

    @Test
    public void myPlaylists_filtersOwner() {
        String q = ChirootApi.myPlaylistsQuery("u2");
        assertEquals("/rest/v1/playlists?select=" + ChirootApi.PL_SELECT
                        + "&owner_id=eq.u2&order=created_at.desc,id.desc"
                        + "&playlist_items.order=position.asc,added_at.asc,id.asc", q);
    }

    @Test
    public void playlistDetail_filtersById_andOrdersEmbeddedItems() {
        assertEquals("/rest/v1/playlists?select=" + ChirootApi.PL_SELECT
                        + "&id=eq.pl-9"
                        + "&playlist_items.order=position.asc,added_at.asc,id.asc",
                ChirootApi.playlistDetailQuery("pl-9"));
    }

    @Test
    public void playlistDetail_hasNoClientSideItemLimitOrOffset() {
        // E.1 Bug 3: playlist detail is a single embedded graph request;
        // never truncate it with a phone/TV-specific page limit or offset.
        // There is no client paging accumulator to duplicate or omit rows.
        String q = ChirootApi.playlistDetailQuery("pl-9");
        assertTrue(!q.contains("&limit="));
        assertTrue(!q.contains("&offset="));
    }

    @Test
    public void plSelect_embedsPlaylistItemsSongsGraph() {
        // E.1 Bug 2: playlist_items.id MUST be selected — deletion and
        // stable row identity depend on it.
        assertTrue(ChirootApi.PL_SELECT.contains(
                "playlist_items(id,position,added_at,song_id,songs("
                        + ChirootApi.SONG_SELECT + "))"));
    }

    @Test
    public void removePlaylistItemPath_usesDatabaseIds() {
        // E.1 Bug 2: the DELETE filter carries entry + playlist database
        // ids (never UI positions), both in explicit PostgREST eq filters.
        assertEquals("/rest/v1/playlist_items?id=eq.item-1"
                        + "&playlist_id=eq.pl-1",
                ChirootApi.removePlaylistItemPath("item-1", "pl-1"));
        assertTrue(ChirootApi.removePlaylistItemPath("a b", "c")
                .contains("id=eq.a%20b"));
    }

    @Test
    public void removePlaylistItem_rejectsMissingDatabaseIdentifier() {
        assertTrue(ChirootApi.hasPlaylistItemIdentifiers("item-1", "pl-1"));
        assertTrue(!ChirootApi.hasPlaylistItemIdentifiers("", "pl-1"));
        assertTrue(!ChirootApi.hasPlaylistItemIdentifiers("item-1", ""));
        assertTrue(!ChirootApi.hasPlaylistItemIdentifiers(null, "pl-1"));
    }

    @Test
    public void enc_spaceBecomesPercent20() {
        assertEquals("a%20b", ChirootApi.enc("a b"));
    }
}
