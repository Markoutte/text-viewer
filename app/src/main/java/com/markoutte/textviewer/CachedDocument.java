package com.markoutte.textviewer;

import java.io.File;
import java.util.List;

/** In-memory cache entry for a previously opened document mode and WebView. */
final class CachedDocument {
    TextLoader.Result result;
    SyntaxHighlighter.Language language;
    CharSequence highlighted;
    Kind kind;
    String html;
    boolean editable;
    boolean editing;
    PdfPreview.Session pdfSession;
    File resourceRoot;
    int comicPageCount;
    int comicPage;
    String contentHash;
    List<File> comicPageFiles;
    ObservableWebView webView;
    boolean previewLoaded;
    boolean previewPageReady;
    boolean previewCommentsReady;
    boolean previewCommentsScriptReady;
    int webTopFreeSpacePx;
    RelatedImages relatedImages;
}
