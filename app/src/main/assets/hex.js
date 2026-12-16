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

    var root = document.getElementById('hex');
    var encoded = document.getElementById('hex-data').textContent.replace(/\s+/g, '');
    var totalSize = Number(root.getAttribute('data-size')) || 0;
    var editable = root.getAttribute('data-editable') === 'true';

    var binary = atob(encoded);
    var data = new Uint8Array(binary.length);
    for (var i = 0; i < binary.length; i++) {
        data[i] = binary.charCodeAt(i);
    }
    binary = null;
    if (!totalSize || totalSize < data.length) {
        totalSize = data.length;
    }

    var HEX = '0123456789abcdef';
    var BUFFER_ROWS = 40;
    var bpr = 16;
    var rowHeight = 18;
    var charWidth = 7;
    var selStart = -1;
    var selEnd = -1;
    var matchStart = -1;

    function el(tag, className, text) {
        var node = document.createElement(tag);
        if (className) node.className = className;
        if (text != null) node.textContent = text;
        return node;
    }

    function hex2(value) {
        return HEX[value >> 4] + HEX[value & 15];
    }

    function hexOffset(value) {
        var text = value.toString(16);
        while (text.length < 8) text = '0' + text;
        return text;
    }

    function byteClass(value) {
        if (value === 0) return 'b0';
        if (value === 0x09 || value === 0x0a || value === 0x0d || value === 0x20) return 'bw';
        if (value > 0x20 && value < 0x7f) return 'bp';
        if (value < 0x20 || value === 0x7f) return 'bo';
        return 'bx';
    }

    function asciiChar(value) {
        if (value === 0x26) return '&amp;';
        if (value === 0x3c) return '&lt;';
        if (value === 0x3e) return '&gt;';
        if (value === 0) return '⋄';
        if (value === 0x20) return ' ';
        if (value > 0x20 && value < 0x7f) return String.fromCharCode(value);
        if (value === 0x09 || value === 0x0a || value === 0x0d) return '_';
        return value < 0x80 ? '•' : '×';
    }

    function rowHtml(row) {
        var start = row * bpr;
        var html = '<span class="ho">' + hexOffset(start) + '</span>  ';
        var ascii = '';
        for (var i = 0; i < bpr; i++) {
            var index = start + i;
            if (i === 8 && bpr === 16) html += ' ';
            if (index >= data.length) {
                html += '   ';
                ascii += ' ';
                continue;
            }
            var value = data[index];
            var cls = byteClass(value);
            if (index >= selStart && index < selEnd) cls += ' sel';
            var indexAttr = editable ? ' data-index="' + index + '"' : '';
            html += '<span class="' + cls + '"' + indexAttr + '>' + hex2(value) + '</span> ';
            ascii += '<span class="' + cls + '"' + indexAttr
                + (editable ? ' data-ascii="true"' : '') + '>' + asciiChar(value) + '</span>';
        }
        return html + '|' + ascii + '|';
    }

    var toolbar = el('div', 'hex-toolbar');
    var gotoInput = el('input', 'hex-input');
    gotoInput.type = 'text';
    gotoInput.placeholder = tr('Go to: 4096, 0x1f0, 2KiB');
    gotoInput.setAttribute('autocapitalize', 'off');
    gotoInput.setAttribute('autocorrect', 'off');
    var searchInput = el('input', 'hex-input');
    searchInput.type = 'text';
    searchInput.placeholder = tr('Find text or 0x de ad be ef');
    searchInput.setAttribute('autocapitalize', 'off');
    searchInput.setAttribute('autocorrect', 'off');
    var prevButton = el('button', 'hex-button', '▲');
    var nextButton = el('button', 'hex-button', '▼');
    var status = el('div', 'hex-status');
    var searchRow = el('div', 'hex-row-controls');
    searchRow.appendChild(searchInput);
    searchRow.appendChild(prevButton);
    searchRow.appendChild(nextButton);
    toolbar.appendChild(gotoInput);
    toolbar.appendChild(searchRow);
    if (editable) {
        var editRow = el('div', 'hex-row-controls');
        var insertButton = el('button', 'hex-button hex-insert', tr('Insert byte'));
        var appendButton = el('button', 'hex-button hex-append', tr('Append byte'));
        insertButton.type = 'button';
        appendButton.type = 'button';
        editRow.appendChild(insertButton);
        editRow.appendChild(appendButton);
        toolbar.appendChild(editRow);
        insertButton.addEventListener('click', function () {
            if (window.HexEditor) {
                window.HexEditor.request(selStart >= 0 ? selStart : data.length, false, true);
            }
        });
        appendButton.addEventListener('click', function () {
            if (window.HexEditor) window.HexEditor.request(data.length, false, true);
        });
    }
    toolbar.appendChild(status);

    var view = el('div', 'hex-view');
    var rows = el('div', 'hex-rows');
    var probe = el('div', 'hex-rows hex-probe');
    probe.textContent = '0123456789';
    view.appendChild(rows);
    root.appendChild(toolbar);
    root.appendChild(view);
    root.appendChild(probe);

    function describeSize() {
        var text = tr('{0} bytes', [data.length]);
        if (totalSize > data.length) {
            text = tr('First {0} of {1} bytes', [data.length, totalSize]);
        }
        return text;
    }

    function setStatus(text) {
        status.textContent = text || (describeSize() + (editable ? tr(' · Tap a byte to edit') : ''));
    }

    function measure() {
        var box = probe.getBoundingClientRect();
        var changed = false;
        if (box.height > 0 && Math.abs(box.height - rowHeight) > 0.01) {
            rowHeight = box.height;
            changed = true;
        }
        if (box.width > 0) {
            var width = box.width / 10;
            if (Math.abs(width - charWidth) > 0.01) {
                charWidth = width;
                changed = true;
            }
        }
        var available = document.documentElement.clientWidth - 24;
        var wanted = 77 * charWidth <= available ? 16 : 8;
        if (wanted !== bpr) {
            var top = firstVisibleByte();
            bpr = wanted;
            changed = true;
            lastRange = '';
            view.style.height = rowCount() * rowHeight + 'px';
            scrollToByte(top, false);
        }
        return changed;
    }

    function rowCount() {
        return Math.max(1, Math.ceil(data.length / bpr));
    }

    function viewTop() {
        return view.getBoundingClientRect().top + window.pageYOffset;
    }

    function firstVisibleByte() {
        var row = Math.max(0, Math.floor((window.pageYOffset - viewTop()) / rowHeight));
        return row * bpr;
    }

    var lastRange = '';
    var pending = false;

    function render() {
        pending = false;
        var changed = measure();
        view.style.height = rowCount() * rowHeight + 'px';
        var top = window.pageYOffset - viewTop();
        var first = Math.max(0, Math.floor(top / rowHeight) - BUFFER_ROWS);
        var visibleRows = Math.ceil(window.innerHeight / rowHeight) + 2 * BUFFER_ROWS;
        var last = Math.min(rowCount(), first + visibleRows);
        var key = first + ':' + last + ':' + bpr + ':' + selStart + ':' + selEnd;
        if (key === lastRange && !changed) {
            return;
        }
        lastRange = key;
        var html = '';
        for (var row = first; row < last; row++) {
            html += '<div class="hex-line">' + rowHtml(row) + '</div>';
        }
        rows.style.top = first * rowHeight + 'px';
        rows.innerHTML = data.length ? html : '<div class="hex-line">' + tr('(empty file)') + '</div>';
    }

    function schedule() {
        if (!pending) {
            pending = true;
            window.requestAnimationFrame(render);
        }
    }

    function scrollToByte(offset, highlight) {
        offset = Math.max(0, Math.min(offset, Math.max(0, data.length - 1)));
        var row = Math.floor(offset / bpr);
        var toolbarHeight = toolbar.getBoundingClientRect().height;
        var target = viewTop() + row * rowHeight - toolbarHeight - rowHeight * 2;
        window.scrollTo(0, Math.max(0, target));
        if (highlight) schedule();
    }

    function select(start, length) {
        selStart = start;
        selEnd = start + length;
        matchStart = start;
        lastRange = '';
        scrollToByte(start, true);
    }

    function parseOffset(text) {
        text = text.trim();
        var match;
        if ((match = text.match(/^0x([0-9a-f]+)$/i))) {
            return parseInt(match[1], 16);
        }
        if ((match = text.match(/^(\d+(?:\.\d+)?)\s*(kib|kb|k|mib|mb|m)?$/i))) {
            var unit = (match[2] || '').toLowerCase();
            var scale = unit[0] === 'k' ? 1024 : unit[0] === 'm' ? 1024 * 1024 : 1;
            return Math.floor(parseFloat(match[1]) * scale);
        }
        return null;
    }

    function goTo() {
        var offset = parseOffset(gotoInput.value);
        if (offset == null || !isFinite(offset)) {
            setStatus(tr('Unknown offset'));
            return;
        }
        if (offset >= data.length) {
            setStatus(offset < totalSize
                ? tr('Offset is beyond the loaded part of the file')
                : tr('Offset is past the end of the file'));
            return;
        }
        select(offset, 1);
        setStatus(tr('Offset 0x{0} ({1})', [offset.toString(16), offset]));
    }

    function parsePattern(text) {
        var trimmed = text.trim();
        if (!trimmed) return null;
        var hexMatch = trimmed.match(/^0x\s*((?:[0-9a-f]{2}\s*)+)$/i)
            || trimmed.match(/^((?:[0-9a-f]{2}\s+)+[0-9a-f]{2})$/i);
        if (hexMatch) {
            var digits = hexMatch[1].replace(/\s+/g, '');
            var bytes = new Uint8Array(digits.length / 2);
            for (var i = 0; i < bytes.length; i++) {
                bytes[i] = parseInt(digits.substr(i * 2, 2), 16);
            }
            return bytes;
        }
        return new TextEncoder().encode(text);
    }

    function indexOfPattern(pattern, from, step) {
        var n = data.length;
        var m = pattern.length;
        if (!m || m > n) return -1;
        var last = n - m;
        for (var count = 0; count <= last; count++) {
            var start = ((from + step * count) % (last + 1) + (last + 1)) % (last + 1);
            var ok = true;
            for (var j = 0; j < m; j++) {
                if (data[start + j] !== pattern[j]) {
                    ok = false;
                    break;
                }
            }
            if (ok) return start;
        }
        return -1;
    }

    function find(step) {
        var pattern = parsePattern(searchInput.value);
        if (!pattern) {
            setStatus();
            return;
        }
        var from = matchStart < 0 ? (step > 0 ? 0 : data.length) : matchStart + step;
        var found = indexOfPattern(pattern, from, step);
        if (found < 0) {
            setStatus(tr('Not found'));
            return;
        }
        select(found, pattern.length);
        setStatus(tr('Match at 0x{0} ({1})', [found.toString(16), found]));
    }

    gotoInput.addEventListener('keydown', function (event) {
        if (event.key === 'Enter') {
            goTo();
            gotoInput.blur();
        }
    });
    searchInput.addEventListener('keydown', function (event) {
        if (event.key === 'Enter') {
            matchStart = -1;
            find(1);
            searchInput.blur();
        }
    });
    searchInput.addEventListener('input', function () {
        matchStart = -1;
        selStart = selEnd = -1;
        lastRange = '';
        schedule();
    });
    nextButton.addEventListener('click', function () {
        find(1);
    });
    prevButton.addEventListener('click', function () {
        find(-1);
    });

    if (editable) {
        rows.addEventListener('click', function (event) {
            var target = event.target;
            var value = target.getAttribute('data-index');
            if (value == null || !window.HexEditor) return;
            var index = Number(value);
            selStart = index;
            selEnd = index + 1;
            matchStart = index;
            lastRange = '';
            schedule();
            setStatus(tr('Offset 0x{0} ({1})', [index.toString(16), index]));
            window.HexEditor.request(index, target.getAttribute('data-ascii') === 'true', false);
        });
        var savedData = data.slice();
        var savedTotalSize = totalSize;
        window.hexCommitData = function () {
            savedData = data.slice();
            savedTotalSize = totalSize;
        };
        window.hexResetData = function () {
            data = savedData.slice();
            totalSize = savedTotalSize;
            selStart = -1;
            selEnd = -1;
            matchStart = -1;
            lastRange = '';
            setStatus();
            schedule();
        };
        window.hexReplaceByte = function (offset, removeCount, value) {
            if (offset < 0 || offset > data.length || removeCount < 0
                    || offset + removeCount > data.length) return;
            var added = value >= 0 ? 1 : 0;
            var next = new Uint8Array(data.length - removeCount + added);
            next.set(data.subarray(0, offset));
            if (added) next[offset] = value;
            next.set(data.subarray(offset + removeCount), offset + added);
            data = next;
            totalSize = data.length;
            selStart = data.length ? Math.min(offset, data.length - 1) : -1;
            selEnd = selStart < 0 ? -1 : selStart + 1;
            matchStart = -1;
            lastRange = '';
            setStatus();
            schedule();
        };
    }

    window.addEventListener('scroll', schedule, { passive: true });
    window.addEventListener('resize', function () {
        lastRange = '';
        schedule();
    });

    setStatus();
    render();
})();
