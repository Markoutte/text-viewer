package com.markoutte.textviewer;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The outcome of classifying a loaded file. */
final class Prepared {
    final TextLoader.Result result;
    final Kind kind;
    final String html;
    final boolean editable;
    final PdfPreview.Session pdfSession;
    final File resourceRoot;
    final int comicPageCount;
    final List<File> comicPageFiles;

    Prepared(TextLoader.Result result, Kind kind, String html, boolean editable) {
        this(result, kind, html, editable, null, null, 0, null);
    }

    Prepared(TextLoader.Result result, Kind kind, String html, boolean editable,
             PdfPreview.Session pdfSession) {
        this(result, kind, html, editable, pdfSession, null, 0, null);
    }

    Prepared(TextLoader.Result result, Kind kind, String html, boolean editable,
             PdfPreview.Session pdfSession, File resourceRoot) {
        this(result, kind, html, editable, pdfSession, resourceRoot, 0, null);
    }

    Prepared(TextLoader.Result result, Kind kind, String html, boolean editable,
             PdfPreview.Session pdfSession, File resourceRoot, int comicPageCount,
             List<File> comicPageFiles) {
        this.result = result;
        this.kind = kind;
        this.html = html;
        this.editable = editable;
        this.pdfSession = pdfSession;
        this.resourceRoot = resourceRoot;
        this.comicPageCount = comicPageCount;
        this.comicPageFiles = comicPageFiles == null
                ? Collections.emptyList() : new ArrayList<>(comicPageFiles);
    }
}
