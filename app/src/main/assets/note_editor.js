(function () {
    'use strict';

    var content = document.getElementById('note-content');
    var sourceNode = document.getElementById('note-source');
    if (!content) return;

    var lastHeadingLevel = -1;
    var tableRowHandle = null;
    var tableColumnHandle = null;
    var tableMenu = null;
    var activeTableCell = null;
    var activeTable = null;
    var HISTORY_LIMIT = 200;
    var historyEntries = [];
    var historyIndex = -1;
    var historyTimer = 0;
    var restoringHistory = false;

    function noteLog(name, detail) {
        try {
            if (window.NoteEditor && typeof window.NoteEditor.logEvent === 'function') {
                window.NoteEditor.logEvent(String(name), detail == null ? '' : String(detail));
            }
        } catch (error) {
            // Logging must never affect editing.
        }
    }

    function shortLogText(value, limit) {
        var text = String(value == null ? '' : value).replace(/\s+/g, ' ').trim();
        var max = limit || 80;
        return text.length > max ? (text.slice(0, max) + '…') : text;
    }

    function tagOfNode(node) {
        if (!node) return 'null';
        if (node.nodeType === 3) return '#text';
        if (node.nodeType !== 1) return '#' + node.nodeType;
        return String(node.nodeName || '').toLowerCase();
    }

    function blockContextLog(node) {
        var chain = [];
        var current = node;
        var guard = 0;
        while (current && current !== content && guard < 8) {
            if (current.nodeType === 1) chain.push(tagOfNode(current));
            current = current.parentNode;
            guard++;
        }
        return chain.join('<');
    }

    function selectionAnchorNode() {
        var sel = window.getSelection ? window.getSelection() : null;
        return sel && sel.rangeCount ? sel.anchorNode : null;
    }

    window.addEventListener('error', function (event) {
        if (!event) return;
        noteLog('js_error', (event.message || 'error') + ' @ '
                + (event.filename || '') + ':' + (event.lineno || 0));
    });

    var escapeHtml = function (value) {
        return String(value == null ? '' : value)
            .replace(/&/g, '&amp;').replace(/</g, '&lt;')
            .replace(/>/g, '&gt;').replace(/"/g, '&quot;')
            .replace(/'/g, '&#39;');
    };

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

    function installColorStyleHook() {
        if (window.__appNoteColorStyleHookInstalled) return;
        window.__appNoteColorStyleHookInstalled = true;
        DOMPurify.addHook('uponSanitizeAttribute', function (node, data) {
            var attrName = String(data.attrName || '').toLowerCase();
            if (attrName !== 'style') return;
            var safeStyle = sanitizeColorStyle(data.attrValue);
            if (safeStyle) {
                data.attrValue = safeStyle;
            } else {
                data.keepAttr = false;
            }
        });
    }

    function renderMarkdown(markdown) {
        if (!window.marked || !window.DOMPurify) return '<p></p>';
        marked.setOptions({ gfm: true, breaks: true, headerIds: false, mangle: false });
        var html;
        try {
            html = marked.parse(markdown || '');
        } catch (error) {
            html = '<p>' + escapeHtml(markdown || '') + '</p>';
        }
        installColorStyleHook();
        return DOMPurify.sanitize(html, {
            USE_PROFILES: { html: true },
            ADD_TAGS: ['input'],
            ADD_ATTR: ['type', 'checked', 'disabled'],
            FORBID_TAGS: ['style', 'form', 'button', 'textarea', 'select', 'iframe',
                'object', 'embed', 'link', 'meta', 'base', 'script'],
            FORBID_ATTR: ['onerror', 'onload', 'onclick']
        });
    }

    function markTaskItems() {
        var items = content.querySelectorAll('li');
        for (var i = 0; i < items.length; i++) {
            var item = items[i];
            var checkbox = null;
            for (var c = 0; c < item.children.length; c++) {
                var child = item.children[c];
                if (child.tagName === 'INPUT' && child.type === 'checkbox') {
                    checkbox = child;
                    break;
                }
            }
            if (!checkbox) checkbox = item.querySelector('input[type="checkbox"]');
            if (checkbox) item.classList.add('note-task-item');
            else item.classList.remove('note-task-item');
        }
    }

    content.innerHTML = renderMarkdown(sourceNode ? sourceNode.value : '');
    content.setAttribute('contenteditable', 'true');
    content.setAttribute('spellcheck', 'true');
    var initialBoxes = content.querySelectorAll('input[type="checkbox"]');
    for (var bi = 0; bi < initialBoxes.length; bi++) {
        initialBoxes[bi].removeAttribute('disabled');
        initialBoxes[bi].classList.add('md-task');
    }
    markTaskItems();
    notifyHeadingLevel(true);
    initTableToolbar();
    ensureCodeCopyButtons();

    var savedRange = null;
    var capturedTranslationRange = null;
    document.addEventListener('selectionchange', function () {
        var selection = window.getSelection ? window.getSelection() : null;
        if (!selection || !selection.rangeCount) return;
        var range = selection.getRangeAt(0);
        if (content.contains(range.startContainer) || content.contains(range.endContainer)) {
            try { savedRange = range.cloneRange(); } catch (error) { /* ignore */ }
            notifyHeadingLevel(false);
            updateActiveTableCell();
        }
    });

    function restoreSelection() {
        content.focus();
        var selection = window.getSelection ? window.getSelection() : null;
        if (!selection) return;
        if (savedRange && content.contains(savedRange.startContainer)
                && content.contains(savedRange.endContainer)) {
            try {
                selection.removeAllRanges();
                selection.addRange(savedRange);
                return;
            } catch (error) { /* fall through */ }
        }
        if (!selection.rangeCount) {
            var range = document.createRange();
            range.selectNodeContents(content);
            range.collapse(false);
            selection.removeAllRanges();
            selection.addRange(range);
        }
    }

    function hasBlockChild(node) {
        for (var i = 0; i < node.childNodes.length; i++) {
            var child = node.childNodes[i];
            if (child.nodeType !== 1) continue;
            var tag = child.nodeName.toLowerCase();
            if (tag === 'div' || tag === 'p' || tag === 'ul' || tag === 'ol'
                    || tag === 'blockquote' || tag === 'pre' || tag === 'table'
                    || /^h[1-6]$/.test(tag)) return true;
        }
        return false;
    }

    function inlineNode(node) {
        if (node.nodeType === 3) return node.nodeValue.replace(/\u00a0/g, ' ');
        if (node.nodeType !== 1) return '';
        var tag = node.nodeName.toLowerCase();
        var inner = inlineChildren(node);
        if (/^h[1-6]$/.test(tag)) return inner;
        switch (tag) {
            case 'br': return '\n';
            case 'strong': case 'b': return '**' + inner + '**';
            case 'em': case 'i': return '*' + inner + '*';
            case 'del': case 's': case 'strike': return '~~' + inner + '~~';
            case 'code': return '`' + String(node.textContent || '').replace(/`/g, '\\`') + '`';
            case 'a': {
                var href = node.getAttribute('href') || '';
                return '[' + (inner || href) + '](' + href + ')';
            }
            case 'img':
                return '![' + (node.getAttribute('alt') || '') + ']('
                        + (node.getAttribute('src') || '') + ')';
            case 'span': {
                var colorStyle = sanitizeColorStyle(node.getAttribute('style') || '');
                if (colorStyle) {
                    return '<span style="' + escapeHtml(colorStyle) + '">' + inner + '</span>';
                }
                return inner;
            }
            default: return inner;
        }
    }

    function inlineChildren(node) {
        var out = '';
        for (var i = 0; i < node.childNodes.length; i++) {
            out += inlineNode(node.childNodes[i]);
        }
        return out;
    }

    function listItemContent(li) {
        if (hasBlockChild(li)) {
            return blockChildren(li).trim().replace(/\n+/g, '\n')
                    .split('\n').join('\n  ');
        }
        return inlineChildren(li).trim();
    }

    function blockNode(node) {
        if (node.nodeType === 3) {
            var text = node.nodeValue.replace(/\u00a0/g, ' ');
            return text.trim() ? text + '\n\n' : '';
        }
        if (node.nodeType !== 1) return '';
        var tag = node.nodeName.toLowerCase();
        if (/^h[1-6]$/.test(tag)) {
            var level = parseInt(tag.charAt(1), 10) || 1;
            return '\n' + new Array(level + 1).join('#') + ' '
                    + inlineChildren(node).trim() + '\n\n';
        }
        switch (tag) {
            case 'p': return inlineChildren(node).trim() + '\n\n';
            case 'div':
                if (hasBlockChild(node)) return blockChildren(node);
                return inlineChildren(node).trim() + '\n\n';
            case 'br': return '\n';
            case 'ul': case 'ol':
                return listNode(node, tag === 'ol') + '\n';
            case 'blockquote': {
                var quote = blockChildren(node).trim();
                if (!quote) return '';
                return quote.split('\n').map(function (line) {
                    return '> ' + line;
                }).join('\n') + '\n\n';
            }
            case 'pre': {
                var clone = node.cloneNode(true);
                var copyButtons = clone.querySelectorAll('.note-code-copy');
                for (var ci = 0; ci < copyButtons.length; ci++) {
                    copyButtons[ci].remove();
                }
                var code = String(clone.textContent || '').replace(/\n$/, '');
                return '```\n' + code + '\n```\n\n';
            }
            case 'hr': return '\n---\n\n';
            case 'table': {
                var rows = node.querySelectorAll('tr');
                if (!rows.length) return '';
                var columnCount = 0;
                var i;
                for (i = 0; i < rows.length; i++) {
                    columnCount = Math.max(columnCount, rows[i].querySelectorAll('th,td').length);
                }
                if (columnCount === 0) return '';
                var out = '';
                for (i = 0; i < rows.length; i++) {
                    var cells = rows[i].querySelectorAll('th,td');
                    var line = [];
                    for (var j = 0; j < columnCount; j++) {
                        var cellText = j < cells.length
                                ? inlineChildren(cells[j]).replace(/\n+/g, ' ').trim() : '';
                        line.push(cellText.replace(/\|/g, '\\|'));
                    }
                    out += '| ' + line.join(' | ') + ' |\n';
                    if (i === 0) {
                        var sep = [];
                        for (var k = 0; k < line.length; k++) sep.push('---');
                        out += '| ' + sep.join(' | ') + ' |\n';
                    }
                }
                return out + '\n';
            }
            default: return inlineNode(node);
        }
    }

    function listNode(list, ordered) {
        var out = '';
        var index = 1;
        for (var i = 0; i < list.childNodes.length; i++) {
            var child = list.childNodes[i];
            if (child.nodeType !== 1 || child.nodeName.toLowerCase() !== 'li') continue;
            var checkbox = child.querySelector
                    ? child.querySelector('input[type="checkbox"]') : null;
            var prefix;
            if (checkbox) {
                var checked = !!checkbox.checked || checkbox.hasAttribute('checked');
                prefix = checked ? '- [x] ' : '- [ ] ';
            } else {
                prefix = ordered ? (index + '. ') : '- ';
                if (ordered) index++;
            }
            out += prefix + listItemContent(child) + '\n';
        }
        return out.replace(/\n$/, '');
    }

    function blockChildren(node) {
        var out = '';
        for (var i = 0; i < node.childNodes.length; i++) {
            out += blockNode(node.childNodes[i]);
        }
        return out;
    }

    function serializeMarkdown() {
        var out = blockChildren(content);
        out = out.replace(/\u00a0/g, ' ');
        out = out.replace(/[ \t]+\n/g, '\n').replace(/\n{3,}/g, '\n\n').trim();
        return out ? out + '\n' : '';
    }

    function notifyChanged() {
        var markdown = serializeMarkdown();
        try {
            if (window.NoteEditor && typeof window.NoteEditor.onContentChanged === 'function') {
                window.NoteEditor.onContentChanged(markdown);
            }
        } catch (error) {
            // Bridge may be unavailable during page teardown.
        }
    }

    var changeTimer = 0;
    function scheduleChange() {
        if (changeTimer) clearTimeout(changeTimer);
        changeTimer = setTimeout(function () {
            changeTimer = 0;
            notifyChanged();
        }, 180);
    }

    function cleanContentClone() {
        var clone = content.cloneNode(true);
        var inputs = clone.querySelectorAll('input[type="checkbox"]');
        var sourceInputs = content.querySelectorAll('input[type="checkbox"]');
        for (var i = 0; i < inputs.length; i++) {
            var source = sourceInputs[i];
            if (source && source.checked) inputs[i].setAttribute('checked', '');
            else inputs[i].removeAttribute('checked');
        }
        var copyButtons = clone.querySelectorAll('.note-code-copy');
        for (var b = 0; b < copyButtons.length; b++) copyButtons[b].remove();
        var activeCells = clone.querySelectorAll('.note-table-active');
        for (var c = 0; c < activeCells.length; c++) {
            activeCells[c].classList.remove('note-table-active');
        }
        return clone;
    }

    function pathFromContent(node) {
        if (!node) return null;
        if (node === content) return [];
        var path = [];
        var current = node;
        while (current && current !== content) {
            var parent = current.parentNode;
            if (!parent) return null;
            var index = 0;
            var child = parent.firstChild;
            while (child && child !== current) {
                child = child.nextSibling;
                index++;
            }
            if (!child) return null;
            path.unshift(index);
            current = parent;
        }
        return current === content ? path : null;
    }

    function captureSelectionSnapshot() {
        var selection = window.getSelection ? window.getSelection() : null;
        if (!selection || !selection.rangeCount) return null;
        var range = selection.getRangeAt(0);
        if (!content.contains(range.startContainer)
                || !content.contains(range.endContainer)) return null;
        var startPath = pathFromContent(range.startContainer);
        var endPath = pathFromContent(range.endContainer);
        if (!startPath || !endPath) return null;
        return {
            startPath: startPath,
            startOffset: range.startOffset,
            endPath: endPath,
            endOffset: range.endOffset
        };
    }

    function resolveContentPath(path) {
        if (!path) return null;
        var node = content;
        for (var i = 0; i < path.length; i++) {
            if (!node || !node.childNodes || path[i] >= node.childNodes.length) {
                return null;
            }
            node = node.childNodes[path[i]];
        }
        return node;
    }

    function restoreSelectionSnapshot(snapshot) {
        content.focus();
        var selection = window.getSelection ? window.getSelection() : null;
        if (!selection) return;
        var range = null;
        if (snapshot && snapshot.startPath && snapshot.endPath) {
            var startNode = resolveContentPath(snapshot.startPath);
            var endNode = resolveContentPath(snapshot.endPath);
            if (startNode && endNode) {
                try {
                    var startMax = startNode.nodeType === 3
                            ? startNode.nodeValue.length
                            : (startNode.nodeType === 1 ? startNode.childNodes.length : 0);
                    var endMax = endNode.nodeType === 3
                            ? endNode.nodeValue.length
                            : (endNode.nodeType === 1 ? endNode.childNodes.length : 0);
                    range = document.createRange();
                    range.setStart(startNode,
                            Math.max(0, Math.min(startMax, snapshot.startOffset || 0)));
                    range.setEnd(endNode,
                            Math.max(0, Math.min(endMax, snapshot.endOffset || 0)));
                } catch (error) {
                    range = null;
                }
            }
        }
        if (!range) {
            range = document.createRange();
            range.selectNodeContents(content);
            range.collapse(false);
        }
        selection.removeAllRanges();
        selection.addRange(range);
        try { savedRange = range.cloneRange(); } catch (error) { /* ignore */ }
    }

    function captureHistoryEntry() {
        var clone = cleanContentClone();
        return { html: clone.innerHTML, selection: captureSelectionSnapshot() };
    }

    function notifyHistoryState() {
        var canUndo = historyIndex > 0;
        var canRedo = historyIndex >= 0 && historyIndex < historyEntries.length - 1;
        try {
            if (window.NoteEditor
                    && typeof window.NoteEditor.onHistoryChanged === 'function') {
                window.NoteEditor.onHistoryChanged(canUndo, canRedo);
            }
        } catch (error) {
            // Bridge may be unavailable during page teardown.
        }
    }

    function commitHistory() {
        if (restoringHistory) return false;
        if (historyTimer) {
            clearTimeout(historyTimer);
            historyTimer = 0;
        }
        var entry = captureHistoryEntry();
        if (historyIndex >= 0 && historyEntries[historyIndex]
                && historyEntries[historyIndex].html === entry.html) {
            if (entry.selection) historyEntries[historyIndex].selection = entry.selection;
            notifyHistoryState();
            return false;
        }
        if (historyIndex < historyEntries.length - 1) {
            historyEntries = historyEntries.slice(0, historyIndex + 1);
        }
        historyEntries.push(entry);
        if (historyEntries.length > HISTORY_LIMIT) {
            historyEntries.shift();
        }
        historyIndex = historyEntries.length - 1;
        notifyHistoryState();
        return true;
    }

    function scheduleHistoryCommit() {
        if (restoringHistory) return;
        if (historyTimer) clearTimeout(historyTimer);
        historyTimer = setTimeout(function () {
            historyTimer = 0;
            commitHistory();
        }, 450);
    }

    function restoreHistoryEntry(entry) {
        if (!entry) return;
        if (changeTimer) {
            clearTimeout(changeTimer);
            changeTimer = 0;
        }
        noteLog('history_restore', 'index=' + historyIndex + '/' + historyEntries.length
                + ' htmlLen=' + entry.html.length);
        restoringHistory = true;
        try {
            clearActiveTableCell();
            content.innerHTML = entry.html;
            content.setAttribute('contenteditable', 'true');
            markTaskItems();
            ensureCodeCopyButtons();
            notifyHeadingLevel(true);
            restoreSelectionSnapshot(entry.selection);
        } finally {
            restoringHistory = false;
        }
        notifyChanged();
        notifyHistoryState();
    }

    function undoHistory() {
        if (historyTimer) {
            clearTimeout(historyTimer);
            historyTimer = 0;
        }
        commitHistory();
        if (historyIndex <= 0) {
            noteLog('undo', 'at start index=' + historyIndex);
            notifyHistoryState();
            return false;
        }
        historyIndex--;
        noteLog('undo', 'index=' + historyIndex + ' entries=' + historyEntries.length);
        restoreHistoryEntry(historyEntries[historyIndex]);
        return true;
    }

    function redoHistory() {
        if (historyTimer) {
            clearTimeout(historyTimer);
            historyTimer = 0;
        }
        commitHistory();
        if (historyIndex < 0 || historyIndex >= historyEntries.length - 1) {
            noteLog('redo', 'at end index=' + historyIndex);
            notifyHistoryState();
            return false;
        }
        historyIndex++;
        noteLog('redo', 'index=' + historyIndex + ' entries=' + historyEntries.length);
        restoreHistoryEntry(historyEntries[historyIndex]);
        return true;
    }

    function closestBlockquote(node) {
        while (node && node !== content) {
            if (node.nodeType === 1 && node.nodeName.toLowerCase() === 'blockquote') {
                return node;
            }
            node = node.parentNode;
        }
        return null;
    }

    // Lists, code blocks and table cells inside a quote keep their own Enter
    // behaviour instead of the quote continuation.
    function closestQuoteExcludedBlock(node, blockquote) {
        var current = node;
        while (current && current !== blockquote) {
            if (current.nodeType === 1) {
                var tag = current.nodeName.toLowerCase();
                if (tag === 'li' || tag === 'pre' || tag === 'td' || tag === 'th'
                        || tag === 'table' || /^h[1-6]$/.test(tag)) {
                    return current;
                }
            }
            current = current.parentNode;
        }
        return null;
    }

    function closestPre(node) {
        while (node && node !== content) {
            if (node.nodeType === 1 && node.nodeName.toLowerCase() === 'pre') {
                return node;
            }
            node = node.parentNode;
        }
        return null;
    }

    function codeContentRoot(pre) {
        if (!pre) return null;
        for (var i = 0; i < pre.childNodes.length; i++) {
            var child = pre.childNodes[i];
            if (child.nodeType === 1 && child.nodeName.toLowerCase() === 'code') {
                return child;
            }
        }
        return pre;
    }

    function hasContentAfterCaret(container, range) {
        try {
            var probe = range.cloneRange();
            probe.selectNodeContents(container);
            probe.setStart(range.endContainer, range.endOffset);
            var after = typeof probe.toString === 'function' ? probe.toString() : '';
            return after.replace(/[\s\u00a0\u200b]/g, '').length > 0;
        } catch (error) {
            return true;
        }
    }

    function hasSubstantiveContent(block) {
        if (String(block.textContent || '').replace(/\u00a0/g, ' ').trim()) return true;
        var stack = [block];
        while (stack.length) {
            var node = stack.pop();
            if (!node || node.nodeType !== 1) continue;
            if (node.classList && node.classList.contains('note-code-copy')) continue;
            var tag = node.nodeName.toLowerCase();
            if (tag === 'img' || tag === 'svg' || tag === 'video' || tag === 'audio'
                    || tag === 'iframe' || tag === 'canvas' || tag === 'hr'
                    || tag === 'table' || tag === 'input') {
                return true;
            }
            for (var i = 0; i < node.childNodes.length; i++) {
                if (node.childNodes[i].nodeType === 1) stack.push(node.childNodes[i]);
            }
        }
        return false;
    }

    function trimTrailingEmptyCodeLine(root) {
        var removed = false;
        function visit(node) {
            if (!node || removed) return false;
            if (node.nodeType === 3) {
                var value = node.nodeValue || '';
                var match = value.match(/\r?\n$/);
                if (match) {
                    node.nodeValue = value.slice(0, value.length - match[0].length);
                    removed = true;
                    return true;
                }
                return value.trim().length > 0;
            }
            if (node.nodeType !== 1) return false;
            var tag = node.nodeName.toLowerCase();
            if (node.classList && node.classList.contains('note-code-copy')) return false;
            if (tag === 'br') {
                if (node.parentNode) node.parentNode.removeChild(node);
                removed = true;
                return true;
            }
            if ((tag === 'div' || tag === 'p')
                    && !String(node.textContent || '').replace(/\u00a0/g, ' ').trim()) {
                if (node.parentNode) node.parentNode.removeChild(node);
                removed = true;
                return true;
            }
            for (var i = node.childNodes.length - 1; i >= 0; i--) {
                if (visit(node.childNodes[i])) return true;
            }
            return false;
        }
        visit(root);
        return removed;
    }

    function insertParagraphAfterBlock(block, selection) {
        var paragraph = document.createElement('p');
        paragraph.appendChild(document.createElement('br'));
        if (block.parentNode) {
            block.parentNode.insertBefore(paragraph, block.nextSibling);
        } else {
            content.appendChild(paragraph);
        }
        content.focus();
        var range = document.createRange();
        range.selectNodeContents(paragraph);
        range.collapse(false);
        if (selection) {
            selection.removeAllRanges();
            selection.addRange(range);
        }
        try { savedRange = range.cloneRange(); } catch (error) { /* ignore */ }
        return range;
    }

    // Collects the text of the quote line the caret is on: everything between
    // the last <br> before the caret and the caret itself. An empty result
    // means the current quote line has not been filled in yet.
    function currentQuoteLine(blockquote, range) {
        var caretNode = range.startContainer;
        var caretOffset = range.startOffset;
        if (!caretNode || !blockquote.contains(caretNode)) return '';
        var collected = '';
        var stopped = false;
        var visit = function (node) {
            if (stopped || !node) return;
            if (node === caretNode && node.nodeType === 3) {
                collected += node.nodeValue.slice(0, caretOffset);
                stopped = true;
                return;
            }
            if (node.nodeType === 3) {
                collected += node.nodeValue;
                return;
            }
            if (node.nodeType !== 1) return;
            if (node.nodeName.toLowerCase() === 'br') {
                collected += '\n';
                return;
            }
            if (node === caretNode) {
                // Caret sits between children of this element.
                var before = node.childNodes;
                for (var j = 0; j < caretOffset && j < before.length && !stopped; j++) {
                    visit(before[j]);
                }
                stopped = true;
                return;
            }
            if (!node.contains(caretNode)) {
                collected += String(node.textContent || '');
                var siblingTag = node.nodeName.toLowerCase();
                if (/^(p|div|li|blockquote|section|article|aside|header|footer|main|figure|figcaption|pre|table|ul|ol|h[1-6])$/.test(siblingTag)) {
                    collected += '\n';
                }
                return;
            }
            var kids = node.childNodes;
            for (var i = 0; i < kids.length && !stopped; i++) visit(kids[i]);
        };
        visit(blockquote);
        var lines = collected.split('\n');
        return String(lines[lines.length - 1] || '')
                .replace(/\u00a0/g, ' ').trim();
    }

    function isBlankQuoteNode(node) {
        if (node.nodeType === 3) {
            return !node.nodeValue.replace(/\u00a0/g, ' ').trim();
        }
        if (node.nodeType !== 1) return false;
        var tag = node.nodeName.toLowerCase();
        if (tag === 'br') return true;
        if (tag === 'p' || tag === 'div') {
            if (String(node.textContent || '').replace(/\u00a0/g, ' ').trim()) return false;
            return !(node.querySelector && node.querySelector('img'));
        }
        return false;
    }

    function trimBlankQuoteTail(container) {
        var trailing = container.lastChild;
        while (trailing) {
            if (trailing.nodeType === 1) {
                var tag = trailing.nodeName.toLowerCase();
                if (tag === 'p' || tag === 'div') {
                    trimBlankQuoteTail(trailing);
                    if (!isBlankQuoteNode(trailing)) break;
                } else if (!isBlankQuoteNode(trailing)) {
                    break;
                }
            } else if (!isBlankQuoteNode(trailing)) {
                break;
            }
            var prev = trailing.previousSibling;
            container.removeChild(trailing);
            trailing = prev;
        }
    }

    function exitBlockquote(blockquote, selection) {
        // Drop the empty trailing line the user just left blank.
        noteLog('quote_exit', 'html=' + shortLogText(blockquote.innerHTML, 120));
        trimBlankQuoteTail(blockquote);
        var range = insertParagraphAfterBlock(blockquote, selection);
        if (!hasSubstantiveContent(blockquote)) {
            if (blockquote.parentNode) blockquote.parentNode.removeChild(blockquote);
        }
        return range;
    }

    function exitCodeBlock(pre, selection) {
        noteLog('code_exit', 'html=' + shortLogText(pre.innerHTML, 120));
        var root = codeContentRoot(pre);
        trimTrailingEmptyCodeLine(root);
        var range = insertParagraphAfterBlock(pre, selection);
        if (!hasSubstantiveContent(pre)) {
            if (pre.parentNode) pre.parentNode.removeChild(pre);
        }
        return range;
    }

    function insertCodeLineBreak(selection, range) {
        if (!selection || !range) return false;
        var container = range.startContainer;
        var offset = range.startOffset;
        if (!container) return false;
        if (container.nodeType === 3) {
            var value = container.nodeValue || '';
            offset = Math.max(0, Math.min(offset, value.length));
            container.nodeValue = value.slice(0, offset) + '\n' + value.slice(offset);
            var textRange = document.createRange();
            textRange.setStart(container, offset + 1);
            textRange.collapse(true);
            selection.removeAllRanges();
            selection.addRange(textRange);
            try { savedRange = textRange.cloneRange(); } catch (error) { /* ignore */ }
            return true;
        }
        if (container.nodeType === 1) {
            var ref = container.childNodes[offset] || null;
            var newline = document.createTextNode('\n');
            container.insertBefore(newline, ref);
            var elementRange = document.createRange();
            elementRange.setStart(newline, 1);
            elementRange.collapse(true);
            selection.removeAllRanges();
            selection.addRange(elementRange);
            try { savedRange = elementRange.cloneRange(); } catch (error) { /* ignore */ }
            return true;
        }
        return false;
    }

    function caretInBlockquote(blockquote) {
        var sel = window.getSelection ? window.getSelection() : null;
        if (!sel || !sel.rangeCount) return false;
        var node = sel.getRangeAt(0).startContainer;
        return !!node && content.contains(node) && !!closestBlockquote(node);
    }

    function placeCaretAfterNode(node) {
        var after = document.createRange();
        after.setStartAfter(node);
        after.collapse(true);
        var selection = window.getSelection ? window.getSelection() : null;
        if (selection) {
            try {
                selection.removeAllRanges();
                selection.addRange(after);
            } catch (error) { /* ignore */ }
        }
        try { savedRange = after.cloneRange(); } catch (error) { /* ignore */ }
        return after;
    }

    function continueQuoteManually(blockquote, selection, range) {
        var br = document.createElement('br');
        var beforeNode = null;
        var beforeOffset = 0;
        try {
            beforeNode = range.startContainer;
            beforeOffset = range.startOffset;
        } catch (error) { /* ignore */ }
        var inserted = false;
        if (beforeNode && blockquote.contains(beforeNode)) {
            if (beforeNode.nodeType === 3 && beforeNode.parentNode) {
                var splitOffset = Math.min(beforeOffset, beforeNode.nodeValue.length);
                var tailText = beforeNode.splitText(splitOffset);
                beforeNode.parentNode.insertBefore(br, tailText);
                inserted = true;
            } else if (beforeNode.nodeType === 1) {
                var ref = beforeNode.childNodes[beforeOffset] || null;
                beforeNode.insertBefore(br, ref);
                inserted = true;
            }
        }
        if (!inserted) blockquote.appendChild(br);
        return placeCaretAfterNode(br);
    }

    function continueBlockquote(blockquote, selection, range) {
        content.focus();
        var handled = false;
        try {
            handled = document.execCommand('insertLineBreak', false, null);
        } catch (error) {
            handled = false;
        }
        var caretInQuote = caretInBlockquote(blockquote);
        noteLog('quote_break', 'exec=' + handled + ' caretInQuote=' + caretInQuote
                + ' caretNode=' + tagOfNode(selection && selection.rangeCount
                        ? selection.getRangeAt(0).startContainer : null));
        if (!handled || !caretInQuote) {
            // Some WebViews leave the quote on Enter; keep the line break and
            // the caret inside the current blockquote.
            noteLog('quote_break_manual', 'split=' + (handled && !caretInQuote));
            continueQuoteManually(blockquote, selection, range);
        }
        var after = selection && selection.rangeCount
                ? selection.getRangeAt(0) : range;
        try { savedRange = after.cloneRange(); } catch (error) { /* ignore */ }
        return after;
    }

    function hasTaskCheckbox(item) {
        if (!item) return false;
        var stack = [item];
        while (stack.length) {
            var node = stack.pop();
            if (!node || node.nodeType !== 1) continue;
            if (node.nodeName.toLowerCase() === 'input') {
                var type = node.getAttribute ? node.getAttribute('type') : '';
                if ((type || node.type || '').toLowerCase() === 'checkbox') return true;
            }
            for (var i = 0; i < node.childNodes.length; i++) {
                if (node.childNodes[i].nodeType === 1) stack.push(node.childNodes[i]);
            }
        }
        return false;
    }

    function taskItemHasContent(item) {
        if (String(item.textContent || '').replace(/\u00a0/g, ' ').trim()) return true;
        var stack = [item];
        while (stack.length) {
            var node = stack.pop();
            if (!node || node.nodeType !== 1) continue;
            var tag = node.nodeName.toLowerCase();
            if (tag === 'input' || tag === 'br') continue;
            if (tag === 'img' || tag === 'svg' || tag === 'video' || tag === 'audio'
                    || tag === 'iframe' || tag === 'canvas') {
                return true;
            }
            for (var i = 0; i < node.childNodes.length; i++) {
                if (node.childNodes[i].nodeType === 1) stack.push(node.childNodes[i]);
            }
        }
        return false;
    }

    function closestEmptyTaskItem(node) {
        var current = node;
        var item = null;
        while (current && current !== content) {
            if (current.nodeType === 1 && current.nodeName.toLowerCase() === 'li') {
                item = current;
                break;
            }
            current = current.parentNode;
        }
        if (!item || !hasTaskCheckbox(item) || taskItemHasContent(item)) return null;
        var list = item.parentNode;
        if (!list || list.nodeType !== 1) return null;
        var tag = list.nodeName.toLowerCase();
        if (tag !== 'ul' && tag !== 'ol') return null;
        var items = [];
        var index = -1;
        for (var i = 0; i < list.childNodes.length; i++) {
            var child = list.childNodes[i];
            if (child.nodeType === 1 && child.nodeName.toLowerCase() === 'li') {
                if (child === item) index = items.length;
                items.push(child);
            }
        }
        if (index < 0) return null;
        return { item: item, list: list, items: items, index: index };
    }

    function removeEmptyTaskItem(context, selection) {
        var item = context.item;
        var list = context.list;
        var prevItem = context.index > 0 ? context.items[context.index - 1] : null;
        var nextItem = context.index + 1 < context.items.length
                ? context.items[context.index + 1] : null;
        list.removeChild(item);
        var range = document.createRange();
        if (prevItem) {
            range.selectNodeContents(prevItem);
            range.collapse(false);
        } else {
            var prevBlock = meaningfulSibling(list, -1);
            if (prevBlock) {
                if (prevBlock.nodeType === 3) {
                    range.setStart(prevBlock, prevBlock.nodeValue.length);
                    range.collapse(true);
                } else {
                    range.selectNodeContents(prevBlock);
                    range.collapse(false);
                }
            } else if (nextItem) {
                range.selectNodeContents(nextItem);
                range.collapse(true);
            } else {
                range = removeEmptyBlock(list, selection);
                return range;
            }
        }
        content.focus();
        if (selection) {
            selection.removeAllRanges();
            selection.addRange(range);
        }
        try { savedRange = range.cloneRange(); } catch (error) { /* ignore */ }
        return range;
    }

    function meaningfulSibling(node, direction) {
        var sibling = direction < 0 ? node.previousSibling : node.nextSibling;
        while (sibling) {
            if (sibling.nodeType === 1 && sibling.classList
                    && sibling.classList.contains('note-code-copy')) {
                sibling = direction < 0 ? sibling.previousSibling : sibling.nextSibling;
                continue;
            }
            if (sibling.nodeType === 3
                    && !sibling.nodeValue.replace(/\u00a0/g, ' ').trim()) {
                sibling = direction < 0 ? sibling.previousSibling : sibling.nextSibling;
                continue;
            }
            break;
        }
        return sibling;
    }

    function removeEmptyBlock(block, selection) {
        if (!block || !block.parentNode) return null;
        var parent = block.parentNode;
        var prev = meaningfulSibling(block, -1);
        var next = meaningfulSibling(block, 1);
        var range = document.createRange();
        if (!prev && !next) {
            var paragraph = document.createElement('p');
            paragraph.appendChild(document.createElement('br'));
            parent.insertBefore(paragraph, block);
            parent.removeChild(block);
            range.selectNodeContents(paragraph);
            range.collapse(false);
        } else if (prev) {
            parent.removeChild(block);
            if (prev.nodeType === 3) {
                range.setStart(prev, prev.nodeValue.length);
                range.collapse(true);
            } else {
                range.selectNodeContents(prev);
                range.collapse(false);
            }
        } else {
            parent.removeChild(block);
            if (next.nodeType === 3) {
                range.setStart(next, 0);
                range.collapse(true);
            } else {
                range.selectNodeContents(next);
                range.collapse(true);
            }
        }
        content.focus();
        if (selection) {
            selection.removeAllRanges();
            selection.addRange(range);
        }
        try { savedRange = range.cloneRange(); } catch (error) { /* ignore */ }
        return range;
    }

    content.addEventListener('keydown', function (event) {
        if (!event || event.isComposing || event.shiftKey || event.ctrlKey
                || event.altKey || event.metaKey) {
            return;
        }
        var isEnter = event.key === 'Enter' || event.keyCode === 13;
        var isBackspace = event.key === 'Backspace' || event.keyCode === 8;
        if (!isEnter && !isBackspace) return;
        var selection = window.getSelection ? window.getSelection() : null;
        if (!selection || !selection.rangeCount) return;
        var node = selection.anchorNode;
        var element = node && node.nodeType === 1 ? node
                : (node && node.parentElement ? node.parentElement : null);
        var range = selection.getRangeAt(0);
        if (isBackspace) {
            if (!range.collapsed) return;
            var preBack = closestPre(node);
            var quoteBack = closestBlockquote(node);
            var block = preBack || quoteBack;
            if (preBack && quoteBack && quoteBack.contains(preBack)) {
                block = preBack;
            } else if (preBack && quoteBack && preBack.contains(quoteBack)) {
                block = quoteBack;
            }
            if (block && !hasSubstantiveContent(block)) {
                event.preventDefault();
                noteLog('empty_block_backspace', 'tag=' + block.nodeName.toLowerCase()
                        + ' chain=' + blockContextLog(node));
                commitHistory();
                removeEmptyBlock(block, selection);
                scheduleChange();
                commitHistory();
                return;
            }
            var taskContext = closestEmptyTaskItem(node);
            if (taskContext) {
                event.preventDefault();
                noteLog('empty_task_item_backspace', 'count=' + taskContext.items.length
                        + ' index=' + taskContext.index + ' chain=' + blockContextLog(node));
                commitHistory();
                if (taskContext.items.length === 1) {
                    removeEmptyBlock(taskContext.list, selection);
                } else {
                    removeEmptyTaskItem(taskContext, selection);
                }
                scheduleChange();
                commitHistory();
                return;
            }
            return;
        }
        var blockquote = closestBlockquote(node);
        var enterContext = 'block=' + tagOfNode(element) + ' chain=' + blockContextLog(node)
                + ' collapsed=' + range.collapsed
                + ' node=' + tagOfNode(range.startContainer)
                + ' offset=' + range.startOffset
                + ' target=' + tagOfNode(event.target);
        if (blockquote && !closestQuoteExcludedBlock(node, blockquote)) {
            event.preventDefault();
            commitHistory();
            var lineText = currentQuoteLine(blockquote, range);
            noteLog('enter_quote', enterContext + ' lineLen=' + lineText.length
                    + ' line="' + shortLogText(lineText) + '"');
            if (!range.collapsed || !lineText) {
                // Empty current quote line: a second Enter finishes editing.
                noteLog('enter_quote_exit', 'lineLen=' + lineText.length
                        + ' blockquoteTextLen=' + String(blockquote.textContent || '').length);
                exitBlockquote(blockquote, selection);
            } else {
                noteLog('enter_quote_continue', 'lineLen=' + lineText.length);
                continueBlockquote(blockquote, selection, range);
            }
            scheduleChange();
            commitHistory();
            return;
        }
        if (blockquote) {
            noteLog('enter_quote_skipped', enterContext
                    + ' excluded=' + tagOfNode(closestQuoteExcludedBlock(node, blockquote)));
        }
        var preBlock = closestPre(node);
        if (preBlock && range.collapsed) {
            var codeRoot = codeContentRoot(preBlock);
            if (codeRoot && codeRoot.contains(range.startContainer)) {
                event.preventDefault();
                var codeLine = currentQuoteLine(preBlock, range);
                noteLog('enter_code', enterContext + ' lineLen=' + codeLine.length
                        + ' line="' + shortLogText(codeLine) + '"');
                if (!codeLine && !hasContentAfterCaret(preBlock, range)) {
                    noteLog('enter_code_exit', enterContext);
                    commitHistory();
                    exitCodeBlock(preBlock, selection);
                    scheduleChange();
                    commitHistory();
                    return;
                }
                noteLog('enter_code_continue', enterContext + ' lineLen=' + codeLine.length);
                commitHistory();
                insertCodeLineBreak(selection, range);
                scheduleChange();
                commitHistory();
                return;
            }
        }
        var item = element && element.closest ? element.closest('li') : null;
        if (!item || !content.contains(item)) {
            noteLog('enter_default', enterContext);
            return;
        }
        var checkbox = item.querySelector('input[type="checkbox"]');
        if (!checkbox) {
            noteLog('enter_li', enterContext + ' checkbox=0');
            return;
        }
        var itemText = String(item.textContent || '')
                .replace(/\u00a0/g, ' ').trim();
        if (!itemText) {
            noteLog('enter_todo_exit', enterContext);
            event.preventDefault();
            commitHistory();
            var todoList = item.closest ? item.closest('ul, ol') : item.parentNode;
            if (item.parentNode) item.parentNode.removeChild(item);
            var paragraph = document.createElement('p');
            paragraph.appendChild(document.createElement('br'));
            if (todoList && todoList.parentNode) {
                if (todoList.querySelector('li')) {
                    todoList.parentNode.insertBefore(paragraph, todoList.nextSibling);
                } else {
                    todoList.parentNode.replaceChild(paragraph, todoList);
                }
            } else {
                content.appendChild(paragraph);
            }
            content.focus();
            var doneRange = document.createRange();
            doneRange.selectNodeContents(paragraph);
            doneRange.collapse(false);
            selection.removeAllRanges();
            selection.addRange(doneRange);
            try { savedRange = doneRange.cloneRange(); } catch (error) { /* ignore */ }
            markTaskItems();
            scheduleChange();
            commitHistory();
            return;
        }
        noteLog('enter_todo_next', enterContext + ' textLen=' + itemText.length);
        event.preventDefault();
        commitHistory();
        var nextItem = document.createElement('li');
        nextItem.className = 'note-task-item';
        var nextCheckbox = document.createElement('input');
        nextCheckbox.type = 'checkbox';
        nextCheckbox.className = 'md-task';
        nextItem.appendChild(nextCheckbox);
        var spaceNode = document.createTextNode('\u00a0');
        nextItem.appendChild(spaceNode);
        if (item.parentNode) item.parentNode.insertBefore(nextItem, item.nextSibling);
        content.focus();
        var range2 = document.createRange();
        range2.setStart(spaceNode, 1);
        range2.collapse(true);
        selection.removeAllRanges();
        selection.addRange(range2);
        try { savedRange = range2.cloneRange(); } catch (error) { /* ignore */ }
        markTaskItems();
        scheduleChange();
        commitHistory();
    });

    content.addEventListener('input', function () {
        markTaskItems();
        ensureCodeCopyButtons();
        notifyHeadingLevel(false);
        if (activeTable) positionTableControls();
        scheduleChange();
        scheduleHistoryCommit();
    });
    content.addEventListener('change', function (event) {
        if (event && event.target && event.target.type === 'checkbox') {
            noteLog('task_toggle', 'checked=' + !!event.target.checked
                    + ' chain=' + blockContextLog(event.target));
            markTaskItems();
            scheduleChange();
            commitHistory();
        }
    });
    content.addEventListener('blur', function () {
        if (changeTimer) {
            clearTimeout(changeTimer);
            changeTimer = 0;
        }
        noteLog('blur', 'markdownLen=' + serializeMarkdown().length);
        notifyChanged();
        if (historyTimer) {
            clearTimeout(historyTimer);
            historyTimer = 0;
        }
        commitHistory();
    });

    function currentBlockTag() {
        var selection = window.getSelection ? window.getSelection() : null;
        if (!selection || !selection.rangeCount) return '';
        var node = selection.anchorNode;
        while (node && node !== content) {
            if (node.nodeType === 1) {
                var tag = node.nodeName.toLowerCase();
                if (/^(p|div|h[1-6]|blockquote|pre|li)$/.test(tag)) return tag;
            }
            node = node.parentNode;
        }
        return '';
    }

    function currentHeadingLevel() {
        var selection = window.getSelection ? window.getSelection() : null;
        if (!selection || !selection.rangeCount) return 0;
        var node = selection.anchorNode;
        while (node && node !== content) {
            if (node.nodeType === 1) {
                var tag = node.nodeName.toLowerCase();
                if (/^h[1-6]$/.test(tag)) return parseInt(tag.charAt(1), 10);
                if (/^(p|div|li|blockquote|pre)$/.test(tag)) return 0;
            }
            node = node.parentNode;
        }
        return 0;
    }

    function notifyHeadingLevel(force) {
        var level = currentHeadingLevel();
        if (!force && level === lastHeadingLevel) return;
        lastHeadingLevel = level;
        try {
            if (window.NoteEditor
                    && typeof window.NoteEditor.onHeadingLevelChanged === 'function') {
                window.NoteEditor.onHeadingLevelChanged(level);
            }
        } catch (error) {
            // Bridge may be unavailable during page teardown.
        }
    }

    function setHeadingLevel(level) {
        level = parseInt(level, 10);
        if (isNaN(level)) level = 0;
        level = Math.max(0, Math.min(6, level));
        restoreSelection();
        var target = level === 0 ? 'p' : 'h' + level;
        try {
            document.execCommand('formatBlock', false, '<' + target + '>');
        } catch (error) { /* ignore */ }
        notifyHeadingLevel(true);
        setTimeout(function () { notifyHeadingLevel(true); }, 0);
    }

    function toggleBlock(tag) {
        restoreSelection();
        var current = currentBlockTag();
        var target = current === tag ? 'p' : tag;
        try {
            document.execCommand('formatBlock', false, '<' + target + '>');
        } catch (error) { /* ignore */ }
        noteLog('toggle_block', 'tag=' + tag + ' from=' + current + ' target=' + target
                + ' now=' + currentBlockTag());
    }

    function closestEditableLineBlock(node) {
        var current = node && node.nodeType === 3 ? node.parentNode : node;
        while (current && current !== content) {
            if (current.nodeType === 1) {
                var tag = current.nodeName.toLowerCase();
                if (/^(p|div|h[1-6]|li)$/.test(tag)) return current;
            }
            current = current.parentNode;
        }
        return null;
    }

    function createTaskCheckbox() {
        var checkbox = document.createElement('input');
        checkbox.type = 'checkbox';
        checkbox.className = 'md-task';
        return checkbox;
    }

    function convertLineBlockToTaskItem(block) {
        if (!block || !block.parentNode) return null;
        var tag = block.nodeName.toLowerCase();
        if (tag === 'li') {
            if (block.querySelector('input[type="checkbox"]')) return null;
            block.classList.add('note-task-item');
            var checkbox = createTaskCheckbox();
            var space = document.createTextNode('\u00a0');
            block.insertBefore(space, block.firstChild);
            block.insertBefore(checkbox, space);
            return block;
        }
        if (!/^(p|div|h[1-6])$/.test(tag) || hasBlockChild(block)) return null;
        var parent = block.parentNode;
        var list = document.createElement('ul');
        var item = document.createElement('li');
        item.className = 'note-task-item';
        item.appendChild(createTaskCheckbox());
        item.appendChild(document.createTextNode('\u00a0'));
        while (block.firstChild) item.appendChild(block.firstChild);
        list.appendChild(item);
        parent.insertBefore(list, block);
        parent.removeChild(block);
        return item;
    }

    function placeCaretAtTaskItemEnd(item) {
        if (!item) return;
        var range = document.createRange();
        range.selectNodeContents(item);
        range.collapse(false);
        var selection = window.getSelection ? window.getSelection() : null;
        if (selection) {
            selection.removeAllRanges();
            selection.addRange(range);
        }
        try { savedRange = range.cloneRange(); } catch (error) { /* ignore */ }
    }

    function insertHtml(html) {
        try {
            document.execCommand('insertHTML', false, html);
        } catch (error) {
            content.innerHTML += html;
        }
    }

    function copyCodeLabel() {
        var lang = (document.documentElement.lang || 'en').toLowerCase().slice(0, 2);
        if (lang === 'ru') return 'Копировать';
        if (lang === 'zh') return '复制';
        return 'Copy code';
    }

    function copyCodeBlock(pre) {
        if (!pre) return;
        var clone = pre.cloneNode(true);
        var buttons = clone.querySelectorAll('.note-code-copy');
        for (var i = 0; i < buttons.length; i++) buttons[i].remove();
        var text = String(clone.textContent || '');
        noteLog('code_copy', 'len=' + text.length);
        try {
            if (window.NoteEditor && typeof window.NoteEditor.copyText === 'function') {
                window.NoteEditor.copyText(text);
                return;
            }
        } catch (error) { /* fall through to clipboard API */ }
        try {
            if (navigator.clipboard && navigator.clipboard.writeText) {
                navigator.clipboard.writeText(text);
            }
        } catch (error) { /* ignore */ }
    }

    function ensureCodeCopyButtons() {
        if (!content) return;
        var pres = content.querySelectorAll('pre');
        var copyIcon = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" '
                + 'fill="none" stroke="currentColor" stroke-width="2" '
                + 'stroke-linecap="round" stroke-linejoin="round">'
                + '<rect width="14" height="14" x="8" y="8" rx="2" ry="2"></rect>'
                + '<path d="M4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2">'
                + '</path></svg>';
        for (var i = 0; i < pres.length; i++) {
            var pre = pres[i];
            var existing = false;
            for (var j = 0; j < pre.children.length; j++) {
                if (pre.children[j].classList
                        && pre.children[j].classList.contains('note-code-copy')) {
                    existing = true;
                    break;
                }
            }
            if (existing) continue;
            var button = document.createElement('button');
            button.type = 'button';
            button.className = 'note-code-copy';
            button.contentEditable = 'false';
            button.tabIndex = -1;
            button.title = copyCodeLabel();
            button.setAttribute('aria-label', copyCodeLabel());
            button.innerHTML = copyIcon;
            button.addEventListener('mousedown', function (event) {
                event.preventDefault();
            });
            (function (block) {
                button.addEventListener('click', function (event) {
                    event.preventDefault();
                    event.stopPropagation();
                    copyCodeBlock(block);
                });
            })(pre);
            pre.appendChild(button);
        }
    }

    function focusCodeBlock(pre) {
        if (!pre) return;
        var code = pre.querySelector('code') || pre;
        if (!code.firstChild) {
            code.appendChild(document.createTextNode(' '));
        }
        content.focus();
        var range = document.createRange();
        range.selectNodeContents(code);
        range.collapse(false);
        var selection = window.getSelection ? window.getSelection() : null;
        if (selection) {
            selection.removeAllRanges();
            selection.addRange(range);
        }
        try { savedRange = range.cloneRange(); } catch (error) { /* ignore */ }
        scheduleChange();
    }

    function initTableToolbar() {
        if (tableRowHandle) return;
        var lang = (document.documentElement.lang || 'en').toLowerCase().slice(0, 2);
        var translations = {
            ru: {
                rowMenu: 'Строка',
                colMenu: 'Столбец',
                addRowAbove: 'Добавить строку выше',
                addRowBelow: 'Добавить строку ниже',
                deleteRow: 'Удалить строку',
                addColLeft: 'Добавить столбец слева',
                addColRight: 'Добавить столбец справа',
                deleteCol: 'Удалить столбец'
            },
            en: {
                rowMenu: 'Row actions',
                colMenu: 'Column actions',
                addRowAbove: 'Add row above',
                addRowBelow: 'Add row below',
                deleteRow: 'Delete row',
                addColLeft: 'Add column left',
                addColRight: 'Add column right',
                deleteCol: 'Delete column'
            },
            zh: {
                rowMenu: '行操作',
                colMenu: '列操作',
                addRowAbove: '在上方添加行',
                addRowBelow: '在下方添加行',
                deleteRow: '删除行',
                addColLeft: '在左侧添加列',
                addColRight: '在右侧添加列',
                deleteCol: '删除列'
            }
        };
        var labels = translations[lang] || translations.en;
        tableRowHandle = createTableHandle('row', labels.rowMenu);
        tableColumnHandle = createTableHandle('col', labels.colMenu);
        document.body.appendChild(tableRowHandle);
        document.body.appendChild(tableColumnHandle);
        tableMenu = document.createElement('div');
        tableMenu.id = 'note-table-menu';
        tableMenu.className = 'note-table-menu';
        tableMenu.setAttribute('contenteditable', 'false');
        document.body.appendChild(tableMenu);
        document.addEventListener('mousedown', function (event) {
            if (isTableUiTarget(event.target)) return;
            closeTableMenu();
            if (activeTableCell && !content.contains(event.target)) {
                clearActiveTableCell();
            }
        }, true);
        document.addEventListener('touchstart', function (event) {
            if (isTableUiTarget(event.target)) return;
            closeTableMenu();
            if (activeTableCell && !content.contains(event.target)) {
                clearActiveTableCell();
            }
        }, true);
        document.addEventListener('keydown', function (event) {
            if (event && (event.key === 'Escape' || event.keyCode === 27)) {
                closeTableMenu();
            }
        });
        window.addEventListener('scroll', function () {
            closeTableMenu();
            positionTableControls();
        }, true);
        window.addEventListener('resize', function () {
            closeTableMenu();
            positionTableControls();
        });
    }

    function createTableHandle(kind, label) {
        var button = document.createElement('button');
        button.type = 'button';
        button.className = 'note-table-handle ' + kind;
        button.tabIndex = -1;
        button.title = label;
        button.setAttribute('contenteditable', 'false');
        button.setAttribute('aria-label', label);
        for (var i = 0; i < 3; i++) {
            var dot = document.createElement('span');
            dot.className = 'note-table-dot';
            button.appendChild(dot);
        }
        button.addEventListener('mousedown', function (event) {
            if (event.preventDefault) event.preventDefault();
            if (event.stopPropagation) event.stopPropagation();
        });
        button.addEventListener('click', function (event) {
            if (event.preventDefault) event.preventDefault();
            if (event.stopPropagation) event.stopPropagation();
            openTableMenu(kind, button);
        });
        return button;
    }

    function isTableUiTarget(target) {
        return !!target && ((tableRowHandle && tableRowHandle.contains(target))
                || (tableColumnHandle && tableColumnHandle.contains(target))
                || (tableMenu && tableMenu.contains(target)));
    }

    function hideTableControls() {
        closeTableMenu();
        if (tableRowHandle) tableRowHandle.classList.remove('visible');
        if (tableColumnHandle) tableColumnHandle.classList.remove('visible');
    }

    function closeTableMenu() {
        if (!tableMenu) return;
        tableMenu.classList.remove('visible');
        tableMenu.innerHTML = '';
    }

    function openTableMenu(kind, anchor) {
        if (!tableMenu || !activeTable || !activeTableCell || !anchor) return;
        var lang = (document.documentElement.lang || 'en').toLowerCase().slice(0, 2);
        var labels = lang === 'ru' ? {
            addRowAbove: 'Добавить строку выше',
            addRowBelow: 'Добавить строку ниже',
            toggleHeader: 'Переключить заголовок',
            deleteRow: 'Удалить строку',
            addColLeft: 'Добавить столбец слева',
            addColRight: 'Добавить столбец справа',
            deleteCol: 'Удалить столбец'
        } : lang === 'zh' ? {
            addRowAbove: '在上方添加行',
            addRowBelow: '在下方添加行',
            toggleHeader: '切换表头',
            deleteRow: '删除行',
            addColLeft: '在左侧添加列',
            addColRight: '在右侧添加列',
            deleteCol: '删除列'
        } : {
            addRowAbove: 'Add row above',
            addRowBelow: 'Add row below',
            toggleHeader: 'Toggle header',
            deleteRow: 'Delete row',
            addColLeft: 'Add column left',
            addColRight: 'Add column right',
            deleteCol: 'Delete column'
        };
        var actions = [];
        if (kind === 'row') {
            var tableRows = activeTable.rows
                    ? Array.prototype.slice.call(activeTable.rows) : [];
            var activeRow = activeTableCell.parentNode;
            var firstRow = tableRows.length > 0 && activeRow === tableRows[0];
            actions.push(['rowAbove', labels.addRowAbove, false]);
            actions.push(['rowBelow', labels.addRowBelow, false]);
            if (firstRow) {
                actions.push(['toggleHeader', labels.toggleHeader, false]);
            }
            actions.push(['deleteRow', labels.deleteRow, true]);
        } else {
            actions.push(['colLeft', labels.addColLeft, false]);
            actions.push(['colRight', labels.addColRight, false]);
            actions.push(['deleteCol', labels.deleteCol, true]);
        }
        tableMenu.innerHTML = '';
        for (var i = 0; i < actions.length; i++) {
            (function (item) {
                var button = document.createElement('button');
                button.type = 'button';
                button.tabIndex = -1;
                button.textContent = item[1];
                button.title = item[1];
                button.setAttribute('contenteditable', 'false');
                if (item[2]) button.className = 'danger';
                button.addEventListener('mousedown', function (event) {
                    if (event.preventDefault) event.preventDefault();
                    if (event.stopPropagation) event.stopPropagation();
                });
                button.addEventListener('click', function (event) {
                    if (event.preventDefault) event.preventDefault();
                    if (event.stopPropagation) event.stopPropagation();
                    closeTableMenu();
                    noteLog('table_action', 'action=' + item[0]
                            + ' rows=' + (activeTable && activeTable.rows
                                    ? activeTable.rows.length : 0));
                    commitHistory();
                    handleTableAction(item[0]);
                    commitHistory();
                });
                tableMenu.appendChild(button);
            })(actions[i]);
        }
        tableMenu.classList.add('visible');
        var rect = anchor.getBoundingClientRect();
        var menuWidth = tableMenu.offsetWidth || 180;
        var menuHeight = tableMenu.offsetHeight || 120;
        var viewportWidth = window.innerWidth || document.documentElement.clientWidth || 0;
        var viewportHeight = window.innerHeight || document.documentElement.clientHeight || 0;
        var left = kind === 'row' ? rect.right + 6 : rect.left;
        var top = kind === 'row' ? rect.top : rect.bottom + 6;
        if (viewportWidth > 0 && left + menuWidth > viewportWidth - 8) {
            left = Math.max(8, rect.left - menuWidth - 6);
        }
        if (viewportHeight > 0 && top + menuHeight > viewportHeight - 8) {
            top = Math.max(8, rect.top - menuHeight - 6);
        }
        tableMenu.style.left = Math.round(Math.max(8, left)) + 'px';
        tableMenu.style.top = Math.round(Math.max(8, top)) + 'px';
    }

    function positionTableControls() {
        if (!tableRowHandle || !tableColumnHandle) return;
        if (!activeTable || !activeTableCell
                || !content.contains(activeTable)
                || !activeTable.contains(activeTableCell)) {
            hideTableControls();
            return;
        }
        var tableRect = activeTable.getBoundingClientRect();
        var row = activeTableCell.parentNode;
        var rowRect = row && row.getBoundingClientRect
                ? row.getBoundingClientRect() : activeTableCell.getBoundingClientRect();
        var cellRect = activeTableCell.getBoundingClientRect();
        var pageX = window.pageXOffset || document.documentElement.scrollLeft || 0;
        var pageY = window.pageYOffset || document.documentElement.scrollTop || 0;
        var rowWidth = tableRowHandle.offsetWidth || 16;
        var rowHeight = tableRowHandle.offsetHeight || 36;
        var colWidth = tableColumnHandle.offsetWidth || 36;
        var colHeight = tableColumnHandle.offsetHeight || 16;
        var rowLeft = tableRect.left + pageX - rowWidth - 8;
        if (rowLeft < pageX + 2) rowLeft = pageX + 2;
        var rowTop = rowRect.top + pageY + rowRect.height / 2 - rowHeight / 2;
        var colLeft = cellRect.left + pageX + cellRect.width / 2 - colWidth / 2;
        var colTop = tableRect.top + pageY - colHeight - 8;
        if (colTop < pageY + 2) colTop = pageY + 2;
        tableRowHandle.style.left = Math.round(rowLeft) + 'px';
        tableRowHandle.style.top = Math.round(rowTop) + 'px';
        tableColumnHandle.style.left = Math.round(colLeft) + 'px';
        tableColumnHandle.style.top = Math.round(colTop) + 'px';
        tableRowHandle.classList.add('visible');
        tableColumnHandle.classList.add('visible');
    }

    function closestCell(node) {
        while (node && node !== content) {
            if (node.nodeType === 1) {
                var tag = node.nodeName.toLowerCase();
                if (tag === 'td' || tag === 'th') return node;
            }
            node = node.parentNode;
        }
        return null;
    }

    function clearActiveTableCell() {
        if (activeTableCell) activeTableCell.classList.remove('note-table-active');
        activeTableCell = null;
        activeTable = null;
        hideTableControls();
    }

    function updateActiveTableCell() {
        if (!tableRowHandle) return;
        var selection = window.getSelection ? window.getSelection() : null;
        if (!selection || !selection.rangeCount) return;
        var node = selection.anchorNode;
        if (!node || !content.contains(node)) return;
        var cell = closestCell(node);
        if (!cell) {
            clearActiveTableCell();
            return;
        }
        if (activeTableCell && activeTableCell !== cell) {
            activeTableCell.classList.remove('note-table-active');
        }
        if (activeTableCell !== cell) {
            noteLog('table_cell', 'node=' + tagOfNode(cell)
                    + ' chain=' + blockContextLog(cell));
        }
        activeTableCell = cell;
        activeTable = cell.closest('table');
        cell.classList.add('note-table-active');
        positionTableControls();
    }

    function focusTableCell(cell) {
        if (!cell) return;
        if (!cell.firstChild) cell.appendChild(document.createElement('br'));
        content.focus();
        var range = document.createRange();
        range.selectNodeContents(cell);
        range.collapse(false);
        var selection = window.getSelection ? window.getSelection() : null;
        if (selection) {
            selection.removeAllRanges();
            selection.addRange(range);
        }
        try { savedRange = range.cloneRange(); } catch (error) { /* ignore */ }
        if (activeTableCell && activeTableCell !== cell) {
            activeTableCell.classList.remove('note-table-active');
        }
        activeTableCell = cell;
        activeTable = cell.closest('table');
        cell.classList.add('note-table-active');
        positionTableControls();
        notifyHeadingLevel(false);
        scheduleChange();
    }

    function buildTableHtml(rows, cols, marker) {
        var html = '<table' + (marker ? ' data-note-new="' + marker + '"' : '')
                + '><thead><tr>';
        for (var c = 0; c < cols; c++) html += '<th><br></th>';
        html += '</tr></thead><tbody>';
        for (var r = 1; r < rows; r++) {
            html += '<tr>';
            for (var c2 = 0; c2 < cols; c2++) html += '<td><br></td>';
            html += '</tr>';
        }
        return html + '</tbody></table>';
    }

    function insertTable() {
        restoreSelection();
        var selection = window.getSelection ? window.getSelection() : null;
        var currentCell = selection && selection.rangeCount
                ? closestCell(selection.anchorNode) : null;
        var currentTable = currentCell && currentCell.closest
                ? currentCell.closest('table') : null;
        noteLog('table_insert', 'inCell=' + !!currentCell
                + ' inTable=' + !!currentTable + ' tag=' + currentBlockTag());
        if (currentTable && content.contains(currentTable)) {
            var marker = 'new-' + Date.now() + '-' + Math.random().toString(36).slice(2);
            var wrapper = document.createElement('div');
            wrapper.innerHTML = buildTableHtml(3, 3, marker);
            var newTable = wrapper.firstChild;
            if (newTable) {
                currentTable.parentNode.insertBefore(newTable, currentTable.nextSibling);
                var paragraph = document.createElement('p');
                paragraph.appendChild(document.createElement('br'));
                newTable.parentNode.insertBefore(paragraph, newTable.nextSibling);
                newTable.removeAttribute('data-note-new');
                focusTableCell(newTable.querySelector('th, td'));
                markTaskItems();
                scheduleChange();
                return;
            }
        }
        var newMarker = 'new-' + Date.now() + '-' + Math.random().toString(36).slice(2);
        insertHtml(buildTableHtml(3, 3, newMarker) + '<p><br></p>');
        var inserted = content.querySelector('table[data-note-new="' + newMarker + '"]');
        if (!inserted) inserted = content.querySelector('table:last-of-type');
        if (inserted) {
            inserted.removeAttribute('data-note-new');
            focusTableCell(inserted.querySelector('th, td'));
        }
        markTaskItems();
        scheduleChange();
    }

    function createTableRow(table, columns, header) {
        var newRow = document.createElement('tr');
        for (var c = 0; c < columns; c++) {
            var newCell = document.createElement(header ? 'th' : 'td');
            newCell.appendChild(document.createElement('br'));
            newRow.appendChild(newCell);
        }
        return newRow;
    }

    function deleteActiveTable(table) {
        if (!table) return;
        var paragraph = document.createElement('p');
        paragraph.appendChild(document.createElement('br'));
        if (table.parentNode) {
            table.parentNode.insertBefore(paragraph, table);
            table.parentNode.removeChild(table);
        } else {
            content.appendChild(paragraph);
        }
        clearActiveTableCell();
        content.focus();
        var range = document.createRange();
        range.selectNodeContents(paragraph);
        range.collapse(false);
        var selection = window.getSelection ? window.getSelection() : null;
        if (selection) {
            selection.removeAllRanges();
            selection.addRange(range);
        }
        try { savedRange = range.cloneRange(); } catch (error) { /* ignore */ }
        scheduleChange();
    }

    function copyCellAttributes(oldCell, newCell) {
        if (!oldCell || !newCell || !oldCell.attributes || !newCell.setAttribute) return;
        var attrs = oldCell.attributes;
        if (typeof attrs.length === 'number') {
            for (var i = 0; i < attrs.length; i++) {
                var attr = attrs[i];
                if (attr && attr.name) newCell.setAttribute(attr.name, attr.value);
            }
        } else {
            for (var key in attrs) {
                if (Object.prototype.hasOwnProperty.call(attrs, key)) {
                    newCell.setAttribute(key, attrs[key]);
                }
            }
        }
    }

    function convertTableCellType(cell, tagName) {
        if (!cell || cell.nodeName.toLowerCase() === tagName) return cell;
        var next = document.createElement(tagName);
        copyCellAttributes(cell, next);
        while (cell.firstChild) next.appendChild(cell.firstChild);
        var parent = cell.parentNode;
        if (parent) {
            parent.insertBefore(next, cell);
            parent.removeChild(cell);
        }
        return next;
    }

    function toggleTableHeaderRow(table, row, makeHeader) {
        var cells = Array.prototype.slice.call(row.cells || []);
        for (var i = 0; i < cells.length; i++) {
            convertTableCellType(cells[i], makeHeader ? 'th' : 'td');
        }
        if (makeHeader) {
            var thead = table.querySelector('thead');
            if (!thead) {
                thead = document.createElement('thead');
                table.insertBefore(thead, table.firstChild || null);
            }
            var oldParent = row.parentNode;
            if (oldParent && oldParent !== thead) {
                oldParent.removeChild(row);
                if (oldParent.nodeName.toLowerCase() === 'tbody'
                        && !oldParent.querySelector('tr')
                        && oldParent.parentNode) {
                    oldParent.parentNode.removeChild(oldParent);
                }
            }
            thead.insertBefore(row, thead.firstChild || null);
        } else {
            var tbody = table.tBodies && table.tBodies.length ? table.tBodies[0] : null;
            if (!tbody) tbody = table.querySelector('tbody');
            if (!tbody) {
                tbody = document.createElement('tbody');
                table.appendChild(tbody);
            }
            var oldParent2 = row.parentNode;
            if (oldParent2 && oldParent2 !== tbody) {
                oldParent2.removeChild(row);
                if (oldParent2.nodeName.toLowerCase() === 'thead'
                        && !oldParent2.querySelector('tr')
                        && oldParent2.parentNode) {
                    oldParent2.parentNode.removeChild(oldParent2);
                }
            }
            tbody.insertBefore(row, tbody.firstChild || null);
        }
    }

    function handleTableAction(action) {
        if (!activeTable || !activeTable.isConnected) {
            clearActiveTableCell();
            return;
        }
        var table = activeTable;
        var cell = activeTableCell && table.contains(activeTableCell)
                ? activeTableCell : table.querySelector('th, td');
        if (!cell) return;
        var row = cell.parentNode;
        var colIndex = cell.cellIndex;
        var columns = table.rows.length ? table.rows[0].cells.length : 1;
        if (action === 'toggleHeader') {
            var rowsForHeader = Array.prototype.slice.call(table.rows);
            if (!rowsForHeader.length || rowsForHeader[0] !== row) return;
            var makeHeader = !(row.parentNode
                    && row.parentNode.nodeName.toLowerCase() === 'thead');
            toggleTableHeaderRow(table, row, makeHeader);
            if (row.cells.length) {
                focusTableCell(row.cells[Math.min(colIndex, row.cells.length - 1)]);
            }
            scheduleChange();
            return;
        }
        if (action === 'rowAbove' || action === 'rowBelow') {
            var inHead = row.parentNode && row.parentNode.nodeName.toLowerCase() === 'thead';
            var headerRow = inHead && action === 'rowAbove';
            var newRow = createTableRow(table, columns, headerRow);
            if (action === 'rowAbove') {
                row.parentNode.insertBefore(newRow, row);
            } else if (inHead) {
                var tbody = table.tBodies && table.tBodies.length
                        ? table.tBodies[0] : null;
                if (!tbody) {
                    tbody = document.createElement('tbody');
                    table.appendChild(tbody);
                }
                tbody.insertBefore(newRow, tbody.firstChild);
            } else {
                row.parentNode.insertBefore(newRow, row.nextSibling);
            }
            focusTableCell(newRow.cells[Math.min(colIndex, newRow.cells.length - 1)]);
            return;
        }
        if (action === 'deleteRow') {
            if (table.rows.length <= 1) {
                deleteActiveTable(table);
                return;
            }
            var allRows = Array.prototype.slice.call(table.rows);
            var rowIndex = allRows.indexOf(row);
            var targetRow = allRows[rowIndex + 1] || allRows[rowIndex - 1];
            row.parentNode.removeChild(row);
            if (targetRow && targetRow.cells.length) {
                focusTableCell(targetRow.cells[Math.min(colIndex, targetRow.cells.length - 1)]);
            } else {
                clearActiveTableCell();
            }
            scheduleChange();
            return;
        }
        if (action === 'colLeft' || action === 'colRight') {
            var rows = Array.prototype.slice.call(table.rows);
            for (var r = 0; r < rows.length; r++) {
                var target = rows[r];
                var isHead = target.parentNode
                        && target.parentNode.nodeName.toLowerCase() === 'thead';
                var added = document.createElement(isHead ? 'th' : 'td');
                added.appendChild(document.createElement('br'));
                var ref = target.cells[Math.min(colIndex, target.cells.length - 1)];
                if (action === 'colLeft') {
                    target.insertBefore(added, ref || null);
                } else {
                    target.insertBefore(added, ref ? ref.nextSibling : null);
                }
            }
            var focusedCol = action === 'colLeft' ? colIndex : colIndex + 1;
            focusTableCell(row.cells[Math.min(focusedCol, row.cells.length - 1)]);
            return;
        }
        if (action === 'deleteCol') {
            var allRows2 = Array.prototype.slice.call(table.rows);
            var maxCols = 0;
            for (var i = 0; i < allRows2.length; i++) {
                maxCols = Math.max(maxCols, allRows2[i].cells.length);
            }
            if (maxCols <= 1) {
                deleteActiveTable(table);
                return;
            }
            for (var j = 0; j < allRows2.length; j++) {
                if (allRows2[j].cells.length > colIndex) {
                    allRows2[j].removeChild(allRows2[j].cells[colIndex]);
                }
            }
            var targetRow2 = table.contains(row) ? row : table.rows[0];
            if (targetRow2 && targetRow2.cells.length) {
                focusTableCell(targetRow2.cells[Math.min(colIndex,
                        targetRow2.cells.length - 1)]);
            } else {
                clearActiveTableCell();
            }
            scheduleChange();
            return;
        }
        if (action === 'deleteTable') {
            deleteActiveTable(table);
        }
    }

    window.noteFormat = function (command) {
        restoreSelection();
        commitHistory();
        noteLog('format', 'command=' + command + ' tag=' + currentBlockTag()
                + ' chain=' + blockContextLog(selectionAnchorNode()));
        var formatResult = '';
        try {
            switch (command) {
                case 'bold': formatResult = 'exec=' + document.execCommand('bold', false, null); break;
                case 'italic': formatResult = 'exec=' + document.execCommand('italic', false, null); break;
                case 'h1': setHeadingLevel(1); formatResult = 'heading=1'; break;
                case 'h2': setHeadingLevel(2); formatResult = 'heading=2'; break;
                case 'ul': formatResult = 'exec=' + document.execCommand('insertUnorderedList', false, null); break;
                case 'ol': formatResult = 'exec=' + document.execCommand('insertOrderedList', false, null); break;
                case 'quote': toggleBlock('blockquote'); formatResult = 'tag=' + currentBlockTag(); break;
                case 'todo': {
                    var todoSelection = window.getSelection ? window.getSelection() : null;
                    var todoText = todoSelection && !todoSelection.isCollapsed
                            ? todoSelection.toString() : '';
                    var todoLineConverted = false;
                    if (todoSelection && todoSelection.isCollapsed) {
                        var todoBlock = closestEditableLineBlock(todoSelection.anchorNode);
                        var lineText = todoBlock
                                ? String(todoBlock.textContent || '')
                                        .replace(/\u00a0/g, ' ').trim() : '';
                        if (todoBlock && lineText) {
                            var convertedTask = convertLineBlockToTaskItem(todoBlock);
                            if (convertedTask) {
                                placeCaretAtTaskItemEnd(convertedTask);
                                formatResult = 'todoLine=1 textLen=' + lineText.length;
                                todoLineConverted = true;
                            }
                        }
                    }
                    if (todoLineConverted) break;
                    var todoMarker = 'todo-' + Date.now() + '-'
                            + Math.random().toString(36).slice(2);
                    insertHtml('<ul data-note-new-todo="' + todoMarker
                            + '"><li class="note-task-item">'
                            + '<input type="checkbox" class="md-task">'
                            + (todoText ? ' ' + escapeHtml(todoText) : '')
                            + '</li></ul>');
                    var todoList = content.querySelector(
                            'ul[data-note-new-todo="' + todoMarker + '"]');
                    formatResult = 'todoList=' + !!todoList + ' selectedLen=' + todoText.length;
                    if (todoList) {
                        todoList.removeAttribute('data-note-new-todo');
                        var todoItem = todoList.querySelector('li');
                        var todoCheckbox = todoItem
                                ? todoItem.querySelector('input[type="checkbox"]') : null;
                        if (todoItem && todoCheckbox) {
                            var todoRange = document.createRange();
                            if (todoText) {
                                todoRange.selectNodeContents(todoItem);
                                todoRange.collapse(false);
                            } else {
                                var todoSpace = document.createTextNode('\u00a0');
                                if (todoCheckbox.nextSibling) {
                                    todoItem.insertBefore(todoSpace, todoCheckbox.nextSibling);
                                } else {
                                    todoItem.appendChild(todoSpace);
                                }
                                todoRange.setStart(todoSpace, 1);
                                todoRange.collapse(true);
                            }
                            var todoWinSelection = window.getSelection
                                    ? window.getSelection() : null;
                            if (todoWinSelection) {
                                todoWinSelection.removeAllRanges();
                                todoWinSelection.addRange(todoRange);
                            }
                            try { savedRange = todoRange.cloneRange(); } catch (error) { /* ignore */ }
                        }
                    }
                    break;
                }
                case 'code': {
                    var selection = window.getSelection ? window.getSelection() : null;
                    var text = selection && !selection.isCollapsed
                            ? selection.toString() : '';
                    var marker = 'code-' + Date.now() + '-'
                            + Math.random().toString(36).slice(2);
                    insertHtml('<pre data-note-new="' + marker + '"><code>'
                            + escapeHtml(text) + '</code></pre><p><br></p>');
                    var codeBlock = content.querySelector(
                            'pre[data-note-new="' + marker + '"]');
                    if (!codeBlock) codeBlock = content.querySelector('pre:last-of-type');
                    formatResult = 'codeBlock=' + !!codeBlock + ' selectedLen=' + text.length;
                    if (codeBlock) {
                        codeBlock.removeAttribute('data-note-new');
                        focusCodeBlock(codeBlock);
                        ensureCodeCopyButtons();
                    }
                    break;
                }
                case 'table': insertTable(); formatResult = 'tables=' + content.querySelectorAll('table').length; break;
            }
        } catch (error) {
            formatResult = 'error=' + (error && error.message ? error.message : error);
            // Formatting is best-effort in the first draft.
        }
        noteLog('format_done', 'command=' + command + ' ' + formatResult
                + ' tag=' + currentBlockTag());
        markTaskItems();
        scheduleChange();
        content.focus();
        commitHistory();
    };

    window.noteSetHeading = function (level) {
        restoreSelection();
        commitHistory();
        noteLog('heading', 'level=' + level + ' from=' + currentBlockTag()
                + ' chain=' + blockContextLog(selectionAnchorNode()));
        setHeadingLevel(level);
        markTaskItems();
        scheduleChange();
        content.focus();
        commitHistory();
    };

    window.noteFocus = function () {
        restoreSelection();
        return true;
    };

    window.noteInsertLink = function (url) {
        restoreSelection();
        commitHistory();
        var cleanUrl = String(url == null ? '' : url).trim();
        noteLog('link_insert', 'urlLen=' + cleanUrl.length + ' tag=' + currentBlockTag());
        if (!cleanUrl) return;
        var selection = window.getSelection ? window.getSelection() : null;
        var text = selection && !selection.isCollapsed
                ? selection.toString() : cleanUrl;
        insertHtml('<a href="' + escapeHtml(cleanUrl) + '">'
                + escapeHtml(text) + '</a>&nbsp;');
        scheduleChange();
        content.focus();
        commitHistory();
    };

    document.addEventListener('keydown', function (event) {
        if (!event) return;
        if (!(event.ctrlKey || event.metaKey) || event.altKey) return;
        var key = String(event.key || '').toLowerCase();
        if (key === 'z') {
            event.preventDefault();
            if (event.shiftKey) redoHistory();
            else undoHistory();
        } else if (key === 'y') {
            event.preventDefault();
            redoHistory();
        }
    }, true);

    window.noteUndo = undoHistory;
    window.noteRedo = redoHistory;
    commitHistory();

    window.noteFlush = function () {
        if (changeTimer) {
            clearTimeout(changeTimer);
            changeTimer = 0;
        }
        noteLog('flush', 'markdownLen=' + serializeMarkdown().length);
        notifyChanged();
        return 'ok';
    };

    window.noteSetColor = function (property, color) {
        if (property !== 'color' && property !== 'background-color') return false;
        var value = color == null ? 'inherit' : String(color).trim();
        if (value !== 'inherit' && !/^#[0-9a-fA-F]{3,8}$/.test(value)) return false;
        restoreSelection();
        var selection = window.getSelection ? window.getSelection() : null;
        if (!selection || !selection.rangeCount) {
            noteLog('color', 'property=' + property + ' color=' + value + ' noSelection');
            return false;
        }
        var range = selection.getRangeAt(0);
        if (!content.contains(range.commonAncestorContainer)) {
            noteLog('color', 'property=' + property + ' color=' + value + ' outsideContent');
            return false;
        }
        var applied = false;
        try {
            document.execCommand('styleWithCSS', false, true);
            var command = property === 'color' ? 'foreColor' : 'hiliteColor';
            applied = document.execCommand(command, false, value);
        } catch (error) {
            applied = false;
        } finally {
            try { document.execCommand('styleWithCSS', false, false); } catch (error) { /* ignore */ }
        }
        noteLog('color', 'property=' + property + ' color=' + value
                + ' applied=' + applied + ' collapsed=' + range.collapsed
                + ' tag=' + currentBlockTag());
        if (!applied) return false;
        if (selection.rangeCount) {
            try { savedRange = selection.getRangeAt(0).cloneRange(); } catch (error) { /* ignore */ }
        }
        scheduleChange();
        scheduleHistoryCommit();
        return true;
    };

    window.noteCaptureSelection = function () {
        var selection = window.getSelection ? window.getSelection() : null;
        if (!selection || selection.isCollapsed || !selection.rangeCount) return '';
        var range = selection.getRangeAt(0);
        if (!content.contains(range.startContainer) || !content.contains(range.endContainer)) {
            return '';
        }
        var text = String(range.toString() || '');
        if (!text.trim()) return '';
        try {
            capturedTranslationRange = range.cloneRange();
        } catch (error) {
            capturedTranslationRange = null;
        }
        noteLog('translation_capture', 'len=' + text.length);
        return text;
    };

    window.noteReplaceSelection = function (translated) {
        var value = String(translated == null ? '' : translated)
                .replace(/\r\n?/g, '\n').trim();
        if (!capturedTranslationRange) return false;
        var range = capturedTranslationRange;
        capturedTranslationRange = null;
        content.focus();
        var selection = window.getSelection ? window.getSelection() : null;
        if (!selection) return false;
        try {
            selection.removeAllRanges();
            selection.addRange(range);
        } catch (error) {
            return false;
        }
        commitHistory();
        var replaced = false;
        try {
            replaced = document.execCommand('insertText', false, value);
        } catch (error) {
            replaced = false;
        }
        if (!replaced) {
            try {
                replaced = document.execCommand('insertHTML', false,
                        escapeHtml(value).replace(/\n/g, '<br>'));
            } catch (error) {
                replaced = false;
            }
        }
        if (!replaced) {
            try {
                range.deleteContents();
                var node = document.createTextNode(value);
                range.insertNode(node);
                var after = document.createRange();
                after.setStart(node, node.nodeValue.length);
                after.collapse(true);
                selection.removeAllRanges();
                selection.addRange(after);
                try { savedRange = after.cloneRange(); } catch (error) { /* ignore */ }
            } catch (error) {
                return false;
            }
        } else if (selection.rangeCount) {
            try { savedRange = selection.getRangeAt(0).cloneRange(); } catch (error) { /* ignore */ }
        }
        markTaskItems();
        ensureCodeCopyButtons();
        scheduleChange();
        commitHistory();
        noteLog('translation_replace', 'len=' + value.length);
        return true;
    };

    window.noteGetMarkdown = serializeMarkdown;
})();
