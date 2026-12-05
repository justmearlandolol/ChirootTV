package id.my.chiroot.tv.data;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * A row from the {@code playlists} table with its embedded
 * {@code playlist_items → songs} graph (website {@code PL_SELECT}).
 */
public final class Playlist {

    public final String id;
    public final String ownerId;
    public final String name;
    public final String visibility;
    public final String creatorName;
    public final String creatorImage;
    public final String coverPath;
    public final String createdAt;
    public final String updatedAt;
    /** Sorted track rows (position, then added_at) — website sortItems(). */
    public final List<Item> items;

    public static final class Item {
        public final String id;
        public final long position;
        public final String addedAt;
        public final String songId;
        public final Song song;

        Item(String id, long position, String addedAt, String songId, Song song) {
            this.id = id;
            this.position = position;
            this.addedAt = addedAt;
            this.songId = songId;
            this.song = song;
        }
    }

    private Playlist(String id, String ownerId, String name, String visibility,
                     String creatorName, String creatorImage, String coverPath,
                     String createdAt, String updatedAt, List<Item> items) {
        this.id = id;
        this.ownerId = ownerId;
        this.name = name;
        this.visibility = visibility;
        this.creatorName = creatorName;
        this.creatorImage = creatorImage;
        this.coverPath = coverPath;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
        this.items = items;
    }

    public boolean isPublic() {
        return "public".equals(visibility);
    }

    public int trackCount() {
        return items.size();
    }

    public static Playlist fromJson(JSONObject raw) {
        if (raw == null) {
            return null;
        }
        List<Item> items = new ArrayList<>();
        JSONArray arr = raw.optJSONArray("playlist_items");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject row = arr.optJSONObject(i);
                if (row == null) {
                    continue;
                }
                JSONObject songRaw = row.optJSONObject("songs");
                if (songRaw == null) {
                    continue; // website sortItems() also drops null songs
                }
                items.add(new Item(
                        row.optString("id", ""),
                        row.optLong("position", 0),
                        row.optString("added_at", ""),
                        row.optString("song_id", ""),
                        Song.fromJson(songRaw)));
            }
        }
        // website sortItems(): position asc, then added_at asc
        Collections.sort(items, new Comparator<Item>() {
            @Override
            public int compare(Item a, Item b) {
                if (a.position != b.position) {
                    return Long.compare(a.position, b.position);
                }
                String x = a.addedAt == null ? "" : a.addedAt;
                String y = b.addedAt == null ? "" : b.addedAt;
                return x.compareTo(y);
            }
        });
        return new Playlist(
                raw.optString("id", ""),
                raw.optString("owner_id", ""),
                raw.optString("name", ""),
                raw.optString("visibility", ""),
                raw.optString("creator_name", ""),
                raw.optString("creator_image", ""),
                raw.optString("cover_path", ""),
                raw.optString("created_at", ""),
                raw.optString("updated_at", ""),
                items);
    }
}
