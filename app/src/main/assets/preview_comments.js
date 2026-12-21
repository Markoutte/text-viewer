(function () {
    'use strict';

    function logEvent(name, detail) {
        try {
            if (window.PreviewComments
                    && typeof window.PreviewComments.logEvent === 'function') {
                window.PreviewComments.logEvent(String(name),
                        detail == null ? '' : String(detail));
            }
        } catch (error) {
            // Logging must never affect the page.
        }
    }

    function nowMs() {
        try {
            if (window.performance && typeof window.performance.now === 'function') {
                return window.performance.now();
            }
        } catch (error) {
            // Ignore unavailable performance API.
        }
        return Date.now();
    }

    function shortLogText(value, limit) {
        var text = String(value == null ? '' : value).replace(/\s+/g, ' ').trim();
        var max = limit || 80;
        return text.length > max ? (text.slice(0, max) + '…') : text;
    }

    window.addEventListener('error', function (event) {
        if (!event) return;
        logEvent('js_error', (event.message || 'error') + ' @ '
                + (event.filename || '') + ':' + (event.lineno || 0));
    });

    window.addEventListener('touchstart', function () {
        activeOpenCommentToken++;
        activeOpenCommentId = null;
        var state = window.__appRestoreScrollState;
        if (state) {
            state.active = false;
            if (state.raf) cancelAnimationFrame(state.raf);
        }
        window.__appRestoreScrollState = null;
    }, { capture: true, passive: true });

    function contentRoot() {
        return document.getElementById('content') || document.body;
    }

    function installStyle() {
        if (document.getElementById('app-comment-style')) return;
        var style = document.createElement('style');
        style.id = 'app-comment-style';
        style.textContent =
            '.app-comment-highlight{background:transparent;border-radius:0;}' +
            '.app-comment-wavy{position:absolute;z-index:1;height:4px;' +
            'pointer-events:none;background-repeat:repeat-x;background-size:8px 4px;' +
            'background-image:url("data:image/svg+xml,%3Csvg xmlns=\'http://www.w3.org/2000/svg\' ' +
            'width=\'8\' height=\'4\' viewBox=\'0 0 8 4\'%3E%3Cpath d=\'M0 2 Q2 0 4 2 T8 2\' ' +
            'fill=\'none\' stroke=\'%23FFC107\' stroke-width=\'1.5\' stroke-linecap=\'round\'/%3E%3C/svg%3E");}' +
            '.app-comment-flag{display:inline-block;position:relative;width:11px;height:11px;' +
            'margin-left:2px;padding:0;border:0;border-radius:50%;' +
            'background:rgba(255,213,79,0.55);vertical-align:super;cursor:pointer;' +
            'overflow:visible;touch-action:manipulation;' +
            '-webkit-tap-highlight-color:transparent;}' +
            '.app-comment-flag:before{content:"";position:absolute;left:50%;top:50%;' +
            'width:6.5px;height:6.5px;margin:-3.25px 0 0 -3.25px;border-radius:50%;' +
            'background:rgba(255,213,79,0.55);}' +
            '.app-comment-flag:after{content:"";position:absolute;left:-10px;top:-10px;' +
            'right:-10px;bottom:-10px;border-radius:50%;background:transparent;}' +
            '.app-comment-flag-overlay{position:absolute;display:block;z-index:20;' +
            'margin:0;vertical-align:baseline;transform:translate(-50%,-50%);}' +
            '.app-comment-popup{position:absolute;z-index:2147483647;box-sizing:border-box;' +
            'padding:10px 12px;border-radius:10px;border:1px solid #d0d0d4;' +
            'background:#ffffff;color:#1c1c1e;box-shadow:0 6px 22px rgba(0,0,0,0.24);' +
            'font-family:-apple-system,Roboto,sans-serif;font-size:14px;line-height:1.4;' +
            'white-space:pre-wrap;text-align:left;touch-action:none;' +
            'user-select:none;-webkit-user-select:none;}' +
            'html[data-theme="dark"] .app-comment-popup{background:#1e1e20;color:#e8e8ea;' +
            'border-color:#3a3a3c;}' +
            '.app-comment-popup-quote{font-size:12px;opacity:0.7;margin-bottom:6px;' +
            'max-height:4.2em;overflow:hidden;}' +
            '.app-comment-popup-text{font-size:14px;overflow-wrap:anywhere;' +
            'white-space:normal;}' +
            '.app-comment-popup-text p{margin:0 0 6px;}' +
            '.app-comment-popup-text p:last-child{margin-bottom:0;}' +
            '.app-comment-popup-text h1,.app-comment-popup-text h2,' +
            '.app-comment-popup-text h3,.app-comment-popup-text h4,' +
            '.app-comment-popup-text h5,.app-comment-popup-text h6{'
            + 'margin:0 0 6px;line-height:1.25;font-weight:600;}' +
            '.app-comment-popup-text h1{font-size:17px;}' +
            '.app-comment-popup-text h2{font-size:16px;}' +
            '.app-comment-popup-text h3{font-size:15px;}' +
            '.app-comment-popup-text code{font-family:ui-monospace,monospace;' +
            'font-size:12px;background:rgba(127,127,127,0.18);padding:1px 4px;' +
            'border-radius:3px;}' +
            '.app-comment-popup-text pre{font-family:ui-monospace,monospace;' +
            'font-size:12px;background:rgba(127,127,127,0.18);padding:6px 8px;' +
            'border-radius:5px;overflow-x:auto;margin:0 0 6px;white-space:pre;}' +
            '.app-comment-popup-text pre code{background:transparent;padding:0;}' +
            '.app-comment-popup-text ul,.app-comment-popup-text ol{' +
            'margin:0 0 6px;padding-left:18px;}' +
            '.app-comment-popup-text blockquote{margin:0 0 6px;' +
            'padding-left:8px;border-left:2px solid currentColor;opacity:0.75;}' +
            '.app-comment-popup-text a{color:#2f6feb;}' +
            'html[data-theme="dark"] .app-comment-popup-text a{color:#7aa7ff;}' +
            '.app-comment-popup-waveform{margin-top:8px;width:100%;height:32px;' +
            'color:#2f6feb;cursor:pointer;touch-action:manipulation;}' +
            '.app-comment-popup-waveform svg{width:100%;height:32px;display:block;}' +
            '.app-comment-popup-waveform.playing{opacity:0.65;}' +
            'html[data-theme="dark"] .app-comment-popup-waveform{color:#7aa7ff;}' +
            '.app-comment-popup-audio-row{margin-top:8px;display:flex;flex-wrap:wrap;' +
            'gap:6px;}' +
            '.app-comment-popup-audio{display:inline-flex;align-items:center;gap:5px;' +
            'border:1px solid rgba(47,111,235,0.35);border-radius:8px;padding:5px 9px;' +
            'background:rgba(47,111,235,0.08);color:#2f6feb;font:inherit;font-size:12px;' +
            'font-weight:600;cursor:pointer;}' +
            'html[data-theme="dark"] .app-comment-popup-audio{color:#7aa7ff;' +
            'border-color:rgba(122,167,255,0.4);background:rgba(122,167,255,0.12);}' +
            '.app-comment-popup-footer{display:flex;align-items:center;gap:8px;' +
            'margin-top:8px;}' +
            '.app-comment-popup-date{font-size:11px;opacity:0.6;flex:1;min-width:0;}' +
            '.app-comment-popup-edit{flex:none;margin-left:auto;display:inline-flex;' +
            'align-items:center;justify-content:center;width:30px;height:28px;' +
            'padding:0;border:0;background:transparent;color:#2f6feb;cursor:pointer;}' +
            '.app-comment-popup-edit svg{width:17px;height:17px;display:block;}' +
            'html[data-theme="dark"] .app-comment-popup-edit{color:#7aa7ff;}' +
            '.pdf-comment-flag,.image-comment-flag,.comic-comment-flag{position:absolute;width:16px;' +
            'height:16px;z-index:10;margin:0;padding:0;cursor:pointer;' +
            'transform:translate(-50%,-50%);}' +
            '.pdf-comment-flag:before,.image-comment-flag:before,.comic-comment-flag:before{left:50%;top:50%;' +
            'width:9px;height:9px;margin:-4.5px 0 0 -4.5px;border-radius:50%;' +
            'background:rgba(255,213,79,0.55);}' +
            '.app-comment-flag.comment-has-audio{background:rgba(47,111,235,0.55);}' +
            '.app-comment-flag.comment-has-audio:before{background:rgba(47,111,235,0.55);}' +
            '.pdf-text-layer{position:absolute;left:0;top:0;width:100%;height:100%;overflow:hidden;' +
            'color:transparent;-webkit-text-fill-color:transparent;user-select:text;' +
            '-webkit-user-select:text;z-index:2;line-height:1;' +
            'font-family:-apple-system,Roboto,sans-serif;pointer-events:auto;}' +
            '.pdf-text-layer-inactive{pointer-events:none;user-select:none;' +
            '-webkit-user-select:none;content-visibility:auto;' +
            'contain-intrinsic-size:auto 900px;}' +
            '.pdf-text-line{position:absolute;display:block;white-space:pre;' +
            'transform-origin:0 0;color:transparent;-webkit-text-fill-color:transparent;' +
            'cursor:text;line-height:1;font-family:inherit;user-select:text;' +
            '-webkit-user-select:text;pointer-events:auto;}' +
            '.pdf-text-layer::selection,.pdf-text-line::selection{' +
            'background:rgba(47,111,235,0.35);}' +
            '.pdf-text-highlight{background:transparent;border-radius:0;' +
            'color:transparent;-webkit-text-fill-color:transparent;' +
            'text-decoration:underline;text-decoration-style:wavy;' +
            'text-decoration-color:#FFC107;text-decoration-thickness:1.5px;' +
            'text-underline-offset:2px;-webkit-text-decoration-color:#FFC107;}' +
            '.ocr-text-layer{position:absolute;left:0;top:0;width:100%;height:100%;' +
            'overflow:hidden;color:transparent;-webkit-text-fill-color:transparent;' +
            'user-select:text;-webkit-user-select:text;z-index:3;line-height:1;' +
            'font-family:-apple-system,Roboto,sans-serif;pointer-events:none;}' +
            '.ocr-text-line{position:absolute;display:block;white-space:pre;' +
            'transform-origin:0 0;color:transparent;-webkit-text-fill-color:transparent;' +
            'cursor:text;line-height:1;font-family:inherit;user-select:text;' +
            '-webkit-user-select:text;pointer-events:auto;}' +
            '.ocr-text-layer::selection,.ocr-text-line::selection{' +
            'background:rgba(47,111,235,0.35);}';
        (document.head || document.documentElement).appendChild(style);
    }

    function cleanup(root) {
        if (!root) return;
        var flags = document.querySelectorAll('.app-comment-flag');
        for (var i = flags.length - 1; i >= 0; i--) {
            if (flags[i].parentNode) flags[i].parentNode.removeChild(flags[i]);
        }
        var wavies = document.querySelectorAll('.app-comment-wavy');
        for (var w = wavies.length - 1; w >= 0; w--) {
            if (wavies[w].parentNode) wavies[w].parentNode.removeChild(wavies[w]);
        }
        var marks = root.querySelectorAll('.app-comment-highlight');
        for (var j = marks.length - 1; j >= 0; j--) {
            var mark = marks[j];
            if (mark.parentNode) {
                mark.parentNode.replaceChild(
                    document.createTextNode(mark.textContent || ''), mark);
            }
        }
        var popup = document.getElementById('app-comment-popup');
        if (popup && popup.parentNode) popup.parentNode.removeChild(popup);
        try {
            root.normalize();
        } catch (error) {
            // Ignore DOM normalization failures.
        }
    }

    function collectTextNodes(root) {
        var nodes = [];
        if (!root) return nodes;
        var walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT, {
            acceptNode: function (node) {
                var parent = node.parentNode;
                if (!parent) return NodeFilter.FILTER_REJECT;
                var tag = parent.nodeName;
                if (tag === 'SCRIPT' || tag === 'STYLE' || tag === 'NOSCRIPT'
                        || tag === 'TEXTAREA') {
                    return NodeFilter.FILTER_REJECT;
                }
                return node.nodeValue && node.nodeValue.length
                    ? NodeFilter.FILTER_ACCEPT : NodeFilter.FILTER_REJECT;
            }
        });
        var node;
        while ((node = walker.nextNode())) nodes.push(node);
        return nodes;
    }

    function buildFullText(nodes) {
        var text = '';
        var starts = [];
        for (var i = 0; i < nodes.length; i++) {
            starts.push(text.length);
            text += nodes[i].nodeValue;
        }
        return { text: text, starts: starts };
    }

    function findOccurrence(text, quote, occurrence) {
        if (!quote) return -1;
        var from = 0;
        var count = 0;
        var first = -1;
        while (true) {
            var index = text.indexOf(quote, from);
            if (index < 0) break;
            if (first < 0) first = index;
            if (count === occurrence) return index;
            count++;
            from = index + Math.max(1, quote.length);
        }
        return first;
    }

    function textCommentLineRects(range) {
        var raw;
        try {
            raw = range.getClientRects();
        } catch (error) {
            return [];
        }
        var rects = [];
        if (!raw) return rects;
        for (var i = 0; i < raw.length; i++) {
            var r = raw[i];
            if (r && r.width > 0 && r.height > 0) {
                rects.push({
                    left: r.left, top: r.top, right: r.right, bottom: r.bottom,
                    center: (r.top + r.bottom) / 2
                });
            }
        }
        rects.sort(function (a, b) {
            return Math.abs(a.center - b.center) > 4
                    ? (a.center - b.center) : (a.left - b.left);
        });
        var lines = [];
        for (var j = 0; j < rects.length; j++) {
            var current = rects[j];
            var target = null;
            for (var k = lines.length - 1; k >= 0; k--) {
                var line = lines[k];
                var overlap = Math.min(line.bottom, current.bottom)
                        - Math.max(line.top, current.top);
                var minHeight = Math.min(line.bottom - line.top,
                        current.bottom - current.top);
                if (Math.abs(line.center - current.center) <= 4
                        || (minHeight > 0 && overlap >= minHeight * 0.45)) {
                    target = line;
                    break;
                }
            }
            if (target) {
                target.left = Math.min(target.left, current.left);
                target.right = Math.max(target.right, current.right);
                target.top = Math.min(target.top, current.top);
                target.bottom = Math.max(target.bottom, current.bottom);
                target.center = (target.top + target.bottom) / 2;
            } else {
                lines.push({
                    left: current.left, top: current.top,
                    right: current.right, bottom: current.bottom,
                    center: current.center
                });
            }
        }
        lines.sort(function (a, b) { return a.center - b.center; });
        return lines;
    }

    function positionTextCommentMarker(flag) {
        var range = flag && flag._commentRange;
        if (!range) return;
        var rects = textCommentLineRects(range);
        if (!rects.length) return;
        var scrollX = window.scrollX || window.pageXOffset || 0;
        var scrollY = window.scrollY || window.pageYOffset || 0;
        var wavy = flag._wavyElements || [];
        for (var i = 0; i < rects.length; i++) {
            var r = rects[i];
            var waveY = r.bottom - Math.max(1, Math.min(4, (r.bottom - r.top) * 0.16));
            var line = wavy[i];
            if (!line) {
                line = document.createElement('div');
                line.className = 'app-comment-wavy';
                line.setAttribute('data-app-comment-id', String(flag.getAttribute('data-app-comment-id')));
                document.body.appendChild(line);
                wavy[i] = line;
            }
            line.style.display = 'block';
            line.style.left = (scrollX + r.left) + 'px';
            line.style.top = (scrollY + waveY) + 'px';
            line.style.width = Math.max(1, r.right - r.left) + 'px';
        }
        for (var extra = rects.length; extra < wavy.length; extra++) {
            if (wavy[extra] && wavy[extra].parentNode) {
                wavy[extra].parentNode.removeChild(wavy[extra]);
            }
        }
        wavy.length = rects.length;
        flag._wavyElements = wavy;
        var last = rects[rects.length - 1];
        var letterCenterY = last.top + (last.bottom - last.top) * 0.32 - 2.75;
        flag.style.left = (last.right + scrollX + 5) + 'px';
        flag.style.top = (scrollY + letterCenterY) + 'px';
    }

    function layoutTextCommentMarkers() {
        var markers = document.querySelectorAll('.app-comment-flag-overlay');
        for (var i = 0; i < markers.length; i++) {
            positionTextCommentMarker(markers[i]);
        }
    }

    function commonPrefixLength(left, right) {
        var max = Math.min(left.length, right.length);
        var i = 0;
        while (i < max && left.charAt(i) === right.charAt(i)) i++;
        return i;
    }

    function commonSuffixLength(left, right) {
        var max = Math.min(left.length, right.length);
        var i = 0;
        while (i < max && left.charAt(left.length - 1 - i) === right.charAt(right.length - 1 - i)) i++;
        return i;
    }

    function findAnchoredOccurrence(text, quote, occurrence, before, after, ratio) {
        if (!quote) return -1;
        var matches = [];
        var from = 0;
        while (matches.length < 1000) {
            var found = text.indexOf(quote, from);
            if (found < 0) break;
            matches.push(found);
            from = found + Math.max(1, quote.length);
        }
        if (!matches.length) return -1;
        var chosen = Math.max(0, Number(occurrence) || 0);
        if (chosen >= matches.length) chosen = matches.length - 1;
        before = String(before == null ? '' : before);
        after = String(after == null ? '' : after);
        ratio = Number(ratio) || 0;
        if (!before && !after && ratio <= 0) return matches[chosen];
        if (matches.length === 1) return matches[0];
        var best = matches[0];
        var bestScore = -1e9;
        for (var i = 0; i < matches.length; i++) {
            var pos = matches[i];
            var score = i === chosen ? 3 : 0;
            if (before) {
                var takeBefore = Math.min(before.length, pos);
                if (takeBefore > 0) {
                    var actualBefore = text.slice(pos - takeBefore, pos);
                    score += 70 * commonSuffixLength(actualBefore, before) / before.length;
                }
            }
            if (after) {
                var startAfter = pos + quote.length;
                var takeAfter = Math.min(after.length, text.length - startAfter);
                if (takeAfter > 0) {
                    var actualAfter = text.slice(startAfter, startAfter + takeAfter);
                    score += 70 * commonPrefixLength(actualAfter, after) / after.length;
                }
            }
            if (ratio > 0 && text.length > 0) {
                var expected = ratio * text.length;
                var distance = Math.abs(pos - expected) / text.length;
                score += 25 * Math.max(0, 1 - Math.min(1, distance / 0.25));
            }
            if (score > bestScore) {
                bestScore = score;
                best = pos;
            }
        }
        return best;
    }

    function applyOne(root, comment) {
        var id = comment && comment.id != null ? String(comment.id) : '';
        var quote = String(comment && comment.quote != null ? comment.quote : '');
        if (!quote) {
            logEvent('apply_comment', 'id=' + id + ' ok=0 reason=empty_quote');
            return;
        }
        var nodes = collectTextNodes(root);
        var full = buildFullText(nodes);
        var start = findAnchoredOccurrence(full.text, quote,
                Number(comment.occurrence) || 0,
                comment.anchorBefore, comment.anchorAfter,
                Number(comment.anchorRatio) || 0);
        if (start < 0) {
            logEvent('apply_comment', 'id=' + id + ' ok=0 reason=not_found quoteLen='
                    + quote.length + ' quote="' + shortLogText(quote) + '"'
                    + ' occurrence=' + (Number(comment.occurrence) || 0)
                    + ' beforeLen=' + String(comment.anchorBefore || '').length
                    + ' afterLen=' + String(comment.anchorAfter || '').length
                    + ' ratio=' + (Number(comment.anchorRatio) || 0)
                    + ' domTextLen=' + full.text.length + ' nodes=' + nodes.length);
            return;
        }
        var end = start + quote.length;
        var affected = [];
        for (var i = 0; i < nodes.length; i++) {
            var nodeStart = full.starts[i];
            var nodeEnd = nodeStart + nodes[i].nodeValue.length;
            var sliceStart = Math.max(start, nodeStart);
            var sliceEnd = Math.min(end, nodeEnd);
            if (sliceStart < sliceEnd) {
                affected.push({
                    node: nodes[i],
                    from: sliceStart - nodeStart,
                    to: sliceEnd - nodeStart
                });
            }
        }
        if (!affected.length) {
            logEvent('apply_comment', 'id=' + id + ' ok=0 reason=no_affected_nodes'
                    + ' start=' + start + ' end=' + end
                    + ' quote="' + shortLogText(quote) + '"');
            return;
        }
        var wrapped = [];
        for (var j = affected.length - 1; j >= 0; j--) {
            var item = affected[j];
            var textNode = item.node;
            if (item.to < textNode.nodeValue.length) {
                textNode.splitText(item.to);
            }
            if (item.from > 0) {
                textNode = textNode.splitText(item.from);
            }
            var span = document.createElement('span');
            span.className = 'app-comment-highlight';
            span.setAttribute('data-app-comment-id', String(comment.id));
            if (textNode.parentNode) {
                textNode.parentNode.insertBefore(span, textNode);
                span.appendChild(textNode);
            }
            wrapped[j] = textNode;
        }
        var first = wrapped[0];
        var last = wrapped[wrapped.length - 1];
        if (!first || !last) {
            logEvent('apply_comment', 'id=' + id + ' ok=0 reason=no_wrapped'
                    + ' wrapCount=' + wrapped.length);
            return;
        }
        var range = null;
        try {
            range = document.createRange();
            range.setStart(first, 0);
            range.setEnd(last, last.nodeValue ? last.nodeValue.length : 0);
        } catch (error) {
            range = null;
        }
        var flag = document.createElement('button');
        flag.type = 'button';
        flag.className = 'app-comment-flag app-comment-flag-overlay'
                + (comment.hasAudio ? ' comment-has-audio' : '');
        flag.setAttribute('data-app-comment-id', String(comment.id));
        flag.setAttribute('aria-label', 'Comment');
        flag._commentRange = range;
        document.body.appendChild(flag);
        positionTextCommentMarker(flag);
        logEvent('apply_comment', 'id=' + id + ' ok=1 start=' + start
                + ' end=' + end + ' quoteLen=' + quote.length
                + ' quote="' + shortLogText(quote) + '"'
                + ' highlights=' + document.querySelectorAll('.app-comment-highlight').length
                + ' flags=' + document.querySelectorAll('.app-comment-flag-overlay').length);
    }

    function escapeHtml(value) {
        return String(value == null ? '' : value)
            .replace(/&/g, '&amp;')
            .replace(/</g, '&lt;')
            .replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;')
            .replace(/'/g, '&#39;');
    }

    function renderInlineMarkdown(raw) {
        var text = escapeHtml(raw);
        var tokens = [];
        function stash(html) {
            tokens.push(html);
            return '\u0000' + (tokens.length - 1) + '\u0000';
        }
        text = text.replace(/`([^`\n]+)`/g, function (match, code) {
            return stash('<code>' + code + '</code>');
        });
        text = text.replace(/!\[([^\]]*)\]\([^)]*\)/g, function (match, alt) {
            return stash(alt);
        });
        text = text.replace(/\[([^\]]+)\]\(((?:https?:\/\/|mailto:|tel:)[^)\s]+)\)/gi,
                function (match, label, url) {
                    return stash('<a href="' + url + '">' + label + '</a>');
                });
        text = text.replace(/\*\*([^*\n]+)\*\*/g, '<strong>$1</strong>');
        text = text.replace(/__([^_\n]+)__/g, '<strong>$1</strong>');
        text = text.replace(/~~([^~\n]+)~~/g, '<del>$1</del>');
        text = text.replace(/(^|[^\w*])\*([^*\n]+)\*(?!\*)/g, '$1<em>$2</em>');
        text = text.replace(/(^|[^\w_])_([^_\n]+)_(?!_)/g, '$1<em>$2</em>');
        for (var i = tokens.length - 1; i >= 0; i--) {
            text = text.split('\u0000' + i + '\u0000').join(tokens[i]);
        }
        return text;
    }

    function renderSimpleMarkdown(raw) {
        var source = String(raw == null ? '' : raw).replace(/\r\n?/g, '\n');
        var lines = source.split('\n');
        var html = [];
        var i = 0;
        while (i < lines.length) {
            var line = lines[i];
            if (/^\s*```/.test(line)) {
                var code = [];
                i++;
                while (i < lines.length && !/^\s*```/.test(lines[i])) {
                    code.push(lines[i]);
                    i++;
                }
                if (i < lines.length) i++;
                html.push('<pre><code>' + escapeHtml(code.join('\n')) + '</code></pre>');
                continue;
            }
            if (line.trim() === '') {
                i++;
                continue;
            }
            var heading = line.match(/^\s*(#{1,6})\s+(.*)$/);
            if (heading) {
                var level = heading[1].length;
                html.push('<h' + level + '>' + renderInlineMarkdown(heading[2]) + '</h' + level + '>');
                i++;
                continue;
            }
            var unordered = line.match(/^\s*[-*+]\s+(.*)$/);
            var ordered = line.match(/^\s*\d+[.)]\s+(.*)$/);
            if (unordered || ordered) {
                var tag = unordered ? 'ul' : 'ol';
                var items = [];
                while (i < lines.length) {
                    var itemMatch = tag === 'ul'
                            ? lines[i].match(/^\s*[-*+]\s+(.*)$/)
                            : lines[i].match(/^\s*\d+[.)]\s+(.*)$/);
                    if (!itemMatch) break;
                    items.push('<li>' + renderInlineMarkdown(itemMatch[1]) + '</li>');
                    i++;
                }
                html.push('<' + tag + '>' + items.join('') + '</' + tag + '>');
                continue;
            }
            if (/^\s*>/.test(line)) {
                var quoted = [];
                while (i < lines.length && /^\s*>/.test(lines[i])) {
                    quoted.push(lines[i].replace(/^\s*>\s?/, ''));
                    i++;
                }
                html.push('<blockquote>' + renderInlineMarkdown(quoted.join('\n'))
                        .replace(/\n/g, '<br>') + '</blockquote>');
                continue;
            }
            var paragraph = [];
            while (i < lines.length && lines[i].trim() !== ''
                    && !/^\s*```/.test(lines[i])
                    && !/^\s*(#{1,6})\s+/.test(lines[i])
                    && !/^\s*[-*+]\s+/.test(lines[i])
                    && !/^\s*\d+[.)]\s+/.test(lines[i])
                    && !/^\s*>/.test(lines[i])) {
                paragraph.push(lines[i]);
                i++;
            }
            if (paragraph.length) {
                html.push('<p>' + renderInlineMarkdown(paragraph.join('\n'))
                        .replace(/\n/g, '<br>') + '</p>');
            }
        }
        return html.join('');
    }

    function findComment(comments, id) {
        for (var i = 0; i < comments.length; i++) {
            if (String(comments[i].id) === String(id)) return comments[i];
        }
        return null;
    }

    function showPopup(flag, comments, forceOpen) {
        var id = flag.getAttribute('data-app-comment-id');
        var comment = findComment(comments, id);
        if (!comment) return;
        var popup = document.getElementById('app-comment-popup');
        if (!forceOpen && popup && popup.style.display !== 'none'
                && popup.getAttribute('data-comment-id') === String(id)) {
            popup.style.display = 'none';
            stopCommentAudioPlayback();
            return;
        }
        if (!popup) {
            popup = document.createElement('div');
            popup.id = 'app-comment-popup';
            popup.className = 'app-comment-popup';
            popup.addEventListener('click', function (event) {
                event.stopPropagation();
                if (Date.now() < suppressPopupClickUntil) return;
                handlePopupTap(popup);
            });
            bindPopupGestures(popup);
            document.body.appendChild(popup);
        }
        popup.textContent = '';
        popup.__dismissing = false;
        popup.style.pointerEvents = '';
        popup.style.transition = 'none';
        popup.style.transform = 'translateX(0px)';
        popup.setAttribute('data-comment-id', String(id));
        var body = document.createElement('div');
        body.className = 'app-comment-popup-text';
        var bodyText = String(comment.comment || '');
        if (!bodyText) {
            body.style.fontStyle = 'italic';
            body.style.opacity = '0.75';
            body.textContent = String(comment.bookmark || 'Bookmark');
        } else {
            body.style.fontStyle = '';
            body.style.opacity = '1';
            body.innerHTML = renderSimpleMarkdown(bodyText);
        }
        popup.appendChild(body);
        if (comment.audios && comment.audios.length === 1) {
            var singleAudio = comment.audios[0];
            var waveformWrap = document.createElement('div');
            waveformWrap.className = 'app-comment-popup-waveform';
            waveformWrap.setAttribute('data-app-audio-id', String(singleAudio.id));
            var svgNS = 'http://www.w3.org/2000/svg';
            var svg = document.createElementNS(svgNS, 'svg');
            svg.setAttribute('viewBox', '0 0 100 28');
            svg.setAttribute('preserveAspectRatio', 'none');
            svg.setAttribute('aria-hidden', 'true');
            var rawSamples = String(singleAudio.waveform || '').split(',');
            var samples = [];
            for (var sampleIndex = 0; sampleIndex < rawSamples.length; sampleIndex++) {
                var parsed = parseFloat(rawSamples[sampleIndex]);
                if (!isNaN(parsed)) samples.push(Math.max(0.08, Math.min(1, parsed / 100)));
            }
            if (samples.length < 4) {
                var seed = String(singleAudio.id || 7);
                var seedValue = 0;
                for (var seedIndex = 0; seedIndex < seed.length; seedIndex++) {
                    seedValue = (seedValue * 31 + seed.charCodeAt(seedIndex)) | 0;
                }
                samples = [];
                for (var fallbackIndex = 0; fallbackIndex < 32; fallbackIndex++) {
                    var phase = fallbackIndex * 0.55 + Math.abs(seedValue % 31);
                    samples.push(0.28 + 0.44 * Math.abs(Math.sin(phase)));
                }
            }
            var barCount = 32;
            for (var barIndex = 0; barIndex < barCount; barIndex++) {
                var samplePos = (samples.length === 1) ? 0
                        : Math.floor(barIndex * (samples.length - 1) / (barCount - 1));
                var value = samples[samplePos] || 0.2;
                var height = Math.max(3, value * 24);
                var rect = document.createElementNS(svgNS, 'rect');
                rect.setAttribute('x', (barIndex * (100 / barCount) + 0.58).toFixed(2));
                rect.setAttribute('y', (14 - height / 2).toFixed(2));
                rect.setAttribute('width', '1.9');
                rect.setAttribute('height', height.toFixed(2));
                rect.setAttribute('rx', '0.9');
                rect.setAttribute('fill', 'currentColor');
                svg.appendChild(rect);
            }
            waveformWrap.appendChild(svg);
            waveformWrap.addEventListener('click', function (event) {
                event.preventDefault();
                event.stopPropagation();
                if (Date.now() < suppressPopupClickUntil) return;
                handleWaveformTap(comment.id, singleAudio.id, waveformWrap);
            });
            popup.appendChild(waveformWrap);
        }
        var footer = document.createElement('div');
        footer.className = 'app-comment-popup-footer';
        if (comment.date) {
            var date = document.createElement('div');
            date.className = 'app-comment-popup-date';
            date.textContent = String(comment.date);
            footer.appendChild(date);
        }
        var editLabel = comment.editLabel || 'Edit';
        var editButton = document.createElement('button');
        editButton.type = 'button';
        editButton.className = 'app-comment-popup-edit';
        editButton.setAttribute('aria-label', editLabel);
        editButton.title = editLabel;
        editButton.innerHTML = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" '
                + 'fill="none" stroke="currentColor" stroke-width="2" '
                + 'stroke-linecap="round" stroke-linejoin="round">'
                + '<path d="M21.174 6.812a1 1 0 0 0-3.986-3.987L3.842 16.174'
                + 'a2 2 0 0 0-.5.83l-1.321 4.352a.5.5 0 0 0 .623.622l4.353-1.32'
                + 'a2 2 0 0 0 .83-.497z"/><path d="m15 5 4 4"/></svg>';
        editButton.addEventListener('click', function (event) {
            event.preventDefault();
            event.stopPropagation();
            if (Date.now() < suppressPopupClickUntil) return;
            editCommentFromMarker(comment.id);
        });
        footer.appendChild(editButton);
        popup.appendChild(footer);
        popup.style.display = 'block';
        positionPopup(flag, popup);
    }

    function positionPopup(flag, popup) {
        var id = popup.getAttribute('data-comment-id') || '';
        var rect = flag.getBoundingClientRect();
        var width = Math.min(300, Math.max(180, window.innerWidth - 16));
        popup.style.width = width + 'px';
        var left = window.scrollX + rect.left;
        left = Math.max(8, Math.min(left, window.scrollX + window.innerWidth - width - 8));
        popup.style.left = left + 'px';
        popup.style.top = (window.scrollY + rect.bottom + 6) + 'px';
        logEvent('comment_popup', 'id=' + id
                + ' flagTop=' + Math.round(rect.top)
                + ' flagLeft=' + Math.round(rect.left)
                + ' popupTop=' + Math.round(window.scrollY + rect.bottom + 6)
                + ' scrollY=' + Math.round(window.scrollY)
                + ' innerH=' + window.innerHeight);
    }

    function findCommentFlag(id) {
        var flags = document.querySelectorAll('.app-comment-flag');
        for (var i = 0; i < flags.length; i++) {
            if (String(flags[i].getAttribute('data-app-comment-id')) === String(id)) {
                return flags[i];
            }
        }
        return null;
    }

    function settleOpenComment(id, token, scroll) {
        if (token !== activeOpenCommentToken) return;
        if (activeOpenCommentId != null && String(activeOpenCommentId) !== String(id)) return;
        var popup = document.getElementById('app-comment-popup');
        if (!popup || popup.style.display === 'none'
                || String(popup.getAttribute('data-comment-id')) !== String(id)) {
            activeOpenCommentToken++;
            activeOpenCommentId = null;
            return;
        }
        var flag = findCommentFlag(id);
        if (!flag) {
            logEvent('open_comment_settle', 'missing id=' + id);
            return;
        }
        var before = flag.getBoundingClientRect();
        if (scroll) {
            try {
                flag.scrollIntoView({ block: 'center', behavior: 'auto' });
            } catch (error) {
                flag.scrollIntoView();
            }
        }
        var after = flag.getBoundingClientRect();
        positionPopup(flag, popup);
        logEvent('open_comment_settle', 'id=' + id
                + ' scroll=' + (scroll ? '1' : '0')
                + ' topBefore=' + Math.round(before.top)
                + ' topAfter=' + Math.round(after.top)
                + ' scrollY=' + Math.round(window.scrollY)
                + ' popupTop=' + popup.style.top);
    }

    function scheduleOpenCommentSettle(id, token) {
        var delays = [0, 80, 180, 350, 650, 1000, 1500, 2200];
        for (var i = 0; i < delays.length; i++) {
            (function (delay) {
                setTimeout(function () {
                    if (token !== activeOpenCommentToken) return;
                    if (typeof requestAnimationFrame === 'function') {
                        requestAnimationFrame(function () {
                            settleOpenComment(id, token, true);
                        });
                    } else {
                        settleOpenComment(id, token, true);
                    }
                }, delay);
            })(delays[i]);
        }
    }

    document.addEventListener('load', function (event) {
        try {
            if (!event || !event.target || !event.target.tagName) return;
            var tag = String(event.target.tagName).toUpperCase();
            if (tag !== 'IMG' && tag !== 'IMAGE') return;
            var popup = document.getElementById('app-comment-popup');
            if (!popup || popup.style.display === 'none') return;
            var id = popup.getAttribute('data-comment-id');
            if (!id) return;
            if (activeOpenCommentId != null
                    && String(activeOpenCommentId) === String(id)) {
                settleOpenComment(id, activeOpenCommentToken, true);
            } else {
                var flag = findCommentFlag(id);
                if (flag) positionPopup(flag, popup);
            }
        } catch (error) {
            // Diagnostics/realignment must never break the page.
        }
    }, true);

    var suppressPopupClickUntil = 0;
    var activeOpenCommentId = null;
    var activeOpenCommentToken = 0;
    function handleWaveformTap(commentId, audioId, waveformElement) {
        var bridge = window.PreviewComments;
        if (bridge && bridge.playAudio) {
            try {
                bridge.playAudio(String(audioId));
            } catch (error) {
                // Native audio playback is unavailable.
            }
        }
    }

    function stopCommentAudioPlayback() {
        var bridge = window.PreviewComments;
        if (bridge && bridge.stopAudio) {
            try {
                bridge.stopAudio();
            } catch (error) {
                // Native audio playback is unavailable.
            }
        }
    }

    window.__appAudioState = function (id, playing) {
        var buttons = document.querySelectorAll('.app-comment-popup-audio');
        for (var i = 0; i < buttons.length; i++) {
            if (String(buttons[i].getAttribute('data-app-audio-id')) === String(id)
                    && typeof buttons[i].__updateAudioLabel === 'function') {
                buttons[i].__updateAudioLabel(!!playing);
            }
        }
        var waveforms = document.querySelectorAll('.app-comment-popup-waveform');
        for (var j = 0; j < waveforms.length; j++) {
            if (String(waveforms[j].getAttribute('data-app-audio-id')) === String(id)) {
                if (playing) waveforms[j].classList.add('playing');
                else waveforms[j].classList.remove('playing');
            }
        }
    };

    function editCommentFromMarker(commentId) {
        var popup = document.getElementById('app-comment-popup');
        if (popup) popup.style.display = 'none';
        var bridge = window.PreviewComments;
        if (bridge && bridge.edit) {
            try {
                bridge.edit(String(commentId));
            } catch (error) {
                // Native editor is unavailable.
            }
        }
    }

    function deleteCommentFromMarker(commentId) {
        var popup = document.getElementById('app-comment-popup');
        if (popup) popup.style.display = 'none';
        var bridge = window.PreviewComments;
        if (bridge && bridge.deleteComment) {
            try {
                bridge.deleteComment(String(commentId));
            } catch (error) {
                // Native delete confirmation is unavailable.
            }
        }
    }

    function handlePopupTap(popup) {
        // Editing is handled by the explicit expand button in the popup footer.
    }

    function currentPopupTranslateX(popup) {
        try {
            var transform = window.getComputedStyle(popup).transform;
            if (transform && transform !== 'none') {
                var match = transform.match(/matrix\(([^)]+)\)/);
                if (match) {
                    var parts = match[1].split(',');
                    if (parts.length >= 6) return parseFloat(parts[4]) || 0;
                }
            }
        } catch (error) {
            // Ignore computed style failures.
        }
        return 0;
    }

    function restorePopupPosition(popup) {
        popup.style.transition = 'transform 180ms cubic-bezier(0.2,0.7,0.2,1)';
        popup.style.transform = 'translateX(0px)';
        setTimeout(function () {
            if (popup && !popup.__dismissing && popup.style.display !== 'none') {
                popup.style.transition = '';
            }
        }, 210);
    }

    function bindPopupGestures(popup) {
        var startX = 0;
        var startY = 0;
        var startTime = 0;
        var startOffset = 0;
        var tracking = false;
        popup.addEventListener('touchstart', function (event) {
            if (popup.__dismissing) return;
            popup.__touchWaveform = null;
            if (event.target && event.target.closest
                    && event.target.closest('.app-comment-popup-audio, '
                    + '.app-comment-popup-edit, a')) {
                tracking = false;
                return;
            }
            if (!event.touches || event.touches.length !== 1) {
                tracking = false;
                return;
            }
            if (event.target && event.target.closest) {
                popup.__touchWaveform = event.target.closest('.app-comment-popup-waveform');
            }
            var touch = event.touches[0];
            startX = touch.clientX;
            startY = touch.clientY;
            startTime = Date.now();
            startOffset = currentPopupTranslateX(popup);
            popup.style.transition = 'none';
            tracking = true;
            if (event.cancelable) event.preventDefault();
        }, { passive: false });
        popup.addEventListener('touchmove', function (event) {
            if (!tracking || popup.__dismissing) return;
            if (event.cancelable) event.preventDefault();
            var touch = event.touches && event.touches[0];
            if (!touch) return;
            var dx = touch.clientX - startX;
            popup.style.transform = 'translateX(' + (startOffset + dx) + 'px)';
        }, { passive: false });
        popup.addEventListener('touchend', function (event) {
            if (!tracking) return;
            tracking = false;
            if (event.cancelable) event.preventDefault();
            var touch = event.changedTouches && event.changedTouches[0];
            if (!touch) return;
            var dx = touch.clientX - startX;
            var dy = touch.clientY - startY;
            var distance = Math.sqrt(dx * dx + dy * dy);
            var duration = Date.now() - startTime;
            var commentId = popup.getAttribute('data-comment-id');
            if (!commentId) return;
            var threshold = Math.max(56, popup.offsetWidth * 0.35);
            if (Math.abs(dx) >= threshold) {
                popup.__touchWaveform = null;
                var direction = dx >= 0 ? 1 : -1;
                var target = direction * (window.innerWidth + popup.offsetWidth + 80);
                popup.__dismissing = true;
                popup.style.pointerEvents = 'none';
                popup.style.transition = 'transform 220ms cubic-bezier(0.4,0,1,1)';
                popup.style.transform = 'translateX(' + target + 'px)';
                suppressPopupClickUntil = Date.now() + 700;
                setTimeout(function () {
                    deleteCommentFromMarker(commentId);
                }, 230);
            } else if (distance < 14 && duration <= 800) {
                restorePopupPosition(popup);
                suppressPopupClickUntil = Date.now() + 500;
                var waveformTarget = popup.__touchWaveform;
                popup.__touchWaveform = null;
                if (waveformTarget) {
                    handleWaveformTap(commentId,
                            waveformTarget.getAttribute('data-app-audio-id'),
                            waveformTarget);
                } else {
                    handlePopupTap(popup);
                }
            } else {
                popup.__touchWaveform = null;
                restorePopupPosition(popup);
            }
        }, { passive: false });
        popup.addEventListener('touchcancel', function () {
            popup.__touchWaveform = null;
            if (!tracking) return;
            tracking = false;
            if (!popup.__dismissing) restorePopupPosition(popup);
        }, { passive: true });
    }

    var longPressTimer = null;
    var longPressStartX = 0;
    var longPressStartY = 0;
    var longPressCandidate = null;
    var suppressClickUntil = 0;

    function cancelLongPress() {
        if (longPressTimer) {
            clearTimeout(longPressTimer);
            longPressTimer = null;
        }
        longPressCandidate = null;
    }

    function pointCandidateFromTarget(target) {
        if (!target || !target.closest) return null;
        if (target.closest('.app-comment-flag') || target.closest('#app-comment-popup')) {
            return null;
        }
        if (target.closest('.ocr-text-layer')) return null;
        var selection = window.getSelection ? window.getSelection() : null;
        if (selection && !selection.isCollapsed) return null;
        if (window.PreviewComments && typeof window.PreviewComments.addImage === 'function'
                && document.body && document.body.classList
                && document.body.classList.contains('mode-image')) {
            var imageFrame = target.closest('.image-frame')
                    || target.closest('.image-stage');
            if (imageFrame) {
                var image = imageFrame.querySelector('img');
                if (image) return { type: 'image', host: imageFrame, image: image };
            }
        }
        if (window.PreviewComments && typeof window.PreviewComments.addComic === 'function'
                && document.body && document.body.classList
                && document.body.classList.contains('mode-comic')) {
            var pageWrap = target.closest('.comic-page-wrap');
            var comicImage = target.closest('.comic-page');
            if (pageWrap && comicImage) {
                return { type: 'comic', host: pageWrap, image: comicImage,
                    page: pageWrap.getAttribute('data-page') || '' };
            }
        }
        return null;
    }

    function fireLongPress() {
        longPressTimer = null;
        var candidate = longPressCandidate;
        longPressCandidate = null;
        if (!candidate) return;
        var image = candidate.image;
        var rect = image.getBoundingClientRect();
        if (!(rect.width > 0) || !(rect.height > 0)) return;
        var x = (longPressStartX - rect.left) / rect.width;
        var y = (longPressStartY - rect.top) / rect.height;
        if (x < 0 || x > 1 || y < 0 || y > 1) return;
        var selection = window.getSelection ? window.getSelection() : null;
        if (selection && !selection.isCollapsed) return;
        suppressClickUntil = Date.now() + 700;
        try {
            if (candidate.type === 'image'
                    && window.PreviewComments
                    && typeof window.PreviewComments.addImage === 'function') {
                window.PreviewComments.addImage(String(x), String(y));
            } else if (candidate.type === 'comic'
                    && window.PreviewComments
                    && typeof window.PreviewComments.addComic === 'function') {
                window.PreviewComments.addComic(String(candidate.page || ''),
                        String(x), String(y));
            }
        } catch (error) {
            // Native comment editor is unavailable.
        }
    }

    function installLongPressHandler() {
        if (window.__appCommentLongPressInstalled) return;
        window.__appCommentLongPressInstalled = true;
        document.addEventListener('touchstart', function (event) {
            cancelLongPress();
            if (!event.touches || event.touches.length !== 1) return;
            var candidate = pointCandidateFromTarget(event.target);
            if (!candidate) return;
            var touch = event.touches[0];
            longPressCandidate = candidate;
            longPressStartX = touch.clientX;
            longPressStartY = touch.clientY;
            longPressTimer = setTimeout(fireLongPress, 520);
        }, { passive: true });
        document.addEventListener('touchmove', function (event) {
            if (!longPressTimer) return;
            if (!event.touches || event.touches.length !== 1) {
                cancelLongPress();
                return;
            }
            var touch = event.touches[0];
            if (Math.abs(touch.clientX - longPressStartX) > 10
                    || Math.abs(touch.clientY - longPressStartY) > 10) {
                cancelLongPress();
            }
        }, { passive: true });
        document.addEventListener('touchend', function (event) {
            if (longPressTimer) cancelLongPress();
            if (Date.now() < suppressClickUntil && event.cancelable) {
                event.preventDefault();
            }
        }, { passive: false });
        document.addEventListener('touchcancel', function () {
            cancelLongPress();
        }, { passive: true });
        document.addEventListener('contextmenu', function (event) {
            if (pointCandidateFromTarget(event.target)) event.preventDefault();
        }, false);
    }

    function installClickHandler() {
        if (window.__appCommentClickInstalled) return;
        window.__appCommentClickInstalled = true;
        installLongPressHandler();
        document.addEventListener('click', function (event) {
            var target = event.target;
            if (Date.now() < suppressClickUntil) {
                event.preventDefault();
                event.stopPropagation();
                return;
            }
            var flag = null;
            if (target && target.closest) {
                flag = target.closest('.app-comment-flag');
            }
            if (flag) {
                event.preventDefault();
                event.stopPropagation();
                var flagId = flag.getAttribute('data-app-comment-id');
                if (flagId) editCommentFromMarker(flagId);
                return;
            }
            var popup = document.getElementById('app-comment-popup');
            var popupWasOpen = !!(popup && popup.style.display === 'block');
            if (popup && (!target || !popup.contains(target))) {
                popup.style.display = 'none';
                if (popupWasOpen) stopCommentAudioPlayback();
            }
        });
    }

    function applyPendingPdfAspect(wrap) {
        var image = pdfWrapImage(wrap);
        if (image && image.__pdfPendingAspect) {
            image.style.aspectRatio = image.__pdfPendingAspect;
            image.__pdfPendingAspect = null;
        }
    }

    function layoutPdfTextLayerWrap(wrap) {
        layoutPdfTextLayers([wrap]);
    }

    function layoutPdfTextLayers(wraps) {
        var layoutStarted = nowMs();
        var layoutInputCount = wraps ? (wraps.length || 1) : 0;
        try {
        if (!wraps) wraps = getPdfWraps();
        else if (wraps.nodeType === 1) wraps = [wraps];
        if (!wraps || !wraps.length) return;
        if (hasActivePdfSelection()) {
            for (var q = 0; q < wraps.length; q++) queuePdfWrapLayout(wraps[q]);
            return;
        }
        var unique = [];
        for (var i = 0; i < wraps.length; i++) {
            var candidate = wraps[i];
            if (!candidate || candidate.__pdfLayoutSeen) continue;
            candidate.__pdfLayoutSeen = true;
            unique.push(candidate);
        }
        for (var a = 0; a < unique.length; a++) applyPendingPdfAspect(unique[a]);
        var states = [];
        for (var u = 0; u < unique.length; u++) {
            var wrap = unique[u];
            wrap.__pdfLayoutSeen = false;
            var image = pdfWrapImage(wrap);
            var layer = wrap.querySelector('.pdf-text-layer');
            if (!image || !layer) {
                wrap.__pdfNeedsLayout = false;
                continue;
            }
            var pageWidth = parseFloat(layer.getAttribute('data-page-width')) || 0;
            var pageHeight = parseFloat(layer.getAttribute('data-page-height')) || 0;
            if (!(pageWidth > 0) || !(pageHeight > 0)) {
                wrap.__pdfNeedsLayout = false;
                continue;
            }
            var rect = image.getBoundingClientRect();
            if (!(rect.width > 0) || !(rect.height > 0)) {
                wrap.__pdfNeedsLayout = true;
                continue;
            }
            states.push({
                wrap: wrap,
                layer: layer,
                rectWidth: rect.width,
                rectHeight: rect.height,
                pageWidth: pageWidth,
                pageHeight: pageHeight,
                scaleX: rect.width / pageWidth,
                scaleY: rect.height / pageHeight
            });
        }
        var measure = [];
        for (var s = 0; s < states.length; s++) {
            var state = states[s];
            var lines = state.layer.querySelectorAll('.pdf-text-line');
            var avgScale = (state.scaleX + state.scaleY) / 2;
            for (var j = 0; j < lines.length; j++) {
                var line = lines[j];
                var logicalX = parseFloat(line.getAttribute('data-x')) || 0;
                var logicalY = parseFloat(line.getAttribute('data-y')) || 0;
                var logicalSize = parseFloat(line.getAttribute('data-size')) || 0;
                var targetWidth = parseFloat(line.getAttribute('data-width')) || 0;
                var angle = parseFloat(line.getAttribute('data-angle')) || 0;
                var left = (logicalX * state.scaleX) + 'px';
                var top = (logicalY * state.scaleY) + 'px';
                var font = (logicalSize * avgScale * 0.84) + 'px';
                var transform = Math.abs(angle) > 0.01
                        ? ('rotate(' + angle + 'deg)') : '';
                var layoutKey = [left, top, font, transform, state.rectWidth,
                    state.rectHeight, targetWidth, state.pageWidth,
                    state.pageHeight].join('|');
                if (line.__pdfLayoutKey === layoutKey) continue;
                line.style.left = left;
                line.style.top = top;
                line.style.fontSize = font;
                line.style.letterSpacing = '0px';
                line.style.transform = transform;
                var length = String(line.textContent || '').length;
                if (length > 1 && targetWidth > 0) {
                    measure.push({
                        line: line,
                        length: length,
                        targetWidth: targetWidth,
                        scaleX: state.scaleX,
                        layoutKey: layoutKey
                    });
                } else {
                    line.__pdfLayoutKey = layoutKey;
                }
            }
        }
        var spacings = [];
        for (var m = 0; m < measure.length; m++) {
            var item = measure[m];
            var naturalWidth = item.line.scrollWidth || 0;
            var fittedWidth = item.targetWidth * item.scaleX;
            var spacing = 0;
            if (naturalWidth > 0 && fittedWidth > 0 && item.length > 1) {
                spacing = (fittedWidth - naturalWidth) / (item.length - 1);
                if (spacing > 12) spacing = 12;
                if (spacing < -4) spacing = -4;
            }
            spacings.push({ line: item.line, spacing: spacing, layoutKey: item.layoutKey });
        }
        for (var p = 0; p < spacings.length; p++) {
            spacings[p].line.style.letterSpacing = spacings[p].spacing + 'px';
            spacings[p].line.__pdfLayoutKey = spacings[p].layoutKey;
        }
        for (var t = 0; t < states.length; t++) {
            states[t].wrap.__pdfNeedsLayout = false;
        }
        } finally {
            var layoutElapsed = nowMs() - layoutStarted;
            if (layoutElapsed >= 10) {
                logEvent('layout_slow', 'ms=' + layoutElapsed.toFixed(1)
                        + ' wraps=' + layoutInputCount);
            }
        }
    }

    function closestPdfLayer(node) {
        var element = node && node.nodeType === 1 ? node
                : (node && node.parentElement ? node.parentElement : null);
        return element && element.closest ? element.closest('.pdf-text-layer') : null;
    }

    function pdfLines(layer) {
        var result = [];
        if (!layer) return result;
        var nodes = layer.querySelectorAll('.pdf-text-line');
        for (var i = 0; i < nodes.length; i++) result.push(nodes[i]);
        return result;
    }

    function findLineIndex(lines, node) {
        var element = node && node.nodeType === 1 ? node
                : (node && node.parentElement ? node.parentElement : null);
        var line = element && element.closest
                ? element.closest('.pdf-text-line, .ocr-text-line') : null;
        if (!line) return -1;
        for (var i = 0; i < lines.length; i++) {
            if (lines[i] === line) return i;
        }
        return -1;
    }

    function offsetInsideLine(line, node, offset) {
        try {
            var range = document.createRange();
            range.selectNodeContents(line);
            range.setEnd(node, offset);
            return String(range.toString() || '').length;
        } catch (error) {
            return 0;
        }
    }

    function capturePdfSelection(layer, range) {
        var wrap = layer.closest ? layer.closest('.pdf-page-wrap') : null;
        var page = wrap ? parseInt(wrap.getAttribute('data-page'), 10) || 0 : 0;
        var lines = pdfLines(layer);
        var starts = [];
        var text = '';
        for (var i = 0; i < lines.length; i++) {
            starts.push(text.length);
            text += String(lines[i].textContent || '');
            if (i < lines.length - 1) text += '\n';
        }
        var quote = '';
        var occurrence = 0;
        var startLine = findLineIndex(lines, range.startContainer);
        var endLine = findLineIndex(lines, range.endContainer);
        if (startLine >= 0) {
            var startLocal = offsetInsideLine(lines[startLine],
                    range.startContainer, range.startOffset);
            var endLocal;
            if (endLine >= 0) {
                endLocal = offsetInsideLine(lines[endLine],
                        range.endContainer, range.endOffset);
            } else {
                endLine = lines.length - 1;
                endLocal = String(lines[endLine].textContent || '').length;
            }
            var startGlobal = starts[startLine] + startLocal;
            var endGlobal = starts[endLine] + endLocal;
            if (endGlobal > startGlobal) {
                quote = text.slice(startGlobal, endGlobal).trim();
                if (quote) {
                    var idx = text.indexOf(quote, 0);
                    while (idx >= 0 && idx < startGlobal) {
                        occurrence++;
                        idx = text.indexOf(quote, idx + Math.max(1, quote.length));
                    }
                }
            }
        }
        if (!quote) {
            quote = String(range.toString() || '').trim();
        }
        if (!quote) return null;
        var x = 0;
        var y = 0;
        var image = wrap ? wrap.querySelector('img.pdf-page') : null;
        var imageRect = image ? image.getBoundingClientRect()
                : (layer.getBoundingClientRect ? layer.getBoundingClientRect() : null);
        if (imageRect && imageRect.width > 0 && imageRect.height > 0) {
            var rects = range.getClientRects ? range.getClientRects() : [];
            var chosen = null;
            for (var r = rects.length - 1; r >= 0; r--) {
                if (rects[r].width > 0 && rects[r].height > 0) {
                    chosen = rects[r];
                    break;
                }
            }
            if (!chosen && range.getBoundingClientRect) {
                chosen = range.getBoundingClientRect();
            }
            if (chosen) {
                x = (chosen.right - imageRect.left) / imageRect.width;
                y = (chosen.top - imageRect.top) / imageRect.height;
                if (!isFinite(x)) x = 0;
                if (!isFinite(y)) y = 0;
                x = Math.max(0, Math.min(1, x));
                y = Math.max(0, Math.min(1, y));
            }
        }
        return { quote: quote, occurrence: occurrence, page: page, x: x, y: y, pdf: true };
    }

    function unwrapPdfHighlights(root, affectedWraps) {
        var spans = root.querySelectorAll('.pdf-text-highlight');
        for (var i = spans.length - 1; i >= 0; i--) {
            var span = spans[i];
            var parent = span.parentNode;
            if (!parent) continue;
            if (affectedWraps && span.closest) {
                var affectedWrap = span.closest('.pdf-page-wrap');
                if (affectedWrap) affectedWraps.push(affectedWrap);
            }
            parent.replaceChild(document.createTextNode(span.textContent || ''), span);
        }
        var lines = root.querySelectorAll('.pdf-text-line');
        for (var j = 0; j < lines.length; j++) {
            try {
                lines[j].normalize();
            } catch (error) {
                // Ignore normalization failures.
            }
        }
    }

    function wrapPdfLineRange(line, from, to, id) {
        if (to <= from) return;
        var walker = document.createTreeWalker(line, NodeFilter.SHOW_TEXT, null, false);
        var nodes = [];
        var node;
        while ((node = walker.nextNode())) nodes.push(node);
        var position = 0;
        for (var i = 0; i < nodes.length; i++) {
            var current = nodes[i];
            var length = (current.nodeValue || '').length;
            var localFrom = Math.max(from, position);
            var localTo = Math.min(to, position + length);
            if (localFrom < localTo) {
                var target = current;
                var start = localFrom - position;
                var end = localTo - position;
                if (end < (target.nodeValue || '').length) {
                    target.splitText(end);
                }
                if (start > 0) {
                    target = target.splitText(start);
                }
                var span = document.createElement('span');
                span.className = 'pdf-text-highlight';
                span.setAttribute('data-app-comment-id', String(id));
                if (target.parentNode) {
                    target.parentNode.insertBefore(span, target);
                    span.appendChild(target);
                }
            }
            position += length;
        }
    }

    function applyPdfTextComment(wrap, comment) {
        var layer = wrap ? wrap.querySelector('.pdf-text-layer') : null;
        var quote = String(comment.quote == null ? '' : comment.quote);
        if (!layer || !quote) {
            logEvent('apply_pdf_text_comment', 'id=' + String(comment.id)
                    + ' ok=0 reason=' + (!layer ? 'no_layer' : 'empty_quote'));
            return;
        }
        var lines = pdfLines(layer);
        var starts = [];
        var text = '';
        for (var i = 0; i < lines.length; i++) {
            starts.push(text.length);
            text += String(lines[i].textContent || '');
            if (i < lines.length - 1) text += '\n';
        }
        var index = findAnchoredOccurrence(text, quote,
                Number(comment.occurrence) || 0,
                comment.anchorBefore, comment.anchorAfter,
                Number(comment.anchorRatio) || 0);
        if (index < 0) {
            logEvent('apply_pdf_text_comment', 'id=' + String(comment.id)
                    + ' ok=0 reason=not_found quoteLen=' + quote.length
                    + ' quote="' + shortLogText(quote) + '" page='
                    + String(comment.anchorPage) + ' layerTextLen=' + text.length
                    + ' lines=' + lines.length);
            return;
        }
        logEvent('apply_pdf_text_comment', 'id=' + String(comment.id)
                + ' ok=1 page=' + String(comment.anchorPage) + ' index=' + index
                + ' quoteLen=' + quote.length + ' quote="' + shortLogText(quote) + '"');
        var end = index + quote.length;
        for (var li = 0; li < lines.length; li++) {
            var lineStart = starts[li];
            var lineEnd = lineStart + String(lines[li].textContent || '').length;
            var a = Math.max(index, lineStart);
            var b = Math.min(end, lineEnd);
            if (a < b) {
                wrapPdfLineRange(lines[li], a - lineStart, b - lineStart,
                        String(comment.id));
            }
        }
    }

    function closestOcrLayer(node) {
        var element = node && node.nodeType === 1 ? node
                : (node && node.parentElement ? node.parentElement : null);
        return element && element.closest ? element.closest('.ocr-text-layer') : null;
    }

    function ocrHostForLayer(layer) {
        if (!layer || !layer.closest) return null;
        return layer.closest('.comic-page-wrap, .image-frame, .image-stage');
    }

    function ocrHostPage(host) {
        if (host && host.classList && host.classList.contains('comic-page-wrap')) {
            return parseInt(host.getAttribute('data-page'), 10) || 1;
        }
        return 1;
    }

    function ocrLines(layer) {
        var result = [];
        if (!layer) return result;
        var nodes = layer.querySelectorAll('.ocr-text-line');
        for (var i = 0; i < nodes.length; i++) result.push(nodes[i]);
        return result;
    }

    function captureOcrSelection(layer, range) {
        var host = ocrHostForLayer(layer);
        if (!host) return null;
        var page = ocrHostPage(host);
        var lines = ocrLines(layer);
        var starts = [];
        var text = '';
        for (var i = 0; i < lines.length; i++) {
            starts.push(text.length);
            text += String(lines[i].textContent || '');
            if (i < lines.length - 1) text += '\n';
        }
        var quote = '';
        var occurrence = 0;
        var startLine = findLineIndex(lines, range.startContainer);
        var endLine = findLineIndex(lines, range.endContainer);
        if (startLine >= 0) {
            var startLocal = offsetInsideLine(lines[startLine],
                    range.startContainer, range.startOffset);
            var endLocal;
            if (endLine >= 0) {
                endLocal = offsetInsideLine(lines[endLine],
                        range.endContainer, range.endOffset);
            } else {
                endLine = lines.length - 1;
                endLocal = String(lines[endLine].textContent || '').length;
            }
            var startGlobal = starts[startLine] + startLocal;
            var endGlobal = starts[endLine] + endLocal;
            if (endGlobal > startGlobal) {
                quote = text.slice(startGlobal, endGlobal).trim();
                if (quote) {
                    var idx = text.indexOf(quote, 0);
                    while (idx >= 0 && idx < startGlobal) {
                        occurrence++;
                        idx = text.indexOf(quote, idx + Math.max(1, quote.length));
                    }
                }
            }
        }
        if (!quote) quote = String(range.toString() || '').trim();
        if (!quote) return null;
        var x = 0;
        var y = 0;
        var image = host.querySelector ? host.querySelector('img') : null;
        var imageRect = image ? image.getBoundingClientRect()
                : (host.getBoundingClientRect ? host.getBoundingClientRect() : null);
        if (imageRect && imageRect.width > 0 && imageRect.height > 0) {
            var rects = range.getClientRects ? range.getClientRects() : [];
            var chosen = null;
            for (var r = rects.length - 1; r >= 0; r--) {
                if (rects[r].width > 0 && rects[r].height > 0) {
                    chosen = rects[r];
                    break;
                }
            }
            if (!chosen && range.getBoundingClientRect) {
                chosen = range.getBoundingClientRect();
            }
            if (chosen) {
                x = (chosen.right - imageRect.left) / imageRect.width;
                y = (chosen.top - imageRect.top) / imageRect.height;
                if (!isFinite(x)) x = 0;
                if (!isFinite(y)) y = 0;
                x = Math.max(0, Math.min(1, x));
                y = Math.max(0, Math.min(1, y));
            }
        }
        return { quote: quote, occurrence: occurrence, page: page, x: x, y: y, ocr: true };
    }

    function unwrapOcrHighlights(layer) {
        if (!layer) return;
        var spans = layer.querySelectorAll('.pdf-text-highlight');
        for (var i = spans.length - 1; i >= 0; i--) {
            var span = spans[i];
            var parent = span.parentNode;
            if (!parent) continue;
            parent.replaceChild(document.createTextNode(span.textContent || ''), span);
        }
        var lines = layer.querySelectorAll('.ocr-text-line');
        for (var j = 0; j < lines.length; j++) {
            try {
                lines[j].normalize();
            } catch (error) {
                // Ignore normalization failures.
            }
        }
    }

    function applyOcrTextComment(layer, comment) {
        var quote = String(comment && comment.quote != null ? comment.quote : '');
        if (!layer || !quote) return;
        var lines = ocrLines(layer);
        var starts = [];
        var text = '';
        for (var i = 0; i < lines.length; i++) {
            starts.push(text.length);
            text += String(lines[i].textContent || '');
            if (i < lines.length - 1) text += '\n';
        }
        var index = findAnchoredOccurrence(text, quote,
                Number(comment.occurrence) || 0,
                comment.anchorBefore, comment.anchorAfter,
                Number(comment.anchorRatio) || 0);
        if (index < 0) return;
        var end = index + quote.length;
        for (var li = 0; li < lines.length; li++) {
            var lineStart = starts[li];
            var lineEnd = lineStart + String(lines[li].textContent || '').length;
            var a = Math.max(index, lineStart);
            var b = Math.min(end, lineEnd);
            if (a < b) {
                wrapPdfLineRange(lines[li], a - lineStart, b - lineStart,
                        String(comment.id));
            }
        }
    }

    function applyOcrCommentsToHost(host) {
        if (!host) return;
        var layer = host.querySelector('.ocr-text-layer');
        if (!layer) return;
        unwrapOcrHighlights(layer);
        var comments = window.__appComments || [];
        var page = ocrHostPage(host);
        for (var i = 0; i < comments.length; i++) {
            var comment = comments[i];
            if (!comment || (parseInt(comment.anchorPage, 10) || 0) !== page) continue;
            applyOcrTextComment(layer, comment);
        }
    }

    function layoutOcrHost(host) {
        if (!host) return;
        var image = host.querySelector('img');
        var layer = host.querySelector('.ocr-text-layer');
        if (!image || !layer) return;
        var rect = image.getBoundingClientRect();
        if (!(rect.width > 0) || !(rect.height > 0)) {
            host.__ocrNeedsLayout = true;
            return;
        }
        var lines = layer.querySelectorAll('.ocr-text-line');
        for (var i = 0; i < lines.length; i++) {
            var line = lines[i];
            var nx = parseFloat(line.getAttribute('data-x')) || 0;
            var ny = parseFloat(line.getAttribute('data-y')) || 0;
            var nw = parseFloat(line.getAttribute('data-w')) || 0;
            var nh = parseFloat(line.getAttribute('data-h')) || 0;
            var angle = parseFloat(line.getAttribute('data-angle')) || 0;
            var left = (nx * rect.width) + 'px';
            var top = (ny * rect.height) + 'px';
            var targetWidth = Math.max(1, nw * rect.width);
            var targetHeight = Math.max(1, nh * rect.height);
            var font = Math.max(4, targetHeight * 0.82) + 'px';
            var transform = Math.abs(angle) > 0.5
                    ? ('rotate(' + angle + 'deg)') : '';
            var key = [left, top, font, transform, rect.width, rect.height,
                targetWidth].join('|');
            if (line.__ocrLayoutKey === key) continue;
            line.style.left = left;
            line.style.top = top;
            line.style.fontSize = font;
            line.style.transform = transform;
            line.style.letterSpacing = '0px';
            var length = String(line.textContent || '').length;
            if (length > 1 && targetWidth > 0) {
                var naturalWidth = line.scrollWidth || 0;
                var spacing = naturalWidth > 0
                        ? (targetWidth - naturalWidth) / (length - 1) : 0;
                if (spacing > 12) spacing = 12;
                if (spacing < -4) spacing = -4;
                line.style.letterSpacing = spacing + 'px';
            }
            line.__ocrLayoutKey = key;
        }
        host.__ocrNeedsLayout = false;
    }

    var ocrLayoutScheduled = false;

    function layoutAllOcrHosts() {
        var hosts = document.querySelectorAll('.comic-page-wrap, .image-frame');
        for (var i = 0; i < hosts.length; i++) {
            if (hosts[i].querySelector('.ocr-text-layer')) layoutOcrHost(hosts[i]);
        }
    }

    function scheduleOcrLayout() {
        if (ocrLayoutScheduled) return;
        ocrLayoutScheduled = true;
        var raf = window.requestAnimationFrame
                ? window.requestAnimationFrame.bind(window)
                : function (callback) { return setTimeout(callback, 50); };
        raf(function () {
            ocrLayoutScheduled = false;
            layoutAllOcrHosts();
        });
    }

    window.__appApplyOcrLayer = function (json) {
        installStyle();
        var data;
        try {
            data = JSON.parse(json || '{}');
        } catch (error) {
            return false;
        }
        var kind = String(data.kind || '');
        var page = parseInt(data.page, 10) || 1;
        var lines = data.lines || [];
        var host;
        if (kind === 'comic') {
            host = document.querySelector('.comic-page-wrap[data-page="'
                    + String(page) + '"]');
        } else if (kind === 'image') {
            host = document.querySelector('.image-frame')
                    || document.querySelector('.image-stage');
        }
        if (!host) return false;
        var old = host.querySelector('.ocr-text-layer');
        if (old && old.parentNode) old.parentNode.removeChild(old);
        var layer = document.createElement('div');
        layer.className = 'ocr-text-layer';
        layer.setAttribute('data-ocr-page', String(page));
        for (var i = 0; i < lines.length; i++) {
            var line = lines[i];
            if (!line || !line.text) continue;
            var element = document.createElement('div');
            element.className = 'ocr-text-line';
            element.textContent = String(line.text);
            element.setAttribute('data-x', String(Number(line.x) || 0));
            element.setAttribute('data-y', String(Number(line.y) || 0));
            element.setAttribute('data-w', String(Number(line.w) || 0));
            element.setAttribute('data-h', String(Number(line.h) || 0));
            element.setAttribute('data-angle', String(Number(line.angle) || 0));
            layer.appendChild(element);
        }
        host.appendChild(layer);
        applyOcrCommentsToHost(host);
        layoutOcrHost(host);
        scheduleOcrLayout();
        setTimeout(function () { if (host.isConnected !== false) layoutOcrHost(host); }, 180);
        logEvent('apply_ocr_layer', 'kind=' + kind + ' page=' + page
                + ' lines=' + lines.length);
        return true;
    };

    window.__appClearOcrLayers = function () {
        var layers = document.querySelectorAll('.ocr-text-layer');
        for (var i = layers.length - 1; i >= 0; i--) {
            if (layers[i].parentNode) layers[i].parentNode.removeChild(layers[i]);
        }
        return layers.length;
    };

    window.__appApplyComments = function (json) {
        var comments = [];
        try {
            comments = JSON.parse(json || '[]');
        } catch (error) {
            comments = [];
        }
        installStyle();
        installClickHandler();
        window.__appComments = comments;
        var root = contentRoot();
        logEvent('apply_comments', 'count=' + comments.length
                + ' root=' + (root && root.id ? root.id : 'body')
                + ' domTextLen=' + String(root && root.textContent || '').length);
        for (var ci = 0; ci < comments.length; ci++) {
            var ciComment = comments[ci] || {};
            logEvent('apply_comment_input', 'i=' + ci
                    + ' id=' + String(ciComment.id)
                    + ' quoteLen=' + String(ciComment.quote || '').length
                    + ' quote="' + shortLogText(ciComment.quote) + '"'
                    + ' occurrence=' + (Number(ciComment.occurrence) || 0)
                    + ' beforeLen=' + String(ciComment.anchorBefore || '').length
                    + ' afterLen=' + String(ciComment.anchorAfter || '').length
                    + ' ratio=' + (Number(ciComment.anchorRatio) || 0));
        }
        cleanup(root);
        for (var i = 0; i < comments.length; i++) {
            applyOne(root, comments[i]);
        }
        layoutTextCommentMarkers();
        logEvent('apply_comments_done', 'count=' + comments.length
                + ' highlights=' + document.querySelectorAll('.app-comment-highlight').length
                + ' flags=' + document.querySelectorAll('.app-comment-flag-overlay').length);
        if (!window.__appTextMarkerObserverInstalled
                && typeof ResizeObserver !== 'undefined') {
            try {
                window.__appTextMarkerObserverInstalled = true;
                new ResizeObserver(function () {
                    layoutTextCommentMarkers();
                    try {
                        var popup = document.getElementById('app-comment-popup');
                        if (popup && popup.style.display !== 'none') {
                            var flag = findCommentFlag(popup.getAttribute('data-comment-id'));
                            if (flag) positionPopup(flag, popup);
                        }
                    } catch (error) {
                        // Ignore reflow positioning failures.
                    }
                }).observe(document.body);
            } catch (error) {
                // ResizeObserver is optional.
            }
        }
        setTimeout(layoutTextCommentMarkers, 150);
        setTimeout(layoutTextCommentMarkers, 500);
    };

    window.__appApplyPdfComments = function (json) {
        if (hasActivePdfSelection()) {
            pendingPdfCommentsJson = json;
            pdfSelectionActive = true;
            logEvent('apply_pdf_comments_deferred', 'jsonLen=' + String(json || '').length);
            return;
        }
        pendingPdfCommentsJson = null;
        var comments = [];
        try {
            comments = JSON.parse(json || '[]');
        } catch (error) {
            comments = [];
        }
        installStyle();
        installClickHandler();
        window.__appComments = comments;
        logEvent('apply_pdf_comments', 'count=' + comments.length);
        var oldFlags = document.querySelectorAll('.pdf-comment-flag');
        for (var i = oldFlags.length - 1; i >= 0; i--) {
            if (oldFlags[i].parentNode) oldFlags[i].parentNode.removeChild(oldFlags[i]);
        }
        var popup = document.getElementById('app-comment-popup');
        if (popup && popup.parentNode) popup.parentNode.removeChild(popup);
        var affectedWraps = [];
        function markAffected(wrap) {
            if (!wrap) return;
            for (var a = 0; a < affectedWraps.length; a++) {
                if (affectedWraps[a] === wrap) return;
            }
            affectedWraps.push(wrap);
        }
        unwrapPdfHighlights(document, affectedWraps);
        for (var j = 0; j < comments.length; j++) {
            var comment = comments[j];
            if (!comment.anchorPage) continue;
            var wrap = findPdfWrapByPage(comment.anchorPage);
            if (!wrap) continue;
            var flag = document.createElement('button');
            flag.type = 'button';
            flag.className = 'app-comment-flag pdf-comment-flag'
                    + (comment.hasAudio ? ' comment-has-audio' : '');
            flag.setAttribute('data-app-comment-id', String(comment.id));
            flag.setAttribute('aria-label', 'Footnote');
            flag.style.left = (Math.max(0, Math.min(1, Number(comment.anchorX) || 0)) * 100) + '%';
            flag.style.top = (Math.max(0, Math.min(1, Number(comment.anchorY) || 0)) * 100) + '%';
            wrap.appendChild(flag);
        }
        for (var k = 0; k < comments.length; k++) {
            var item = comments[k];
            if (!item || !item.anchorPage) continue;
            var pageWrap = findPdfWrapByPage(item.anchorPage);
            if (pageWrap) {
                applyPdfTextComment(pageWrap, item);
                markAffected(pageWrap);
            }
        }
        if (affectedWraps.length) layoutPdfTextLayers(affectedWraps);
        logEvent('apply_pdf_comments_done', 'count=' + comments.length
                + ' flags=' + document.querySelectorAll('.pdf-comment-flag').length
                + ' highlights=' + document.querySelectorAll('.pdf-text-highlight').length);
    };

    window.__appApplyImageComments = function (json) {
        var comments = [];
        try {
            comments = JSON.parse(json || '[]');
        } catch (error) {
            comments = [];
        }
        installStyle();
        installClickHandler();
        window.__appComments = comments;
        logEvent('apply_image_comments', 'count=' + comments.length);
        var oldFlags = document.querySelectorAll('.image-comment-flag');
        for (var i = oldFlags.length - 1; i >= 0; i--) {
            if (oldFlags[i].parentNode) oldFlags[i].parentNode.removeChild(oldFlags[i]);
        }
        var popup = document.getElementById('app-comment-popup');
        if (popup && popup.parentNode) popup.parentNode.removeChild(popup);
        var host = document.querySelector('.image-frame')
                || document.querySelector('.image-stage');
        if (!host) return;
        for (var j = 0; j < comments.length; j++) {
            var comment = comments[j];
            if (!comment || !comment.anchorPage) continue;
            var flag = document.createElement('button');
            flag.type = 'button';
            flag.className = 'app-comment-flag image-comment-flag'
                    + (comment.hasAudio ? ' comment-has-audio' : '');
            flag.setAttribute('data-app-comment-id', String(comment.id));
            flag.setAttribute('aria-label', 'Footnote');
            flag.style.left = (Math.max(0, Math.min(1, Number(comment.anchorX) || 0)) * 100) + '%';
            flag.style.top = (Math.max(0, Math.min(1, Number(comment.anchorY) || 0)) * 100) + '%';
            host.appendChild(flag);
        }
        applyOcrCommentsToHost(host);
        logEvent('apply_image_comments_done', 'count=' + comments.length
                + ' flags=' + document.querySelectorAll('.image-comment-flag').length);
    };

    window.__appApplyComicComments = function (json) {
        var comments = [];
        try {
            comments = JSON.parse(json || '[]');
        } catch (error) {
            comments = [];
        }
        installStyle();
        installClickHandler();
        window.__appComments = comments;
        logEvent('apply_comic_comments', 'count=' + comments.length);
        var oldFlags = document.querySelectorAll('.comic-comment-flag');
        for (var i = oldFlags.length - 1; i >= 0; i--) {
            if (oldFlags[i].parentNode) oldFlags[i].parentNode.removeChild(oldFlags[i]);
        }
        var popup = document.getElementById('app-comment-popup');
        if (popup && popup.parentNode) popup.parentNode.removeChild(popup);
        for (var j = 0; j < comments.length; j++) {
            var comment = comments[j];
            if (!comment || !comment.anchorPage) continue;
            var wrap = document.querySelector(
                '.comic-page-wrap[data-page="' + String(comment.anchorPage) + '"]');
            if (!wrap) continue;
            var flag = document.createElement('button');
            flag.type = 'button';
            flag.className = 'app-comment-flag comic-comment-flag'
                    + (comment.hasAudio ? ' comment-has-audio' : '');
            flag.setAttribute('data-app-comment-id', String(comment.id));
            flag.setAttribute('aria-label', 'Footnote');
            flag.style.left = (Math.max(0, Math.min(1, Number(comment.anchorX) || 0)) * 100) + '%';
            flag.style.top = (Math.max(0, Math.min(1, Number(comment.anchorY) || 0)) * 100) + '%';
            wrap.appendChild(flag);
        }
        var ocrHosts = document.querySelectorAll('.comic-page-wrap');
        for (var k = 0; k < ocrHosts.length; k++) {
            if (ocrHosts[k].querySelector('.ocr-text-layer')) {
                applyOcrCommentsToHost(ocrHosts[k]);
            }
        }
        logEvent('apply_comic_comments_done', 'count=' + comments.length
                + ' flags=' + document.querySelectorAll('.comic-comment-flag').length);
    };

    window.__appOpenComment = function (id) {
        var flags = document.querySelectorAll('.app-comment-flag');
        logEvent('open_comment', 'start id=' + id + ' flags=' + flags.length
                + ' comments=' + ((window.__appComments || []).length)
                + ' scrollY=' + Math.round(window.scrollY)
                + ' innerH=' + window.innerHeight);
        for (var i = 0; i < flags.length; i++) {
            if (String(flags[i].getAttribute('data-app-comment-id')) === String(id)) {
                var before = flags[i].getBoundingClientRect();
                try {
                    flags[i].scrollIntoView({ block: 'center', behavior: 'auto' });
                } catch (error) {
                    flags[i].scrollIntoView();
                }
                var after = flags[i].getBoundingClientRect();
                logEvent('open_comment', 'found id=' + id
                        + ' topBefore=' + Math.round(before.top)
                        + ' topAfter=' + Math.round(after.top)
                        + ' scrollY=' + Math.round(window.scrollY)
                        + ' innerH=' + window.innerHeight);
                showPopup(flags[i], window.__appComments || [], true);
                activeOpenCommentId = String(id);
                var token = ++activeOpenCommentToken;
                scheduleOpenCommentSettle(id, token);
                logEvent('open_comment', 'shown id=' + id);
                return true;
            }
        }
        logEvent('open_comment', 'not_found id=' + id + ' flags=' + flags.length);
        return false;
    };

    window.__appCaptureSelection = function () {
        var selection = window.getSelection ? window.getSelection() : null;
        if (!selection || selection.rangeCount === 0) return '';
        var range = selection.getRangeAt(0);
        var pdfLayer = closestPdfLayer(range.startContainer)
                || closestPdfLayer(range.endContainer);
        if (pdfLayer) {
            var pdfInfo = capturePdfSelection(pdfLayer, range);
            if (pdfInfo) return JSON.stringify(pdfInfo);
        }
        var ocrLayer = closestOcrLayer(range.startContainer)
                || closestOcrLayer(range.endContainer);
        if (ocrLayer) {
            var ocrInfo = captureOcrSelection(ocrLayer, range);
            if (ocrInfo) return JSON.stringify(ocrInfo);
        }
        var root = contentRoot();
        if (!root || !root.contains(range.commonAncestorContainer)) return '';
        var quote = String(range.toString() || '').trim();
        if (!quote) return '';
        var beforeRange = document.createRange();
        beforeRange.selectNodeContents(root);
        beforeRange.setEnd(range.startContainer, range.startOffset);
        var before = String(beforeRange.toString() || '');
        var totalTextLength = String(root.textContent || '').length;
        var ratio = totalTextLength > 0 ? before.length / totalTextLength : 0;
        var occurrence = 0;
        var from = 0;
        while (true) {
            var index = before.indexOf(quote, from);
            if (index < 0) break;
            occurrence++;
            from = index + Math.max(1, quote.length);
        }
        var afterRange = document.createRange();
        var after = '';
        try {
            afterRange.selectNodeContents(root);
            afterRange.setStart(range.endContainer, range.endOffset);
            after = String(afterRange.toString() || '');
        } catch (error) {
            after = '';
        }
        var anchorBefore = before.slice(-96);
        var anchorAfter = after.slice(0, 96);
        logEvent('capture_selection', 'quoteLen=' + quote.length
                + ' occurrence=' + occurrence
                + ' ratio=' + ratio
                + ' beforeLen=' + before.length
                + ' afterLen=' + after.length
                + ' anchorBeforeLen=' + anchorBefore.length
                + ' anchorAfterLen=' + anchorAfter.length
                + ' textLen=' + totalTextLength);
        return JSON.stringify({ quote: quote, occurrence: occurrence, ratio: ratio,
            anchorBefore: anchorBefore, anchorAfter: anchorAfter });
    };

    var pdfPageNotifyRaf = 0;
    var pdfSettleTimer = 0;
    var pdfLastScrollAt = 0;
    var pdfSelectionQuietUntil = 0;
    var pdfTextLayerRangeMin = 0;
    var pdfTextLayerRangeMax = 0;
    var lastNotifiedPdfPage = 0;
    var pdfWrapCache = null;
    var pdfWrapByPage = null;
    var pendingPdfTextLayers = [];
    var pendingPdfTextDrainTimer = 0;
    var pendingPdfCommentsJson = null;
    var pdfSelectionActive = false;
    var pdfSelectingReported = false;
    var pendingPdfImageLoad = false;
    var deferredPdfLayoutWraps = [];
    var pdfDeferredSelectionWork = [];

    function isPdfMode() {
        return !!(document.body && document.body.classList
                && document.body.classList.contains('mode-pdf'));
    }

    function hasActivePdfSelection() {
        if (!isPdfMode()) return false;
        var selection = window.getSelection ? window.getSelection() : null;
        return !!(selection && !selection.isCollapsed && selection.rangeCount > 0);
    }

    function getPdfWraps() {
        if (pdfWrapCache) return pdfWrapCache;
        var nodes = document.querySelectorAll('.pdf-page-wrap');
        pdfWrapCache = [];
        pdfWrapByPage = {};
        for (var i = 0; i < nodes.length; i++) {
            var wrap = nodes[i];
            wrap.__pdfIndex = i;
            wrap.__pdfImg = wrap.querySelector('img.pdf-page');
            if (wrap.__pdfNeedsLayout === undefined) wrap.__pdfNeedsLayout = true;
            var page = parseInt(wrap.getAttribute('data-page'), 10) || 0;
            if (page > 0) pdfWrapByPage[page] = wrap;
            pdfWrapCache.push(wrap);
        }
        return pdfWrapCache;
    }

    function findPdfWrapByPage(page) {
        page = parseInt(page, 10) || 0;
        if (page <= 0 || !isPdfMode()) return null;
        var wraps = getPdfWraps();
        if (page <= wraps.length) {
            var candidate = wraps[page - 1];
            if (candidate
                    && (parseInt(candidate.getAttribute('data-page'), 10) || 0) === page) {
                return candidate;
            }
        }
        return pdfWrapByPage ? pdfWrapByPage[page] || null : null;
    }

    function pdfWrapImage(wrap) {
        if (!wrap) return null;
        if (wrap.__pdfImg && wrap.__pdfImg.parentNode === wrap) return wrap.__pdfImg;
        wrap.__pdfImg = wrap.querySelector('img.pdf-page');
        return wrap.__pdfImg;
    }

    function pdfViewportMetrics() {
        var scrollY = window.pageYOffset || document.documentElement.scrollTop || 0;
        var viewHeight = window.innerHeight || document.documentElement.clientHeight || 0;
        return { scrollY: scrollY, viewHeight: viewHeight, middle: scrollY + viewHeight / 2 };
    }

    function findPdfWrapAtViewportCenter(wraps) {
        if (!wraps.length) return { index: -1, wrap: null };
        var viewWidth = window.innerWidth || document.documentElement.clientWidth || 1;
        var viewHeight = window.innerHeight || document.documentElement.clientHeight || 1;
        if (document.elementFromPoint) {
            var xs = [viewWidth / 2, Math.max(1, viewWidth * 0.25),
                Math.max(1, viewWidth * 0.75)];
            var ys = [viewHeight / 2, viewHeight * 0.45, viewHeight * 0.55,
                viewHeight * 0.35, viewHeight * 0.65];
            for (var xi = 0; xi < xs.length; xi++) {
                for (var yi = 0; yi < ys.length; yi++) {
                    var el = document.elementFromPoint(xs[xi], ys[yi]);
                    var wrap = el && el.closest ? el.closest('.pdf-page-wrap') : null;
                    if (wrap && typeof wrap.__pdfIndex === 'number') {
                        return { index: wrap.__pdfIndex, wrap: wrap };
                    }
                }
            }
        }
        var metrics = pdfViewportMetrics();
        var chosen = wraps[0];
        var chosenIndex = 0;
        for (var i = 0; i < wraps.length; i++) {
            var rect = wraps[i].getBoundingClientRect();
            var top = rect.top + metrics.scrollY;
            var bottom = rect.bottom + metrics.scrollY;
            if (metrics.middle < top) break;
            chosen = wraps[i];
            chosenIndex = i;
            if (metrics.middle <= bottom) break;
        }
        return { index: chosenIndex, wrap: chosen };
    }

    function pdfCurrentPageAndWraps() {
        if (!isPdfMode()) return null;
        var wraps = getPdfWraps();
        if (!wraps.length) return null;
        var metrics = pdfViewportMetrics();
        var hit = findPdfWrapAtViewportCenter(wraps);
        var chosen = hit.wrap || wraps[0];
        var index = hit.index >= 0 ? hit.index : 0;
        return {
            wraps: wraps,
            scrollY: metrics.scrollY,
            viewHeight: metrics.viewHeight,
            middle: metrics.middle,
            index: index,
            wrap: chosen,
            page: parseInt(chosen.getAttribute('data-page'), 10) || 0
        };
    }

    function isPdfWrapNearViewport(wrap) {
        if (!wrap || !wrap.getBoundingClientRect) return false;
        var viewHeight = window.innerHeight || document.documentElement.clientHeight || 0;
        var rect = wrap.getBoundingClientRect();
        return rect.bottom >= -viewHeight * 0.65 && rect.top <= viewHeight * 1.65;
    }

    function isPdfPageInActiveLayerRange(page) {
        page = parseInt(page, 10) || 0;
        if (page <= 0) return false;
        var min = pdfTextLayerRangeMin;
        var max = pdfTextLayerRangeMax;
        if (max === 0) {
            var current = lastNotifiedPdfPage || 1;
            min = Math.max(1, current - 2);
            max = current + 3;
        }
        return page >= min && page <= max;
    }

    function updatePdfTextLayerRange(page) {
        page = parseInt(page, 10) || 0;
        if (page <= 0) return;
        var min = Math.max(1, page - 2);
        var max = page + 3;
        if (min === pdfTextLayerRangeMin && max === pdfTextLayerRangeMax) return;
        var wraps = getPdfWraps();
        if (pdfTextLayerRangeMax === 0) {
            for (var i = 0; i < wraps.length; i++) {
                var layer = wraps[i].querySelector('.pdf-text-layer');
                if (!layer || !layer.classList) continue;
                if (i + 1 < min || i + 1 > max) {
                    layer.classList.add('pdf-text-layer-inactive');
                } else {
                    layer.classList.remove('pdf-text-layer-inactive');
                }
            }
        } else {
            var oldMin = pdfTextLayerRangeMin;
            var oldMax = pdfTextLayerRangeMax;
            for (var o = oldMin - 1; o < oldMax && o < wraps.length; o++) {
                if (o < 0) continue;
                var oldLayer = wraps[o].querySelector('.pdf-text-layer');
                if (oldLayer && oldLayer.classList) {
                    oldLayer.classList.add('pdf-text-layer-inactive');
                }
            }
            for (var n = min - 1; n < max && n < wraps.length; n++) {
                if (n < 0) continue;
                var newLayer = wraps[n].querySelector('.pdf-text-layer');
                if (newLayer && newLayer.classList) {
                    newLayer.classList.remove('pdf-text-layer-inactive');
                }
            }
        }
        pdfTextLayerRangeMin = min;
        pdfTextLayerRangeMax = max;
    }

    function queuePdfWrapLayout(wrap) {
        if (!wrap) return;
        wrap.__pdfNeedsLayout = true;
        if (hasActivePdfSelection()) {
            pdfSelectionActive = true;
            if (!wrap.__pdfLayoutQueued) {
                wrap.__pdfLayoutQueued = true;
                deferredPdfLayoutWraps.push(wrap);
            }
            return;
        }
        layoutPdfTextLayers([wrap]);
    }

    function queuePdfSelectionWork(task) {
        if (typeof task !== 'function') return;
        pdfDeferredSelectionWork.push(task);
    }

    function updatePdfImageAspect(img, naturalWidth, naturalHeight) {
        if (!img || !(naturalWidth > 0) || !(naturalHeight > 0)) return;
        if (hasActivePdfSelection()) {
            pdfSelectionActive = true;
            queuePdfSelectionWork(function () {
                updatePdfImageAspect(img, naturalWidth, naturalHeight);
            });
            return;
        }
        var ratio = naturalWidth + ' / ' + naturalHeight;
        if (img.__pdfAppliedAspect === ratio) return;
        img.__pdfAppliedAspect = ratio;
        img.style.aspectRatio = ratio;
        var wrap = img.closest ? img.closest('.pdf-page-wrap') : null;
        if (wrap) {
            wrap.__pdfNeedsLayout = true;
            layoutPdfTextLayers([wrap]);
        }
        layoutTextCommentMarkers();
    }

    function isPdfImageNearViewport(img) {
        if (!img) return false;
        var wrap = img.closest ? img.closest('.pdf-page-wrap') : null;
        if (!wrap) return false;
        var viewHeight = window.innerHeight || document.documentElement.clientHeight || 0;
        var rect = wrap.getBoundingClientRect();
        return rect.bottom >= -viewHeight * 0.65 && rect.top <= viewHeight * 1.65;
    }

    function isPdfImageActuallyVisible(img) {
        if (!img) return false;
        var wrap = img.closest ? img.closest('.pdf-page-wrap') : null;
        if (!wrap) return false;
        var viewHeight = window.innerHeight || document.documentElement.clientHeight || 0;
        var rect = wrap.getBoundingClientRect();
        return rect.bottom > 0.5 && rect.top < viewHeight - 0.5;
    }

    function loadPdfFullImage(img) {
        if (!img || img.getAttribute('data-pdf-loaded') === '1'
                || img.getAttribute('data-pdf-full-started') === '1') {
            return;
        }
        if (hasActivePdfSelection()) {
            pendingPdfImageLoad = true;
            pdfSelectionActive = true;
            return;
        }
        if (Date.now() - pdfLastScrollAt < 180) return;
        if (!isPdfImageActuallyVisible(img)) return;
        var src = img.getAttribute('data-src');
        if (!src) return;
        var wrap = img.closest ? img.closest('.pdf-page-wrap') : null;
        if (!wrap) return;
        img.setAttribute('data-pdf-full-started', '1');
        img.__pdfFullStartedAt = Date.now();
        var fullPage = wrap.getAttribute('data-page') || '';
        logEvent('img_full_start', 'page=' + fullPage);
        var full = document.createElement('img');
        full.className = 'pdf-page-full';
        full.alt = img.getAttribute('alt') || '';
        full.decoding = 'sync';
        img.__pdfFullElement = full;
        full.addEventListener('load', function () {
            if (img.__pdfFullElement !== full) return;
            var applyFull = function () {
                if (img.__pdfFullElement !== full) return;
                updatePdfImageAspect(img, full.naturalWidth, full.naturalHeight);
                var textLayer = wrap.querySelector('.pdf-text-layer');
                if (textLayer) wrap.insertBefore(full, textLayer);
                else wrap.appendChild(full);
                img.setAttribute('data-pdf-loaded', '1');
                img.removeAttribute('data-pdf-preview-started');
                logEvent('img_full_applied', 'page=' + fullPage);
            };
            if (hasActivePdfSelection()) {
                pdfSelectionActive = true;
                logEvent('img_full_deferred', 'page=' + fullPage);
                queuePdfSelectionWork(applyFull);
                return;
            }
            applyFull();
        }, { once: true });
        full.addEventListener('error', function () {
            if (img.__pdfFullElement === full) img.__pdfFullElement = null;
            if (full.parentNode) full.parentNode.removeChild(full);
            img.removeAttribute('data-pdf-full-started');
            img.__pdfFullStartedAt = 0;
        }, { once: true });
        full.src = src;
    }

    function loadPdfImage(img) {
        if (!img || img.getAttribute('data-pdf-loaded') === '1'
                || img.getAttribute('data-pdf-full-started') === '1') {
            return;
        }
        if (hasActivePdfSelection()) {
            pendingPdfImageLoad = true;
            pdfSelectionActive = true;
            return;
        }
        var src = img.getAttribute('data-src');
        if (!src) return;
        var previewSrc = src.replace(/(^|\/)pages\//, '$1thumbs/');
        if (previewSrc === src || img.getAttribute('data-pdf-preview-loaded') === '1') {
            loadPdfFullImage(img);
            return;
        }
        if (img.getAttribute('data-pdf-preview-started') === '1') return;
        img.setAttribute('data-pdf-preview-started', '1');
        img.__pdfPreviewStartedAt = Date.now();
        var previewWrap = img.closest ? img.closest('.pdf-page-wrap') : null;
        var previewPage = previewWrap ? (previewWrap.getAttribute('data-page') || '') : '';
        logEvent('img_preview_start', 'page=' + previewPage);
        img.addEventListener('load', function () {
            if (hasActivePdfSelection()) {
                pdfSelectionActive = true;
                logEvent('img_preview_deferred', 'page=' + previewPage);
                queuePdfSelectionWork(function () {
                    img.setAttribute('data-pdf-preview-loaded', '1');
                    logEvent('img_preview_load', 'page=' + previewPage);
                    updatePdfImageAspect(img, img.naturalWidth, img.naturalHeight);
                    if (!isPdfImageNearViewport(img)) return;
                    setTimeout(function () {
                        if (isPdfImageNearViewport(img)) loadPdfFullImage(img);
                        else if (window.__appPdfLoadVisibleImages) {
                            window.__appPdfLoadVisibleImages();
                        }
                    }, 150);
                });
                return;
            }
            img.setAttribute('data-pdf-preview-loaded', '1');
            logEvent('img_preview_load', 'page=' + previewPage);
            updatePdfImageAspect(img, img.naturalWidth, img.naturalHeight);
            if (!isPdfImageNearViewport(img)) return;
            setTimeout(function () {
                if (isPdfImageNearViewport(img)) loadPdfFullImage(img);
                else if (window.__appPdfLoadVisibleImages) {
                    window.__appPdfLoadVisibleImages();
                }
            }, 150);
        }, { once: true });
        img.addEventListener('error', function () {
            img.removeAttribute('data-pdf-preview-started');
            if (isPdfImageNearViewport(img)) loadPdfFullImage(img);
        }, { once: true });
        img.src = previewSrc;
    }

    function schedulePdfImageLoad(img, delay) {
        if (!img || img.getAttribute('data-pdf-loaded') === '1' || img.__pdfLoadTimer) return;
        img.__pdfLoadTimer = setTimeout(function () {
            img.__pdfLoadTimer = 0;
            if (hasActivePdfSelection()) {
                pendingPdfImageLoad = true;
                pdfSelectionActive = true;
                return;
            }
            if (!isPdfImageNearViewport(img)) return;
            loadPdfImage(img);
        }, Math.max(0, delay));
    }

    function loadPdfVisibleImagesWithInfo(info) {
        if (!info || !info.wraps || !info.wraps.length) return;
        if (hasActivePdfSelection()) {
            pendingPdfImageLoad = true;
            pdfSelectionActive = true;
            return;
        }
        var scrollY = info.scrollY;
        var viewHeight = info.viewHeight;
        var limitTop = scrollY - viewHeight * 0.65;
        var limitBottom = scrollY + viewHeight * 1.65;
        var candidates = [];
        var needLayout = [];
        var seenLayout = {};
        var currentPage = info.page;

        function consider(index, knownRect) {
            var wrap = info.wraps[index];
            if (!wrap) return;
            var rect = knownRect || wrap.getBoundingClientRect();
            var top = rect.top + scrollY;
            var bottom = rect.bottom + scrollY;
            if (bottom < limitTop || top > limitBottom) return;
            if (wrap.__pdfNeedsLayout && !seenLayout[index]) {
                seenLayout[index] = true;
                needLayout.push(wrap);
            }
            var img = pdfWrapImage(wrap);
            if (!img) return;
            var now = Date.now();
            if (img.getAttribute('data-pdf-full-started') === '1'
                    && img.getAttribute('data-pdf-loaded') !== '1'
                    && img.__pdfFullStartedAt
                    && now - img.__pdfFullStartedAt > 4000) {
                if (img.__pdfFullElement && img.__pdfFullElement.parentNode) {
                    img.__pdfFullElement.parentNode.removeChild(img.__pdfFullElement);
                }
                img.__pdfFullElement = null;
                img.removeAttribute('data-pdf-full-started');
                img.__pdfFullStartedAt = 0;
            }
            if (img.getAttribute('data-pdf-preview-started') === '1'
                    && img.getAttribute('data-pdf-preview-loaded') !== '1'
                    && img.getAttribute('data-pdf-full-started') !== '1'
                    && img.__pdfPreviewStartedAt
                    && now - img.__pdfPreviewStartedAt > 1500) {
                img.removeAttribute('data-pdf-preview-started');
                img.__pdfPreviewStartedAt = 0;
            }
            if (img.getAttribute('data-pdf-preview-started') === '1'
                    && img.getAttribute('data-pdf-preview-loaded') !== '1') {
                return;
            }
            if (img.getAttribute('data-pdf-loaded') === '1'
                    || img.getAttribute('data-pdf-full-started') === '1') {
                return;
            }
            if (img.getAttribute('data-pdf-preview-loaded') === '1'
                    && (Date.now() - pdfLastScrollAt < 180
                    || !isPdfImageActuallyVisible(img))) {
                return;
            }
            var wrapCenter = (top + bottom) / 2;
            candidates.push({
                img: img,
                distance: Math.abs(wrapCenter - info.middle),
                page: parseInt(wrap.getAttribute('data-page'), 10) || 0
            });
        }

        var idx = info.index >= 0 ? info.index : 0;
        consider(idx);
        for (var up = idx - 1; up >= 0; up--) {
            var upRect = info.wraps[up].getBoundingClientRect();
            if (upRect.bottom + scrollY < limitTop) break;
            consider(up, upRect);
        }
        for (var down = idx + 1; down < info.wraps.length; down++) {
            var downRect = info.wraps[down].getBoundingClientRect();
            if (downRect.top + scrollY > limitBottom) break;
            consider(down, downRect);
        }
        if (needLayout.length) layoutPdfTextLayers(needLayout);
        candidates.sort(function (a, b) {
            if (a.page === currentPage && b.page !== currentPage) return -1;
            if (b.page === currentPage && a.page !== currentPage) return 1;
            return a.distance - b.distance;
        });
        if (candidates.length > 1) {
            logEvent('visible_batch', 'candidates=' + candidates.length
                    + ' current=' + currentPage + ' scrollY=' + Math.round(scrollY));
        }
        for (var c = 0; c < candidates.length; c++) {
            loadPdfImage(candidates[c].img);
        }
    }

    function loadPdfVisibleImages() {
        if (!isPdfMode()) return;
        var info = pdfCurrentPageAndWraps();
        if (!info) return;
        if (hasActivePdfSelection()) {
            pendingPdfImageLoad = true;
            pdfSelectionActive = true;
            return;
        }
        loadPdfVisibleImagesWithInfo(info);
    }

    window.__appPdfLoadVisibleImages = loadPdfVisibleImages;

    function notifyCurrentPdfPageWithInfo(info) {
        if (!info) return;
        var page = info.page;
        if (page <= 0 || page === lastNotifiedPdfPage) return;
        lastNotifiedPdfPage = page;
        updatePdfTextLayerRange(page);
        logEvent('visible_page', page);
        try {
            if (window.PreviewComments
                    && typeof window.PreviewComments.setPdfPage === 'function') {
                window.PreviewComments.setPdfPage(String(page));
            }
        } catch (error) {
            // Native bridge is unavailable.
        }
    }

    function schedulePdfPageNotification() {
        if (pdfSettleTimer) clearTimeout(pdfSettleTimer);
        pdfSettleTimer = setTimeout(function () {
            pdfSettleTimer = 0;
            if (isPdfMode() && !hasActivePdfSelection()) loadPdfVisibleImages();
        }, 220);
        if (pdfPageNotifyRaf) return;
        var raf = window.requestAnimationFrame
                ? window.requestAnimationFrame.bind(window)
                : function (callback) { return setTimeout(callback, 50); };
        pdfPageNotifyRaf = raf(function () {
            pdfPageNotifyRaf = 0;
            if (!isPdfMode()) return;
            var info = pdfCurrentPageAndWraps();
            if (!info) return;
            notifyCurrentPdfPageWithInfo(info);
            if (hasActivePdfSelection()) {
                pendingPdfImageLoad = true;
                pdfSelectionActive = true;
                return;
            }
            loadPdfVisibleImagesWithInfo(info);
        });
    }

    function applyPdfTextLayersNow(layers) {
        if (!layers || !layers.length || !isPdfMode()) return;
        var applyStarted = nowMs();
        if (hasActivePdfSelection()) {
            for (var q = 0; q < layers.length; q++) pendingPdfTextLayers.push(layers[q]);
            pdfSelectionActive = true;
            return;
        }
        var changedWraps = [];
        var seenChanged = {};
        for (var i = 0; i < layers.length; i++) {
            var item = layers[i];
            if (!item || !item.page) continue;
            var wrap = findPdfWrapByPage(item.page);
            if (!wrap) continue;
            var old = wrap.querySelector('.pdf-text-layer');
            if (old && old.parentNode) old.parentNode.removeChild(old);
            if (!item.html) continue;
            var holder = document.createElement('div');
            holder.innerHTML = item.html;
            var layer = holder.firstElementChild || holder.firstChild;
            if (!layer) continue;
            if (pdfTextLayerRangeMax > 0 && layer.classList) {
                var pageNumber = parseInt(item.page, 10) || 0;
                if (pageNumber < pdfTextLayerRangeMin
                        || pageNumber > pdfTextLayerRangeMax) {
                    layer.classList.add('pdf-text-layer-inactive');
                }
            }
            wrap.appendChild(layer);
            wrap.__pdfNeedsLayout = true;
            var comments = window.__appComments || [];
            for (var c = 0; c < comments.length; c++) {
                var comment = comments[c];
                if (!comment || !comment.anchorPage) continue;
                if ((parseInt(comment.anchorPage, 10) || 0)
                        !== (parseInt(item.page, 10) || 0)) continue;
                applyPdfTextComment(wrap, comment);
            }
            var key = typeof wrap.__pdfIndex === 'number' ? wrap.__pdfIndex : item.page;
            if (!seenChanged[key]) {
                seenChanged[key] = true;
                changedWraps.push(wrap);
            }
        }
        var nearWraps = [];
        for (var w = 0; w < changedWraps.length; w++) {
            var changedPage = parseInt(
                    changedWraps[w].getAttribute('data-page'), 10) || 0;
            if (isPdfPageInActiveLayerRange(changedPage)) {
                nearWraps.push(changedWraps[w]);
            }
        }
        if (nearWraps.length) {
            layoutPdfTextLayers(nearWraps);
            schedulePdfPageNotification();
        }
        if (!hasActivePdfSelection() && !isPdfMode()) layoutTextCommentMarkers();
        var applyElapsed = nowMs() - applyStarted;
        if (applyElapsed >= 12) {
            logEvent('text_layers_slow', 'pages=' + layers.length + ' near='
                    + nearWraps.length + ' ms=' + applyElapsed.toFixed(1));
        }
    }

    function takePdfTextBatch() {
        var maxBatch = pendingPdfTextLayers.length > 16 ? 2 : 4;
        if (pendingPdfTextLayers.length <= maxBatch) return pendingPdfTextLayers.splice(0);
        var info = pdfCurrentPageAndWraps();
        if (info && info.index >= 0) {
            var minPage = info.index - 2;
            var maxPage = info.index + 4;
            var picked = [];
            var rest = [];
            for (var i = 0; i < pendingPdfTextLayers.length; i++) {
                var item = pendingPdfTextLayers[i];
                var pageIndex = (parseInt(item && item.page, 10) || 0) - 1;
                if (pageIndex >= minPage && pageIndex <= maxPage
                        && picked.length < maxBatch) {
                    picked.push(item);
                } else {
                    rest.push(item);
                }
            }
            if (picked.length) {
                pendingPdfTextLayers = rest;
                return picked;
            }
        }
        return pendingPdfTextLayers.splice(0, maxBatch);
    }

    function takeNearPdfTextBatch(maxCount) {
        if (!pendingPdfTextLayers.length) return [];
        var picked = [];
        var rest = [];
        for (var i = 0; i < pendingPdfTextLayers.length; i++) {
            var item = pendingPdfTextLayers[i];
            var page = parseInt(item && item.page, 10) || 0;
            if (picked.length < maxCount && isPdfPageInActiveLayerRange(page)) {
                picked.push(item);
            } else {
                rest.push(item);
            }
        }
        if (picked.length) pendingPdfTextLayers = rest;
        return picked;
    }

    function schedulePdfTextDrain(delay) {
        if (pendingPdfTextDrainTimer) return;
        pendingPdfTextDrainTimer = setTimeout(function () {
            pendingPdfTextDrainTimer = 0;
            drainPendingPdfTextLayers();
        }, Math.max(0, delay || 0));
    }

    function drainPendingPdfTextLayers() {
        if (!pendingPdfTextLayers.length) return;
        if (hasActivePdfSelection()) {
            pdfSelectionActive = true;
            return;
        }
        var nearBatch = takeNearPdfTextBatch(2);
        if (nearBatch.length) {
            applyPdfTextLayersNow(nearBatch);
            if (pendingPdfTextLayers.length) schedulePdfTextDrain(8);
            return;
        }
        var now = Date.now();
        var quietLeft = 0;
        if (pdfLastScrollAt > 0 && now - pdfLastScrollAt < 350) {
            quietLeft = 350 - (now - pdfLastScrollAt);
        }
        if (now < pdfSelectionQuietUntil) {
            quietLeft = Math.max(quietLeft, pdfSelectionQuietUntil - now);
        }
        if (quietLeft > 0) {
            schedulePdfTextDrain(quietLeft);
            return;
        }
        var batch = takePdfTextBatch();
        applyPdfTextLayersNow(batch);
        if (pendingPdfTextLayers.length) {
            schedulePdfTextDrain(pendingPdfTextLayers.length > 16 ? 50 : 8);
        }
    }

    window.__appSetPdfTextLayers = function (layers) {
        if (!layers || !layers.length || !isPdfMode()) return;
        for (var i = 0; i < layers.length; i++) pendingPdfTextLayers.push(layers[i]);
        if (hasActivePdfSelection()) {
            pdfSelectionActive = true;
            return;
        }
        schedulePdfTextDrain(0);
    };

    function flushPendingPdfWork() {
        if (!isPdfMode()) return;
        var flushStarted = nowMs();
        var flushSummary = 'work=' + pdfDeferredSelectionWork.length
                + ' layers=' + pendingPdfTextLayers.length
                + ' comments=' + (pendingPdfCommentsJson !== null ? 1 : 0)
                + ' images=' + (pendingPdfImageLoad ? 1 : 0);
        var deferredWork = pdfDeferredSelectionWork;
        pdfDeferredSelectionWork = [];
        for (var w = 0; w < deferredWork.length; w++) {
            try {
                deferredWork[w]();
            } catch (error) {
                // Ignore an image task whose page is already gone.
            }
        }
        if (pendingPdfCommentsJson !== null) {
            var json = pendingPdfCommentsJson;
            pendingPdfCommentsJson = null;
            setTimeout(function () {
                if (isPdfMode() && json) window.__appApplyPdfComments(json);
            }, 0);
        }
        if (pendingPdfTextLayers.length && !hasActivePdfSelection()) {
            schedulePdfTextDrain(0);
        }
        var deferred = deferredPdfLayoutWraps;
        deferredPdfLayoutWraps = [];
        for (var i = 0; i < deferred.length; i++) {
            var wrap = deferred[i];
            wrap.__pdfLayoutQueued = false;
            wrap.__pdfNeedsLayout = true;
            applyPendingPdfAspect(wrap);
        }
        if (pendingPdfImageLoad) {
            pendingPdfImageLoad = false;
        }
        schedulePdfPageNotification();
        logEvent('defer_flush', flushSummary + ' ms='
                + (nowMs() - flushStarted).toFixed(1));
    }

    function clearPdfSelectionOnScroll() {
        if (!isPdfMode()) return;
        var selection = window.getSelection ? window.getSelection() : null;
        if (!selection || selection.isCollapsed || selection.rangeCount === 0) return;
        logEvent('selection_cleared_scroll', '');
        selection.removeAllRanges();
        syncPdfSelectionPause();
    }

    function reportPdfSelecting(active) {
        if (pdfSelectingReported === active) return;
        pdfSelectingReported = active;
        logEvent('selection', active ? 'start' : 'end');
        try {
            if (window.PreviewComments
                    && typeof window.PreviewComments.setPdfSelecting === 'function') {
                window.PreviewComments.setPdfSelecting(active ? '1' : '0');
            }
        } catch (error) {
            // Native bridge is unavailable.
        }
    }

    function syncPdfSelectionPause() {
        if (!isPdfMode()) {
            pdfSelectionActive = false;
            reportPdfSelecting(false);
            return;
        }
        if (hasActivePdfSelection()) {
            pdfSelectionActive = true;
            reportPdfSelecting(true);
            if (pendingPdfTextDrainTimer) {
                clearTimeout(pendingPdfTextDrainTimer);
                pendingPdfTextDrainTimer = 0;
            }
            return;
        }
        reportPdfSelecting(false);
        if (!pdfSelectionActive) return;
        pdfSelectionActive = false;
        pdfSelectionQuietUntil = Date.now() + 450;
        flushPendingPdfWork();
    }

    if (typeof window !== 'undefined') {
        if (document.addEventListener) {
            document.addEventListener('selectionchange', syncPdfSelectionPause,
                    { passive: true });
            document.addEventListener('touchend', function () {
                setTimeout(syncPdfSelectionPause, 80);
            }, { passive: true });
            document.addEventListener('mouseup', function () {
                setTimeout(syncPdfSelectionPause, 80);
            }, { passive: true });
        }
        window.addEventListener('scroll', function () {
            pdfLastScrollAt = Date.now();
            clearPdfSelectionOnScroll();
            schedulePdfPageNotification();
        }, { passive: true });
        window.addEventListener('resize', function () {
            var wraps = getPdfWraps();
            for (var i = 0; i < wraps.length; i++) {
                wraps[i].__pdfNeedsLayout = true;
            }
            if (hasActivePdfSelection()) {
                pdfSelectionActive = true;
                return;
            }
            layoutTextCommentMarkers();
            schedulePdfPageNotification();
        });
        window.addEventListener('load', function () {
            layoutTextCommentMarkers();
        });
        document.addEventListener('load', function (event) {
            if (event && event.target && event.target.tagName === 'IMG'
                    && !hasActivePdfSelection()) {
                layoutTextCommentMarkers();
            }
        }, true);
        setTimeout(function () {
            layoutTextCommentMarkers();
        }, 0);
        setTimeout(function () {
            layoutTextCommentMarkers();
        }, 150);
    }

    var lastNotifiedComicPage = 0;
    var comicPageNotifyRaf = 0;

    function isComicMode() {
        return !!(document.body && document.body.classList
                && document.body.classList.contains('mode-comic'));
    }

    function currentComicPage() {
        var wraps = document.querySelectorAll('.comic-page-wrap');
        if (!wraps.length) return 0;
        var scrollY = window.pageYOffset || document.documentElement.scrollTop || 0;
        var viewHeight = window.innerHeight || document.documentElement.clientHeight || 0;
        var middle = scrollY + viewHeight / 2;
        var chosenPage = parseInt(wraps[0].getAttribute('data-page'), 10) || 0;
        for (var i = 0; i < wraps.length; i++) {
            var rect = wraps[i].getBoundingClientRect();
            var top = rect.top + scrollY;
            var bottom = rect.bottom + scrollY;
            if (bottom <= top) continue;
            if (middle < top) break;
            chosenPage = parseInt(wraps[i].getAttribute('data-page'), 10) || 0;
            if (middle <= bottom) break;
        }
        return chosenPage;
    }

    function scheduleComicPageNotification() {
        if (!isComicMode() || comicPageNotifyRaf) return;
        var raf = window.requestAnimationFrame
                ? window.requestAnimationFrame.bind(window)
                : function (callback) { return setTimeout(callback, 50); };
        comicPageNotifyRaf = raf(function () {
            comicPageNotifyRaf = 0;
            if (!isComicMode()) return;
            var page = currentComicPage();
            if (page <= 0 || page === lastNotifiedComicPage) return;
            lastNotifiedComicPage = page;
            try {
                if (window.PreviewComments
                        && typeof window.PreviewComments.setPdfPage === 'function') {
                    window.PreviewComments.setPdfPage(String(page));
                }
            } catch (error) {
                // Native bridge is unavailable.
            }
        });
    }

    if (isComicMode()) {
        window.addEventListener('scroll', scheduleComicPageNotification, { passive: true });
        window.addEventListener('resize', scheduleComicPageNotification, { passive: true });
        setTimeout(scheduleComicPageNotification, 120);
        setTimeout(scheduleComicPageNotification, 500);
    }

    window.addEventListener('resize', scheduleOcrLayout, { passive: true });
    document.addEventListener('load', function (event) {
        var target = event && event.target;
        if (target && target.tagName && String(target.tagName).toUpperCase() === 'IMG') {
            scheduleOcrLayout();
        }
    }, true);
})();
