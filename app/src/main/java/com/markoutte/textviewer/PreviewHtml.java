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
                .append("<body class=\"mode-image\"><div class=\"image-stage\"><img src=\"");
        escapeHtml(html, src);
        html.append("\" alt=\"");
        escapeHtml(html, alt == null ? "" : alt);
        html.append("\"></div></body></html>");
        return html.toString();
    }

    static String pdf(java.util.List<byte[]> pages, boolean dark,
                      String pageAltFormat, String note) {
        StringBuilder html = new StringBuilder(4096);
        head(html, dark, "mode-pdf");
        html.append("<main class=\"pdf-pages\">");
        for (int i = 0; i < pages.size(); i++) {
            String alt = pageAltFormat == null ? "" : pageAltFormat;
            if (alt.contains("%1$d")) {
                alt = String.format(java.util.Locale.getDefault(), alt, i + 1);
            }
            html.append("<img class=\"pdf-page\" src=\"data:image/jpeg;base64,")
                    .append(Base64.encodeToString(pages.get(i), Base64.NO_WRAP))
                    .append("\" alt=\"");
            escapeHtml(html, alt);
            html.append("\">");
        }
        if (note != null && !note.isEmpty()) {
            html.append("<p class=\"pdf-note\">");
            escapeHtml(html, note);
            html.append("</p>");
        }
        html.append("</main></body></html>");
        return html.toString();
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
