package id.my.chiroot.tv.util;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/** Cryptographic helpers mirroring the Chiroot website (js/welcome.js, js/qr.js). */
public final class Crypto {

    private static final SecureRandom RANDOM = new SecureRandom();

    private Crypto() {
    }

    /** Lowercase hex SHA-256 of a UTF-8 string (website: sha256HexLocal). */
    public static String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 tidak tersedia", e);
        }
    }

    /** URL-safe base64 without padding (website: b64url). */
    public static String b64url(byte[] data) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data);
    }

    /** Cryptographically random URL-safe base64 string of numBytes entropy. */
    public static String randomBase64Url(int numBytes) {
        byte[] bytes = new byte[numBytes];
        RANDOM.nextBytes(bytes);
        return b64url(bytes);
    }
}
