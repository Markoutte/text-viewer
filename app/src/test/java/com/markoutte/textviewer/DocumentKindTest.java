package com.markoutte.textviewer;

import org.junit.Test;
import static org.junit.Assert.*;

public class DocumentKindTest {
    @Test
    public void recognizesSupportedDocumentExtensions() {
        assertTrue(DocumentKind.isDocxName("Report.DOCX"));
        assertTrue(DocumentKind.isEpubName("book.epub"));
        assertTrue(DocumentKind.isCbzName("comic.CBZ"));
        assertTrue(DocumentKind.isFb2Name("novel.fb2"));
        assertTrue(DocumentKind.isRtfName("letter.rtf"));
        assertTrue(DocumentKind.isPdfName("paper.pdf"));
        assertTrue(DocumentKind.isHtmlName("page.xhtml"));
        assertTrue(DocumentKind.isCsvName("data.tsv"));
        assertTrue(DocumentKind.isTsvName("data.tab"));
        assertTrue(DocumentKind.isDotName("graph.gv"));
        assertTrue(DocumentKind.isSvgName("drawing.SVG"));
    }

    @Test
    public void recognizesTodoAndRasterNames() {
        assertTrue(DocumentKind.isTodoName("todo.txt"));
        assertTrue(DocumentKind.isTodoName("done.txt"));
        assertTrue(DocumentKind.isTodoName("tasks.todo.txt"));
        assertTrue(DocumentKind.isTodoName("tasks.todotxt"));
        assertTrue(DocumentKind.isTodoName("tasks.todo"));
        assertFalse(DocumentKind.isTodoName("todo-backup.txt"));
        assertEquals("image/png", DocumentKind.rasterMimeForName("photo.PNG"));
        assertEquals("image/jpeg", DocumentKind.rasterMimeForName("photo.jpeg"));
        assertEquals("image/webp", DocumentKind.rasterMimeForName("photo.webp"));
        assertNull(DocumentKind.rasterMimeForName("photo.svg"));
    }

    @Test
    public void rejectsUnrelatedOrUnknownExtensions() {
        assertFalse(DocumentKind.isDocxName("document.doc"));
        assertFalse(DocumentKind.isEpubName("book.zip"));
        assertFalse(DocumentKind.isCsvName("plain.txt"));
        assertFalse(DocumentKind.isDotName("graph.dot.bak"));
        assertFalse(DocumentKind.isSvgName(null));
        assertFalse(DocumentKind.isHtmlName(null));
    }
}
