package id.my.chiroot.tv.data;

import org.json.JSONObject;

/**
 * A row from the {@code songs} table — exact column contract of the
 * website's {@code SONG_SELECT} in js/app.js.
 */
public final class Song {

    public final String id;
    public final String ownerId;
    public final String ownerName;
    public final String title;
    public final String artist;
    public final double durationSeconds;
    public final String audioPath;
    public final String coverPath;
    public final String sourceCrateTrackId;
    public final String sourceBucket;
    public final String visibility;
    public final String publishedAt;
    public final String createdAt;

    private Song(String id, String ownerId, String ownerName, String title,
                 String artist, double durationSeconds, String audioPath,
                 String coverPath, String sourceCrateTrackId, String sourceBucket,
                 String visibility, String publishedAt, String createdAt) {
        this.id = id;
        this.ownerId = ownerId;
        this.ownerName = ownerName;
        this.title = title;
        this.artist = artist;
        this.durationSeconds = durationSeconds;
        this.audioPath = audioPath;
        this.coverPath = coverPath;
        this.sourceCrateTrackId = sourceCrateTrackId;
        this.sourceBucket = sourceBucket;
        this.visibility = visibility;
        this.publishedAt = publishedAt;
        this.createdAt = createdAt;
    }

    public static Song fromJson(JSONObject raw) {
        if (raw == null) {
            return null;
        }
        return new Song(
                raw.optString("id", ""),
                raw.optString("owner_id", ""),
                raw.optString("owner_name", ""),
                raw.optString("title", ""),
                raw.optString("artist", ""),
                raw.optDouble("duration_seconds", 0),
                raw.optString("audio_path", ""),
                raw.optString("cover_path", ""),
                raw.optString("source_crate_track_id", ""),
                raw.optString("source_bucket", ""),
                raw.optString("visibility", ""),
                raw.optString("published_at", ""),
                raw.optString("created_at", ""));
    }

    /**
     * Cover URL resolution — identical to the website's {@code songCoverUrl}:
     * direct http(s) URLs pass through; storage paths resolve against
     * {@code chiroot-crate} when the song came from the crate bucket,
     * otherwise {@code chiroot-shared}.
     */
    public String coverUrl(String supabaseBaseUrl) {
        String path = coverPath == null ? "" : coverPath;
        if (path.isEmpty()) {
            return null;
        }
        if (path.startsWith("http://") || path.startsWith("https://")) {
            return path;
        }
        String bucket = "chiroot-crate".equals(sourceBucket)
                ? "chiroot-crate" : "chiroot-shared";
        String clean = path.replaceFirst("^/+", "");
        return supabaseBaseUrl + "/storage/v1/object/public/" + bucket + "/" + clean;
    }

    /**
     * Audio URL resolution — website {@code songAudioUrl()} parity:
     * direct http(s) URLs pass through; storage paths resolve against the
     * song's bucket ({@code chiroot-crate} or {@code chiroot-shared}) via
     * Supabase's public object endpoint (same pattern as {@link #coverUrl}).
     * Returns null when the song has no playable audio path.
     */
    public String audioUrl(String supabaseBaseUrl) {
        String path = audioPath == null ? "" : audioPath;
        if (path.isEmpty()) {
            return null;
        }
        if (path.startsWith("http://") || path.startsWith("https://")) {
            return path;
        }
        String bucket = "chiroot-crate".equals(sourceBucket)
                ? "chiroot-crate" : "chiroot-shared";
        String clean = path.replaceFirst("^/+", "");
        return supabaseBaseUrl + "/storage/v1/object/public/" + bucket + "/" + clean;
    }

    /** {@code mm:ss} (website player shows the same shape). */
    public String durationLabel() {
        int total = (int) Math.round(durationSeconds);
        if (total <= 0) {
            return "";
        }
        return String.format(java.util.Locale.US, "%d:%02d", total / 60, total % 60);
    }
}
