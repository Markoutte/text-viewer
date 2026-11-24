package com.markoutte.textviewer;

/** Wraps a Markdown document in the local HTML preview template. */
final class MarkdownPreviewHtml {

    private MarkdownPreviewHtml() {
    }

    static String build(String markdown, boolean dark) {
        StringBuilder html = new StringBuilder(markdown.length() + 1024);
        html.append("<!doctype html><html data-theme=\"")
                .append(dark ? "dark" : "light")
                .append("\"><head><meta charset=\"utf-8\">")
                .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
                .append("<link rel=\"stylesheet\" href=\"preview.css\"></head><body>")
                .append("<main id=\"content\"><p class=\"loading\">Rendering preview…</p></main>")
                .append("<script type=\"text/plain\" id=\"markdown-source\">");
        escapeHtml(html, markdown);
        html.append("</script>")
                .append("<script src=\"marked.min.js\"></script>")
                .append("<script src=\"purify.min.js\"></script>")
                .append("<script src=\"mermaid.min.js\"></script>")
                .append("<script src=\"preview.js\"></script>")
                .append("</body></html>");
        return html.toString();
    }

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
