(function () {
    'use strict';

    var content = document.getElementById('note-content');
    var sourceNode = document.getElementById('note-source');
    if (!content) return;

    var lastHeadingLevel = -1;
    var tableToolbar = null;
    var activeTableCell = null;
    var activeTable = null;
    var HISTORY_LIMIT = 200;
    var historyEntries = [];
    var historyIndex = -1;
    var historyTimer = 0;
    var restoringHistory = false;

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
        restoringHistory = true;
        try {
            content.innerHTML = entry.html;
            content.setAttribute('contenteditable', 'true');
            if (tableToolbar) tableToolbar.classList.remove('visible');
            activeTableCell = null;
            activeTable = null;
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
            notifyHistoryState();
            return false;
        }
        historyIndex--;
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
            notifyHistoryState();
            return false;
        }
        historyIndex++;
        restoreHistoryEntry(historyEntries[historyIndex]);
        return true;
    }

    content.addEventListener('keydown', function (event) {
        if (!event || event.isComposing || event.shiftKey || event.ctrlKey
                || event.altKey || event.metaKey) {
            return;
        }
        var isEnter = event.key === 'Enter' || event.keyCode === 13;
        if (!isEnter) return;
        var selection = window.getSelection ? window.getSelection() : null;
        if (!selection || !selection.rangeCount) return;
        var node = selection.anchorNode;
        var element = node && node.nodeType === 1 ? node
                : (node && node.parentElement ? node.parentElement : null);
        var item = element && element.closest ? element.closest('li') : null;
        if (!item || !content.contains(item)) return;
        var checkbox = item.querySelector('input[type="checkbox"]');
        if (!checkbox) return;
        var itemText = String(item.textContent || '')
                .replace(/\u00a0/g, ' ').trim();
        if (!itemText) {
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
        var range = document.createRange();
        range.setStart(spaceNode, 1);
        range.collapse(true);
        selection.removeAllRanges();
        selection.addRange(range);
        try { savedRange = range.cloneRange(); } catch (error) { /* ignore */ }
        markTaskItems();
        scheduleChange();
        commitHistory();
    });

    content.addEventListener('input', function () {
        markTaskItems();
        ensureCodeCopyButtons();
        notifyHeadingLevel(false);
        scheduleChange();
        scheduleHistoryCommit();
    });
    content.addEventListener('change', function (event) {
        if (event && event.target && event.target.type === 'checkbox') {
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
        if (tableToolbar) return;
        tableToolbar = document.createElement('div');
        tableToolbar.id = 'note-table-toolbar';
        tableToolbar.setAttribute('contenteditable', 'false');
        var lang = (document.documentElement.lang || 'en').toLowerCase().slice(0, 2);
        var translations = {
            ru: { addRow: '+ строка', delRow: '− строка', addCol: '+ столбец',
                delCol: '− столбец', delTable: '✕ таблица' },
            en: { addRow: '+ row', delRow: '− row', addCol: '+ column',
                delCol: '− column', delTable: '✕ table' },
            zh: { addRow: '+ 行', delRow: '− 行', addCol: '+ 列',
                delCol: '− 列', delTable: '✕ 表格' }
        };
        var labels = translations[lang] || translations.en;
        var actions = [
            ['addRow', labels.addRow, false],
            ['delRow', labels.delRow, false],
            ['addCol', labels.addCol, false],
            ['delCol', labels.delCol, false],
            ['deleteTable', labels.delTable, true]
        ];
        for (var i = 0; i < actions.length; i++) {
            (function (item) {
                var button = document.createElement('button');
                button.type = 'button';
                button.tabIndex = -1;
                button.textContent = item[1];
                button.title = item[1];
                button.setAttribute('data-table-action', item[0]);
                button.setAttribute('contenteditable', 'false');
                if (item[2]) button.className = 'danger';
                button.addEventListener('mousedown', function (event) {
                    event.preventDefault();
                });
                button.addEventListener('click', function (event) {
                    event.preventDefault();
                    commitHistory();
                    handleTableAction(item[0]);
                    commitHistory();
                });
                tableToolbar.appendChild(button);
            })(actions[i]);
        }
        document.body.appendChild(tableToolbar);
        document.addEventListener('mousedown', function (event) {
            if (tableToolbar.classList.contains('visible')
                    && !tableToolbar.contains(event.target)
                    && !content.contains(event.target)) {
                clearActiveTableCell();
            }
        }, true);
        document.addEventListener('touchstart', function (event) {
            if (tableToolbar.classList.contains('visible')
                    && !tableToolbar.contains(event.target)
                    && !content.contains(event.target)) {
                clearActiveTableCell();
            }
        }, true);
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
        if (tableToolbar) tableToolbar.classList.remove('visible');
    }

    function updateActiveTableCell() {
        if (!tableToolbar) return;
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
        activeTableCell = cell;
        activeTable = cell.closest('table');
        cell.classList.add('note-table-active');
        tableToolbar.classList.add('visible');
        updateTableToolbarButtons();
    }

    function updateTableToolbarButtons() {
        if (!tableToolbar || !activeTable) return;
        var rows = activeTable.rows;
        var cols = rows.length ? rows[0].cells.length : 0;
        var buttons = tableToolbar.querySelectorAll('button[data-table-action]');
        for (var i = 0; i < buttons.length; i++) {
            var action = buttons[i].getAttribute('data-table-action');
            if (action === 'delRow') buttons[i].disabled = rows.length <= 1;
            else if (action === 'delCol') buttons[i].disabled = cols <= 1;
        }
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
        if (tableToolbar) {
            tableToolbar.classList.add('visible');
            updateTableToolbarButtons();
        }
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
        if (action === 'addRow') {
            var newRow = document.createElement('tr');
            var cols = table.rows.length ? table.rows[0].cells.length : 1;
            for (var c = 0; c < cols; c++) {
                var newCell = document.createElement('td');
                newCell.appendChild(document.createElement('br'));
                newRow.appendChild(newCell);
            }
            var inHead = row.parentNode && row.parentNode.nodeName.toLowerCase() === 'thead';
            if (inHead) {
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
        if (action === 'delRow') {
            if (table.rows.length <= 1) return;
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
        if (action === 'addCol') {
            var rows = Array.prototype.slice.call(table.rows);
            for (var r = 0; r < rows.length; r++) {
                var target = rows[r];
                var isHead = target.parentNode
                        && target.parentNode.nodeName.toLowerCase() === 'thead';
                var added = document.createElement(isHead ? 'th' : 'td');
                added.appendChild(document.createElement('br'));
                var ref = target.cells[Math.min(colIndex, target.cells.length - 1)];
                target.insertBefore(added, ref ? ref.nextSibling : null);
            }
            focusTableCell(row.cells[Math.min(colIndex + 1, row.cells.length - 1)]);
            return;
        }
        if (action === 'delCol') {
            var allRows2 = Array.prototype.slice.call(table.rows);
            var maxCols = 0;
            for (var i = 0; i < allRows2.length; i++) {
                maxCols = Math.max(maxCols, allRows2[i].cells.length);
            }
            if (maxCols <= 1) return;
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
            var paragraph = document.createElement('p');
            paragraph.appendChild(document.createElement('br'));
            if (table.parentNode) table.parentNode.replaceChild(paragraph, table);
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
    }

    window.noteFormat = function (command) {
        restoreSelection();
        commitHistory();
        try {
            switch (command) {
                case 'bold': document.execCommand('bold', false, null); break;
                case 'italic': document.execCommand('italic', false, null); break;
                case 'h1': setHeadingLevel(1); break;
                case 'h2': setHeadingLevel(2); break;
                case 'ul': document.execCommand('insertUnorderedList', false, null); break;
                case 'ol': document.execCommand('insertOrderedList', false, null); break;
                case 'quote': toggleBlock('blockquote'); break;
                case 'todo': {
                    var todoSelection = window.getSelection ? window.getSelection() : null;
                    var todoText = todoSelection && !todoSelection.isCollapsed
                            ? todoSelection.toString() : '';
                    var todoMarker = 'todo-' + Date.now() + '-'
                            + Math.random().toString(36).slice(2);
                    insertHtml('<ul data-note-new-todo="' + todoMarker
                            + '"><li class="note-task-item">'
                            + '<input type="checkbox" class="md-task">'
                            + (todoText ? ' ' + escapeHtml(todoText) : '')
                            + '</li></ul>');
                    var todoList = content.querySelector(
                            'ul[data-note-new-todo="' + todoMarker + '"]');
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
                            ? selection.toString() : 'code';
                    var marker = 'code-' + Date.now() + '-'
                            + Math.random().toString(36).slice(2);
                    insertHtml('<pre data-note-new="' + marker + '"><code>'
                            + escapeHtml(text) + '</code></pre><p><br></p>');
                    var codeBlock = content.querySelector(
                            'pre[data-note-new="' + marker + '"]');
                    if (!codeBlock) codeBlock = content.querySelector('pre:last-of-type');
                    if (codeBlock) {
                        codeBlock.removeAttribute('data-note-new');
                        focusCodeBlock(codeBlock);
                        ensureCodeCopyButtons();
                    }
                    break;
                }
                case 'table': insertTable(); break;
            }
        } catch (error) {
            // Formatting is best-effort in the first draft.
        }
        markTaskItems();
        scheduleChange();
        content.focus();
        commitHistory();
    };

    window.noteSetHeading = function (level) {
        restoreSelection();
        commitHistory();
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
        notifyChanged();
        return 'ok';
    };

    window.noteSetColor = function (property, color) {
        if (property !== 'color' && property !== 'background-color') return false;
        var value = color == null ? 'inherit' : String(color).trim();
        if (value !== 'inherit' && !/^#[0-9a-fA-F]{3,8}$/.test(value)) return false;
        restoreSelection();
        var selection = window.getSelection ? window.getSelection() : null;
        if (!selection || !selection.rangeCount) return false;
        var range = selection.getRangeAt(0);
        if (!content.contains(range.commonAncestorContainer)) return false;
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
        if (!applied) return false;
        if (selection.rangeCount) {
            try { savedRange = selection.getRangeAt(0).cloneRange(); } catch (error) { /* ignore */ }
        }
        scheduleChange();
        scheduleHistoryCommit();
        return true;
    };

    window.noteGetMarkdown = serializeMarkdown;
})();
