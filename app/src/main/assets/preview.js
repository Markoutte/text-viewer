(function () {
    'use strict';

    var tr = window.appT || function (text, params) {
        var value = String(text);
        if (params) {
            for (var i = 0; i < params.length; i++) {
                value = value.split('{' + i + '}').join(String(params[i]));
            }
        }
        return value;
    };

    var dark = document.documentElement.getAttribute('data-theme') === 'dark';
    var tasksEditable = document.documentElement.getAttribute('data-tasks-editable') === 'true';
    var allowExternal = document.documentElement.getAttribute('data-allow-external') === 'true';
    var content = document.getElementById('content');

    if (content) {
        var loadingNode = content.querySelector('.loading');
        if (loadingNode) loadingNode.textContent = tr('Rendering preview…');
    }
    if (!window.marked || !window.DOMPurify) {
        content.innerHTML = '<p class="error">' + tr('Preview assets could not be loaded.') + '</p>';
        return;
    }

    function escapeHtml(value) {
        return String(value == null ? '' : value)
            .replace(/&/g, '&amp;')
            .replace(/</g, '&lt;')
            .replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;')
            .replace(/'/g, '&#39;');
    }

    var SAFE_COLOR_STYLE_VALUE = /^(?:#[0-9a-f]{3,8}|(?:rgb|rgba|hsl|hsla)\(\s*[0-9a-z.%,\s/+-]+\s*\)|(?!(?:expression|url|var|inherit|initial|unset|revert)$)[a-z]{3,20})$/i;

    function sanitizeColorStyle(value) {
        if (!value) return '';
        var parts = String(value).split(';');
        var kept = [];
        for (var i = 0; i < parts.length; i++) {
            var part = parts[i].trim();
            if (!part) continue;
            var colon = part.indexOf(':');
            if (colon <= 0) continue;
            var name = part.slice(0, colon).trim().toLowerCase();
            var val = part.slice(colon + 1).trim();
            if ((name === 'color' || name === 'background-color')
                    && SAFE_COLOR_STYLE_VALUE.test(val)) {
                kept.push(name + ':' + val);
            }
        }
        return kept.join(';');
    }

    /* ---------------------------------------------------------------- *
     * Math extraction (before Markdown parsing)
     * ---------------------------------------------------------------- */
    function placeholder(tex, display, chunks) {
        var idx = chunks.push({ tex: tex, display: !!display }) - 1;
        var cls = 'math-tex' + (display ? ' math-display' : '');
        return '<span class="' + cls + '" data-math-index="' + idx + '">'
            + escapeHtml(tex) + '</span>';
    }

    function findUnescaped(text, needle, start) {
        var idx = text.indexOf(needle, start);
        while (idx !== -1) {
            var slashes = 0;
            var j = idx - 1;
            while (j >= 0 && text[j] === '\\') { slashes++; j--; }
            if (slashes % 2 === 0) return idx;
            idx = text.indexOf(needle, idx + needle.length);
        }
        return -1;
    }

    function findInlineDollarClose(text, start) {
        for (var i = start; i < text.length; i++) {
            var ch = text[i];
            if (ch === '\\') { i++; continue; }
            if (ch === '`') {
                var len = 1;
                while (text[i + len] === '`') len++;
                var close = text.indexOf(new Array(len + 1).join('`'), i + len);
                if (close !== -1) { i = close + len - 1; continue; }
            }
            if (ch === '\n') return -1;
            if (ch === '$') {
                if (/\s/.test(text[i - 1] || '')) return -1;
                if (/\d/.test(text[i + 1] || '')) return -1;
                return i;
            }
        }
        return -1;
    }

    function scanMath(text, chunks) {
        var out = '';
        var i = 0;
        var n = text.length;
        while (i < n) {
            var c = text[i];
            var close;

            if (c === '\\') {
                var next = text[i + 1];
                if (next === '[') {
                    close = findUnescaped(text, '\\]', i + 2);
                    if (close !== -1) {
                        out += placeholder(text.slice(i + 2, close), true, chunks);
                        i = close + 2;
                        continue;
                    }
                } else if (next === '(') {
                    close = findUnescaped(text, '\\)', i + 2);
                    if (close !== -1) {
                        out += placeholder(text.slice(i + 2, close), false, chunks);
                        i = close + 2;
                        continue;
                    }
                }
                out += c + (next === undefined ? '' : next);
                i += 2;
                continue;
            }

            if (c === '`') {
                var len = 1;
                while (text[i + len] === '`') len++;
                var ticks = new Array(len + 1).join('`');
                close = text.indexOf(ticks, i + len);
                if (close !== -1) {
                    out += text.slice(i, close + len);
                    i = close + len;
                    continue;
                }
                out += ticks;
                i += len;
                continue;
            }

            if (c === '$') {
                if (text[i + 1] === '$') {
                    close = findUnescaped(text, '$$', i + 2);
                    if (close !== -1) {
                        out += placeholder(text.slice(i + 2, close), true, chunks);
                        i = close + 2;
                        continue;
                    }
                    out += '$$';
                    i += 2;
                    continue;
                }
                var after = text[i + 1];
                if (after && !/\s/.test(after) && after !== '$') {
                    close = findInlineDollarClose(text, i + 1);
                    if (close !== -1) {
                        var tex = text.slice(i + 1, close);
                        if (tex.trim()) {
                            out += placeholder(tex, false, chunks);
                            i = close + 1;
                            continue;
                        }
                    }
                }
                out += '$';
                i++;
                continue;
            }

            out += c;
            i++;
        }
        return out;
    }

    // Replaces math with placeholders and leaves fenced code blocks untouched.
    function extractMath(source) {
        var chunks = [];
        var lines = source.split('\n');
        var out = '';
        var normal = '';
        var fence = null;
        var fenceBuf = '';

        function flushNormal() {
            if (normal) {
                out += scanMath(normal, chunks);
                normal = '';
            }
        }

        for (var i = 0; i < lines.length; i++) {
            var line = lines[i];
            var eol = i < lines.length - 1 ? '\n' : '';

            if (fence) {
                fenceBuf += line + eol;
                var closing = line.match(/^ {0,3}(`{3,}|~{3,})\s*$/);
                if (closing && closing[1][0] === fence.ch && closing[1].length >= fence.len) {
                    out += fenceBuf;
                    fenceBuf = '';
                    fence = null;
                }
                continue;
            }

            var open = line.match(/^ {0,3}(`{3,}|~{3,})(.*)$/);
            if (open) {
                flushNormal();
                fence = { ch: open[1][0], len: open[1].length };
                fenceBuf = line + eol;
                continue;
            }

            normal += line + eol;
        }

        if (fenceBuf) out += fenceBuf;
        flushNormal();
        return { text: out, chunks: chunks };
    }

    function stripFrontmatter(source) {
        var m = source.match(/^\uFEFF?---\r?\n([\s\S]*?)\r?\n---[ \t]*\r?\n?/);
        if (!m) return source;
        if (!/^\s*[\w-]+\s*:/m.test(m[1])) return source;
        return source.slice(m[0].length);
    }

    /* ---------------------------------------------------------------- *
     * Markdown renderer
     * ---------------------------------------------------------------- */
    var renderer = new marked.Renderer();

    renderer.link = function (href, title, text) {
        var value = String(href == null ? '' : href).trim();
        if (!value) {
            return text;
        }
        var external = /^(https?:\/\/|mailto:|tel:)/i.test(value);
        // Relative links cannot be opened by the offline preview, but they must
        // still be rendered as links instead of disappearing from the document.
        var relative = !/^[a-z][a-z0-9+.-]*:/i.test(value);
        if (!external && !relative) {
            return text;
        }
        var titleAttribute = title ? ' title="' + escapeHtml(title) + '"' : '';
        var hrefAttribute = ' href="' + escapeHtml(value) + '"';
        var classAttribute = external ? '' : ' class="local-link"';
        return '<a' + classAttribute + hrefAttribute + titleAttribute + '>'
            + text + '</a>';
    };

    var EMBEDDED_IMAGE = /^data:image\/(?:png|jpe?g|gif|webp|bmp|svg\+xml|x-icon);base64,[a-z0-9+\/=\s]+$/i;
    var EXTERNAL_URL = /^https?:\/\//i;
    renderer.image = function (href, title, text) {
        var titleAttribute = title ? ' title="' + escapeHtml(title) + '"' : '';
        if (href && EMBEDDED_IMAGE.test(href)) {
            return '<img src="' + escapeHtml(href) + '" alt="' + escapeHtml(text) + '"'
                + titleAttribute + '>';
        }
        if (href && EXTERNAL_URL.test(href)) {
            if (!allowExternal) {
                return '<span class="image-alt">' + escapeHtml(text || href) + '</span>';
            }
            return '<img src="' + escapeHtml(href) + '" alt="' + escapeHtml(text || href) + '"'
                + titleAttribute + '>';
        }
        return '<img data-local-image="' + escapeHtml(href || '') + '" alt="'
            + escapeHtml(text || href) + '">';
    };

    renderer.code = function (code, infostring) {
        var language = (infostring || '').trim().split(/\s+/)[0].toLowerCase();
        if (language === 'mermaid') {
            return '<div class="mermaid">' + escapeHtml(code) + '</div>';
        }
        var cls = language && /^[a-z0-9_+#.-]+$/.test(language)
            ? ' class="language-' + language + '"' : '';
        return '<pre><code' + cls + '>' + escapeHtml(code) + '</code></pre>';
    };

    marked.setOptions({
        gfm: true,
        breaks: false,
        headerIds: false,
        mangle: false,
        renderer: renderer
    });

    var raw = stripFrontmatter(document.getElementById('markdown-source').value);
    var hasMathSyntax = raw.indexOf('$') !== -1 || raw.indexOf('\\(') !== -1
        || raw.indexOf('\\[') !== -1;
    var extracted = hasMathSyntax ? extractMath(raw) : { text: raw, chunks: [] };
    var html;
    try {
        html = marked.parse(extracted.text);
    } catch (error) {
        html = '<p class="error">' + escapeHtml(tr('Markdown error: ')
            + (error && error.message ? error.message : error)) + '</p>';
    }

    // Raw HTML in the document is allowed only after DOMPurify has removed
    // scripts, event handlers, forms, unsafe styles and URLs.
    DOMPurify.addHook('uponSanitizeAttribute', function (node, data) {
        var attrName = String(data.attrName || '').toLowerCase();
        if (attrName === 'style') {
            var safeStyle = sanitizeColorStyle(data.attrValue);
            if (safeStyle) {
                data.attrValue = safeStyle;
            } else {
                data.keepAttr = false;
            }
            return;
        }
        if (node.nodeName === 'IMG' && attrName === 'src'
                && !EMBEDDED_IMAGE.test(data.attrValue)) {
            if (allowExternal && EXTERNAL_URL.test(data.attrValue)) {
                return;
            }
            node.setAttribute('data-local-image', data.attrValue);
            data.keepAttr = false;
        }
    });
    var clean = DOMPurify.sanitize(html, {
        USE_PROFILES: { html: true },
        FORBID_TAGS: ['style', 'form', 'button', 'textarea', 'select', 'iframe',
            'object', 'embed', 'link', 'meta', 'base', 'svg', 'math']
    });
    content.innerHTML = clean;

    var headingItems = [];
    (function collectHeadings() {
        var used = {};
        var nodes = content.querySelectorAll('h1, h2, h3, h4, h5, h6');
        for (var i = 0; i < nodes.length; i++) {
            var node = nodes[i];
            var text = String(node.textContent || '').replace(/\s+/g, ' ').trim();
            if (!text) continue;
            var id = node.getAttribute('id') || '';
            if (!id || used[id] || (document.getElementById(id)
                    && document.getElementById(id) !== node)) {
                id = 'preview-heading-' + i;
                while (used[id]) id += '-x';
                node.setAttribute('id', id);
            }
            used[id] = true;
            headingItems.push({
                id: id,
                text: text,
                level: Number(node.tagName.charAt(1)) || 1
            });
        }
    })();

    window.markdownGetHeadings = function () {
        return headingItems;
    };

    function cancelSmoothScrollImmediately() {
        var state = window.__appRestoreScrollState;
        if (state) {
            state.active = false;
            if (state.raf) cancelAnimationFrame(state.raf);
        }
        window.__appRestoreScrollState = null;
        notifySmoothScroll(false);
    }

    window.addEventListener('touchstart', function () {
        cancelSmoothScrollImmediately();
    }, { capture: true, passive: true });

    function notifySmoothScroll(active) {
        try {
            if (window.PreviewComments
                    && typeof window.PreviewComments.setSmoothScrolling === 'function') {
                window.PreviewComments.setSmoothScrolling(!!active);
            }
        } catch (error) {
            // Ignore bridge failures.
        }
    }

    function smoothScrollToY(target, instant) {
        var startY = window.pageYOffset || document.documentElement.scrollTop || 0;
        target = Math.max(0, target);
        var state = window.__appRestoreScrollState;
        if (instant || window.__appInstantScroll) {
            if (state && state.raf) cancelAnimationFrame(state.raf);
            window.__appRestoreScrollState = null;
            window.scrollTo(0, target);
            return;
        }
        if (state && state.x === 0 && state.targetY === target
                && (state.active || Math.abs(startY - target) <= 2)) {
            return;
        }
        if (state && state.raf) cancelAnimationFrame(state.raf);
        if (!window.requestAnimationFrame) {
            window.scrollTo(0, target);
            window.__appRestoreScrollState = null;
            return;
        }
        var dist = Math.abs(target - startY);
        if (dist < 2) {
            window.scrollTo(0, target);
            window.__appRestoreScrollState = null;
            return;
        }
        var duration = Math.min(650, Math.max(360, Math.round(320 + dist / 10)));
        var next = { x: 0, targetY: target, active: true, raf: 0 };
        window.__appRestoreScrollState = next;
        notifySmoothScroll(true);
        var startTime = -1;
        function step(now) {
            if (window.__appRestoreScrollState !== next || !next.active) return;
            if (startTime < 0) startTime = now;
            var t = Math.min(1, (now - startTime) / duration);
            var e = 1 - Math.pow(1 - t, 3);
            window.scrollTo(0, Math.round(startY + (target - startY) * e));
            if (t < 1) {
                next.raf = requestAnimationFrame(step);
            } else {
                next.active = false;
                next.raf = 0;
                notifySmoothScroll(false);
            }
        }
        next.raf = requestAnimationFrame(step);
    }

    window.markdownJumpToHeading = function (id, instant) {
        var target = document.getElementById(id);
        if (!target) return false;
        var top = target.getBoundingClientRect().top + window.pageYOffset - 8;
        smoothScrollToY(Math.max(0, top), instant === true);
        return true;
    };

    function closestNode(node, predicate) {
        while (node && node !== content) {
            if (node.nodeType === 1 && predicate(node)) {
                return node;
            }
            node = node.parentNode;
        }
        return null;
    }

    function closestLink(node) {
        return closestNode(node, function (element) {
            return element.nodeName === 'A';
        });
    }

    function isPreviewableImageSrc(src) {
        var value = src || '';
        return EMBEDDED_IMAGE.test(value)
            || (allowExternal && EXTERNAL_URL.test(value));
    }

    function openImagePreview(src, title) {
        var bridge = window.PreviewLinks;
        if (!bridge || typeof bridge.openImage !== 'function') {
            return false;
        }
        try {
            bridge.openImage(src, title || '');
            return true;
        } catch (error) {
            return false;
        }
    }

    function svgDataUrl(svg) {
        try {
            var copy = svg.cloneNode(true);
            if (!copy.getAttribute('xmlns')) {
                copy.setAttribute('xmlns', 'http://www.w3.org/2000/svg');
            }
            var xml = new XMLSerializer().serializeToString(copy);
            if (!xml || xml.length > 6 * 1024 * 1024) {
                return '';
            }
            var bytes;
            if (window.TextEncoder) {
                bytes = new TextEncoder().encode(xml);
            } else {
                var encoded = unescape(encodeURIComponent(xml));
                bytes = new Uint8Array(encoded.length);
                for (var i = 0; i < encoded.length; i++) {
                    bytes[i] = encoded.charCodeAt(i);
                }
            }
            var binary = '';
            var chunk = 0x8000;
            for (var offset = 0; offset < bytes.length; offset += chunk) {
                binary += String.fromCharCode.apply(null,
                    bytes.subarray(offset, offset + chunk));
            }
            return 'data:image/svg+xml;base64,' + btoa(binary);
        } catch (error) {
            return '';
        }
    }

    content.addEventListener('click', function (event) {
        var image = closestNode(event.target, function (element) {
            return element.nodeName === 'IMG';
        });
        if (image) {
            var src = image.currentSrc || image.getAttribute('src') || '';
            if (isPreviewableImageSrc(src)) {
                event.preventDefault();
                openImagePreview(src, image.getAttribute('alt')
                    || image.getAttribute('title') || '');
            }
            return;
        }

        var diagram = closestNode(event.target, function (element) {
            return element.classList && element.classList.contains('mermaid');
        });
        if (diagram) {
            var svg = diagram.querySelector('svg');
            if (svg) {
                var dataUrl = svgDataUrl(svg);
                if (dataUrl) {
                    event.preventDefault();
                    openImagePreview(dataUrl, tr('Mermaid diagram'));
                }
            }
            return;
        }

        var link = closestLink(event.target);
        if (!link) {
            return;
        }
        var href = link.getAttribute('href') || link.getAttribute('data-local-link') || '';
        if (!href) {
            return;
        }
        event.preventDefault();
        var bridge = window.PreviewLinks;
        var open = bridge && (bridge.openLink || bridge.open);
        if (open) {
            try {
                open.call(bridge, href);
                return;
            } catch (error) {
                // Fall through to the normal external-link handling below.
            }
        }
        if (/^(https?:\/\/|mailto:|tel:)/i.test(href)) {
            window.location.href = href;
        }
    });

    function findTaskLines(source, lineOffset) {
        var lines = source.split('\n');
        var result = [];
        var fence = null;
        var taskPattern = /^\s*(?:>\s*)*(?:[-+*]|\d+[.)])\s+\[[ xX]\]/;
        for (var i = 0; i < lines.length; i++) {
            var line = lines[i];
            if (fence) {
                var closing = line.match(/^ {0,3}(`{3,}|~{3,})\s*$/);
                if (closing && closing[1][0] === fence.ch
                        && closing[1].length >= fence.len) {
                    fence = null;
                }
                continue;
            }
            var open = line.match(/^ {0,3}(`{3,}|~{3,})(.*)$/);
            if (open) {
                fence = { ch: open[1][0], len: open[1].length };
                continue;
            }
            if (taskPattern.test(line)) {
                result.push(lineOffset + i);
            }
        }
        return result;
    }

    var previewSource = document.getElementById('markdown-source').value;
    var frontRemoved = previewSource.length - raw.length;
    var frontLineOffset = 0;
    for (var fi = 0; fi < frontRemoved; fi++) {
        if (previewSource.charAt(fi) === '\n') frontLineOffset++;
    }
    var taskLines = findTaskLines(raw, frontLineOffset);
    var taskIndex = 0;
    var taskItems = [];
    Array.prototype.slice.call(content.querySelectorAll('input[type="checkbox"]'))
        .forEach(function (box) {
            var parent = box.parentNode;
            if (!parent || parent.nodeName !== 'LI' || !box.hasAttribute('disabled')) {
                return;
            }
            var line = taskLines[taskIndex++];
            if (line === undefined || !tasksEditable) {
                return;
            }
            box.removeAttribute('disabled');
            box.disabled = false;
            box.classList.add('md-task');
            box.addEventListener('change', function () {
                if (window.MarkdownTasks && window.MarkdownTasks.toggle) {
                    window.MarkdownTasks.toggle(line, box.checked);
                } else {
                    box.checked = !box.checked;
                }
            });
            taskItems.push({ line: line, box: box });
        });

    window.markdownSyncTasks = function (nextSource) {
        if (!tasksEditable || typeof nextSource !== 'string') return false;
        var sourceNode = document.getElementById('markdown-source');
        if (sourceNode) sourceNode.value = nextSource;
        var lines = nextSource.split('\n');
        taskItems.forEach(function (item) {
            var lineText = lines[item.line];
            if (lineText == null) return;
            var match = lineText.match(
                /^\s*(?:>\s*)*(?:[-+*]|\d+[.)])\s+\[([ xX])\]/);
            if (!match) return;
            item.box.checked = match[1] === 'x' || match[1] === 'X';
        });
        return true;
    };

    var ASSET_BASE = 'file:///android_asset/';
    var scriptPromises = {};

    function loadScript(src) {
        if (scriptPromises[src]) return scriptPromises[src];
        scriptPromises[src] = new Promise(function (resolve, reject) {
            var script = document.createElement('script');
            script.src = ASSET_BASE + src;
            script.onload = function () { resolve(); };
            script.onerror = function () { reject(new Error(tr('Could not load ') + src)); };
            document.head.appendChild(script);
        });
        return scriptPromises[src];
    }

    function loadStyle(href) {
        if (document.querySelector('link[data-dynamic-style="' + href + '"]')) return;
        var link = document.createElement('link');
        link.rel = 'stylesheet';
        link.href = ASSET_BASE + href;
        link.setAttribute('data-dynamic-style', href);
        document.head.appendChild(link);
    }

    var pendingImageRequests = {};
    var imageRequestCounter = 0;
    var imageObserver = null;

    function logImage(message) {
        try {
            if (window.RelatedImages && window.RelatedImages.log) {
                window.RelatedImages.log(String(message));
            }
        } catch (error) {
            // Logging is best effort.
        }
    }

    function replaceImagePlaceholder(placeholder, src) {
        var img = document.createElement('img');
        img.removeAttribute('data-local-image');
        img.src = src;
        img.alt = placeholder.getAttribute('data-image-alt') || '';
        var title = placeholder.getAttribute('data-image-title');
        if (title) img.title = title;
        if (placeholder.parentNode) placeholder.parentNode.replaceChild(img, placeholder);
    }

    function loadLocalImage(placeholder, path) {
        if (!placeholder || !placeholder.parentNode) return;
        if (placeholder.getAttribute('data-image-loading') === '1') return;
        var bridge = window.RelatedImages;
        if (!bridge) {
            logImage('no bridge path=' + path);
            return;
        }
        logImage('request path=' + path);
        if (bridge.loadAsync) {
            placeholder.setAttribute('data-image-loading', '1');
            var id = 'img' + (++imageRequestCounter);
            pendingImageRequests[id] = placeholder;
            try {
                bridge.loadAsync(path, id);
            } catch (error) {
                delete pendingImageRequests[id];
                placeholder.removeAttribute('data-image-loading');
            }
        } else if (bridge.image) {
            placeholder.setAttribute('data-image-loading', '1');
            var src = '';
            try {
                src = bridge.image(path) || '';
            } catch (error) {
                src = '';
            }
            placeholder.removeAttribute('data-image-loading');
            if (EMBEDDED_IMAGE.test(src)) {
                replaceImagePlaceholder(placeholder, src);
            }
        }
    }

    window.onRelatedImage = function (id, src) {
        var placeholder = pendingImageRequests[id];
        if (!placeholder) {
            logImage('response missing placeholder id=' + id);
            return;
        }
        delete pendingImageRequests[id];
        placeholder.removeAttribute('data-image-loading');
        var ok = !!src && EMBEDDED_IMAGE.test(src);
        logImage('response id=' + id + ' path='
            + (placeholder.getAttribute('data-local-image') || '')
            + ' length=' + (src ? String(src).length : 0) + ' ok=' + ok);
        if (ok) {
            replaceImagePlaceholder(placeholder, src);
        }
    };

    function observeImage(placeholder) {
        var path = placeholder.getAttribute('data-local-image') || '';
        if (!path) return;
        if (!('IntersectionObserver' in window)) {
            loadLocalImage(placeholder, path);
            return;
        }
        if (!imageObserver) {
            imageObserver = new IntersectionObserver(function (entries, observer) {
                entries.forEach(function (entry) {
                    if (!entry.isIntersecting) return;
                    observer.unobserve(entry.target);
                    loadLocalImage(entry.target,
                        entry.target.getAttribute('data-local-image') || '');
                });
            }, { root: null, rootMargin: '350px 0px' });
        }
        imageObserver.observe(placeholder);
    }

    window.retryRelatedImages = function () {
        var nodes = Array.prototype.slice.call(
                content.querySelectorAll('.image-alt[data-local-image]'));
        logImage('retry count=' + nodes.length);
        nodes.forEach(function (placeholder) {
            placeholder.removeAttribute('data-image-loading');
            loadLocalImage(placeholder,
                placeholder.getAttribute('data-local-image') || '');
        });
    };

    Array.prototype.slice.call(content.querySelectorAll('img')).forEach(function (img) {
        var src = img.getAttribute('src') || '';
        var local = img.getAttribute('data-local-image') || '';
        img.removeAttribute('data-local-image');
        if (EMBEDDED_IMAGE.test(src) || (allowExternal && EXTERNAL_URL.test(src))) {
            return;
        }
        var span = document.createElement('span');
        span.className = 'image-alt';
        span.textContent = img.getAttribute('alt') || local || src;
        span.setAttribute('data-image-alt', img.getAttribute('alt') || '');
        var title = img.getAttribute('title');
        if (title) span.setAttribute('data-image-title', title);
        if (local) {
            span.setAttribute('data-local-image', local);
        }
        img.parentNode.replaceChild(span, img);
        if (local) observeImage(span);
    });

    /* ---------------------------------------------------------------- *
     * Math, code highlighting, diagrams (loaded on demand)
     * ---------------------------------------------------------------- */
    function failMermaid(blocks, error) {
        blocks.forEach(function (block) {
            block.classList.remove('mermaid-pending');
            block.classList.add('mermaid-error');
            block.textContent = tr('Mermaid error: ')
                + (error && error.message ? error.message : error);
        });
    }

    function runEnhancements() {
        var mathNodes = Array.prototype.slice.call(content.querySelectorAll('.math-tex'));
        if (mathNodes.length) {
            loadStyle('katex/katex.min.css');
            loadScript('katex/katex.min.js').then(function () {
                mathNodes.forEach(function (el) {
                    var math = extracted.chunks[Number(el.getAttribute('data-math-index'))];
                    if (!math) return;
                    if (!window.katex) {
                        el.classList.add('math-error');
                        return;
                    }
                    try {
                        window.katex.render(math.tex, el, {
                            displayMode: math.display,
                            throwOnError: false,
                            strict: 'ignore',
                            trust: false,
                            output: 'htmlAndMathml'
                        });
                    } catch (error) {
                        el.textContent = math.tex;
                        el.classList.add('math-error');
                    }
                });
            }).catch(function () {
                mathNodes.forEach(function (el) {
                    el.classList.add('math-error');
                });
            });
        }

        var codeNodes = Array.prototype.slice.call(content.querySelectorAll('pre code'));
        if (codeNodes.length) {
            loadStyle(dark ? 'hljs/github-dark.min.css' : 'hljs/github.min.css');
            loadScript('hljs/highlight.min.js').then(function () {
                if (!window.hljs) return;
                codeNodes.forEach(function (code) {
                    try {
                        window.hljs.highlightElement(code);
                    } catch (error) {
                        // Unknown language: leave the block as plain text.
                    }
                });
            }).catch(function () {
                // Leave code blocks plain if highlight.js cannot be loaded.
            });
        }

        var blocks = Array.prototype.slice.call(content.querySelectorAll('.mermaid'));
        if (blocks.length) {
            blocks.forEach(function (block) {
                block.classList.add('mermaid-pending');
            });
            loadScript('mermaid.min.js').then(function () {
                if (!window.mermaid) throw new Error(tr('Mermaid could not be loaded'));
                mermaid.initialize({
                    startOnLoad: false,
                    securityLevel: 'strict',
                    theme: dark ? 'dark' : 'neutral',
                    fontFamily: '-apple-system, Roboto, sans-serif'
                });
                mermaid.run({ querySelector: '.mermaid' }).then(function () {
                    blocks.forEach(function (block) {
                        block.classList.remove('mermaid-pending');
                    });
                }).catch(function (error) {
                    failMermaid(blocks, error);
                });
            }).catch(function (error) {
                failMermaid(blocks, error);
            });
        }
    }

    window.setTimeout(runEnhancements, 0);
})();
