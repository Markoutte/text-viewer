package com.markoutte.textviewer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Shared navigation/cache session state for the opened document. */
final class DocumentSession {
    int loadToken;
    final List<HistoryEntry> history = new ArrayList<>();
    final Map<String, CachedDocument> documentCache = new HashMap<>();
    CachedDocument pendingCachedRestore;
    Boolean pendingCachedEditingMode;
    HistoryEntry pendingRestore;
    ReloadPosition pendingReloadPosition;
    Kind pendingReloadKind;
    int pendingWebScrollX;
    int pendingWebScrollY;
    boolean pendingWebScroll;
    boolean pendingWebScrollSmooth;
    boolean smoothWebRestoreActive;
    int restoreScrollGeneration;
    String pendingWebAnchorScript;
    ReloadPosition pendingEpubRestorePosition;
    boolean pendingEpubRestoreSmooth;
    boolean pendingEpubRestoreLayoutReady;
}
