package id.my.chiroot.tv.player;

import android.net.Uri;

import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;

import java.util.List;

import id.my.chiroot.tv.data.Song;

/**
 * Song → Media3 {@link MediaItem} mapping.
 *
 * <p>Queue items carry the stable {@link QueueEntry#entryId} as Media3
 * {@code mediaId} so duplicate songs stay distinguishable and index sync is
 * exact. {@link #mediaId(Song)} (song id) remains as the plain song-level
 * mapping used outside queue contexts.</p>
 */
public final class MediaItemFactory {

    private MediaItemFactory() {
    }

    /** Plain song-level media id (non-queue contexts, unit tests). */
    public static String mediaId(Song song) {
        return song == null ? "" : song.id;
    }

    /**
     * @param baseUrl Supabase base URL ({@code Supabase.baseUrl()})
     * @return playable MediaItem, or null when the song has no audio path
     */
    public static MediaItem fromSong(Song song, String baseUrl) {
        return fromEntry(null, song, baseUrl);
    }

    /**
     * Entry-aware mapping: {@code entryId} becomes the Media3 mediaId when
     * provided (queue playback), falling back to the song id.
     */
    public static MediaItem fromEntry(String entryId, Song song,
                                      String baseUrl) {
        if (song == null) {
            return null;
        }
        String url = song.audioUrl(baseUrl);
        if (url == null) {
            return null;
        }
        MediaMetadata.Builder meta = new MediaMetadata.Builder()
                .setTitle(song.title)
                .setArtist(song.artist);
        String art = song.coverUrl(baseUrl);
        if (art != null) {
            meta.setArtworkUri(Uri.parse(art));
        }
        String id = entryId != null ? entryId : mediaId(song);
        return new MediaItem.Builder()
                .setMediaId(id)
                .setUri(url)
                .setMediaMetadata(meta.build())
                .build();
    }

    /** Queue entries → Media3 items (mediaId = entryId; nulls dropped). */
    public static List<MediaItem> fromEntries(List<QueueEntry> entries,
                                              String baseUrl) {
        java.util.ArrayList<MediaItem> out = new java.util.ArrayList<>();
        if (entries == null) {
            return out;
        }
        for (QueueEntry e : entries) {
            if (e == null) {
                continue;
            }
            MediaItem item = fromEntry(e.entryId, e.song, baseUrl);
            if (item != null) {
                out.add(item);
            }
        }
        return out;
    }

    /** Songs → Media3 items (single-track paths; mediaId = song id). */
    public static List<MediaItem> fromQueue(List<Song> queue, String baseUrl) {
        java.util.ArrayList<MediaItem> out = new java.util.ArrayList<>();
        if (queue == null) {
            return out;
        }
        for (Song s : queue) {
            MediaItem item = fromSong(s, baseUrl);
            if (item != null) {
                out.add(item);
            }
        }
        return out;
    }
}
