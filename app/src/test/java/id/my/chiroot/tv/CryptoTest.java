package id.my.chiroot.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import id.my.chiroot.tv.util.Crypto;

/** Verifies the crypto helpers match the website's behavior. */
public class CryptoTest {

    @Test
    public void sha256HexMatchesKnownVector() {
        // NIST vector for "abc"
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                Crypto.sha256Hex("abc"));
    }

    @Test
    public void sha256HexIsLowercaseHexOf64Chars() {
        String hash = Crypto.sha256Hex("chiroot");
        assertEquals(64, hash.length());
        assertTrue(hash.matches("[0-9a-f]{64}"));
    }

    @Test
    public void randomBase64UrlIsUrlSafeUnpadded() {
        String secret = Crypto.randomBase64Url(32);
        assertTrue(secret.length() >= 42);
        assertFalse(secret.contains("+"));
        assertFalse(secret.contains("/"));
        assertFalse(secret.contains("="));
        // two calls must differ
        assertFalse(secret.equals(Crypto.randomBase64Url(32)));
    }

    @Test
    public void b64urlMatchesWebsiteEncoding() {
        // website b64url: standard base64 → URL-safe, padding stripped
        assertEquals("AQID", Crypto.b64url(new byte[]{1, 2, 3}));
        assertEquals("AA", Crypto.b64url(new byte[]{0}));
    }
}
