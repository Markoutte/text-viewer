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

    function isTodoTextInput(target) {
        return !!(target && target.closest
            && target.closest('input, textarea'));
    }
    document.addEventListener('selectstart', function (event) {
        if (!isTodoTextInput(event.target)) event.preventDefault();
    }, true);
    document.addEventListener('contextmenu', function (event) {
        if (!isTodoTextInput(event.target)) event.preventDefault();
    }, true);

    var root = document.getElementById('todo');
    var editable = root.getAttribute('data-editable') === 'true';
    var source = document.getElementById('todo-source').value;
    var lines = source.split('\n');
    var entries = [];
    var state = { filter: 'open', sort: 'file', query: '' };
    var todoPress = null;
    var todoDrag = null;
    var todoCompleting = false;
    var suppressTodoClicksUntil = 0;

    var pageHost = null;
    var pageStack = [];
    var mainScrollY = 0;
    var quickDatePending = false;
    var quickDateCallback = null;
    var quickLastDateToken = '';
    var activeComposer = null;
    var composerDebugStartedAt = 0;
    var QUICK_META_KEYS = [
        { key: 'due', label: 'Due date' },
        { key: 'remind', label: 'Remind date' },
        { key: 'start', label: 'Start date' },
        { key: 'end', label: 'End date' },
        { key: 'scheduled', label: 'Scheduled date' },
        { key: 'defer', label: 'Defer date' },
        { key: 't', label: 'T date' },
        { key: 'created', label: 'Created date' },
        { key: 'rec', label: 'Recurrence' },
        { key: 'pri', label: 'Priority' }
    ];

    function composerNow() {
        return window.performance && typeof window.performance.now === 'function'
            ? window.performance.now() : Date.now();
    }

    function composerLog(stage, details) {
        var elapsed = composerDebugStartedAt > 0
            ? Math.round(composerNow() - composerDebugStartedAt) : 0;
        var message = 'composer ' + stage
            + (elapsed > 0 ? ' +' + elapsed + 'ms' : '')
            + (details ? ' ' + details : '');
        try {
            if (window.TodoEditor && typeof window.TodoEditor.log === 'function') {
                window.TodoEditor.log(message);
            } else if (window.console && console.log) {
                console.log(message);
            }
        } catch (error) { /* ignore logging failures */ }
    }

    function composerViewportInfo() {
        var vv = window.visualViewport;
        var scrollY = window.pageYOffset
            || document.documentElement.scrollTop
            || (document.body ? document.body.scrollTop : 0) || 0;
        return 'vw=' + (window.innerWidth || 0)
            + ' vh=' + (window.innerHeight || 0)
            + ' vvw=' + (vv ? Math.round(vv.width) : -1)
            + ' vvh=' + (vv ? Math.round(vv.height) : -1)
            + ' vvTop=' + (vv ? Math.round(vv.offsetTop) : -1)
            + ' scrollY=' + Math.round(scrollY)
            + ' bodyTop=' + (document.body ? document.body.style.top : '');
    }

    function logComposerAnimations(node, label) {
        if (!node || !node.addEventListener) return;
        ['animationstart', 'animationend', 'animationcancel',
            'transitionrun', 'transitionstart', 'transitionend',
            'transitioncancel'].forEach(function (type) {
            node.addEventListener(type, function (event) {
                var name = event.animationName || event.propertyName || '';
                var target = event.target && event.target.className
                    ? event.target.className : '';
                composerLog(label + ' ' + type,
                    'name=' + name + ' target=' + target
                    + ' elapsed=' + (event.elapsedTime != null
                        ? event.elapsedTime : ''));
            });
        });
    }

    window.todoOnDatePicked = function (key, date) {
        var callback = quickDateCallback;
        quickDateCallback = null;
        quickDatePending = false;
        if (callback) callback(key, date);
    };

    window.todoFocusComposer = function () {
        if (!activeComposer || !activeComposer.input) {
            composerLog('focus bridge skipped');
            return false;
        }
        var changed = document.activeElement !== activeComposer.input;
        composerLog('focus bridge', 'changed=' + changed
            + ' active=' + (document.activeElement && document.activeElement.tagName));
        if (changed) {
            activeComposer.input.focus();
        }
        return true;
    };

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

    function sortGroupKey(entry, sort) {
        var task = entry && entry.task ? entry.task : null;
        if (!task) return 'none';
        if (sort === 'priority') {
            return 'p:' + priorityRank(task);
        }
        if (sort === 'due') {
            return 'd:' + (dueDate(task) || '9999-99-99')
                + ':' + priorityRank(task);
        }
        if (sort === 'newest' || sort === 'oldest') {
            return 'c:' + (task.creationDate || '');
        }
        if (sort === 'alpha') {
            return 'a:' + String(task.text || '').toLowerCase();
        }
        return 'file';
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
        if (!window.TodoEditor) return;
        try {
            if (typeof window.TodoEditor.page === 'function') {
                window.TodoEditor.page(pageStack.length > 0 || !!activeComposer);
            }
            if (typeof window.TodoEditor.composer === 'function') {
                window.TodoEditor.composer(!!activeComposer);
            }
        } catch (error) {
            // Older bridge versions do not track subpages.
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
        if (activeComposer) {
            closeTodoComposer('back');
            return true;
        }
        if (pageStack.length) {
            goBack();
            return true;
        }
        return false;
    };

    function dateChip(label, value, entry, dateKind) {
        var chip = el('span', 'todo-chip todo-date-chip');
        chip.appendChild(el('span', 'todo-date-label', label));
        chip.appendChild(el('span', 'todo-date-value', value));
        return chip;
    }

    function tagChip(token, entry) {
        var kind = token[0] === '+' ? 'project' : token[0] === '@' ? 'context' : 'key';
        var chip = el('span', 'todo-chip todo-' + kind + '-chip');
        if (kind !== 'key') {
            chip.appendChild(el('span', 'todo-chip-label', token));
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
        return chip;
    }

    function persistTodoSource() {
        source = lines.join('\n');
        if (editable && window.TodoEditor && window.TodoEditor.update) {
            root.classList.add('todo-busy');
            window.TodoEditor.update(source);
        }
    }

    function sendChange() {
        persistTodoSource();
        rebuildEntries();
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

    function findRowForEntry(entry) {
        if (!entry) return null;
        for (var i = 0; i < list.children.length; i++) {
            var child = list.children[i];
            if (child._todoEntry === entry) return child;
        }
        return null;
    }

    function animateCompletedRemoval(row) {
        todoCompleting = true;
        list.classList.add('todo-list-animating');
        var rect = row.getBoundingClientRect();
        var remaining = [];
        for (var i = 0; i < list.children.length; i++) {
            var child = list.children[i];
            if (child !== row && child._todoEntry) {
                remaining.push({
                    card: child,
                    oldTop: child.getBoundingClientRect().top
                });
            }
        }
        var distance = Math.max(window.innerWidth, document.documentElement.clientWidth,
            rect.left + rect.width) - rect.left + 28;
        row.style.transition = 'transform 220ms cubic-bezier(0.4, 0, 1, 1), '
            + 'opacity 220ms ease';
        row.style.transform = 'translateX(' + distance + 'px)';
        row.style.opacity = '0';
        row.style.pointerEvents = 'none';

        window.setTimeout(function () {
            if (row.parentNode === list) list.removeChild(row);
            remaining = remaining.filter(function (item) {
                return item.card.parentNode === list;
            });
            remaining.forEach(function (item) {
                item.newTop = item.card.getBoundingClientRect().top;
            });
            var moving = [];
            remaining.forEach(function (item) {
                var delta = item.oldTop - item.newTop;
                if (delta > 0.5) {
                    item.card.style.transition = 'none';
                    item.card.style.transform = 'translateY(' + delta + 'px)';
                    moving.push(item);
                }
            });
            if (!moving.length) {
                list.classList.remove('todo-list-animating');
                todoCompleting = false;
                rebuildEntries();
                render();
                return;
            }
            void list.offsetHeight;
            moving.forEach(function (item) {
                item.card.style.transition = 'transform 220ms cubic-bezier(0, 0, 0.2, 1)';
                item.card.style.transform = 'translateY(0)';
            });
            window.setTimeout(function () {
                list.classList.remove('todo-list-animating');
                todoCompleting = false;
                rebuildEntries();
                render();
            }, 230);
        }, 230);
    }

    function toggleCompleted(entry, row) {
        if (!editable || todoCompleting) return;
        var task = parseTask(lines[entry.line]);
        if (!task) return;
        if (task.completed) {
            task.completed = false;
            task.completionDate = null;
        } else {
            task.completed = true;
            task.completionDate = today();
        }
        var nextRaw = serializeTask(task);
        var probe = { line: entry.line, raw: nextRaw, task: task };
        var hides = !matches(probe);
        lines[entry.line] = nextRaw;
        if (hides) {
            var targetRow = row && row.parentNode === list ? row : findRowForEntry(entry);
            if (targetRow) {
                persistTodoSource();
                animateCompletedRemoval(targetRow);
                return;
            }
        }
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

    function quickTokenInfo(input) {
        var value = input.value || '';
        var pos = input.selectionStart;
        if (pos == null || pos < 0) pos = value.length;
        var start = pos;
        while (start > 0 && !/\s/.test(value.charAt(start - 1))) start--;
        var end = pos;
        while (end < value.length && !/\s/.test(value.charAt(end))) end++;
        return {
            value: value,
            start: start,
            end: end,
            pos: pos,
            token: value.slice(start, end)
        };
    }

    function replaceQuickRange(input, start, end, replacement, trailingSpace) {
        var value = input.value || '';
        var before = value.slice(0, start);
        var after = value.slice(end);
        var insert = replacement || '';
        if (insert) {
            if (before.length && !/\s$/.test(before)) before += ' ';
            if (trailingSpace && after.length && !/^\s/.test(after)) insert += ' ';
        } else if (before.length && after.length && /\s$/.test(before)
                && /^\s/.test(after)) {
            after = after.replace(/^\s+/, '');
        } else if (!before.length) {
            after = after.replace(/^\s+/, '');
        } else if (!after.length) {
            before = before.replace(/\s+$/, '');
        }
        input.value = before + insert + after;
        var caret = before.length + insert.length;
        input.setSelectionRange(caret, caret);
        return caret;
    }

    function collectRecentMetaTokens() {
        var seen = {};
        var result = [];
        for (var i = entries.length - 1; i >= 0; i--) {
            entries[i].task.meta.forEach(function (token) {
                if (token && !seen[token]) {
                    seen[token] = true;
                    result.push(token);
                }
            });
        }
        return result;
    }

    function quickTokenSuggestions(info) {
        var token = info.token || '';
        if (!token) return [];
        var lower = token.toLowerCase();
        var result = [];
        if (token.charAt(0) === '+' || token.charAt(0) === '@') {
            var prefix = token.charAt(0);
            var candidates = collectRecentMetaTokens().filter(function (candidate) {
                return candidate.charAt(0) === prefix
                    && candidate.toLowerCase().indexOf(lower) === 0;
            });
            candidates.slice(0, 12).forEach(function (candidate) {
                result.push({
                    value: candidate,
                    kind: prefix === '+' ? 'project' : 'context',
                    label: candidate
                });
            });
            if (token.length > 1 && !candidates.some(function (candidate) {
                return candidate.toLowerCase() === lower;
            })) {
                result.push({
                    value: token,
                    kind: 'create',
                    label: tr('Create {0}', [token])
                });
            } else if (!result.length) {
                result.push({
                    kind: 'hint',
                    label: tr(prefix === '+' ? 'Type a project name'
                        : 'Type a context name')
                });
            }
            return result;
        }
        if (token.charAt(0) === '!') {
            for (var code = 65; code <= 90; code++) {
                var letter = String.fromCharCode(code);
                var candidate = '!' + letter;
                if (candidate.toLowerCase().indexOf(lower) === 0) {
                    result.push({ value: candidate, kind: 'priority', label: candidate });
                }
            }
            return result;
        }
        var colon = token.indexOf(':');
        if (colon > 0) {
            var key = token.slice(0, colon);
            var value = token.slice(colon + 1);
            var keyLower = key.toLowerCase();
            if (DATE_KEYS[keyLower] === 1) {
                result.push({ kind: 'datePick', key: key, label: tr('Select date…') });
                collectRecentMetaTokens().filter(function (candidate) {
                    if (candidate.toLowerCase().indexOf(lower) !== 0) return false;
                    var separator = candidate.indexOf(':');
                    return separator > 0
                        && ISO_DATE.test(candidate.slice(separator + 1));
                }).slice(0, 8).forEach(function (candidate) {
                    result.push({ value: candidate, kind: 'date', label: candidate });
                });
                return result;
            }
            if (keyLower === 'rec') {
                ['rec:1d', 'rec:1w', 'rec:1m', 'rec:1y'].forEach(function (candidate) {
                    if (candidate.toLowerCase().indexOf(lower) === 0) {
                        result.push({ value: candidate, kind: 'tag', label: candidate });
                    }
                });
            } else if (keyLower === 'pri') {
                for (var pcode = 65; pcode <= 90; pcode++) {
                    var pletters = String.fromCharCode(pcode);
                    var pcandidate = 'pri:' + pletters;
                    if (pcandidate.toLowerCase().indexOf(lower) === 0) {
                        result.push({ value: pcandidate, kind: 'tag', label: pcandidate });
                    }
                }
            }
            var recent = collectRecentMetaTokens().filter(function (candidate) {
                return candidate.indexOf(':') > 0
                    && candidate.toLowerCase().indexOf(lower) === 0
                    && !result.some(function (existing) {
                        return existing.value && existing.value.toLowerCase()
                            === candidate.toLowerCase();
                    });
            });
            recent.slice(0, 10).forEach(function (candidate) {
                result.push({ value: candidate, kind: 'tag', label: candidate });
            });
            if (value.length > 0 && !recent.some(function (candidate) {
                return candidate.toLowerCase() === lower;
            }) && !result.some(function (existing) {
                return existing.value && existing.value.toLowerCase() === lower;
            })) {
                result.push({
                    value: token,
                    kind: 'create',
                    label: tr('Create {0}', [token])
                });
            } else if (!result.length) {
                result.push({ kind: 'hint', label: tr('Type a tag value') });
            }
            return result;
        }
        QUICK_META_KEYS.forEach(function (entry) {
            if (entry.key.indexOf(lower) === 0) {
                result.push({
                    value: entry.key + ':',
                    kind: 'key',
                    label: entry.key + ':',
                    subtitle: tr(entry.label)
                });
            }
        });
        return result;
    }

    function quickTaskFromInput(raw, isNew) {
        var value = String(raw || '').replace(/\s+/g, ' ').trim();
        if (!value) return null;
        var priority = null;
        value = value.replace(/(^|\s)!([A-Za-z])(?=\s|$)/g, function (match, before, letter) {
            if (!priority) priority = letter.toUpperCase();
            return before;
        }).replace(/\s+/g, ' ').trim();
        if (!value) return null;
        var task = parseTask(value);
        if (!task) return null;
        if (priority) task.priority = priority;
        if (isNew) {
            task.completed = false;
            task.completionDate = null;
            if (!task.creationDate) task.creationDate = today();
        }
        return task;
    }

    function requestQuickDate(key, info, state) {
        if (!editable || quickDatePending) return;
        if (!window.TodoEditor || typeof window.TodoEditor.pickDate !== 'function') {
            return;
        }
        quickDatePending = true;
        var currentValue = info.token.slice(info.token.indexOf(':') + 1);
        quickDateCallback = function (pickedKey, pickedDate) {
            if (!document.body.contains(state.input)) return;
            if (pickedKey && key && pickedKey.toLowerCase() !== key.toLowerCase()) {
                return;
            }
            if (pickedDate === null) {
                state.input.focus();
            } else if (pickedDate === '') {
                var caret = replaceQuickRange(state.input, info.start, info.end, '', false);
                state.input.focus();
                state.input.setSelectionRange(caret, caret);
            } else {
                var nextCaret = replaceQuickRange(state.input, info.start, info.end,
                    key + ':' + pickedDate, true);
                state.input.focus();
                state.input.setSelectionRange(nextCaret, nextCaret);
            }
            state.update(false);
        };
        try {
            window.TodoEditor.pickDate(key, currentValue);
        } catch (error) {
            quickDatePending = false;
            quickDateCallback = null;
        }
    }

    function closeTodoComposer(reason, force) {
        if (!activeComposer) return;
        if (activeComposer.closing && !force) return;
        composerLog('close start', 'reason=' + (reason || 'unspecified')
            + ' force=' + !!force + ' ' + composerViewportInfo());
        var composer = activeComposer;
        if (composer.closeTimer) {
            window.clearTimeout(composer.closeTimer);
            composer.closeTimer = 0;
        }
        activeComposer = null;
        quickDatePending = false;
        quickDateCallback = null;
        quickLastDateToken = '';
        if (composer.cleanup) {
            try { composer.cleanup(); } catch (error) { /* ignore */ }
        }
        if (composer.overlay && composer.overlay.parentNode) {
            composer.overlay.parentNode.removeChild(composer.overlay);
        }
        if (document.body) {
            document.body.classList.remove('todo-composer-lock');
            document.body.style.top = '';
        }
        if (typeof composer.savedScrollY === 'number') {
            document.body.getBoundingClientRect();
            window.scrollTo(0, composer.savedScrollY);
        }
        if (window.TodoEditor && typeof window.TodoEditor.hideInput === 'function') {
            try { window.TodoEditor.hideInput(); } catch (error) { /* ignore */ }
        }
        composerLog('closed', 'reason=' + (reason || 'unspecified')
            + ' ' + composerViewportInfo());
        notifyPageState();
    }

    window.todoCloseComposerAnimated = function (reason, duration) {
        if (!activeComposer) return false;
        if (activeComposer.closing) return true;
        var composer = activeComposer;
        composer.closing = true;
        composer.closeReason = reason || 'back';
        var ms = Math.max(80, Math.min(600, Number(duration) || 220));
        composerLog('close animation start', 'reason=' + composer.closeReason
            + ' duration=' + ms + ' ' + composerViewportInfo());
        composer.overlay.classList.add('todo-composer-closing');
        composer.overlay.style.setProperty('--todo-composer-close-duration', ms + 'ms');
        composer.closeTimer = window.setTimeout(function () {
            composer.closeTimer = 0;
            if (activeComposer === composer) {
                closeTodoComposer(composer.closeReason, true);
            }
        }, ms);
        return true;
    };

    window.todoForceCloseComposer = function () {
        if (!activeComposer) return false;
        closeTodoComposer('force-close', true);
        return true;
    };

    function openTodoComposer(entry) {
        if (!editable) return;
        composerDebugStartedAt = composerNow();
        composerLog('open start', 'entry=' + (entry ? entry.line : 'new')
            + ' ' + composerViewportInfo());
        if (activeComposer) closeTodoComposer('reopen');
        var editing = !!entry;
        var lineIndex = editing ? entry.line : -1;
        var originalLine = editing ? lines[lineIndex] : '';
        if (editing && !parseTask(originalLine)) return;
        quickDatePending = false;
        quickDateCallback = null;
        quickLastDateToken = '';

        var savedScrollY = window.pageYOffset
            || document.documentElement.scrollTop
            || document.body.scrollTop || 0;
        if (document.body) {
            document.body.style.top = (-savedScrollY) + 'px';
            document.body.classList.add('todo-composer-lock');
        }
        composerLog('body lock', 'savedScrollY=' + Math.round(savedScrollY)
            + ' ' + composerViewportInfo());
        var overlay = el('div', 'todo-composer-overlay');
        logComposerAnimations(overlay, 'overlay');
        var card = el('div', 'todo-composer-card');
        logComposerAnimations(card, 'card');
        card.setAttribute('role', 'dialog');
        card.setAttribute('aria-modal', 'true');
        var drag = el('div', 'todo-composer-drag');
        card.appendChild(drag);
        var body = el('div', 'todo-composer-body');
        card.appendChild(body);
        overlay.appendChild(card);

        var input = el('textarea', 'todo-field-input todo-quick-input');
        input.rows = 3;
        input.setAttribute('rows', '3');
        input.setAttribute('wrap', 'soft');
        if (editing) input.value = originalLine;
        input.placeholder = tr('Task, +project, @context, due:date, !A');
        input.setAttribute('autocapitalize', 'sentences');
        input.setAttribute('autocorrect', 'off');
        input.setAttribute('enterkeyhint', 'done');
        var preview = el('div', 'todo-quick-preview');
        preview.hidden = true;
        var suggestionsPanel = el('div', 'todo-suggestions');
        suggestionsPanel.hidden = true;
        suggestionsPanel.setAttribute('role', 'listbox');
        var fieldWrap = el('div', 'todo-quick-field');
        fieldWrap.appendChild(input);
        fieldWrap.appendChild(suggestionsPanel);

        var quickState = {
            input: input,
            suggestions: [],
            activeIndex: -1
        };

        function renderSuggestions(list, activeIndex) {
            suggestionsPanel.textContent = '';
            quickState.suggestions = list;
            quickState.activeIndex = activeIndex;
            if (!list.length) {
                suggestionsPanel.hidden = true;
                return;
            }
            suggestionsPanel.hidden = false;
            list.forEach(function (suggestion, index) {
                var item = el('button',
                    'todo-suggestion'
                    + (suggestion.kind === 'hint' ? ' todo-suggestion-hint' : '')
                    + (index === activeIndex ? ' active' : ''));
                item.type = 'button';
                item.setAttribute('role', 'option');
                if (suggestion.kind === 'hint') {
                    item.disabled = true;
                    item.textContent = suggestion.label;
                } else {
                    item.appendChild(el('span', 'todo-suggestion-label', suggestion.label));
                    if (suggestion.subtitle) {
                        item.appendChild(el('span', 'todo-suggestion-sub', suggestion.subtitle));
                    }
                    item.addEventListener('mousedown', function (event) {
                        event.preventDefault();
                    });
                    item.addEventListener('click', function (event) {
                        event.preventDefault();
                        event.stopPropagation();
                        applySuggestion(suggestion);
                    });
                }
                suggestionsPanel.appendChild(item);
            });
        }

        function applySuggestion(suggestion) {
            if (!suggestion || suggestion.kind === 'hint') return;
            var info = quickTokenInfo(input);
            if (suggestion.kind === 'datePick') {
                requestQuickDate(suggestion.key, info, quickState);
                return;
            }
            if (!suggestion.value) return;
            if (suggestion.kind === 'key') {
                var caret = replaceQuickRange(input, info.start, info.end,
                    suggestion.value, false);
                input.focus();
                input.setSelectionRange(caret, caret);
                quickState.update(true);
                return;
            }
            var nextCaret = replaceQuickRange(input, info.start, info.end,
                suggestion.value, true);
            input.focus();
            input.setSelectionRange(nextCaret, nextCaret);
            quickState.update(false);
        }

        function updatePreview() {
            preview.textContent = '';
            var task = quickTaskFromInput(input.value, !editing);
            if (!task) {
                preview.hidden = true;
                return;
            }
            if (task.completed) {
                preview.appendChild(el('span', 'todo-quick-preview-done', 'x'));
            }
            if (task.priority) {
                preview.appendChild(el('span',
                    'todo-priority todo-priority-'
                    + (task.priority <= 'C' ? task.priority : 'x'),
                    task.priority));
            }
            task.meta.forEach(function (token) {
                var kind = token.charAt(0) === '+' ? 'project'
                    : token.charAt(0) === '@' ? 'context' : 'key';
                var chip = el('span', 'todo-chip todo-' + kind + '-chip');
                if (kind === 'key') {
                    var separator = token.indexOf(':');
                    chip.appendChild(el('span', 'todo-key',
                        token.slice(0, separator) + ':'));
                    chip.appendChild(el('span', 'todo-value',
                        token.slice(separator + 1)));
                } else {
                    chip.appendChild(el('span', 'todo-chip-label', token));
                }
                preview.appendChild(chip);
            });
            preview.hidden = preview.childNodes.length === 0;
        }

        quickState.update = function (autoDate) {
            updatePreview();
            var info = quickTokenInfo(input);
            var list = quickTokenSuggestions(info);
            renderSuggestions(list, -1);
            if (!autoDate) return;
            var colon = info.token.indexOf(':');
            if (colon <= 0) return;
            var key = info.token.slice(0, colon);
            var value = info.token.slice(colon + 1);
            if (DATE_KEYS[key.toLowerCase()] !== 1 || value !== '') return;
            if (info.pos !== info.start + info.token.length) return;
            var signature = info.start + ':' + info.end + ':' + info.token
                + ':' + info.value;
            if (signature === quickLastDateToken || quickDatePending) return;
            quickLastDateToken = signature;
            requestQuickDate(key, info, quickState);
        };

        function insertQuickText(text) {
            var value = input.value || '';
            var start = input.selectionStart == null ? value.length : input.selectionStart;
            var end = input.selectionEnd == null ? start : input.selectionEnd;
            var before = value.slice(0, start);
            var after = value.slice(end);
            var prefix = before.length && !/\s$/.test(before) ? ' ' : '';
            var insertion = prefix + text;
            input.value = before + insertion + after;
            var caret = before.length + insertion.length;
            input.focus();
            input.setSelectionRange(caret, caret);
            quickState.update(true);
        }

        function moveSuggestion(delta) {
            var selectable = [];
            quickState.suggestions.forEach(function (suggestion, index) {
                if (suggestion && suggestion.kind !== 'hint') selectable.push(index);
            });
            if (!selectable.length) return;
            var current = selectable.indexOf(quickState.activeIndex);
            var next = current < 0
                ? (delta > 0 ? selectable[0] : selectable[selectable.length - 1])
                : selectable[(current + delta + selectable.length) % selectable.length];
            renderSuggestions(quickState.suggestions, next);
        }

        function saveComposer() {
            var task = quickTaskFromInput(input.value, !editing);
            if (!task || !task.text || !task.text.trim()) {
                markInvalid(input);
                return;
            }
            var serialized = serializeTask(task);
            if (editing) lines[lineIndex] = serialized;
            else insertNewTaskLine(serialized);
            closeTodoComposer('save');
            sendChange();
        }

        input.addEventListener('input', function () {
            if (/[\r\n]/.test(input.value)) {
                var caret = input.selectionStart;
                var singleLine = input.value.replace(/[\r\n]+/g, ' ');
                input.value = singleLine;
                caret = Math.min(caret == null ? singleLine.length : caret,
                    singleLine.length);
                input.setSelectionRange(caret, caret);
            }
            input.classList.remove('todo-invalid');
            quickState.update(true);
        });
        input.addEventListener('click', function () {
            quickState.update(false);
        });
        input.addEventListener('focus', function () {
            composerLog('input focus', composerViewportInfo()
                + ' active=' + (document.activeElement && document.activeElement.tagName));
        });
        input.addEventListener('blur', function () {
            composerLog('input blur', composerViewportInfo());
        });
        input.addEventListener('keydown', function (event) {
            if (event.key === 'ArrowDown') {
                event.preventDefault();
                moveSuggestion(1);
            } else if (event.key === 'ArrowUp') {
                event.preventDefault();
                moveSuggestion(-1);
            } else if (event.key === 'Escape') {
                if (!suggestionsPanel.hidden) {
                    renderSuggestions([], -1);
                } else {
                    closeTodoComposer('escape');
                }
            } else if (event.key === 'Enter') {
                event.preventDefault();
                var active = quickState.suggestions[quickState.activeIndex];
                if (!suggestionsPanel.hidden && active && active.kind !== 'hint') {
                    applySuggestion(active);
                } else {
                    saveComposer();
                }
            }
        });

        body.appendChild(fieldWrap);
        body.appendChild(preview);
        var helpers = el('div', 'todo-quick-actions');
        helpers.appendChild(button('+ ' + tr('Project'), 'todo-quick-action',
            function () { insertQuickText('+'); }));
        helpers.appendChild(button('@ ' + tr('Context'), 'todo-quick-action',
            function () { insertQuickText('@'); }));
        helpers.appendChild(button(tr('Due date'), 'todo-quick-action',
            function () { insertQuickText('due:'); }));
        helpers.appendChild(button(tr('Remind'), 'todo-quick-action',
            function () { insertQuickText('remind:'); }));
        helpers.appendChild(button(tr('Recurrence'), 'todo-quick-action',
            function () { insertQuickText('rec:'); }));
        helpers.appendChild(button('! ' + tr('Priority'), 'todo-quick-action',
            function () { insertQuickText('!'); }));
        body.appendChild(helpers);
        var actions = el('div', 'todo-page-actions');
        if (editing) {
            actions.appendChild(button(tr('Delete'), 'danger', function () {
                closeTodoComposer('delete-action');
                deleteTask(lineIndex);
            }));
            var nav = el('div', 'todo-page-nav');
            var up = button(tr('↑ Move up'), '', function () {
                closeTodoComposer('move-up');
                moveTask(lineIndex, -1);
            });
            up.disabled = adjacentTaskLine(lineIndex, -1) < 0;
            var down = button(tr('↓ Move down'), '', function () {
                closeTodoComposer('move-down');
                moveTask(lineIndex, 1);
            });
            down.disabled = adjacentTaskLine(lineIndex, 1) < 0;
            nav.appendChild(up);
            nav.appendChild(down);
            actions.appendChild(nav);
        }
        actions.appendChild(spacer());
        actions.appendChild(button(tr('Cancel'), '', function () {
            closeTodoComposer('cancel-button');
        }));
        actions.appendChild(button(tr(editing ? 'Save' : 'Add'), 'primary', saveComposer));
        body.appendChild(actions);

        var fitPending = false;
        function composerOverflow() {
            return body.scrollHeight > body.clientHeight + 1
                || card.scrollHeight > card.clientHeight + 1;
        }
        function composerTopInset(viewportHeight) {
            var headerCss = 54;
            try {
                if (window.TodoEditor
                        && typeof window.TodoEditor.headerHeightCss === 'function') {
                    var measured = parseFloat(window.TodoEditor.headerHeightCss());
                    if (!isNaN(measured) && measured >= 0) headerCss = measured;
                }
            } catch (error) { /* keep default */ }
            var inset = Math.max(16, Math.round(headerCss + 10));
            var maxInset = Math.max(16, viewportHeight - 176);
            return Math.min(inset, maxInset);
        }

        function applyComposerFit() {
            if (!document.body.contains(card)) return;
            var visualHeight = window.visualViewport && window.visualViewport.height;
            var innerHeight = window.innerHeight
                || document.documentElement.clientHeight || 0;
            var rawViewportHeight = visualHeight && innerHeight
                ? Math.min(visualHeight, innerHeight)
                : (visualHeight || innerHeight);
            // innerHeight updates with adjustResize; visualViewport can report
            // transient collapsed values while the IME animates, so use the
            // larger stable layout height for fitting the dialog.
            var viewportHeight = visualHeight && innerHeight
                ? Math.max(visualHeight, innerHeight)
                : rawViewportHeight;
            var topInset = composerTopInset(viewportHeight);
            composerLog('fit start', 'viewport=' + Math.round(viewportHeight)
                + ' rawViewport=' + Math.round(rawViewportHeight)
                + ' topInset=' + topInset + ' ' + composerViewportInfo());
            overlay.style.paddingTop = topInset + 'px';
            card.style.maxHeight = Math.max(160,
                viewportHeight - topInset - 16) + 'px';
            card.classList.remove('todo-composer-input-2', 'todo-composer-input-1',
                'todo-composer-hide-helpers');
            void body.offsetHeight;
            if (composerOverflow()) {
                card.classList.add('todo-composer-input-2');
                if (composerOverflow()) {
                    card.classList.add('todo-composer-input-1');
                    if (composerOverflow()) {
                        card.classList.add('todo-composer-hide-helpers');
                    }
                }
            }
            composerLog('fit done', 'classes=' + card.className
                + ' cardH=' + Math.round(card.getBoundingClientRect().height)
                + ' bodyScroll=' + body.scrollHeight + '/' + body.clientHeight
                + ' overflow=' + composerOverflow());
        }
        function scheduleComposerFit() {
            if (fitPending) return;
            fitPending = true;
            var schedule = window.requestAnimationFrame
                || function (callback) { window.setTimeout(callback, 16); };
            schedule(function () {
                fitPending = false;
                applyComposerFit();
            });
        }
        var visualViewport = window.visualViewport;
        function onVisualViewportResize() {
            composerLog('visualViewport resize', composerViewportInfo());
            scheduleComposerFit();
        }
        function onWindowResize() {
            composerLog('window resize', composerViewportInfo());
            scheduleComposerFit();
        }
        if (visualViewport && visualViewport.addEventListener) {
            visualViewport.addEventListener('resize', onVisualViewportResize);
        }
        window.addEventListener('resize', onWindowResize);

        var dragStartY = null;
        var dragDistance = 0;
        function dragStart(event) {
            if (!event.touches || event.touches.length !== 1) return;
            dragStartY = event.touches[0].clientY;
            dragDistance = 0;
            card.style.transition = 'none';
        }
        function dragMove(event) {
            if (dragStartY == null || !event.touches || event.touches.length !== 1) return;
            var dy = event.touches[0].clientY - dragStartY;
            if (dy < 0) dy = 0;
            dragDistance = dy;
            card.style.transform = 'translateY(' + dy + 'px)';
            if (dy > 0 && event.cancelable) event.preventDefault();
        }
        function dragEnd() {
            if (dragStartY == null) return;
            dragStartY = null;
            card.style.transition = 'transform 0.18s ease-out';
            card.style.transform = 'translateY(0)';
            if (dragDistance > 80) closeTodoComposer('drag-dismiss');
        }
        [drag].forEach(function (node) {
            node.addEventListener('touchstart', dragStart, { passive: true });
            node.addEventListener('touchmove', dragMove, { passive: false });
            node.addEventListener('touchend', dragEnd);
            node.addEventListener('touchcancel', dragEnd);
        });
        overlay.addEventListener('click', function (event) {
            if (activeComposer && activeComposer.closing) return;
            if (event.target === overlay) closeTodoComposer('outside-click');
        });

        activeComposer = {
            overlay: overlay,
            input: input,
            savedScrollY: savedScrollY,
            cleanup: function () {
                if (visualViewport && visualViewport.removeEventListener) {
                    visualViewport.removeEventListener('resize', onVisualViewportResize);
                }
                window.removeEventListener('resize', onWindowResize);
            }
        };
        document.body.appendChild(overlay);
        composerLog('mounted', 'classes=' + card.className
            + ' cardRect=' + Math.round(card.getBoundingClientRect().width)
            + 'x' + Math.round(card.getBoundingClientRect().height)
            + ' ' + composerViewportInfo());
        updatePreview();
        renderSuggestions([], -1);
        scheduleComposerFit();
        notifyPageState();
        window.setTimeout(function () {
            if (!activeComposer || !document.body.contains(input)) {
                composerLog('focus timeout skipped');
                return;
            }
            composerLog('focus timeout focus');
            input.focus();
            input.setSelectionRange(input.value.length, input.value.length);
            if (window.TodoEditor && typeof window.TodoEditor.focusInput === 'function') {
                try { window.TodoEditor.focusInput(); } catch (error) { /* ignore */ }
            }
        }, 0);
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
        row._todoEntry = entry;
        row._todoGroup = sortGroupKey(entry, state.sort);

        var check = el(editable ? 'button' : 'span',
            'todo-check' + (task.completed ? ' checked' : ''),
            task.completed ? '✓' : '');
        if (editable) {
            check.type = 'button';
            check.title = task.completed ? tr('Mark as open') : tr('Mark as done');
            check.setAttribute('aria-label', check.title);
            check.addEventListener('click', function () {
                toggleCompleted(entry, row);
            });
        }
        var body = el('div', 'todo-body');
        var main = el('div', 'todo-main');
        if (task.priority) {
            main.appendChild(el('span', 'todo-priority todo-priority-' +
                (task.priority <= 'C' ? task.priority : 'x'), task.priority));
        }
        main.appendChild(el('span', 'todo-text', task.text || tr('(no description)')));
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
        row.appendChild(check);
        return row;
    }

    function findTodoTouch(touchList, identifier) {
        if (!touchList) return null;
        for (var i = 0; i < touchList.length; i++) {
            if (touchList[i].identifier === identifier) return touchList[i];
        }
        return touchList.length ? touchList[0] : null;
    }

    function cancelTodoPress() {
        if (todoPress && todoPress.timer) clearTimeout(todoPress.timer);
        todoPress = null;
    }

    function todoDragCards() {
        if (!todoDrag) return [];
        var result = [];
        for (var i = 0; i < list.children.length; i++) {
            var child = list.children[i];
            if (child._todoEntry && child !== todoDrag.row
                    && child._todoGroup === todoDrag.groupKey) {
                result.push(child);
            }
        }
        return result;
    }

    function moveTodoDrag(clientY) {
        if (!todoDrag) return;
        todoDrag.row.style.top = (todoDrag.originalTop
            + (clientY - todoDrag.startY)) + 'px';
        var cards = todoDragCards();
        var target = null;
        for (var i = 0; i < cards.length; i++) {
            var rect = cards[i].getBoundingClientRect();
            if (clientY < rect.top + rect.height / 2) {
                target = cards[i];
                break;
            }
        }
        var placeholder = todoDrag.placeholder;
        if (target) {
            if (placeholder.nextSibling !== target) {
                list.insertBefore(placeholder, target);
            }
        } else if (cards.length) {
            var last = cards[cards.length - 1];
            if (placeholder.previousSibling !== last) {
                list.insertBefore(placeholder, last.nextSibling);
            }
        }
    }

    function onTodoDragMove(event) {
        if (!todoDrag) return;
        if (event.cancelable) event.preventDefault();
        var touch = findTodoTouch(event.touches, todoDrag.touchId);
        if (!touch) return;
        if (!todoDrag.moved) {
            if (Math.abs(touch.clientX - todoDrag.startX) > 6
                    || Math.abs(touch.clientY - todoDrag.startY) > 6) {
                todoDrag.moved = true;
            }
        }
        if (todoDrag.moved) moveTodoDrag(touch.clientY);
    }

    function onTodoDragEnd(event) {
        if (!todoDrag) return;
        if (event.cancelable) event.preventDefault();
        var dragged = todoDrag;
        if (!dragged.moved) {
            var entry = dragged.row._todoEntry;
            finishTodoDrag(true);
            if (window.TodoEditor && typeof window.TodoEditor.cardMenu === 'function') {
                window.TodoEditor.cardMenu(entry.line, !!entry.task.completed,
                    dueDate(entry.task) || '');
            }
        } else {
            finishTodoDrag(false);
        }
    }

    function onTodoDragCancel() {
        if (!todoDrag) return;
        finishTodoDrag(true);
    }

    function startTodoDrag(row, touch, clientX, clientY) {
        if (todoDrag || !editable || !row || !row._todoEntry) return;
        var rect = row.getBoundingClientRect();
        var groupKey = row._todoGroup;
        var allRows = Array.prototype.slice.call(list.children).filter(function (node) {
            return node._todoEntry;
        });
        var originalRows = allRows.filter(function (node) {
            return node._todoGroup === groupKey;
        });
        var originalEntries = originalRows.map(function (node) {
            return node._todoEntry;
        });
        var placeholder = el('li', 'todo-item todo-drag-placeholder');
        placeholder.style.height = rect.height + 'px';
        list.insertBefore(placeholder, row);

        row.classList.add('todo-item-dragging');
        row.style.position = 'fixed';
        row.style.left = rect.left + 'px';
        row.style.top = rect.top + 'px';
        row.style.width = rect.width + 'px';
        row.style.zIndex = '500';
        row.style.pointerEvents = 'none';

        todoDrag = {
            row: row,
            placeholder: placeholder,
            groupKey: groupKey,
            originalRows: originalRows,
            originalEntries: originalEntries,
            slotEntries: originalEntries.slice().sort(function (a, b) {
                return a.line - b.line;
            }),
            startX: clientX,
            startY: clientY,
            originalTop: rect.top,
            touchId: touch ? touch.identifier : -1,
            moved: false
        };
        suppressTodoClicksUntil = Date.now() + 1000;
        document.body.classList.add('todo-reordering');
        document.addEventListener('touchmove', onTodoDragMove,
            { passive: false, capture: true });
        document.addEventListener('touchend', onTodoDragEnd, { capture: true });
        document.addEventListener('touchcancel', onTodoDragCancel, { capture: true });
        if (navigator.vibrate) {
            try { navigator.vibrate(15); } catch (error) { /* ignore */ }
        }
        moveTodoDrag(clientY);
    }

    function finishTodoDrag(cancelled) {
        if (!todoDrag) return;
        var state = todoDrag;
        todoDrag = null;
        document.removeEventListener('touchmove', onTodoDragMove,
            { passive: false, capture: true });
        document.removeEventListener('touchend', onTodoDragEnd, { capture: true });
        document.removeEventListener('touchcancel', onTodoDragCancel, { capture: true });
        document.body.classList.remove('todo-reordering');

        var row = state.row;
        row.classList.remove('todo-item-dragging');
        row.style.position = '';
        row.style.left = '';
        row.style.top = '';
        row.style.width = '';
        row.style.zIndex = '';
        row.style.pointerEvents = '';

        var placeholder = state.placeholder;
        if (cancelled) {
            if (placeholder.parentNode) placeholder.parentNode.removeChild(placeholder);
            suppressTodoClicksUntil = Date.now() + 350;
            return;
        }
        list.insertBefore(row, placeholder);
        if (placeholder.parentNode) placeholder.parentNode.removeChild(placeholder);

        var newRows = Array.prototype.slice.call(list.children).filter(function (node) {
            return node._todoEntry && node._todoGroup === state.groupKey;
        });
        var newEntries = newRows.map(function (node) { return node._todoEntry; });
        var same = newEntries.length === state.originalEntries.length;
        if (same) {
            for (var i = 0; i < newEntries.length; i++) {
                if (newEntries[i] !== state.originalEntries[i]) {
                    same = false;
                    break;
                }
            }
        }
        suppressTodoClicksUntil = Date.now() + 350;
        if (same) return;

        var nextLines = lines.slice();
        for (var j = 0; j < state.slotEntries.length && j < newEntries.length; j++) {
            nextLines[state.slotEntries[j].line] = newEntries[j].raw;
        }
        lines = nextLines;
        sendChange();
    }

    function onTodoListTouchStart(event) {
        if (!editable || todoDrag || event.touches.length !== 1) return;
        var target = event.target;
        var row = target && target.closest ? target.closest('.todo-item') : null;
        if (!row || !row._todoEntry) return;
        if (target.closest('button, input, .todo-chip, .todo-row-edit, .todo-clickable')) {
            return;
        }
        cancelTodoPress();
        var touch = event.touches[0];
        var press = {
            row: row,
            touchId: touch.identifier,
            startX: touch.clientX,
            startY: touch.clientY,
            lastX: touch.clientX,
            lastY: touch.clientY,
            timer: null
        };
        todoPress = press;
        press.timer = window.setTimeout(function () {
            if (todoPress !== press) return;
            todoPress = null;
            startTodoDrag(press.row, touch, press.lastX, press.lastY);
        }, 420);
    }

    function onTodoListTouchMove(event) {
        if (!todoPress || todoDrag || event.touches.length !== 1) return;
        var touch = findTodoTouch(event.touches, todoPress.touchId);
        if (!touch) return;
        todoPress.lastX = touch.clientX;
        todoPress.lastY = touch.clientY;
        var dx = Math.abs(touch.clientX - todoPress.startX);
        var dy = Math.abs(touch.clientY - todoPress.startY);
        if (dx > 8 || dy > 8) cancelTodoPress();
    }

    function onTodoListTouchEnd() {
        if (!todoDrag) cancelTodoPress();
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
    if (editable) {
        list.addEventListener('touchstart', onTodoListTouchStart, { passive: true });
        list.addEventListener('touchmove', onTodoListTouchMove, { passive: true });
        list.addEventListener('touchend', onTodoListTouchEnd);
        list.addEventListener('touchcancel', onTodoListTouchEnd);
        list.addEventListener('click', function (event) {
            if (Date.now() < suppressTodoClicksUntil) {
                event.preventDefault();
                event.stopPropagation();
            }
        }, true);
        list.addEventListener('contextmenu', function (event) {
            event.preventDefault();
        });
    }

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

    window.todoSetFilter = function (value) {
        var next = String(value || 'open');
        if (['open', 'all', 'today', 'done'].indexOf(next) < 0) next = 'open';
        state.filter = next;
        render();
        return state.filter;
    };

    window.todoSetSort = function (value) {
        var next = String(value || 'file');
        if (['file', 'priority', 'due', 'newest', 'oldest', 'alpha'].indexOf(next) < 0) {
            next = 'file';
        }
        state.sort = next;
        render();
        return state.sort;
    };

    window.todoSetSearch = function (value) {
        state.query = String(value == null ? '' : value).trim().toLowerCase();
        render();
        return state.query;
    };

    window.todoOpenComposer = function () {
        openTodoComposer(null);
    };

    window.todoCardMenuAction = function (line, action, value) {
        if (!editable) return;
        var entry = null;
        for (var i = 0; i < entries.length; i++) {
            if (entries[i].line === line) {
                entry = entries[i];
                break;
            }
        }
        if (!entry) return;
        if (action === 'edit') {
            openTodoComposer(entry);
        } else if (action === 'toggle') {
            toggleCompleted(entry, findRowForEntry(entry));
        } else if (action === 'delete') {
            deleteTask(line);
        } else if (action === 'due') {
            var task = parseTask(lines[line]);
            if (!task) return;
            setMetaValue(task, 'due', value || '');
            lines[line] = serializeTask(task);
            sendChange();
        }
    };

    root.appendChild(summaryNode);
    root.appendChild(list);
    root.appendChild(empty);
    root.appendChild(pillWrap);
    render();

    window.todoApplySource = function (nextSource) {
        if (typeof nextSource !== 'string') return false;
        source = nextSource;
        var sourceNode = document.getElementById('todo-source');
        if (sourceNode) sourceNode.value = source;
        lines = source.split('\n');
        rebuildEntries();
        closeTodoComposer('source-reload');
        closeAllPages();
        root.classList.remove('todo-busy');
        render();
        return true;
    };
})();
