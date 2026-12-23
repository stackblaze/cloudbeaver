package io.stackblaze.dbeaver.ext.messaging.model;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

public class PayloadTextTest {

    @Test
    public void textStaysText() {
        assertEquals("{\"city\":\"Z\u00fcrich\"}\n", PayloadText.of(utf8("{\"city\":\"Z\u00fcrich\"}\n")));
        assertEquals("", PayloadText.of(new byte[0]));
        assertNull(PayloadText.of(null));
    }

    @Test
    public void binaryIsHex() {
        // Not UTF-8.
        assertEquals("0xff00c3", PayloadText.of(new byte[]{(byte) 0xff, 0, (byte) 0xc3}));
        // An integer key: valid UTF-8, but not text.
        assertEquals("0x0000002a", PayloadText.of(new byte[]{0, 0, 0, 42}));
        // Text that ends inside a character is broken when nothing was cut.
        assertEquals("0x61c3", PayloadText.of(new byte[]{'a', (byte) 0xc3}));
    }

    @Test
    public void largeTextIsCutAndSaysItsSize() {
        String shown = PayloadText.of(utf8("a".repeat(PayloadText.MAX_TEXT_BYTES + 5)));
        assertEquals("a".repeat(PayloadText.MAX_TEXT_BYTES) + " \u2026 [cut: first 4000 of 4005 bytes]", shown);
        assertEquals("a".repeat(PayloadText.MAX_TEXT_BYTES), PayloadText.of(utf8("a".repeat(PayloadText.MAX_TEXT_BYTES))));
    }

    @Test
    public void cutInsideACharacterIsStillText() {
        // The odd first byte puts the limit in the middle of a two-byte character.
        String shown = PayloadText.of(utf8("a" + "\u00fc".repeat(PayloadText.MAX_TEXT_BYTES)));
        assertEquals("a" + "\u00fc".repeat(PayloadText.MAX_TEXT_BYTES / 2 - 1)
            + " \u2026 [cut: first 4000 of 8001 bytes]", shown);
    }

    @Test
    public void alreadyCutDataSaysTheRealSize() {
        assertEquals("abc \u2026 [cut: first 3 of 1000 bytes]", PayloadText.of(utf8("abc"), 1000));
        assertEquals("0xff \u2026 [cut: first 1 of 1000 bytes]", PayloadText.of(new byte[]{(byte) 0xff}, 1000));
    }

    @Test
    public void largeBinaryIsCutEarlierThanText() {
        byte[] data = new byte[PayloadText.MAX_BINARY_BYTES + 1];
        assertEquals("0x" + "00".repeat(PayloadText.MAX_BINARY_BYTES) + " \u2026 [cut: first 2000 of 2001 bytes]",
            PayloadText.of(data));
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
