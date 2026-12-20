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
                .append("body.mode-note{padding:12px 18px 96px;}")
                .append("#note-content{min-height:78vh;outline:none;"
                        + "caret-color:var(--link);-webkit-user-select:text;user-select:text;}")
                .append("#note-content:empty:before{content:attr(data-placeholder);"
                        + "color:var(--muted);pointer-events:none;}")
                .append("#note-content:focus{outline:none;}")
                .append("#note-content li.note-task-item{list-style:none;}")
                .append("#note-content li.note-task-item::marker{content:'';}")
                .append("#note-content table{display:table;width:100%;table-layout:fixed;"
                        + "border-collapse:collapse;margin:8px 0;}")
                .append("#note-content th,#note-content td{border:1px solid var(--border);"
                        + "padding:6px 8px;min-width:40px;vertical-align:top;"
                        + "overflow-wrap:anywhere;word-break:break-word;}")
                .append("#note-content th{background:var(--table-head);font-weight:600;"
                        + "text-align:left;}")
                .append("#note-content th.note-table-active,#note-content td.note-table-active{"
                        + "outline:2px solid var(--link);outline-offset:-2px;}")
                .append("#note-table-toolbar{position:fixed;left:50%;bottom:12px;"
                        + "transform:translateX(-50%);display:none;align-items:center;"
                        + "gap:2px;max-width:calc(100vw - 16px);padding:4px;"
                        + "border-radius:24px;background:var(--code-bg);"
                        + "border:1px solid var(--border);box-shadow:0 4px 18px rgba(0,0,0,.28);"
                        + "z-index:1000;overflow-x:auto;}")
                .append("#note-table-toolbar.visible{display:flex;}")
                .append("#note-table-toolbar button{flex:0 0 auto;border:0;background:transparent;"
                        + "color:var(--text);font-family:inherit;font-size:11px;font-weight:600;"
                        + "padding:8px 9px;border-radius:18px;white-space:nowrap;cursor:pointer;}")
                .append("#note-table-toolbar button:active{background:rgba(127,127,127,.25);}")
                .append("#note-table-toolbar button:disabled{opacity:.35;}")
                .append("#note-table-toolbar button.danger{color:#e53935;}")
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
        StringBuilder html = new StringBuilder(contentHtml.length() + 2048);
        head(html, dark, "mode-docx");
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

    static String comic(String pagesHtml, String panelsJson, String panelsLabel,
                        String pagesLabel, boolean dark) {
        String panels = panelsJson == null || panelsJson.trim().isEmpty()
                ? "[]" : panelsJson.trim();
        String panelsText = panelsLabel == null ? "Panels" : panelsLabel;
        String pagesText = pagesLabel == null ? "Pages" : pagesLabel;
        StringBuilder html = new StringBuilder(pagesHtml.length() + 8192);
        html.append("<!doctype html><html lang=\"").append(language())
                .append("\" data-theme=\"").append(dark ? "dark" : "light")
                .append("\"><head><meta charset=\"utf-8\">")
                .append("<meta name=\"viewport\" content=\"width=device-width, ")
                .append("initial-scale=1, minimum-scale=0.5, maximum-scale=6, ")
                .append("user-scalable=yes\">")
                .append("<link rel=\"stylesheet\" href=\"preview.css\">")
                .append("<style>")
                .append("html,body{margin:0;padding:0;}")
                .append("body.mode-comic{padding:0;background:#111;overflow-x:hidden;")
                .append("-webkit-user-select:none;user-select:none;}")
                .append("html[data-theme=\"light\"] body.mode-comic{background:#e9e9eb;}")
                .append(".comic-pages{display:flex;flex-direction:column;align-items:center;")
                .append("gap:2px;margin:0;padding:0 0 64px;}")
                .append(".comic-page-wrap{position:relative;width:100%;margin:0;padding:0;")
                .append("line-height:0;}")
                .append(".comic-page{display:block;width:100%;max-width:100%;height:auto;")
                .append("margin:0;padding:0;background:#111;-webkit-user-drag:none;}")
                .append("body.guided .comic-pages{height:100vh;overflow:hidden;padding:0;}")
                .append("body.guided .comic-page-wrap{display:none;}")
                .append("body.guided .comic-page-wrap.active{display:block;position:fixed;")
                .append("left:0;top:0;width:auto;height:auto;max-width:none;")
                .append("transform-origin:0 0;transition:transform .22s ease;}")
                .append("#comic-controls{position:fixed;left:50%;bottom:18px;")
                .append("transform:translateX(-50%);z-index:2147483646;display:flex;")
                .append("align-items:center;gap:4px;padding:4px 6px;border-radius:24px;")
                .append("background:rgba(28,28,30,.86);color:#fff;")
                .append("font-family:-apple-system,Roboto,sans-serif;font-size:13px;")
                .append("line-height:1;box-shadow:0 4px 18px rgba(0,0,0,.35);}")
                .append("#comic-controls button{appearance:none;border:0;background:transparent;")
                .append("color:#fff;font:inherit;min-width:36px;height:36px;padding:0 10px;")
                .append("border-radius:18px;cursor:pointer;touch-action:manipulation;}")
                .append("#comic-controls button:active{background:rgba(255,255,255,.16);}")
                .append("#comic-status{min-width:56px;text-align:center;")
                .append("font-variant-numeric:tabular-nums;white-space:nowrap;padding:0 4px;}")
                .append("</style></head><body class=\"mode-comic\">")
                .append("<main class=\"comic-pages\" id=\"comic-pages\">")
                .append(pagesHtml)
                .append("</main><div id=\"comic-controls\">")
                .append("<button id=\"comic-prev\" type=\"button\">&#8249;</button>")
                .append("<button id=\"comic-toggle\" type=\"button\">");
        escapeHtml(html, panelsText);
        html.append("</button><span id=\"comic-status\">1 / 1</span>")
                .append("<button id=\"comic-next\" type=\"button\">&#8250;</button>")
                .append("</div><script src=\"preview_comments.js\"></script><script>(function(){")
                .append("var panels=").append(panels).append(";")
                .append("var imgs=Array.prototype.slice.call(document.querySelectorAll('.comic-page'));")
                .append("var wraps=imgs.map(function(im){return im.parentElement;});")
                .append("var prevBtn=document.getElementById('comic-prev');")
                .append("var nextBtn=document.getElementById('comic-next');")
                .append("var toggleBtn=document.getElementById('comic-toggle');")
                .append("var statusEl=document.getElementById('comic-status');")
                .append("var PANELS_LABEL=").append(org.json.JSONObject.quote(panelsText)).append(";")
                .append("var PAGES_LABEL=").append(org.json.JSONObject.quote(pagesText)).append(";")
                .append("var guided=false,pageIndex=0,panelIndex=0;")
                .append("function panelList(i){var p=panels[i];return (p&&p.length)?p:[[0,0,1,1]];}")
                .append("function clampIndices(){if(!imgs.length)return;")
                .append("pageIndex=Math.max(0,Math.min(imgs.length-1,pageIndex));")
                .append("var c=panelList(pageIndex).length;")
                .append("panelIndex=Math.max(0,Math.min(c-1,panelIndex));}")
                .append("function updateStatus(){if(!imgs.length){statusEl.textContent='0 / 0';return;}")
                .append("if(guided){var c=panelList(pageIndex).length;")
                .append("statusEl.textContent=(pageIndex+1)+'/'+imgs.length+' \\u00b7 '+(panelIndex+1)+'/'+c;}")
                .append("else{statusEl.textContent=(pageIndex+1)+'/'+imgs.length;}")
                .append("toggleBtn.textContent=guided?PAGES_LABEL:PANELS_LABEL;")
                .append("toggleBtn.setAttribute('aria-pressed',guided?'true':'false');}")
                .append("function resetImageStyles(wrap){if(!wrap)return;wrap.style.width='';wrap.style.height='';wrap.style.transform='';}")
                .append("function notifyNavigate(){try{if(window.PreviewComments&&PreviewComments.comicNavigate)PreviewComments.comicNavigate();}catch(e){}}")
                .append("function showPanel(){if(!guided)return;clampIndices();")
                .append("for(var i=0;i<wraps.length;i++){var wr=wraps[i];")
                .append("if(wr)wr.classList.toggle('active',i===pageIndex);")
                .append("if(i!==pageIndex)resetImageStyles(wr);}")
                .append("var wrap=wraps[pageIndex],img=imgs[pageIndex];if(!wrap||!img)return;img.loading='eager';")
                .append("var rect=panelList(pageIndex)[panelIndex];")
                .append("var vw=window.innerWidth,vh=window.innerHeight,availH=Math.max(80,vh-72);")
                .append("var nw=img.naturalWidth,nh=img.naturalHeight;")
                .append("if(!nw||!nh){wrap.style.transform='';wrap.style.width=vw+'px';wrap.style.height='auto';return;}")
                .append("var baseW=vw,baseH=baseW*nh/nw;")
                .append("var panelW=Math.max(0.001,rect[2]*baseW),panelH=Math.max(0.001,rect[3]*baseH);")
                .append("var scale=Math.min(vw/panelW,availH/panelH);if(scale>6)scale=6;")
                .append("var x=rect[0]*baseW*scale,y=rect[1]*baseH*scale;")
                .append("var offX=(vw-panelW*scale)/2,offY=(availH-panelH*scale)/2;")
                .append("wrap.style.width=baseW+'px';wrap.style.height='auto';")
                .append("wrap.style.transform='translate('+(offX-x)+'px,'+(offY-y)+'px) scale('+scale+')';}")
                .append("function enterGuided(page,panel){if(!imgs.length)return;")
                .append("guided=true;pageIndex=Math.max(0,Math.min(imgs.length-1,page||0));")
                .append("panelIndex=panel||0;document.body.classList.add('guided');")
                .append("window.scrollTo(0,0);clampIndices();updateStatus();showPanel();notifyNavigate();}")
                .append("function exitGuided(){if(!guided)return;guided=false;")
                .append("document.body.classList.remove('guided');")
                .append("for(var i=0;i<wraps.length;i++){if(wraps[i])wraps[i].classList.remove('active');resetImageStyles(wraps[i]);}")
                .append("updateStatus();var target=imgs[pageIndex];")
                .append("if(target&&target.scrollIntoView)target.scrollIntoView({block:'start'});}")
                .append("function nextStep(){if(!guided){if(pageIndex+1<imgs.length){pageIndex++;")
                .append("imgs[pageIndex].scrollIntoView({behavior:'smooth',block:'start'});updateStatus();notifyNavigate();}return;}")
                .append("var c=panelList(pageIndex).length;")
                .append("if(panelIndex+1<c){panelIndex++;updateStatus();showPanel();notifyNavigate();return;}")
                .append("if(pageIndex+1<imgs.length){pageIndex++;panelIndex=0;updateStatus();showPanel();notifyNavigate();}}")
                .append("function prevStep(){if(!guided){if(pageIndex>0){pageIndex--;")
                .append("imgs[pageIndex].scrollIntoView({behavior:'smooth',block:'start'});updateStatus();notifyNavigate();}return;}")
                .append("if(panelIndex>0){panelIndex--;updateStatus();showPanel();notifyNavigate();return;}")
                .append("if(pageIndex>0){pageIndex--;panelIndex=panelList(pageIndex).length-1;")
                .append("updateStatus();showPanel();notifyNavigate();}}")
                .append("function currentVisiblePage(){var threshold=window.innerHeight*0.35,best=0;")
                .append("for(var i=0;i<imgs.length;i++){var r=imgs[i].getBoundingClientRect();")
                .append("if(r.top<=threshold&&r.bottom>0)best=i;else if(r.top>threshold)break;}return best;}")
                .append("prevBtn.addEventListener('click',function(e){e.stopPropagation();prevStep();});")
                .append("nextBtn.addEventListener('click',function(e){e.stopPropagation();nextStep();});")
                .append("toggleBtn.addEventListener('click',function(e){e.stopPropagation();")
                .append("if(guided)exitGuided();else enterGuided(currentVisiblePage(),0);});")
                .append("for(var i=0;i<imgs.length;i++){(function(idx){var im=imgs[idx];")
                .append("im.addEventListener('click',function(e){e.stopPropagation();")
                .append("if(e.clientY<56){try{if(window.PreviewComments&&PreviewComments.comicShowHeader)PreviewComments.comicShowHeader();}catch(err){}return;}")
                .append("if(!guided){enterGuided(idx,0);return;}var x=e.clientX;")
                .append("if(x<window.innerWidth*0.35)prevStep();")
                .append("else if(x>window.innerWidth*0.65)nextStep();});")
                .append("im.addEventListener('load',function(){if(guided&&idx===pageIndex)showPanel();});")
                .append("})(i);}")
                .append("window.addEventListener('scroll',function(){if(guided)return;")
                .append("pageIndex=currentVisiblePage();updateStatus();},{passive:true});")
                .append("window.addEventListener('resize',function(){if(guided)showPanel();});")
                .append("document.addEventListener('keydown',function(e){")
                .append("if(e.key==='ArrowRight'||e.key===' '){e.preventDefault();nextStep();}")
                .append("else if(e.key==='ArrowLeft'){e.preventDefault();prevStep();}")
                .append("else if(e.key==='Escape'&&guided){exitGuided();}});")
                .append("clampIndices();updateStatus();")
                .append("})();</script></body></html>");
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
