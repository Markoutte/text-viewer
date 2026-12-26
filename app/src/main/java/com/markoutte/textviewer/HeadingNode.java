package com.markoutte.textviewer;

import android.view.View;

import java.util.ArrayList;
import java.util.List;

/** Node of the Markdown/PDF heading tree displayed by the viewer. */
final class HeadingNode {
    final String id;
    final String text;
    final int level;
    int depth;
    int pdfPage;
    int sourceLine;
    String sourceKind;
    String sourceName;
    String sourceParams;
    final List<HeadingNode> children = new ArrayList<>();
    boolean expanded;
    boolean current;
    View rowView;

    HeadingNode(String id, String text, int level) {
        this.id = id;
        this.text = text;
        this.level = level;
    }
}
