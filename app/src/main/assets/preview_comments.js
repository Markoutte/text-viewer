(function () {
    'use strict';

    function contentRoot() {
        return document.getElementById('content') || document.body;
    }

    function installStyle() {
        if (document.getElementById('app-comment-style')) return;
        var style = document.createElement('style');
        style.id = 'app-comment-style';
        style.textContent =
            '.app-comment-highlight{background:rgba(255,213,79,0.55);border-radius:2px;}' +
            '.app-comment-flag{display:inline-block;position:relative;width:10px;height:12px;' +
            'margin-left:2px;padding:0;border:0;background:transparent;vertical-align:super;' +
            'cursor:pointer;overflow:visible;}' +
            '.app-comment-flag:before{content:"";position:absolute;left:1px;top:0;width:2px;' +
            'height:12px;background:#e59a00;border-radius:1px;}' +
            '.app-comment-flag:after{content:"";position:absolute;left:3px;top:0;' +
            'border-left:7px solid #e59a00;border-top:4px solid transparent;' +
            'border-bottom:4px solid transparent;}' +
            '.app-comment-popup{position:absolute;z-index:2147483647;box-sizing:border-box;' +
            'padding:10px 12px;border-radius:10px;border:1px solid #d0d0d4;' +
            'background:#ffffff;color:#1c1c1e;box-shadow:0 6px 22px rgba(0,0,0,0.24);' +
            'font-family:-apple-system,Roboto,sans-serif;font-size:14px;line-height:1.4;' +
            'white-space:pre-wrap;text-align:left;}' +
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
            '.app-comment-popup-footer{display:flex;align-items:center;gap:8px;' +
            'margin-top:8px;}' +
            '.app-comment-popup-date{font-size:11px;opacity:0.6;flex:1;min-width:0;}' +
            '.app-comment-popup-edit{flex:none;margin-left:auto;display:inline-flex;' +
            'align-items:center;justify-content:center;width:30px;height:28px;' +
            'padding:0;border:0;background:transparent;color:#2f6feb;cursor:pointer;}' +
            '.app-comment-popup-edit svg{width:17px;height:17px;display:block;}' +
            'html[data-theme="dark"] .app-comment-popup-edit{color:#7aa7ff;}';
        (document.head || document.documentElement).appendChild(style);
    }

    function cleanup(root) {
        if (!root) return;
        var flags = root.querySelectorAll('.app-comment-flag');
        for (var i = flags.length - 1; i >= 0; i--) {
            if (flags[i].parentNode) flags[i].parentNode.removeChild(flags[i]);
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

    function applyOne(root, comment) {
        var quote = String(comment.quote == null ? '' : comment.quote);
        if (!quote) return;
        var nodes = collectTextNodes(root);
        var full = buildFullText(nodes);
        var start = findOccurrence(full.text, quote, Number(comment.occurrence) || 0);
        if (start < 0) return;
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
        if (!affected.length) return;
        for (var k = 0; k < affected.length; k++) {
            var item = affected[k];
            var node = item.node;
            var parent = node.parentNode;
            if (!parent) continue;
            var text = node.nodeValue;
            var before = text.slice(0, item.from);
            var middle = text.slice(item.from, item.to);
            var after = text.slice(item.to);
            var fragment = document.createDocumentFragment();
            if (before) fragment.appendChild(document.createTextNode(before));
            var mark = document.createElement('span');
            mark.className = 'app-comment-highlight';
            mark.setAttribute('data-app-comment-id', String(comment.id));
            mark.textContent = middle;
            fragment.appendChild(mark);
            if (k === affected.length - 1) {
                var flag = document.createElement('button');
                flag.type = 'button';
                flag.className = 'app-comment-flag';
                flag.setAttribute('data-app-comment-id', String(comment.id));
                flag.setAttribute('aria-label', 'Comment');
                fragment.appendChild(flag);
            }
            if (after) fragment.appendChild(document.createTextNode(after));
            parent.replaceChild(fragment, node);
        }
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
            return;
        }
        if (!popup) {
            popup = document.createElement('div');
            popup.id = 'app-comment-popup';
            popup.className = 'app-comment-popup';
            popup.addEventListener('click', function (event) {
                event.stopPropagation();
            });
            document.body.appendChild(popup);
        }
        popup.textContent = '';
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
        var footer = document.createElement('div');
        footer.className = 'app-comment-popup-footer';
        if (comment.date) {
            var date = document.createElement('div');
            date.className = 'app-comment-popup-date';
            date.textContent = String(comment.date);
            footer.appendChild(date);
        }
        var editButton = document.createElement('button');
        editButton.type = 'button';
        editButton.className = 'app-comment-popup-edit';
        var editLabel = String(comment.editLabel || 'Edit');
        editButton.setAttribute('aria-label', editLabel);
        editButton.title = editLabel;
        var svgNS = 'http://www.w3.org/2000/svg';
        var svg = document.createElementNS(svgNS, 'svg');
        svg.setAttribute('viewBox', '0 0 24 24');
        svg.setAttribute('aria-hidden', 'true');
        var pencil = document.createElementNS(svgNS, 'path');
        pencil.setAttribute('fill', 'currentColor');
        pencil.setAttribute('d', 'M3,17.25V21h3.75L17.81,9.94l-3.75,-3.75L3,17.25z'
                + 'M20.71,7.04c0.39,-0.39 0.39,-1.02 0,-1.41l-2.34,-2.34'
                + 'c-0.39,-0.39 -1.02,-0.39 -1.41,0l-1.83,1.83 3.75,3.75 1.83,-1.83z');
        svg.appendChild(pencil);
        editButton.appendChild(svg);
        editButton.addEventListener('click', function (event) {
            event.preventDefault();
            event.stopPropagation();
            var bridge = window.PreviewComments;
            if (bridge && bridge.edit) {
                try {
                    bridge.edit(String(comment.id));
                    popup.style.display = 'none';
                } catch (error) {
                    // Native editor is unavailable.
                }
            }
        });
        footer.appendChild(editButton);
        popup.appendChild(footer);
        popup.style.display = 'block';
        var rect = flag.getBoundingClientRect();
        var width = Math.min(300, Math.max(180, window.innerWidth - 16));
        popup.style.width = width + 'px';
        var left = window.scrollX + rect.left;
        left = Math.max(8, Math.min(left, window.scrollX + window.innerWidth - width - 8));
        popup.style.left = left + 'px';
        popup.style.top = (window.scrollY + rect.bottom + 6) + 'px';
    }

    function installClickHandler() {
        if (window.__appCommentClickInstalled) return;
        window.__appCommentClickInstalled = true;
        document.addEventListener('click', function (event) {
            var target = event.target;
            var flag = null;
            if (target && target.closest) {
                flag = target.closest('.app-comment-flag');
            }
            if (flag) {
                event.preventDefault();
                event.stopPropagation();
                showPopup(flag, window.__appComments || [], false);
                return;
            }
            var popup = document.getElementById('app-comment-popup');
            if (popup && (!target || !popup.contains(target))) {
                popup.style.display = 'none';
            }
        });
    }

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
        cleanup(root);
        for (var i = 0; i < comments.length; i++) {
            applyOne(root, comments[i]);
        }
    };

    window.__appOpenComment = function (id) {
        var root = contentRoot();
        if (!root) return false;
        var flags = root.querySelectorAll('.app-comment-flag');
        for (var i = 0; i < flags.length; i++) {
            if (String(flags[i].getAttribute('data-app-comment-id')) === String(id)) {
                try {
                    flags[i].scrollIntoView({ block: 'center', behavior: 'auto' });
                } catch (error) {
                    flags[i].scrollIntoView();
                }
                showPopup(flags[i], window.__appComments || [], true);
                return true;
            }
        }
        return false;
    };

    window.__appCaptureSelection = function () {
        var selection = window.getSelection ? window.getSelection() : null;
        if (!selection || selection.rangeCount === 0) return '';
        var range = selection.getRangeAt(0);
        var root = contentRoot();
        if (!root || !root.contains(range.commonAncestorContainer)) return '';
        var quote = String(range.toString() || '').trim();
        if (!quote) return '';
        var beforeRange = document.createRange();
        beforeRange.selectNodeContents(root);
        beforeRange.setEnd(range.startContainer, range.startOffset);
        var before = String(beforeRange.toString() || '');
        var occurrence = 0;
        var from = 0;
        while (true) {
            var index = before.indexOf(quote, from);
            if (index < 0) break;
            occurrence++;
            from = index + Math.max(1, quote.length);
        }
        return JSON.stringify({ quote: quote, occurrence: occurrence });
    };
})();
