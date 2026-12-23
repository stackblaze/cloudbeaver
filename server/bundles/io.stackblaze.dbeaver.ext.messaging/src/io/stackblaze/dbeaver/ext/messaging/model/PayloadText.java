package io.stackblaze.dbeaver.ext.messaging.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

/**
 * Shows the bytes of a message in one grid cell. Brokers do not know what a
 * payload is, so UTF-8 text is shown as text and everything else as hex. Large
 * values are cut, and the cut value says how large it really is.
 */
public final class PayloadText {

    /**
     * Longest text shown, in bytes. CloudBeaver itself cuts cells at 4096
     * characters (sqlTextPreviewMaxLength), and would cut off the note about
     * the real size, so value and note have to stay below that together.
     */
    public static final int MAX_TEXT_BYTES = 4000;
    /** Longest binary value shown, in bytes. Hex takes two characters for each. */
    public static final int MAX_BINARY_BYTES = 2000;

    private PayloadText() {
    }

    @Nullable
    public static String of(@Nullable byte[] data) {
        return data == null ? null : of(data, data.length);
    }

    /**
     * @param data      the value, or only its first bytes
     * @param totalSize size of the whole value
     */
    @NotNull
    public static String of(@NotNull byte[] data, long totalSize) {
        int length = Math.min(data.length, MAX_TEXT_BYTES);
        String text = decodeText(data, length, length < totalSize);
        if (text == null) {
            length = Math.min(data.length, MAX_BINARY_BYTES);
            text = "0x" + HexFormat.of().formatHex(data, 0, length);
        }
        return length < totalSize
            ? text + " \u2026 [cut: first " + length + " of " + totalSize + " bytes]"
            : text;
    }

    /** The text, or null when the bytes are not UTF-8 text. */
    @Nullable
    private static String decodeText(@NotNull byte[] data, int length, boolean cut) {
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT);
        CharBuffer chars = CharBuffer.allocate(length);
        // A cut may fall inside a character. Without end of input the decoder
        // leaves those last bytes alone instead of calling the text malformed.
        if (decoder.decode(ByteBuffer.wrap(data, 0, length), chars, !cut).isError()) {
            return null;
        }
        chars.flip();
        for (int i = 0; i < chars.length(); i++) {
            char c = chars.charAt(i);
            // Small binary values such as a 4-byte integer key are valid UTF-8 made of control characters.
            if (c < ' ' && c != '\n' && c != '\r' && c != '\t') {
                return null;
            }
        }
        return chars.toString();
    }
}
