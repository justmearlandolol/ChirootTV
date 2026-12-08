package id.my.chiroot.tv.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

/**
 * Owner rules: real backend data only, never invent identity, and a full
 * Gmail address must NEVER be the primary profile name.
 */
public class ProfileInfoTest {

    private static final String FALLBACK = "Chiroot User";

    private static JSONObject meta(String key, String value) throws JSONException {
        JSONObject o = new JSONObject();
        o.put(key, value);
        return o;
    }

    // --- resolveName -----------------------------------------------------

    @Test
    public void displayNameWins_overEverything() throws JSONException {
        assertEquals("Arlando Dimas Antasena",
                ProfileInfo.resolveName("Arlando Dimas Antasena",
                        meta("name", "Arlando"), FALLBACK));
    }

    @Test
    public void blankDisplayName_fallsBackToMetadataName() throws JSONException {
        assertEquals("Arlando",
                ProfileInfo.resolveName("   ",
                        meta("name", "Arlando"), FALLBACK));
    }

    @Test
    public void metadataFullNameUsed_whenNameMissing() throws JSONException {
        JSONObject m = new JSONObject();
        m.put("full_name", "Arlando Dimas");
        assertEquals("Arlando Dimas",
                ProfileInfo.resolveName(null, m, FALLBACK));
    }

    @Test
    public void emailIsNeverUsed_asPrimaryName() throws JSONException {
        JSONObject m = new JSONObject();
        m.put("email", "arlando@gmail.com");
        m.put("name", "Arlando");
        assertEquals("Arlando",
                ProfileInfo.resolveName(null, m, FALLBACK));
        // metadata with ONLY email → still must not surface the address
        JSONObject onlyEmail = new JSONObject();
        onlyEmail.put("email", "arlando@gmail.com");
        assertEquals(FALLBACK,
                ProfileInfo.resolveName(null, onlyEmail, FALLBACK));
    }

    @Test
    public void noDataAtAll_usesFallback() {
        assertEquals(FALLBACK, ProfileInfo.resolveName(null, null, FALLBACK));
        assertEquals(FALLBACK, ProfileInfo.resolveName("", null, null));
    }

    // --- resolveAvatar ---------------------------------------------------

    @Test
    public void pfpDataUrlWins() throws JSONException {
        assertEquals("data:image/jpeg;base64,AAAA",
                ProfileInfo.resolveAvatar("data:image/jpeg;base64,AAAA",
                        meta("picture", "https://x/y.png")));
    }

    @Test
    public void metadataPictureUsed_whenPfpMissing() throws JSONException {
        assertEquals("https://lh3.googleusercontent.com/pic",
                ProfileInfo.resolveAvatar(null,
                        meta("picture", "https://lh3.googleusercontent.com/pic")));
    }

    @Test
    public void metadataAvatarUrlFallback() throws JSONException {
        assertEquals("https://example.org/a.png",
                ProfileInfo.resolveAvatar("",
                        meta("avatar_url", "https://example.org/a.png")));
    }

    @Test
    public void nonHttpMetadataAvatar_ignored_returnsNull() throws JSONException {
        assertNull(ProfileInfo.resolveAvatar(null,
                meta("picture", "ftp://nope")));
        assertNull(ProfileInfo.resolveAvatar(null, null));
    }

    // --- initial ---------------------------------------------------------

    @Test
    public void initial_isFirstLetter_uppercased() {
        assertEquals("A", ProfileInfo.initial("Arlando Dimas Antasena"));
        assertEquals("C", ProfileInfo.initial(null));
        assertEquals("C", ProfileInfo.initial("   "));
        assertEquals("T", ProfileInfo.initial("tamu"));
    }
}
