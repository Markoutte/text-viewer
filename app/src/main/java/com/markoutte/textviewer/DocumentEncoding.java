package com.markoutte.textviewer;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.util.ArrayList;
import java.util.List;

/** Encodes edited text using the original BOM, character set and line endings. */
final class DocumentEncoding {
    private DocumentEncoding() {}

    static byte[] encode(String text, String charsetName, byte[] original)
            throws CharacterCodingException {
        int bom = bomLength(original);
        Charset charset = Charset.forName(charsetName);
        String old = new String(original, bom, original.length - bom, charset);
        List<String> endings = new ArrayList<>();
        for (int i = 0; i < old.length(); i++) {
            char c = old.charAt(i);
            if (c == '\r') {
                if (i + 1 < old.length() && old.charAt(i + 1) == '\n') {
                    endings.add("\r\n");
                    i++;
                } else {
                    endings.add("\r");
                }
            } else if (c == '\n') {
                endings.add("\n");
            }
        }
        String fallback = endings.isEmpty() ? "\n" : endings.get(0);
        StringBuilder restored = new StringBuilder(text.length());
        int line = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n') {
                restored.append(line < endings.size() ? endings.get(line) : fallback);
                line++;
            } else {
                restored.append(c);
            }
        }
        ByteBuffer encoded = charset.newEncoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .encode(CharBuffer.wrap(restored));
        ByteArrayOutputStream out = new ByteArrayOutputStream(bom + encoded.remaining());
        out.write(original, 0, bom);
        byte[] bytes = new byte[encoded.remaining()];
        encoded.get(bytes);
        out.write(bytes, 0, bytes.length);
        return out.toByteArray();
    }

    private static int bomLength(byte[] bytes) {
        if (bytes.length >= 3 && (bytes[0] & 255) == 0xef
                && (bytes[1] & 255) == 0xbb && (bytes[2] & 255) == 0xbf) return 3;
        if (bytes.length >= 2 && (((bytes[0] & 255) == 0xff && (bytes[1] & 255) == 0xfe)
                || ((bytes[0] & 255) == 0xfe && (bytes[1] & 255) == 0xff))) return 2;
        return 0;
    }

    static String hex(byte[] bytes) {
        char[] digits = "0123456789ABCDEF".toCharArray();
        StringBuilder out = new StringBuilder(bytes.length * 3);
        for (int i = 0; i < bytes.length; i++) {
            if (i > 0) out.append(i % 16 == 0 ? '\n' : ' ');
            out.append(digits[(bytes[i] & 255) >>> 4]).append(digits[bytes[i] & 15]);
        }
        return out.toString();
    }

    static byte[] editByte(byte[] bytes, int offset, int removeCount, int value) {
        if (offset < 0 || offset > bytes.length || removeCount < 0 || removeCount > 1
                || offset + removeCount > bytes.length || value < -1 || value > 255) {
            throw new IllegalArgumentException("Invalid byte edit");
        }
        int added = value >= 0 ? 1 : 0;
        byte[] result = new byte[bytes.length - removeCount + added];
        System.arraycopy(bytes, 0, result, 0, offset);
        if (added != 0) result[offset] = (byte) value;
        System.arraycopy(bytes, offset + removeCount, result, offset + added,
                bytes.length - offset - removeCount);
        return result;
    }

    static byte[] parseHex(String text) {
        String compact = text.replaceAll("\\s+", "");
        if ((compact.length() & 1) != 0) throw new IllegalArgumentException("Odd number of hex digits");
        byte[] bytes = new byte[compact.length() / 2];
        for (int i = 0; i < bytes.length; i++) {
            int hi = Character.digit(compact.charAt(i * 2), 16);
            int lo = Character.digit(compact.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) throw new IllegalArgumentException("Invalid hex digit");
            bytes[i] = (byte) ((hi << 4) | lo);
        }
        return bytes;
    }
}
