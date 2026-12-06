package id.my.chiroot.tv.player;

import android.net.Uri;

import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;

import id.my.chiroot.tv.data.Song;

/**
 * Song → Media3 {@link MediaItem} mapping. mediaId = song.id everywhere so
 * the queue UI and future remote sync can identify tracks by Chiroot id.
 */
public final class MediaItemFactory {

    private MediaItemFactory() {
    }

    /** Media3 media id for a Chiroot song. */
    public static String mediaId(Song song) {
        return song == null ? "" : song.id;
    }

    /**
     * @param baseUrl Supabase base URL ({@code Supabase.baseUrl()})
     * @return playable MediaItem, or null when the song has no audio path
     */
    public static MediaItem fromSong(Song song, String baseUrl) {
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
        return new MediaItem.Builder()
                .setMediaId(mediaId(song))
                .setUri(url)
                .setMediaMetadata(meta.build())
                .build();
    }

    /** Queue → Media3 items, skipping songs without audio (nulls dropped). */
    public static java.util.List<MediaItem> fromQueue(
            java.util.List<Song> queue, String baseUrl) {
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
