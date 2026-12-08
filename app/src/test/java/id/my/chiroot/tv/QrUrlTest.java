package id.my.chiroot.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import id.my.chiroot.tv.util.QrEncoder;

/**
 * The QR payload URL must stay compatible with the phone's existing
 * scanner: ChirootQR.parseQrPayload() accepts URLs with
 * {@code ?qr=<session_id>.<scan_code>} (js/qr.js).
 */
public class QrUrlTest {

    @Test
    public void buildQrUrlMatchesWebsiteContract() {
        String sessionId = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee";
        String scanCode = "0123456789abcdef0123456789abcdef";

        String url = QrEncoder.buildQrUrl(sessionId, scanCode);

        assertTrue(url.startsWith("https://chiroot.my.id/Main.html?qr="));
        assertTrue(url.endsWith("#/settings"));
        assertTrue("sid must be present", url.contains(sessionId));
        assertTrue("scan code must be present", url.contains(scanCode));

        // extract ?qr= value and verify the <sid>.<scan> structure the phone
        // parser (i0/r0 in js/qr.js) expects
        String qrParam = url.substring(url.indexOf("?qr=") + 4, url.indexOf('#'));
        String decoded = java.net.URLDecoder.decode(qrParam, java.nio.charset.StandardCharsets.UTF_8);
        assertEquals(sessionId + "." + scanCode, decoded);
        assertEquals(sessionId, decoded.substring(0, decoded.indexOf('.')));
        assertEquals(scanCode, decoded.substring(decoded.indexOf('.') + 1));
    }
}
