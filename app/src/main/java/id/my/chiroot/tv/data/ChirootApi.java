package id.my.chiroot.tv.data;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

import id.my.chiroot.tv.net.Http;
import id.my.chiroot.tv.net.Supabase;

/**
 * Chiroot data layer — builds the exact same PostgREST queries as the
 * website (js/app.js {@code fetchPublicSongs}, {@code fetchMySongs},
 * playlist refreshers) and executes them against the same Supabase project.
 *
 * <p>Query-builder methods are pure/static so unit tests can pin the
 * contract without a device.</p>
 */
public final class ChirootApi {

    private ChirootApi() {
    }

    public static final String SONG_SELECT =
            "id,owner_id,owner_name,title,artist,duration_seconds,audio_path,"
                    + "cover_path,source_crate_track_id,source_bucket,visibility,"
                    + "published_at,created_at";

    public static final String PL_SELECT =
            "id,owner_id,name,visibility,creator_name,creator_image,cover_path,"
                    + "created_at,updated_at,"
                    + "playlist_items(id,position,added_at,song_id,songs("
                    + SONG_SELECT + "))";

    static final String SONGS = "/rest/v1/songs";
    static final String PLAYLISTS = "/rest/v1/playlists";
    static final String SONG_LIKES = "/rest/v1/song_likes";
    static final String PROFILES = "/rest/v1/profiles";

    public static final int PAGE_SIZE = 24;

    public interface ListCallback {
        /** {@code rows == null} → error (see {@code message}). */
        void onDone(List<JSONObject> rows, String message);
    }

    public interface ObjectCallback {
        void onDone(JSONObject row, String message);
    }

    public interface DoneCallback {
        void onDone(boolean ok, String message);
    }

    // ------------------------------------------------------------------
    // Pure query builders (website-parity, unit-tested)
    // ------------------------------------------------------------------

    /** URL-encode like the website's encodeURIComponent (space → %20). */
    public static String enc(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            return value;
        }
    }

    /**
     * Website {@code fetchPublicSongs}: visibility=eq.public + optional
     * or=(title.ilike.*q*,owner_name.ilike.*q*) + order + limit/offset.
     *
     * @param sort "newest" (default) | "oldest" | "title"
     */
    public static String publicSongsQuery(String sort, String search, int limit, int offset) {
        StringBuilder q = new StringBuilder(SONGS)
                .append("?select=").append(SONG_SELECT)
                .append("&visibility=eq.public");
        if (search != null && !search.isEmpty()) {
            q.append("&or=(title.ilike.*").append(enc(search))
                    .append("*,owner_name.ilike.*").append(enc(search)).append("*)");
        }
        String order = "published_at.desc.nullslast";
        if ("oldest".equals(sort)) {
            order = "published_at.asc.nullslast";
        } else if ("title".equals(sort)) {
            order = "title.asc";
        }
        q.append("&order=").append(order)
                .append("&limit=").append(limit);
        if (offset > 0) {
            q.append("&offset=").append(offset);
        }
        return q.toString();
    }

    /** Website {@code fetchMySongs}: own rows newest-first. */
    public static String mySongsQuery(String uid) {
        return SONGS + "?select=" + SONG_SELECT
                + "&owner_id=eq." + enc(uid)
                + "&order=created_at.desc";
    }

    /** Website refreshLikes: liked ids + embedded songs, newest first. */
    public static String likedSongsQuery(String uid) {
        return SONG_LIKES + "?select=added_at,songs(" + SONG_SELECT + ")"
                + "&user_id=eq." + enc(uid)
                + "&order=added_at.desc";
    }

    /**
     * Website refreshPublicPlaylists: visibility=eq.public + order +
     * optional or=(name.ilike.*q*,creator_name.ilike.*q*).
     *
     * @param sort "newest" (default) | "oldest" | "name"
     */
    public static String publicPlaylistsQuery(String sort, String search) {
        StringBuilder q = new StringBuilder(PLAYLISTS)
                .append("?select=").append(PL_SELECT)
                .append("&visibility=eq.public");
        String order = "created_at.desc,id.desc";
        if ("oldest".equals(sort)) {
            order = "created_at.asc,id.asc";
        } else if ("name".equals(sort)) {
            order = "name.asc,id.asc";
        }
        q.append("&order=").append(order);
        if (search != null && !search.isEmpty()) {
            q.append("&or=(name.ilike.*").append(enc(search))
                    .append("*,creator_name.ilike.*").append(enc(search)).append("*)");
        }
        return q.append(PLAYLIST_ITEMS_ORDER).toString();
    }

    /** Website refreshMyPlaylists: playlists owned by the caller. */
    public static String myPlaylistsQuery(String uid) {
        return PLAYLISTS + "?select=" + PL_SELECT
                + "&owner_id=eq." + enc(uid)
                + "&order=created_at.desc,id.desc"
                + PLAYLIST_ITEMS_ORDER;
    }

    /**
     * PostgREST embedded-relation ordering. This is intentionally repeated
     * on every playlist query: {@link Playlist#fromJson(JSONObject)} applies
     * the same position → added_at → id rule as a client-side integrity
     * check, rather than relying on unspecified embed order.
     */
    private static final String PLAYLIST_ITEMS_ORDER =
            "&playlist_items.order=position.asc,added_at.asc,id.asc";

    public static String playlistDetailQuery(String playlistId) {
        return PLAYLISTS + "?select=" + PL_SELECT + "&id=eq." + enc(playlistId)
                + PLAYLIST_ITEMS_ORDER;
    }

    /** Own profile row (Settings → Akun). */
    public static String profileQuery(String uid) {
        return PROFILES + "?select=id,display_name,email,pfp,description,banner_color"
                + "&id=eq." + enc(uid) + "&limit=1";
    }

    // ------------------------------------------------------------------
    // Async execution
    // ------------------------------------------------------------------

    private static List<JSONObject> toList(Object json) {
        List<JSONObject> out = new ArrayList<>();
        if (json instanceof JSONArray) {
            JSONArray arr = (JSONArray) json;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject row = arr.optJSONObject(i);
                if (row != null) {
                    out.add(row);
                }
            }
        }
        return out;
    }

    private static String errorMessage(Object json, int code, String transport) {
        if (transport != null) {
            return transport;
        }
        if (json instanceof JSONObject) {
            return Supabase.errorMessage((JSONObject) json, code);
        }
        return code >= 400 ? "HTTP " + code : null;
    }

    private static void getList(String path, String bearer, final ListCallback cb) {
        Supabase.getRaw(path, bearer, (code, json, transport) -> {
            if (transport != null || code >= 400 || json == null) {
                cb.onDone(null, errorMessage(json, code, transport));
                return;
            }
            if (!(json instanceof JSONArray)) {
                cb.onDone(null, Supabase.errorMessage((JSONObject) json, code));
                return;
            }
            cb.onDone(toList(json), null);
        });
    }

    // --- Songs --------------------------------------------------------

    public static void fetchPublicSongs(String sort, String search, int offset,
                                        String bearer, final ListCallback cb) {
        getList(publicSongsQuery(sort, search, PAGE_SIZE, offset), bearer, cb);
    }

    public static void fetchMySongs(String uid, String bearer, final ListCallback cb) {
        getList(mySongsQuery(uid), bearer, cb);
    }

    /**
     * Liked songs with embedded song rows. Callback receives Songs directly
     * (rows where the {@code songs} embed resolved).
     */
    public static void fetchLikedSongs(String uid, String bearer,
                                       final ListCallback cb) {
        getList(likedSongsQuery(uid), bearer, cb);
    }

    // --- Playlists ----------------------------------------------------

    public static void fetchPublicPlaylists(String sort, String search,
                                            String bearer, final ListCallback cb) {
        getList(publicPlaylistsQuery(sort, search), bearer, cb);
    }

    public static void fetchMyPlaylists(String uid, String bearer,
                                        final ListCallback cb) {
        getList(myPlaylistsQuery(uid), bearer, cb);
    }

    public static void fetchPlaylistDetail(String playlistId, String bearer,
                                           final ObjectCallback cb) {
        Supabase.getRaw(playlistDetailQuery(playlistId), bearer, (code, json, transport) -> {
            if (transport != null || code >= 400) {
                cb.onDone(null, errorMessage(json, code, transport));
                return;
            }
            List<JSONObject> rows = toList(json);
            cb.onDone(rows.isEmpty() ? null : rows.get(0),
                    rows.isEmpty() ? "Playlist tidak ditemukan." : null);
        });
    }

    /** Website playlist create: POST {owner_id, name, visibility}. */
    public static void createPlaylist(String uid, String name, String visibility,
                                      String bearer, final DoneCallback cb) {
        try {
            JSONObject body = new JSONObject();
            body.put("owner_id", uid);
            body.put("name", name);
            body.put("visibility", visibility);
            Supabase.sendRaw("POST", PLAYLISTS, body, bearer, (code, json, transport) -> {
                if (transport != null || code >= 400) {
                    cb.onDone(false, errorMessage(json, code, transport));
                } else {
                    cb.onDone(true, null);
                }
            });
        } catch (Exception e) {
            cb.onDone(false, e.getMessage());
        }
    }

    /** Website delete playlist: DELETE ?id=eq.X&amp;owner_id=eq.me. */
    public static void deletePlaylist(String playlistId, String uid, String bearer,
                                      final DoneCallback cb) {
        Supabase.sendRaw("DELETE", PLAYLISTS + "?id=eq." + enc(playlistId)
                + "&owner_id=eq." + enc(uid), null, bearer, (code, json, transport) -> {
            if (transport != null || code >= 400) {
                cb.onDone(false, errorMessage(json, code, transport));
            } else {
                cb.onDone(true, null);
            }
        });
    }

    /** Website add-to-playlist: RPC playlist_add_song. */
    public static void addSongToPlaylist(String playlistId, String songId,
                                         String bearer, final DoneCallback cb) {
        try {
            JSONObject params = new JSONObject();
            params.put("p_playlist_id", playlistId);
            params.put("p_song_id", songId);
            Supabase.rpc("playlist_add_song", params, bearer, (code, json, transport) -> {
                if (transport != null || code >= 400) {
                    cb.onDone(false, errorMessage(json, code, transport));
                } else {
                    cb.onDone(true, null);
                }
            });
        } catch (Exception e) {
            cb.onDone(false, e.getMessage());
        }
    }

    /** True only when both values are actual non-empty database identifiers. */
    public static boolean hasPlaylistItemIdentifiers(String itemId, String playlistId) {
        return itemId != null && !itemId.isEmpty()
                && playlistId != null && !playlistId.isEmpty();
    }

    /**
     * Pure DELETE path for one playlist entry. Both ids are database
     * identifiers (never UI positions) — an empty id would produce a
     * malformed PostgREST filter ({@code id=eq.}), so callers must reject
     * empty ids before issuing the request.
     */
    public static String removePlaylistItemPath(String itemId, String playlistId) {
        return "/rest/v1/playlist_items?id=eq." + enc(itemId)
                + "&playlist_id=eq." + enc(playlistId);
    }

    /** Website remove-from-playlist: DELETE playlist_items?id=eq.X&amp;playlist_id=eq.Y. */
    public static void removePlaylistItem(String itemId, String playlistId,
                                          String bearer, final DoneCallback cb) {
        if (!hasPlaylistItemIdentifiers(itemId, playlistId)) {
            // Never send a malformed filter — fail fast without a request.
            cb.onDone(false, "Identitas entri playlist tidak valid.");
            return;
        }
        Supabase.sendRaw("DELETE", removePlaylistItemPath(itemId, playlistId),
                null, bearer,
                (code, json, transport) -> {
                    if (transport != null || code >= 400) {
                        cb.onDone(false, errorMessage(json, code, transport));
                    } else {
                        cb.onDone(true, null);
                    }
                });
    }

    // --- Likes (website parity: song_likes GET/POST/DELETE) -----------

    public interface IdsCallback {
        void onIds(java.util.Set<String> ids, String error);
    }

    /** Current user's liked song ids: {@code song_likes?select=song_id&user_id=eq.U}. */
    public static void fetchLikedIds(String uid, String bearer, final IdsCallback cb) {
        Supabase.getRaw(SONG_LIKES + "?select=song_id&user_id=" + enc(uid), bearer,
                (code, json, transport) -> {
                    if (transport != null || code >= 400) {
                        cb.onIds(null, errorMessage(json, code, transport));
                        return;
                    }
                    java.util.Set<String> ids = new java.util.HashSet<>();
                    for (JSONObject row : toList(json)) {
                        String id = row.optString("song_id", "");
                        if (!id.isEmpty()) {
                            ids.add(id);
                        }
                    }
                    cb.onIds(ids, null);
                });
    }

    /** Website like: {@code POST song_likes {user_id, song_id}}. */
    public static void likeSong(String uid, String songId, String bearer,
                                final DoneCallback cb) {
        try {
            JSONObject body = new JSONObject();
            body.put("user_id", uid);
            body.put("song_id", songId);
            Supabase.sendRaw("POST", SONG_LIKES, body, bearer,
                    (code, json, transport) -> {
                        if (transport != null || code >= 400) {
                            cb.onDone(false, errorMessage(json, code, transport));
                        } else {
                            cb.onDone(true, null);
                        }
                    });
        } catch (Exception e) {
            cb.onDone(false, e.getMessage());
        }
    }

    /** Website unlike: {@code DELETE song_likes?user_id=eq.U&song_id=eq.S}. */
    public static void unlikeSong(String uid, String songId, String bearer,
                                  final DoneCallback cb) {
        Supabase.sendRaw("DELETE", SONG_LIKES + "?user_id=" + enc(uid)
                + "&song_id=" + enc(songId), null, bearer,
                (code, json, transport) -> {
                    if (transport != null || code >= 400) {
                        cb.onDone(false, errorMessage(json, code, transport));
                    } else {
                        cb.onDone(true, null);
                    }
                });
    }

    // --- Account ------------------------------------------------------

    /**
     * Auth user object ({@code GET /auth/v1/user}) — carries
     * {@code user_metadata} (Google name/picture) used as profile fallback.
     */
    public static void fetchAuthUser(String bearer, final ObjectCallback cb) {
        Supabase.getRaw("/auth/v1/user", bearer, (code, json, transport) -> {
            JSONObject user = (json instanceof JSONObject) ? (JSONObject) json : null;
            if (transport != null || code >= 400 || user == null) {
                cb.onDone(null, errorMessage(json, code, transport));
                return;
            }
            cb.onDone(user, null);
        });
    }

    public static void fetchProfile(String uid, String bearer, final ObjectCallback cb) {
        Supabase.getRaw(profileQuery(uid), bearer, (code, json, transport) -> {
            if (transport != null || code >= 400) {
                cb.onDone(null, errorMessage(json, code, transport));
                return;
            }
            List<JSONObject> rows = toList(json);
            cb.onDone(rows.isEmpty() ? null : rows.get(0), null);
        });
    }

    /** Convenience: bearer for a signed-in session, else publishable key. */
    public static String bearerFor(String accessToken) {
        return accessToken == null || accessToken.isEmpty()
                ? Supabase.publishableKey() : accessToken;
    }
}
