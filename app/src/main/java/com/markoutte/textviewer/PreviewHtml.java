package com.markoutte.textviewer;

import android.util.Base64;

/** Wraps documents in the local HTML templates used by the WebView preview. */
final class PreviewHtml {

    private PreviewHtml() {
    }

    static String markdown(String markdown, boolean dark, boolean tasksEditable,
                           boolean allowExternal) {
        StringBuilder html = new StringBuilder(markdown.length() + 2048);
        head(html, dark, "mode-markdown", tasksEditable, allowExternal);
        html.append("<main id=\"content\"><p class=\"loading\" data-i18n=\"Rendering preview…\">"
                        + "Rendering preview…</p></main>")
                .append("<textarea hidden id=\"markdown-source\">\n");
        escapeHtml(html, markdown);
        html.append("</textarea>")
                .append("<script src=\"marked.min.js\"></script>")
                .append("<script src=\"purify.min.js\"></script>")
                .append("<script src=\"preview.js\"></script>")
                .append("</body></html>");
        return html.toString();
    }

    static String noteEditor(String markdown, boolean dark, String placeholder) {
        StringBuilder html = new StringBuilder(markdown.length() + 2048);
        head(html, dark, "mode-note");
        html.append("<style>")
                .append("html[data-theme=\"dark\"]{--bg:#121212;}")
                .append("body.mode-note{padding:24px 18px 96px 30px;}")
                .append("#note-content{min-height:78vh;outline:none;"
                        + "caret-color:var(--link);-webkit-user-select:text;user-select:text;}")
                .append("#note-content:empty:before{content:attr(data-placeholder);"
                        + "color:var(--muted);pointer-events:none;}")
                .append("#note-content:focus{outline:none;}")
                .append("#note-content li.note-task-item{list-style:none;display:block;"
                        + "position:relative;padding-left:24px;}")
                .append("#note-content li.note-task-item::marker{content:'';}")
                .append("#note-content li.note-task-item>input[type=\"checkbox\"].md-task{"
                        + "position:absolute;left:0;top:0.36em;width:16px;height:16px;margin:0;}")
                .append("#note-content table{display:table;width:100%;table-layout:fixed;"
                        + "border-collapse:collapse;margin:8px 0;}")
                .append("#note-content th,#note-content td{border:1px solid var(--border);"
                        + "padding:8px 12px;height:40px;min-width:40px;vertical-align:top;"
                        + "overflow-wrap:anywhere;word-break:break-word;}")
                .append("#note-content th{background:var(--table-head);font-weight:600;"
                        + "text-align:left;}")
                .append("#note-content th.note-table-active,#note-content td.note-table-active{"
                        + "outline:2px solid var(--link);outline-offset:-2px;}")
                .append(".note-table-handle{position:absolute;display:none;align-items:center;"
                        + "justify-content:center;gap:6px;padding:4px;border:1px solid var(--border);"
                        + "border-radius:10px;background:var(--code-bg);color:var(--text);"
                        + "box-shadow:0 2px 8px rgba(0,0,0,.25);cursor:pointer;z-index:1000;"
                        + "-webkit-tap-highlight-color:transparent;touch-action:manipulation;}")
                .append(".note-table-handle.visible{display:flex;}")
                .append(".note-table-handle.row{flex-direction:column;width:16px;height:36px;}")
                .append(".note-table-handle.col{flex-direction:row;width:36px;height:16px;}")
                .append(".note-table-handle:active{background:rgba(127,127,127,.25);}")
                .append(".note-table-dot{display:block;width:4px;height:4px;border-radius:50%;"
                        + "background:var(--muted);flex:0 0 auto;}")
                .append(".note-table-menu{position:fixed;display:none;min-width:178px;padding:4px;"
                        + "border-radius:12px;background:var(--code-bg);"
                        + "border:1px solid var(--border);box-shadow:0 4px 18px rgba(0,0,0,.28);"
                        + "z-index:1001;}")
                .append(".note-table-menu.visible{display:block;}")
                .append(".note-table-menu button{display:block;width:100%;border:0;background:transparent;"
                        + "color:var(--text);font-family:inherit;font-size:12px;font-weight:600;"
                        + "text-align:left;padding:9px 12px;border-radius:8px;white-space:nowrap;"
                        + "cursor:pointer;touch-action:manipulation;"
                        + "-webkit-tap-highlight-color:transparent;}")
                .append(".note-table-menu button:active{background:rgba(127,127,127,.25);}")
                .append(".note-table-menu button.danger{color:#e53935;}")
                .append("#note-content pre{position:relative;padding-right:44px;"
                        + "white-space:pre-wrap;overflow-wrap:anywhere;word-break:break-word;}")
                .append("#note-content pre code{white-space:pre-wrap;"
                        + "overflow-wrap:anywhere;word-break:break-word;}")
                .append(".note-code-copy{position:absolute;top:6px;right:6px;width:30px;"
                        + "height:30px;padding:0;border:0;border-radius:8px;"
                        + "background:rgba(127,127,127,.18);color:var(--text);"
                        + "display:flex;align-items:center;justify-content:center;"
                        + "cursor:pointer;z-index:2;}")
                .append(".note-code-copy svg{width:16px;height:16px;display:block;}")
                .append(".note-code-copy:active{background:rgba(127,127,127,.35);}")
                .append("</style>")
                .append("<main id=\"note-content\" contenteditable=\"true\" spellcheck=\"true\" "
                        + "data-placeholder=\"");
        escapeHtml(html, placeholder == null ? "" : placeholder);
        html.append("\"></main>")
                .append("<textarea hidden id=\"note-source\">\n");
        escapeHtml(html, markdown == null ? "" : markdown);
        html.append("</textarea>")
                .append("<script src=\"marked.min.js\"></script>")
                .append("<script src=\"purify.min.js\"></script>")
                .append("<script src=\"note_editor.js\"></script>")
                .append("</body></html>");
        return html.toString();
    }

    static String todo(String text, boolean dark, boolean editable) {
        StringBuilder html = new StringBuilder(text.length() + 1024);
        head(html, dark, "mode-todo");
        html.append("<main id=\"todo\" data-editable=\"")
                .append(editable)
                .append("\"></main>")
                .append("<textarea hidden id=\"todo-source\">\n");
        escapeHtml(html, text);
        html.append("</textarea><script src=\"todo.js\"></script></body></html>");
        return html.toString();
    }

    static String csv(String source, boolean dark, boolean tsvPreferred) {
        StringBuilder html = new StringBuilder(source.length() + 2048);
        head(html, dark, "mode-csv");
        html.append("<main id=\"csv-root\" data-tsv=\"")
                .append(tsvPreferred)
                .append("\"></main>")
                .append("<textarea hidden id=\"csv-source\">\n");
        escapeHtml(html, source);
        html.append("</textarea>")
                .append("<script src=\"csv.js\"></script>")
                .append("</body></html>");
        return html.toString();
    }

    static String fb2(String contentHtml, boolean dark) {
        StringBuilder html = new StringBuilder(contentHtml.length() + 2048);
        head(html, dark, "mode-fb2");
        html.append(contentHtml)
                .append("<script src=\"fb2.js\"></script>")
                .append("</body></html>");
        return html.toString();
    }

    static String docx(String contentHtml, boolean dark) {
        return documentPreview(contentHtml, dark, "mode-docx");
    }

    static String rtf(String contentHtml, boolean dark) {
        return documentPreview(contentHtml, dark, "mode-rtf");
    }

    private static String documentPreview(String contentHtml, boolean dark, String mode) {
        StringBuilder html = new StringBuilder(contentHtml.length() + 2048);
        head(html, dark, mode);
        html.append(contentHtml)
                .append("<script src=\"fb2.js\"></script>")
                .append("</body></html>");
        return html.toString();
    }

    static String epub(String contentHtml, java.util.List<String> cssLinks, boolean dark) {
        StringBuilder html = new StringBuilder(contentHtml.length() + 2048);
        head(html, dark, "mode-epub");
        html.append("<style>")
                .append("html{overflow-x:hidden;}")
                .append("body.mode-epub{overflow-x:hidden;max-width:100vw;}")
                .append("</style>");
        if (cssLinks != null) {
            for (String link : cssLinks) {
                if (link == null || link.isEmpty()) continue;
                if (link.startsWith("inline:")) {
                    html.append("<style>").append(link.substring("inline:".length()))
                            .append("</style>");
                } else {
                    html.append("<link rel=\"stylesheet\" href=\"")
                            .append(link.replace("\"", "&quot;")).append("\">");
                }
            }
        }
        html.append(contentHtml)
                .append("<script src=\"fb2.js\"></script>")
                .append("</body></html>");
        return html.toString();
    }

    static String dot(String source, boolean dark) {
        StringBuilder html = new StringBuilder(source.length() + 2048);
        head(html, dark, "mode-dot");
        html.append("<div id=\"dot-root\">")
                .append("<div id=\"dot-toolbar\">")
                .append("<select id=\"dot-layout\" class=\"dot-select\">")
                .append("<option value=\"graphviz\" data-i18n=\"Graphviz\">Graphviz</option>")
                .append("<option value=\"hierarchical\" data-i18n=\"Hierarchical\">Hierarchical</option>")
                .append("<option value=\"force\" data-i18n=\"Force\">Force</option>")
                .append("<option value=\"circular\" data-i18n=\"Circular\">Circular</option>")
                .append("</select>")
                .append("<button id=\"dot-zoom-out\" type=\"button\" class=\"dot-button\">−</button>")
                .append("<button id=\"dot-zoom-in\" type=\"button\" class=\"dot-button\">+</button>")
                .append("<button id=\"dot-fit\" type=\"button\" class=\"dot-button\" data-i18n=\"Fit\">Fit</button>")
                .append("</div>")
                .append("<div id=\"dot-canvas\" class=\"dot-canvas loading\" data-i18n=\"Building graph…\">"
                        + "Building graph…</div>")
                .append("</div>")
                .append("<textarea hidden id=\"dot-source\">\n");
        escapeHtml(html, source);
        html.append("</textarea>")
                .append("<script src=\"viz/viz-global.js\"></script>")
                .append("<script src=\"vis/vis-network.min.js\"></script>")
                .append("<script src=\"dot.js\"></script>")
                .append("</body></html>");
        return html.toString();
    }

    static String comic(String pagesHtml, boolean dark) {
        StringBuilder html = new StringBuilder(pagesHtml.length() + 1024);
        html.append("<!doctype html><html lang=\"").append(language())
                .append("\" data-theme=\"").append(dark ? "dark" : "light")
                .append("\"><head><meta charset=\"utf-8\">")
                .append("<meta name=\"viewport\" content=\"width=device-width, ")
                .append("initial-scale=1, minimum-scale=0.5, maximum-scale=6, ")
                .append("user-scalable=yes\">")
                .append("<link rel=\"stylesheet\" href=\"preview.css\">")
                .append("<style>")
                .append("html,body{margin:0;padding:0;}")
                .append("body.mode-comic{padding:0 0 64px;background:#111;")
                .append("overflow-x:hidden;-webkit-user-select:none;user-select:none;}")
                .append("html[data-theme=\"light\"] body.mode-comic{background:#e9e9eb;}")
                .append(".comic-page-wrap{position:relative;width:100%;margin:0 0 2px;")
                .append("padding:0;line-height:0;}")
                .append(".comic-page{display:block;width:100%;max-width:100%;height:auto;")
                .append("margin:0;padding:0;background:#111;-webkit-user-drag:none;}")
                .append("</style></head><body class=\"mode-comic\">")
                .append(pagesHtml)
                .append("<script src=\"preview_comments.js\"></script>")
                .append("</body></html>");
        return html.toString();
    }

    static String image(byte[] data, String mime, boolean dark) {
        return imageSrc("data:" + mime + ";base64,"
                + Base64.encodeToString(data, Base64.NO_WRAP), "", dark);
    }

    /** Image preview for an already encoded data: URL or an allowed external URL. */
    static String imageSrc(String src, String alt, boolean dark) {
        StringBuilder html = new StringBuilder(src.length() + 1024);
        html.append("<!doctype html><html lang=\"").append(language())
                .append("\" data-theme=\"")
                .append(dark ? "dark" : "light")
                .append("\"><head><meta charset=\"utf-8\">")
                .append("<meta name=\"viewport\" content=\"width=device-width, ")
                .append("initial-scale=1, minimum-scale=0.25, maximum-scale=10, ")
                .append("user-scalable=yes\">")
                .append("<link rel=\"stylesheet\" href=\"preview.css\"></head>")
                .append("<body class=\"mode-image\"><div class=\"image-stage\">")
                .append("<span class=\"image-frame\"><img src=\"");
        escapeHtml(html, src);
        html.append("\" alt=\"");
        escapeHtml(html, alt == null ? "" : alt);
        html.append("\"></span></div><script src=\"preview_comments.js\"></script>")
                .append("</body></html>");
        return html.toString();
    }

    static String pdf(java.util.List<String> pageUrls, java.util.List<int[]> pageSizes,
                      java.util.List<PdfTextExtractor.PageText> pageTexts,
                      boolean dark, String pageAltFormat, String note) {
        StringBuilder html = new StringBuilder(4096);
        headPdf(html, dark);
        html.append("<main class=\"pdf-pages\">");
        for (int i = 0; i < pageUrls.size(); i++) {
            String alt = pageAltFormat == null ? "" : pageAltFormat;
            if (alt.contains("%1$d")) {
                alt = String.format(java.util.Locale.getDefault(), alt, i + 1);
            }
            int[] size = pageSizes != null && i < pageSizes.size()
                    ? pageSizes.get(i) : null;
            html.append("<div class=\"pdf-page-wrap\" data-page=\"")
                    .append(i + 1)
                    .append("\"><img class=\"pdf-page\" src=\"")
                    .append("data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///ywAAAAAAQABAAACAUwAOw==")
                    .append("\" data-src=\"").append(pageUrls.get(i)).append("\"");
            if (size != null && size.length >= 2 && size[0] > 0 && size[1] > 0) {
                html.append(" width=\"").append(size[0])
                        .append("\" height=\"").append(size[1])
                        .append("\" style=\"aspect-ratio:")
                        .append(size[0]).append(" / ").append(size[1]).append("\"");
            }
            html.append(" decoding=\"async\" alt=\"");
            escapeHtml(html, alt);
            html.append("\">");
            PdfTextExtractor.PageText pageText =
                    pageTexts != null && i < pageTexts.size() ? pageTexts.get(i) : null;
            html.append(pdfTextLayerHtml(pageText));
            html.append("</div>");
        }
        if (note != null && !note.isEmpty()) {
            html.append("<p class=\"pdf-note\">");
            escapeHtml(html, note);
            html.append("</p>");
        }
        html.append("</main><script src=\"preview_comments.js\"></script></body></html>");
        return html.toString();
    }

    static String pdfTextLayerHtml(PdfTextExtractor.PageText pageText) {
        if (pageText == null || pageText.width <= 0 || pageText.height <= 0
                || pageText.lines.isEmpty()) {
            return "";
        }
        StringBuilder html = new StringBuilder(1024);
        html.append("<div class=\"pdf-text-layer\" data-page-width=\"")
                .append(Math.round(pageText.width))
                .append("\" data-page-height=\"")
                .append(Math.round(pageText.height))
                .append("\">");
        for (PdfTextExtractor.Line line : pageText.lines) {
            if (line.text == null || line.text.trim().isEmpty()) continue;
            html.append("<div class=\"pdf-text-line\" data-x=\"")
                    .append(fmtPage(line.x))
                    .append("\" data-y=\"")
                    .append(fmtPage(line.y))
                    .append("\" data-size=\"")
                    .append(fmtPage(line.height))
                    .append("\" data-width=\"")
                    .append(fmtPage(line.width))
                    .append("\" data-angle=\"")
                    .append(fmtPage(line.rotate))
                    .append("\">");
            escapeHtml(html, line.text);
            html.append("</div>");
        }
        html.append("</div>");
        return html.toString();
    }

    private static String fmtPage(double value) {
        if (!Double.isFinite(value)) return "0";
        return String.format(java.util.Locale.US, "%.2f", value);
    }

    static String pdfError(String message, boolean dark) {
        StringBuilder html = new StringBuilder(1024);
        head(html, dark, "mode-pdf");
        html.append("<main class=\"pdf-pages\"><p class=\"error\">");
        escapeHtml(html, message == null ? "" : message);
        html.append("</p></main></body></html>");
        return html.toString();
    }

    static String hex(byte[] data, long totalSize, boolean dark) {
        return hex(data, totalSize, dark, false);
    }

    static String hex(byte[] data, long totalSize, boolean dark, boolean editable) {
        StringBuilder html = new StringBuilder(data.length * 4 / 3 + 1024);
        head(html, dark, "mode-hex");
        html.append("<div id=\"hex\" data-size=\"").append(totalSize)
                .append("\" data-editable=\"").append(editable).append("\"></div>")
                .append("<script type=\"text/plain\" id=\"hex-data\">")
                .append(Base64.encodeToString(data, Base64.NO_WRAP))
                .append("</script><script src=\"hex.js\"></script></body></html>");
        return html.toString();
    }

    private static void headPdf(StringBuilder html, boolean dark) {
        html.append("<!doctype html><html lang=\"").append(language())
                .append("\" data-theme=\"")
                .append(dark ? "dark" : "light")
                .append("\" data-tasks-editable=\"false\" data-allow-external=\"false\">")
                .append("<head><meta charset=\"utf-8\">")
                .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1, ")
                .append("minimum-scale=1, maximum-scale=10\">")
                .append("<link rel=\"stylesheet\" href=\"preview.css\">")
                .append("<script src=\"i18n.js\"></script>")
                .append("</head><body class=\"mode-pdf\">");
    }

    private static void head(StringBuilder html, boolean dark, String bodyClass,
                             String... stylesheets) {
        head(html, dark, bodyClass, false, false, stylesheets);
    }

    private static void head(StringBuilder html, boolean dark, String bodyClass,
                             boolean tasksEditable, String... stylesheets) {
        head(html, dark, bodyClass, tasksEditable, false, stylesheets);
    }

    private static void head(StringBuilder html, boolean dark, String bodyClass,
                             boolean tasksEditable, boolean allowExternal,
                             String... stylesheets) {
        html.append("<!doctype html><html lang=\"").append(language())
                .append("\" data-theme=\"")
                .append(dark ? "dark" : "light")
                .append("\" data-tasks-editable=\"")
                .append(tasksEditable)
                .append("\" data-allow-external=\"")
                .append(allowExternal)
                .append("\"><head><meta charset=\"utf-8\">")
                .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">");
        for (String stylesheet : stylesheets) {
            html.append("<link rel=\"stylesheet\" href=\"").append(stylesheet).append("\">");
        }
        html.append("<link rel=\"stylesheet\" href=\"preview.css\">")
                .append("<script src=\"i18n.js\"></script>")
                .append("</head><body class=\"")
                .append(bodyClass).append("\">");
    }

    private static String language() {
        String language = java.util.Locale.getDefault().getLanguage();
        return language == null || language.isEmpty() ? "en"
                : language.toLowerCase(java.util.Locale.US);
    }

    // Source text goes into a hidden <textarea>: its content is decoded as text,
    // so the document can contain anything, including "</script>".
    private static void escapeHtml(StringBuilder out, String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '&':
                    out.append("&amp;");
                    break;
                case '<':
                    out.append("&lt;");
                    break;
                case '>':
                    out.append("&gt;");
                    break;
                default:
                    out.append(c);
                    break;
            }
        }
    }
}
