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

    var ISO_DATE = /^\d{4}-\d{2}-\d{2}$/;
    var DATE_KEYS = {
        due: 1, start: 1, end: 1, scheduled: 1, defer: 1, remind: 1, created: 1, t: 1
    };
    var MONTH_NAMES = [
        'January', 'February', 'March', 'April', 'May', 'June',
        'July', 'August', 'September', 'October', 'November', 'December'
    ].map(function (name) { return tr(name); });
    var WEEKDAY_NAMES = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun']
        .map(function (name) { return tr(name); });

    var root = document.getElementById('todo');
    var editable = root.getAttribute('data-editable') === 'true';
    var source = document.getElementById('todo-source').value;
    var lines = source.split('\n');
    var entries = [];
    var state = { filter: 'open', sort: 'file', query: '' };

    var pageHost = null;
    var pageStack = [];
    var mainScrollY = 0;

    function today() {
        return formatISODate(new Date());
    }

    function formatISODate(date) {
        function pad(value) {
            return (value < 10 ? '0' : '') + value;
        }
        return date.getFullYear() + '-' + pad(date.getMonth() + 1)
            + '-' + pad(date.getDate());
    }

    function parseISODate(value) {
        var match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(value || '');
        if (!match) return null;
        var year = Number(match[1]);
        var month = Number(match[2]) - 1;
        var day = Number(match[3]);
        var date = new Date(year, month, day);
        if (date.getFullYear() !== year || date.getMonth() !== month
                || date.getDate() !== day) {
            return null;
        }
        return date;
    }

    function isMetaToken(token) {
        if (token.length > 1 && (token[0] === '+' || token[0] === '@')) return true;
        var colon = token.indexOf(':');
        if (colon <= 0 || colon === token.length - 1) return false;
        var key = token.slice(0, colon);
        var value = token.slice(colon + 1);
        // A URL is technically key:value, but it is text, not task metadata.
        if (/^(?:https?|ftp|file|mailto|ssh|tel)$/i.test(key) && value.indexOf('//') === 0) {
            return false;
        }
        return true;
    }

    function parseTask(raw) {
        var rest = String(raw).replace(/\r$/, '').trim();
        if (!rest) return null;

        var completed = false;
        var completionDate = null;
        var priority = null;
        var creationDate = null;
        var match;

        if (/^x(?:\s|$)/.test(rest)) {
            completed = true;
            rest = rest.slice(1).trim();
            match = rest.match(/^(\d{4}-\d{2}-\d{2})(?=\s|$)/);
            if (match) {
                completionDate = match[1];
                rest = rest.slice(match[0].length).trim();
            }
        }

        match = rest.match(/^\(([A-Z])\)(?=\s|$)/);
        if (match) {
            priority = match[1];
            rest = rest.slice(match[0].length).trim();
        }

        if (completed && !priority) {
            // todo.txt recommends keeping the priority of completed tasks as `pri:A`.
            var pri = rest.match(/(?:^|\s)pri:([A-Z])(?=\s|$)/);
            if (pri) {
                priority = pri[1];
                rest = (rest.slice(0, pri.index) + rest.slice(pri.index + pri[0].length)).trim();
            }
        }

        match = rest.match(/^(\d{4}-\d{2}-\d{2})(?=\s|$)/);
        if (match) {
            creationDate = match[1];
            rest = rest.slice(match[0].length).trim();
        }

        var meta = [];
        var text = [];
        rest.split(/\s+/).filter(Boolean).forEach(function (token) {
            if (isMetaToken(token)) {
                if (meta.indexOf(token) === -1) meta.push(token);
            } else {
                text.push(token);
            }
        });

        return {
            completed: completed,
            completionDate: completionDate,
            priority: priority,
            creationDate: creationDate,
            text: text.join(' '),
            meta: meta
        };
    }

    function cloneTask(task) {
        return {
            completed: !!task.completed,
            completionDate: task.completionDate || null,
            priority: task.priority || null,
            creationDate: task.creationDate || null,
            text: task.text || '',
            meta: (task.meta || []).slice()
        };
    }

    function uniqueTokens(tokens) {
        var seen = {};
        var result = [];
        tokens.forEach(function (token) {
            if (!token || seen[token]) return;
            seen[token] = true;
            result.push(token);
        });
        return result;
    }

    function serializeTask(task) {
        var parts = [];
        if (task.completed) {
            parts.push('x');
            if (task.completionDate) parts.push(task.completionDate);
        }
        if (!task.completed && task.priority) {
            parts.push('(' + task.priority + ')');
        }
        if (task.creationDate) parts.push(task.creationDate);
        if (task.text && task.text.trim()) parts.push(task.text.trim());
        uniqueTokens(task.meta || []).forEach(function (token) {
            parts.push(token);
        });
        if (task.completed && task.priority) {
            parts.push('pri:' + task.priority);
        }
        return parts.join(' ').replace(/[ \t]+/g, ' ').trim();
    }

    function rebuildEntries() {
        entries = [];
        lines.forEach(function (line, index) {
            var task = parseTask(line);
            if (task) entries.push({ line: index, raw: line, task: task });
        });
    }

    rebuildEntries();

    function dueDate(task) {
        for (var i = 0; i < task.meta.length; i++) {
            var match = task.meta[i].match(/^due:(\d{4}-\d{2}-\d{2})$/i);
            if (match) return match[1];
        }
        return null;
    }

    function priorityRank(task) {
        return task.priority ? task.priority.charCodeAt(0) - 65 : 99;
    }

    function sortEntries(list, sort) {
        var decorated = list.map(function (entry, index) {
            return { entry: entry, index: index };
        });
        decorated.sort(function (left, right) {
            var a = left.entry.task;
            var b = right.entry.task;
            var diff;
            if (sort === 'priority') {
                diff = priorityRank(a) - priorityRank(b);
                if (diff) return diff;
            } else if (sort === 'due') {
                var da = dueDate(a) || '9999-99-99';
                var db = dueDate(b) || '9999-99-99';
                if (da !== db) return da < db ? -1 : 1;
                diff = priorityRank(a) - priorityRank(b);
                if (diff) return diff;
            } else if (sort === 'newest' || sort === 'oldest') {
                var ca = a.creationDate || '';
                var cb = b.creationDate || '';
                if (!ca && cb) return 1;
                if (ca && !cb) return -1;
                if (ca !== cb) {
                    var order = ca < cb ? -1 : 1;
                    return sort === 'newest' ? -order : order;
                }
            } else if (sort === 'alpha') {
                diff = a.text.toLowerCase().localeCompare(b.text.toLowerCase());
                if (diff) return diff;
            }
            return left.index - right.index;
        });
        return decorated.map(function (item) {
            return item.entry;
        });
    }

    function matches(entry) {
        var task = entry.task;
        if (state.filter === 'open' && task.completed) return false;
        if (state.filter === 'done' && !task.completed) return false;
        if (state.filter === 'today'
            && (task.completed || dueDate(task) !== today())) return false;
        if (state.query && entry.raw.toLowerCase().indexOf(state.query) === -1) return false;
        return true;
    }

    function el(tag, className, text) {
        var node = document.createElement(tag);
        if (className) node.className = className;
        if (text != null) node.textContent = text;
        return node;
    }

    function button(label, className, onClick) {
        var node = el('button', 'todo-btn' + (className ? ' ' + className : ''), label);
        node.type = 'button';
        node.addEventListener('click', function (event) {
            event.stopPropagation();
            onClick(event);
        });
        return node;
    }

    function spacer() {
        return el('span', 'todo-spacer');
    }

    function field(labelText, control) {
        var label = el('label', 'todo-field');
        label.appendChild(el('span', 'todo-field-label', labelText));
        label.appendChild(control);
        return label;
    }

    function textInput(value, placeholder) {
        var input = el('input', 'todo-field-input');
        input.type = 'text';
        if (value != null) input.value = value;
        if (placeholder) input.placeholder = placeholder;
        input.setAttribute('autocapitalize', 'off');
        input.setAttribute('autocorrect', 'off');
        return input;
    }

    function metaKeyValue(token) {
        var colon = token.indexOf(':');
        if (colon <= 0 || colon === token.length - 1) return null;
        return { key: token.slice(0, colon), value: token.slice(colon + 1) };
    }

    function isProjectToken(token) {
        return token.length > 1 && token.charAt(0) === '+';
    }

    function isContextToken(token) {
        return token.length > 1 && token.charAt(0) === '@';
    }

    function isDateMetaToken(token) {
        var kv = metaKeyValue(token);
        return !!kv && ISO_DATE.test(kv.value)
            && DATE_KEYS[kv.key.toLowerCase()] === 1;
    }

    function metaValue(task, key) {
        for (var i = 0; i < task.meta.length; i++) {
            var kv = metaKeyValue(task.meta[i]);
            if (kv && kv.key.toLowerCase() === key) return kv.value;
        }
        return '';
    }

    function setMetaValue(task, key, value) {
        var next = [];
        task.meta.forEach(function (token) {
            var kv = metaKeyValue(token);
            if (kv && kv.key.toLowerCase() === key.toLowerCase()) return;
            next.push(token);
        });
        if (value) next.push(key + ':' + value);
        task.meta = next;
    }

    function escapeRegExp(value) {
        return String(value).replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
    }

    function rawHasToken(raw, token) {
        if (!token) return false;
        var pattern = new RegExp('(^|\\s)' + escapeRegExp(token) + '(?=\\s|$)');
        return pattern.test(raw);
    }

    function replaceRawToken(raw, oldToken, newToken) {
        if (!oldToken) return raw;
        if (newToken && newToken !== oldToken && rawHasToken(raw, newToken)) {
            newToken = '';
        }
        var pattern = new RegExp('(^|\\s)' + escapeRegExp(oldToken) + '(?=\\s|$)');
        var result = raw.replace(pattern, function (match, prefix) {
            return newToken ? prefix + newToken : prefix;
        });
        return result.trim();
    }

    function collectTags(prefix) {
        var seen = {};
        var result = [];
        entries.forEach(function (entry) {
            entry.task.meta.forEach(function (token) {
                if (token.charAt(0) === prefix && !seen[token]) {
                    seen[token] = true;
                    result.push(token);
                }
            });
        });
        result.sort(function (a, b) {
            return a.toLowerCase().localeCompare(b.toLowerCase());
        });
        return result;
    }

    function notifyPageState() {
        if (window.TodoEditor && window.TodoEditor.page) {
            try {
                window.TodoEditor.page(pageStack.length > 0);
            } catch (error) {
                // Older bridge versions do not track subpages.
            }
        }
    }

    function ensurePageHost() {
        if (pageHost) return pageHost;
        pageHost = el('section', 'todo-page');
        pageHost.hidden = true;
        document.body.appendChild(pageHost);
        return pageHost;
    }

    function renderCurrentPage() {
        if (!pageStack.length || !pageHost) return;
        var page = pageStack[pageStack.length - 1];
        pageHost.textContent = '';
        var header = el('header', 'todo-page-header');
        var back = button('←', 'todo-page-back', goBack);
        back.title = tr('Back');
        back.setAttribute('aria-label', tr('Back'));
        header.appendChild(back);
        header.appendChild(el('h2', 'todo-page-title', page.title));
        pageHost.appendChild(header);
        var body = el('div', 'todo-page-body');
        page.build(body);
        pageHost.appendChild(body);
        pageHost.hidden = false;
        pageHost.scrollTop = page.scrollTop || 0;
    }

    function rebuildCurrentPage() {
        if (!pageStack.length) return;
        var page = pageStack[pageStack.length - 1];
        if (pageHost && !pageHost.hidden) page.scrollTop = pageHost.scrollTop;
        renderCurrentPage();
    }

    function openPage(page) {
        ensurePageHost();
        if (!pageStack.length) {
            mainScrollY = window.pageYOffset
                || document.documentElement.scrollTop || 0;
            root.classList.add('todo-page-hidden');
        } else {
            var current = pageStack[pageStack.length - 1];
            if (pageHost && !pageHost.hidden) current.scrollTop = pageHost.scrollTop;
        }
        page.scrollTop = 0;
        pageStack.push(page);
        renderCurrentPage();
        notifyPageState();
    }

    function hidePageHost() {
        if (pageHost) {
            pageHost.hidden = true;
            pageHost.textContent = '';
        }
        root.classList.remove('todo-page-hidden');
        window.scrollTo(0, mainScrollY);
        notifyPageState();
    }

    function goBack() {
        if (!pageStack.length) return;
        var page = pageStack.pop();
        if (page && page.onLeave) page.onLeave();
        if (pageStack.length) {
            renderCurrentPage();
            notifyPageState();
        } else {
            hidePageHost();
        }
    }

    function closeAllPages() {
        if (!pageStack.length) return;
        pageStack = [];
        hidePageHost();
    }

    window.todoClosePage = function () {
        if (pageStack.length) {
            goBack();
            return true;
        }
        return false;
    };

    function dateChip(label, value, entry, dateKind) {
        var chip = el('span',
            'todo-chip todo-date-chip' + (editable ? ' todo-clickable' : ''));
        chip.appendChild(el('span', 'todo-date-label', label));
        chip.appendChild(el('span', 'todo-date-value', value));
        if (editable) {
            chip.title = tr('Change date');
            chip.setAttribute('role', 'button');
            chip.addEventListener('click', function (event) {
                event.stopPropagation();
                openTaskDateChooser(entry.line, dateKind);
            });
        }
        return chip;
    }

    function tagChip(token, entry) {
        var kind = token[0] === '+' ? 'project' : token[0] === '@' ? 'context' : 'key';
        var chip = el('span',
            'todo-chip todo-' + kind + '-chip' + (editable ? ' todo-clickable' : ''));
        if (kind !== 'key') {
            chip.appendChild(el('span', 'todo-chip-label', token));
            if (editable) {
                chip.title = kind === 'project' ? tr('Change project') : tr('Change context');
                chip.setAttribute('role', 'button');
                chip.addEventListener('click', function (event) {
                    event.stopPropagation();
                    openTagSelectorForLine(entry.line, kind === 'project' ? '+' : '@');
                });
            }
            return chip;
        }
        var colon = token.indexOf(':');
        var key = token.slice(0, colon);
        var value = token.slice(colon + 1);
        chip.appendChild(el('span', 'todo-key', key + ':'));
        chip.appendChild(el('span', 'todo-value', value));
        if (ISO_DATE.test(value) && DATE_KEYS[key.toLowerCase()]) {
            var now = today();
            if (value < now) chip.classList.add('todo-overdue');
            else if (value === now) chip.classList.add('todo-due-today');
        }
        if (editable) {
            if (isDateMetaToken(token)) {
                chip.title = tr('Change date');
                chip.setAttribute('role', 'button');
                chip.addEventListener('click', function (event) {
                    event.stopPropagation();
                    openMetaDateChooser(entry.line, token);
                });
            } else {
                chip.title = tr('Edit tag');
                chip.setAttribute('role', 'button');
                chip.addEventListener('click', function (event) {
                    event.stopPropagation();
                    openMetaTagPage(entry.line, token);
                });
            }
        }
        return chip;
    }

    function sendChange() {
        source = lines.join('\n');
        rebuildEntries();
        if (editable && window.TodoEditor && window.TodoEditor.update) {
            root.classList.add('todo-busy');
            window.TodoEditor.update(source);
        }
        render();
    }

    window.todoSaveFinished = function () {
        root.classList.remove('todo-busy');
    };

    function adjacentTaskLine(lineIndex, direction) {
        for (var i = lineIndex + direction; i >= 0 && i < lines.length; i += direction) {
            if (parseTask(lines[i])) return i;
        }
        return -1;
    }

    function insertNewTaskLine(raw) {
        if (lines.length && lines[lines.length - 1] === '') {
            lines.splice(lines.length - 1, 0, raw);
        } else {
            lines.push(raw);
        }
    }

    function toggleCompleted(entry) {
        if (!editable) return;
        var task = parseTask(lines[entry.line]);
        if (!task) return;
        if (task.completed) {
            task.completed = false;
            task.completionDate = null;
        } else {
            task.completed = true;
            task.completionDate = today();
        }
        lines[entry.line] = serializeTask(task);
        sendChange();
    }

    function markInvalid(input) {
        input.classList.add('todo-invalid');
        input.focus();
    }

    function summaryButton(value, emptyText, onClick) {
        var node = el('button', 'todo-date-summary');
        node.type = 'button';
        if (value) {
            node.textContent = value;
        } else {
            node.appendChild(el('span', 'todo-summary-empty', emptyText || tr('Select date')));
        }
        node.addEventListener('click', function (event) {
            event.stopPropagation();
            onClick();
        });
        return node;
    }

    function staticChip(token) {
        var kind = token.charAt(0) === '+' ? 'project' : 'context';
        var chip = el('span', 'todo-chip todo-' + kind + '-chip');
        chip.appendChild(el('span', 'todo-chip-label', token));
        return chip;
    }

    function chipsSummary(draft, prefix, onClick) {
        var node = el('button', 'todo-select-summary');
        node.type = 'button';
        var selected = draft.meta.filter(function (token) {
            return token.charAt(0) === prefix;
        });
        if (!selected.length) {
            node.appendChild(el('span', 'todo-summary-empty', tr('None')));
        } else {
            selected.forEach(function (token) {
                node.appendChild(staticChip(token));
            });
        }
        node.addEventListener('click', function (event) {
            event.stopPropagation();
            onClick();
        });
        return node;
    }

    function openDatePage(title, initial, onPick) {
        if (!editable) return;
        var parsed = parseISODate(initial);
        var base = parsed || new Date();
        var viewYear = base.getFullYear();
        var viewMonth = base.getMonth();

        function shiftMonth(delta) {
            viewMonth += delta;
            if (viewMonth < 0) {
                viewMonth = 11;
                viewYear--;
            } else if (viewMonth > 11) {
                viewMonth = 0;
                viewYear++;
            }
        }

        openPage({
            title: title,
            build: function (body) {
                body.appendChild(el('p', 'todo-page-hint',
                    initial ? tr('Selected: {0}', [initial]) : tr('No date selected')));
                var nav = el('div', 'todo-calendar-nav');
                nav.appendChild(button('‹', 'todo-calendar-nav-btn', function () {
                    shiftMonth(-1);
                    rebuildCurrentPage();
                }));
                nav.appendChild(el('div', 'todo-calendar-title',
                    MONTH_NAMES[viewMonth] + ' ' + viewYear));
                nav.appendChild(button('›', 'todo-calendar-nav-btn', function () {
                    shiftMonth(1);
                    rebuildCurrentPage();
                }));
                body.appendChild(nav);

                var grid = el('div', 'todo-calendar-grid');
                WEEKDAY_NAMES.forEach(function (name) {
                    grid.appendChild(el('div', 'todo-calendar-weekday', name));
                });
                var first = new Date(viewYear, viewMonth, 1);
                var offset = (first.getDay() + 6) % 7;
                var start = new Date(viewYear, viewMonth, 1 - offset);
                for (var i = 0; i < 42; i++) {
                    var date = new Date(start.getFullYear(), start.getMonth(),
                        start.getDate() + i);
                    var iso = formatISODate(date);
                    (function (dayDate, dayIso) {
                        var cell = button(String(dayDate.getDate()),
                            'todo-calendar-day', function () {
                                onPick(dayIso);
                                goBack();
                            });
                        if (dayDate.getMonth() !== viewMonth) {
                            cell.classList.add('todo-calendar-muted');
                        }
                        if (dayIso === today()) {
                            cell.classList.add('todo-calendar-today');
                        }
                        if (dayIso === initial) {
                            cell.classList.add('todo-calendar-selected');
                        }
                        cell.setAttribute('aria-label', dayIso);
                        grid.appendChild(cell);
                    })(date, iso);
                }
                body.appendChild(grid);

                var actions = el('div', 'todo-page-actions');
                if (initial) {
                    actions.appendChild(button(tr('Clear'), 'danger', function () {
                        onPick('');
                        goBack();
                    }));
                }
                actions.appendChild(button(tr('Today'), '', function () {
                    onPick(today());
                    goBack();
                }));
                body.appendChild(actions);
            }
        });
    }

    function openTaskDateChooser(lineIndex, kind) {
        var task = parseTask(lines[lineIndex]);
        if (!task) return;
        if (kind === 'creation') {
            openDatePage(tr('Created date'), task.creationDate || '', function (value) {
                task.creationDate = value || null;
                lines[lineIndex] = serializeTask(task);
                sendChange();
            });
        } else if (kind === 'completion') {
            openDatePage(tr('Completed date'), task.completionDate || '', function (value) {
                task.completionDate = value || null;
                lines[lineIndex] = serializeTask(task);
                sendChange();
            });
        }
    }

    function openMetaDateChooser(lineIndex, token) {
        var kv = metaKeyValue(token);
        if (!kv) return;
        var key = kv.key;
        var title = tr(key.charAt(0).toUpperCase() + key.slice(1) + ' date');
        openDatePage(title, kv.value, function (value) {
            lines[lineIndex] = replaceRawToken(
                lines[lineIndex], token, value ? key + ':' + value : '');
            sendChange();
        });
    }

    function openTagSelectorForLine(lineIndex, prefix) {
        var task = parseTask(lines[lineIndex]);
        if (!task) return;
        openTagSelectorPage(task, prefix, lineIndex);
    }

    function openTagSelectorPage(draft, prefix, liveLineIndex) {
        if (!editable) return;
        var original = liveLineIndex >= 0 ? lines[liveLineIndex] : null;
        var all = uniqueTokens(collectTags(prefix).concat(
            draft.meta.filter(function (token) {
                return token.charAt(0) === prefix;
            })));
        all.sort(function (a, b) {
            return a.toLowerCase().localeCompare(b.toLowerCase());
        });
        openPage({
            title: prefix === '+' ? tr('Projects') : tr('Contexts'),
            build: function (body) {
                body.appendChild(el('p', 'todo-page-hint',
                    prefix === '+'
                        ? tr('Tap a project to select or deselect it.')
                        : tr('Tap a context to select or deselect it.')));
                var cloud = el('div', 'todo-chip-cloud');
                body.appendChild(cloud);
                var chipNodes = {};
                var selectChip = function (token) {
                    return draft.meta.indexOf(token) >= 0;
                };
                var addChip = function (token) {
                    if (chipNodes[token]) return;
                    var kind = token.charAt(0) === '+' ? 'project' : 'context';
                    var chip = el('span',
                        'todo-chip todo-' + kind + '-chip todo-select-chip'
                        + (selectChip(token) ? ' selected' : ''));
                    chip.appendChild(el('span', 'todo-chip-label', token));
                    chip.setAttribute('role', 'button');
                    chip.addEventListener('click', function () {
                        var index = draft.meta.indexOf(token);
                        if (index >= 0) draft.meta.splice(index, 1);
                        else draft.meta.push(token);
                        chip.classList.toggle('selected', selectChip(token));
                    });
                    cloud.appendChild(chip);
                    chipNodes[token] = chip;
                };
                all.forEach(addChip);

                var addRow = el('div', 'todo-inline-add');
                var newInput = textInput('',
                    prefix === '+' ? tr('+newproject') : tr('@newcontext'));
                newInput.addEventListener('input', function () {
                    newInput.classList.remove('todo-invalid');
                });
                addRow.appendChild(newInput);
                var addButton = button(tr('Add'), '', function () {
                    var bodyText = newInput.value.trim().replace(/^[+@]+/, '');
                    if (!bodyText) {
                        markInvalid(newInput);
                        return;
                    }
                    var token = prefix + bodyText;
                    if (all.indexOf(token) < 0) {
                        all.push(token);
                        all.sort(function (a, b) {
                            return a.toLowerCase().localeCompare(b.toLowerCase());
                        });
                        addChip(token);
                    }
                    if (draft.meta.indexOf(token) < 0) draft.meta.push(token);
                    if (chipNodes[token]) chipNodes[token].classList.add('selected');
                    newInput.value = '';
                });
                newInput.addEventListener('keydown', function (event) {
                    if (event.key === 'Enter') {
                        event.preventDefault();
                        addButton.click();
                    }
                });
                addRow.appendChild(addButton);
                body.appendChild(addRow);

                var actions = el('div', 'todo-page-actions');
                actions.appendChild(button(tr('Done'), 'primary', goBack));
                body.appendChild(actions);
            },
            onLeave: function () {
                if (liveLineIndex < 0) return;
                var serialized = serializeTask(draft);
                if (serialized !== original) {
                    lines[liveLineIndex] = serialized;
                    sendChange();
                }
            }
        });
    }

    function openMetaTagPage(lineIndex, token) {
        if (!editable) return;
        var kv = metaKeyValue(token);
        if (!kv) return;

        function applyToken(nextToken) {
            lines[lineIndex] = replaceRawToken(lines[lineIndex], token, nextToken);
            sendChange();
            goBack();
        }

        openPage({
            title: tr('Edit tag'),
            build: function (body) {
                var keyInput = textInput(kv.key, 'key');
                var valueInput = textInput(kv.value, 'value');
                body.appendChild(field(tr('Name'), keyInput));
                body.appendChild(field(tr('Value'), valueInput));

                function clearInvalid() {
                    keyInput.classList.remove('todo-invalid');
                    valueInput.classList.remove('todo-invalid');
                }
                keyInput.addEventListener('input', clearInvalid);
                valueInput.addEventListener('input', clearInvalid);

                var actions = el('div', 'todo-page-actions');
                actions.appendChild(button(tr('Remove'), 'danger', function () {
                    applyToken('');
                }));
                actions.appendChild(spacer());
                actions.appendChild(button(tr('Cancel'), '', goBack));
                actions.appendChild(button(tr('Save'), 'primary', function () {
                    var key = keyInput.value.trim();
                    var value = valueInput.value.trim();
                    if (!key || /[\s:]/.test(key)) {
                        markInvalid(keyInput);
                        return;
                    }
                    if (!value || /\s/.test(value)) {
                        markInvalid(valueInput);
                        return;
                    }
                    applyToken(key + ':' + value);
                }));
                body.appendChild(actions);

                window.setTimeout(function () {
                    keyInput.focus();
                    keyInput.setSelectionRange(keyInput.value.length, keyInput.value.length);
                }, 0);
            }
        });
    }

    function openTaskPage(entry, isNew) {
        if (!editable) return;
        var lineIndex = isNew ? -1 : entry.line;
        var draft;
        if (isNew) {
            draft = {
                completed: false,
                completionDate: null,
                priority: null,
                creationDate: today(),
                text: '',
                meta: []
            };
        } else {
            var parsed = parseTask(lines[lineIndex]);
            if (!parsed) return;
            draft = cloneTask(parsed);
        }

        openPage({
            title: isNew ? tr('New task') : tr('Edit task'),
            build: function (body) {
                var textFieldInput = textInput(draft.text || '', tr('Task description'));
                body.appendChild(field(tr('Task'), textFieldInput));
                textFieldInput.addEventListener('input', function () {
                    draft.text = textFieldInput.value;
                    textFieldInput.classList.remove('todo-invalid');
                });
                textFieldInput.addEventListener('keydown', function (event) {
                    if (event.key === 'Enter') {
                        event.preventDefault();
                        saveButton.click();
                    }
                });

                var row = el('div', 'todo-field-row');
                var prioritySelect = el('select', 'todo-field-input');
                var none = el('option', null, tr('None'));
                none.value = '';
                prioritySelect.appendChild(none);
                for (var code = 65; code <= 90; code++) {
                    var letter = String.fromCharCode(code);
                    var option = el('option', null, letter);
                    option.value = letter;
                    prioritySelect.appendChild(option);
                }
                prioritySelect.value = draft.priority || '';
                prioritySelect.addEventListener('change', function () {
                    draft.priority = prioritySelect.value || null;
                });
                row.appendChild(field(tr('Priority'), prioritySelect));

                var doneLabel = el('label', 'todo-checkbox-field');
                var doneInput = el('input');
                doneInput.type = 'checkbox';
                doneInput.checked = !!draft.completed;
                doneInput.addEventListener('change', function () {
                    if (doneInput.checked) {
                        if (!draft.completionDate) draft.completionDate = today();
                        draft.completed = true;
                    } else {
                        draft.completed = false;
                        draft.completionDate = null;
                    }
                    rebuildCurrentPage();
                });
                doneLabel.appendChild(doneInput);
                doneLabel.appendChild(el('span', null, tr('Completed')));
                row.appendChild(doneLabel);
                body.appendChild(row);

                var createdButton = summaryButton(draft.creationDate || '',
                    tr('Select date'), function () {
                        openDatePage(tr('Created date'), draft.creationDate || '',
                            function (value) {
                                draft.creationDate = value || null;
                            });
                    });
                body.appendChild(field(tr('Created date'), createdButton));

                if (draft.completed) {
                    var completedButton = summaryButton(draft.completionDate || '',
                        tr('Select date'), function () {
                            openDatePage(tr('Completed date'), draft.completionDate || '',
                                function (value) {
                                    draft.completionDate = value || null;
                                });
                        });
                    body.appendChild(field(tr('Completed date'), completedButton));
                }

                body.appendChild(field(tr('Projects'), chipsSummary(draft, '+',
                    function () {
                        openTagSelectorPage(draft, '+', -1);
                    })));
                body.appendChild(field(tr('Contexts'), chipsSummary(draft, '@',
                    function () {
                        openTagSelectorPage(draft, '@', -1);
                    })));

                var dueButton = summaryButton(metaValue(draft, 'due'),
                    tr('Select date'), function () {
                        openDatePage(tr('Due date'), metaValue(draft, 'due'),
                            function (value) {
                                setMetaValue(draft, 'due', value);
                            });
                    });
                body.appendChild(field(tr('Due date'), dueButton));

                var actions = el('div', 'todo-page-actions');
                if (!isNew) {
                    actions.appendChild(button(tr('Delete'), 'danger', function () {
                        deleteTask(lineIndex);
                    }));
                    var nav = el('div', 'todo-page-nav');
                    var up = button(tr('↑ Move up'), '', function () {
                        moveTask(lineIndex, -1);
                    });
                    up.disabled = adjacentTaskLine(lineIndex, -1) < 0;
                    var down = button(tr('↓ Move down'), '', function () {
                        moveTask(lineIndex, 1);
                    });
                    down.disabled = adjacentTaskLine(lineIndex, 1) < 0;
                    nav.appendChild(up);
                    nav.appendChild(down);
                    actions.appendChild(nav);
                }
                actions.appendChild(spacer());
                actions.appendChild(button(tr('Cancel'), '', goBack));

                function save() {
                    var text = String(textFieldInput.value || '').trim();
                    if (!text) {
                        markInvalid(textFieldInput);
                        return;
                    }
                    draft.text = text;
                    draft.priority = prioritySelect.value || null;
                    draft.completed = doneInput.checked;
                    if (draft.completed && !draft.completionDate) {
                        draft.completionDate = today();
                    } else if (!draft.completed) {
                        draft.completionDate = null;
                    }
                    var serialized = serializeTask(draft);
                    if (isNew) insertNewTaskLine(serialized);
                    else lines[lineIndex] = serialized;
                    closeAllPages();
                    sendChange();
                }

                var saveButton = button(isNew ? tr('Add') : tr('Save'), 'primary', save);
                actions.appendChild(saveButton);
                body.appendChild(actions);

                window.setTimeout(function () {
                    textFieldInput.focus();
                    textFieldInput.setSelectionRange(
                        textFieldInput.value.length, textFieldInput.value.length);
                }, 0);
            }
        });
    }

    function deleteTask(lineIndex) {
        if (lineIndex < 0 || lineIndex >= lines.length) return;
        lines.splice(lineIndex, 1);
        closeAllPages();
        sendChange();
    }

    function moveTask(lineIndex, direction) {
        var target = adjacentTaskLine(lineIndex, direction);
        if (target < 0) return;
        var temp = lines[lineIndex];
        lines[lineIndex] = lines[target];
        lines[target] = temp;
        closeAllPages();
        sendChange();
    }

    function renderRow(entry) {
        var task = entry.task;
        var row = el('li', 'todo-item' + (task.completed ? ' todo-done' : ''));

        var check = el(editable ? 'button' : 'span',
            'todo-check' + (task.completed ? ' checked' : ''),
            task.completed ? '✓' : '');
        if (editable) {
            check.type = 'button';
            check.title = task.completed ? tr('Mark as open') : tr('Mark as done');
            check.setAttribute('aria-label', check.title);
            check.addEventListener('click', function () {
                toggleCompleted(entry);
            });
        }
        row.appendChild(check);

        var body = el('div', 'todo-body');
        var main = el('div', 'todo-main' + (editable ? ' todo-main-editable' : ''));
        if (task.priority) {
            main.appendChild(el('span', 'todo-priority todo-priority-' +
                (task.priority <= 'C' ? task.priority : 'x'), task.priority));
        }
        main.appendChild(el('span', 'todo-text', task.text || tr('(no description)')));
        if (editable) {
            main.title = tr('Edit task');
            main.addEventListener('click', function () {
                openTaskPage(entry, false);
            });
        }
        body.appendChild(main);

        var chips = el('div', 'todo-chips');
        if (task.completionDate) {
            chips.appendChild(dateChip(tr('Completed'), task.completionDate, entry, 'completion'));
        }
        if (task.creationDate) {
            chips.appendChild(dateChip(tr('Created'), task.creationDate, entry, 'creation'));
        }
        task.meta.forEach(function (token) {
            chips.appendChild(tagChip(token, entry));
        });
        if (chips.childNodes.length) body.appendChild(chips);

        row.appendChild(body);
        if (editable) {
            var editBtn = el('button', 'todo-row-edit', tr('Edit'));
            editBtn.type = 'button';
            editBtn.title = tr('Edit task');
            editBtn.addEventListener('click', function (event) {
                event.stopPropagation();
                openTaskPage(entry, false);
            });
            row.appendChild(editBtn);
        }
        return row;
    }

    function summary() {
        var now = today();
        var open = 0;
        var done = 0;
        var dueToday = 0;
        var overdue = 0;
        entries.forEach(function (entry) {
            if (entry.task.completed) {
                done++;
                return;
            }
            open++;
            var due = dueDate(entry.task);
            if (due === now) dueToday++;
            else if (due && due < now) overdue++;
        });
        var parts = [tr('{0} open', [open]), tr('{0} done', [done])];
        if (dueToday) parts.push(tr('{0} due today', [dueToday]));
        if (overdue) parts.push(tr('{0} overdue', [overdue]));
        return parts.join(' · ');
    }

    var summaryNode = el('p', 'todo-summary');
    var list = el('ul', 'todo-list');
    var empty = el('p', 'todo-empty', tr('No tasks match.'));

    function render() {
        summaryNode.textContent = entries.length ? summary() : tr('No tasks.');
        list.textContent = '';
        var visible = sortEntries(entries.filter(matches), state.sort);
        visible.forEach(function (entry) {
            list.appendChild(renderRow(entry));
        });
        empty.style.display = visible.length ? 'none' : 'block';
    }

    function select(options, value, onChange) {
        var node = el('select', 'todo-select');
        options.forEach(function (option) {
            var item = el('option', null, option[1]);
            item.value = option[0];
            node.appendChild(item);
        });
        node.value = value;
        node.addEventListener('change', function () {
            onChange(node.value);
            render();
        });
        return node;
    }

    var toolbar = el('div', 'todo-toolbar');
    toolbar.appendChild(select([
        ['open', tr('Open')], ['all', tr('All')], ['today', tr('Due today')], ['done', tr('Done')]
    ], state.filter, function (value) {
        state.filter = value;
    }));
    toolbar.appendChild(select([
        ['file', tr('File order')], ['priority', tr('Priority')], ['due', tr('Due date')],
        ['newest', tr('Newest')], ['oldest', tr('Oldest')], ['alpha', tr('A → Z')]
    ], state.sort, function (value) {
        state.sort = value;
    }));
    var search = el('input', 'todo-search');
    search.type = 'search';
    search.placeholder = tr('Search tasks');
    search.addEventListener('input', function () {
        state.query = search.value.trim().toLowerCase();
        render();
    });
    toolbar.appendChild(search);
    if (editable) {
        toolbar.appendChild(button(tr('+ Add task'), 'primary todo-add-button', function () {
            openTaskPage(null, true);
        }));
    }

    root.appendChild(summaryNode);
    root.appendChild(toolbar);
    root.appendChild(list);
    root.appendChild(empty);
    render();

    window.todoApplySource = function (nextSource) {
        if (typeof nextSource !== 'string') return false;
        source = nextSource;
        var sourceNode = document.getElementById('todo-source');
        if (sourceNode) sourceNode.value = source;
        lines = source.split('\n');
        rebuildEntries();
        closeAllPages();
        root.classList.remove('todo-busy');
        render();
        return true;
    };
})();
