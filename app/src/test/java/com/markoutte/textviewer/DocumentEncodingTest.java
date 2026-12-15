package com.markoutte.textviewer;

import org.junit.Test;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.*;

public class DocumentEncodingTest {
    @Test
    public void preservesBomAndMixedLineEndings() throws Exception {
        byte[] source = {(byte) 0xef, (byte) 0xbb, (byte) 0xbf, 'a', '\r', '\n',
                'b', '\n', 'c', '\r'};
        byte[] expected = {(byte) 0xef, (byte) 0xbb, (byte) 0xbf, 'x', '\r', '\n',
                'y', '\n', 'z', '\r', 'w', '\r', '\n'};
        assertArrayEquals(expected, DocumentEncoding.encode("x\ny\nz\nw\n", "UTF-8", source));
    }

    @Test
    public void preservesUtf16AndRejectsUnrepresentableText() throws Exception {
        byte[] source = {(byte) 0xff, (byte) 0xfe, 'a', 0, '\r', 0, '\n', 0};
        byte[] expected = {(byte) 0xff, (byte) 0xfe, 'b', 0, '\r', 0, '\n', 0};
        assertArrayEquals(expected, DocumentEncoding.encode("b\n", "UTF-16LE", source));
        try {
            DocumentEncoding.encode("日本", "windows-1252", "abc".getBytes(StandardCharsets.UTF_8));
            fail("Expected an encoding error");
        } catch (java.nio.charset.CharacterCodingException expectedError) {
            // The original file must not be overwritten with replacement characters.
        }
    }

    @Test
    public void hexRoundTripsAndRejectsInvalidInput() {
        byte[] bytes = {0, 15, 16, (byte) 255};
        assertArrayEquals(bytes, DocumentEncoding.parseHex(DocumentEncoding.hex(bytes)));
        assertArrayEquals(new byte[0], DocumentEncoding.parseHex(" \n"));
        for (String invalid : new String[]{"0", "0g", "00 ff z0"}) {
            try {
                DocumentEncoding.parseHex(invalid);
                fail("Expected invalid hex: " + invalid);
            } catch (IllegalArgumentException expected) {
                // Invalid input is not written.
            }

        }
    }

    @Test
    public void relatedImagesStayInsideSelectedFolder() {
        assertArrayEquals(new String[]{"images", "a b+c.png"},
                RelativeImagePath.parse("./images/a%20b+c.png"));
        for (String path : new String[]{"../secret.png", "%2e%2e/secret.png",
                "images%2fsecret.png", "/absolute.png", "//host/image.png",
                "https://example.com/a.png", "file:///data/a.png", "a\\b.png",
                "a.png?query", "a/%00.png", "a/%xx.png"}) {
            assertNull(path, RelativeImagePath.parse(path));
        }
    }

    @Test
    public void markdownTaskLinesAreFoundForToggling() {
        String source = "# Tasks\n- [ ] first\n  - [x] nested\n1. [ ] ordered\nnot a task\n> - [ ] quoted\n";
        int first = MarkdownTasks.stateOffset(source, 1);
        assertTrue(first >= 0);
        assertEquals(' ', source.charAt(first));
        int nested = MarkdownTasks.stateOffset(source, 2);
        assertTrue(nested >= 0);
        assertTrue(MarkdownTasks.isChecked(source, nested));
        int ordered = MarkdownTasks.stateOffset(source, 3);
        assertTrue(ordered >= 0);
        assertEquals(' ', source.charAt(ordered));
        assertEquals(-1, MarkdownTasks.stateOffset(source, 4));
        int quoted = MarkdownTasks.stateOffset(source, 5);
        assertTrue(quoted >= 0);
        assertEquals(-1, MarkdownTasks.stateOffset(source, 99));
    }

    @Test
    public void editBytesReplacesInsertsAndDeletesWithoutChangingOriginal() {
        byte[] original = {0, 1, (byte) 255};
        assertArrayEquals(new byte[]{0, 2, (byte) 255},
                DocumentEncoding.editByte(original, 1, 1, 2));
        assertArrayEquals(new byte[]{0, 9, 1, (byte) 255},
                DocumentEncoding.editByte(original, 1, 0, 9));
        assertArrayEquals(new byte[]{0, 1, (byte) 255, 7},
                DocumentEncoding.editByte(original, 3, 0, 7));
        assertArrayEquals(new byte[]{0, (byte) 255},
                DocumentEncoding.editByte(original, 1, 1, -1));
        assertArrayEquals(new byte[]{0, 1, (byte) 255}, original);
        try {
            DocumentEncoding.editByte(original, 3, 1, 0);
            fail("Expected an invalid offset error");
        } catch (IllegalArgumentException expected) {
            // Reject edits outside the loaded bytes.
        }
    }
}
