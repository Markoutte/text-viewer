(function () {
    'use strict';

    var content = document.getElementById('note-content');
    var sourceNode = document.getElementById('note-source');
    if (!content) return;

    var lastHeadingLevel = -1;

    var escapeHtml = function (value) {
        return String(value == null ? '' : value)
            .replace(/&/g, '&amp;').replace(/</g, '&lt;')
            .replace(/>/g, '&gt;').replace(/"/g, '&quot;')
            .replace(/'/g, '&#39;');
    };

    function renderMarkdown(markdown) {
        if (!window.marked || !window.DOMPurify) return '<p></p>';
        marked.setOptions({ gfm: true, breaks: true, headerIds: false, mangle: false });
        var html;
        try {
            html = marked.parse(markdown || '');
        } catch (error) {
            html = '<p>' + escapeHtml(markdown || '') + '</p>';
        }
        return DOMPurify.sanitize(html, {
            USE_PROFILES: { html: true },
            ADD_TAGS: ['input'],
            ADD_ATTR: ['type', 'checked', 'disabled'],
            FORBID_TAGS: ['style', 'form', 'button', 'textarea', 'select', 'iframe',
                'object', 'embed', 'link', 'meta', 'base', 'script'],
            FORBID_ATTR: ['style', 'onerror', 'onload', 'onclick']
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

    var savedRange = null;
    document.addEventListener('selectionchange', function () {
        var selection = window.getSelection ? window.getSelection() : null;
        if (!selection || !selection.rangeCount) return;
        var range = selection.getRangeAt(0);
        if (content.contains(range.startContainer) || content.contains(range.endContainer)) {
            try { savedRange = range.cloneRange(); } catch (error) { /* ignore */ }
            notifyHeadingLevel(false);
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
                var code = String(node.textContent || '').replace(/\n$/, '');
                return '```\n' + code + '\n```\n\n';
            }
            case 'hr': return '\n---\n\n';
            case 'table': {
                var rows = node.querySelectorAll('tr');
                var out = '';
                for (var i = 0; i < rows.length; i++) {
                    var cells = rows[i].querySelectorAll('th,td');
                    var line = [];
                    for (var j = 0; j < cells.length; j++) {
                        line.push(inlineChildren(cells[j]).trim().replace(/\|/g, '\\|'));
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
        event.preventDefault();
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
    });

    content.addEventListener('input', function () {
        markTaskItems();
        notifyHeadingLevel(false);
        scheduleChange();
    });
    content.addEventListener('change', function (event) {
        if (event && event.target && event.target.type === 'checkbox') {
            markTaskItems();
            scheduleChange();
        }
    });
    content.addEventListener('blur', function () {
        if (changeTimer) {
            clearTimeout(changeTimer);
            changeTimer = 0;
        }
        notifyChanged();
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

    window.noteFormat = function (command) {
        restoreSelection();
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
                            ? todoSelection.toString() : 'Task';
                    insertHtml('<ul><li><input type="checkbox" class="md-task"> '
                            + escapeHtml(todoText) + '</li></ul><div><br></div>');
                    break;
                }
                case 'code': {
                    var selection = window.getSelection ? window.getSelection() : null;
                    var text = selection && !selection.isCollapsed
                            ? selection.toString() : 'code';
                    insertHtml('<code>' + escapeHtml(text) + '</code>&nbsp;');
                    break;
                }
            }
        } catch (error) {
            // Formatting is best-effort in the first draft.
        }
        markTaskItems();
        scheduleChange();
        content.focus();
    };

    window.noteSetHeading = function (level) {
        setHeadingLevel(level);
        markTaskItems();
        scheduleChange();
        content.focus();
    };

    window.noteFocus = function () {
        restoreSelection();
        return true;
    };

    window.noteInsertLink = function (url) {
        restoreSelection();
        var cleanUrl = String(url == null ? '' : url).trim();
        if (!cleanUrl) return;
        var selection = window.getSelection ? window.getSelection() : null;
        var text = selection && !selection.isCollapsed
                ? selection.toString() : cleanUrl;
        insertHtml('<a href="' + escapeHtml(cleanUrl) + '">'
                + escapeHtml(text) + '</a>&nbsp;');
        scheduleChange();
        content.focus();
    };

    window.noteFlush = function () {
        if (changeTimer) {
            clearTimeout(changeTimer);
            changeTimer = 0;
        }
        notifyChanged();
        return 'ok';
    };

    window.noteGetMarkdown = serializeMarkdown;
})();
