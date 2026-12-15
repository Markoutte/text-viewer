(function () {
    'use strict';

    var ISO_DATE = /^\d{4}-\d{2}-\d{2}$/;
    var DATE_KEYS = {
        due: 1, start: 1, end: 1, scheduled: 1, defer: 1, remind: 1, created: 1, t: 1
    };

    var root = document.getElementById('todo');
    var editable = root.getAttribute('data-editable') === 'true';
    var source = document.getElementById('todo-source').value;
    var lines = source.split('\n');
    var entries = [];
    var state = { filter: 'open', sort: 'file', query: '', editingLine: null, editingRaw: '' };

    function today() {
        var now = new Date();
        function pad(value) {
            return (value < 10 ? '0' : '') + value;
        }
        return now.getFullYear() + '-' + pad(now.getMonth() + 1) + '-' + pad(now.getDate());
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

    function dateChip(label, value) {
        var chip = el('span', 'todo-chip todo-date-chip');
        chip.appendChild(el('span', 'todo-date-label', label));
        chip.appendChild(el('span', 'todo-date-value', value));
        return chip;
    }

    function tagChip(token) {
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

    function toggleCompleted(entry) {
        if (!editable) return;
        var raw = String(lines[entry.line] || '').replace(/\r$/, '');
        var task = parseTask(raw);
        if (!task) return;
        if (task.completed) {
            var rest = raw.trim().replace(/^x(?:\s|$)/, '').trim();
            rest = rest.replace(/^\d{4}-\d{2}-\d{2}(?=\s|$)\s*/, '');
            if (!/^\([A-Z]\)(?=\s|$)/.test(rest)) {
                var pri = rest.match(/(?:^|\s)pri:([A-Z])(?=\s|$)/);
                if (pri) {
                    rest = (rest.slice(0, pri.index) + rest.slice(pri.index + pri[0].length)).trim();
                    rest = '(' + pri[1] + ') ' + rest;
                }
            }
            lines[entry.line] = rest;
        } else {
            lines[entry.line] = 'x ' + today() + ' ' + raw.trim();
        }
        sendChange();
    }

    function startEdit(entry) {
        if (!editable) return;
        state.editingLine = entry.line;
        state.editingRaw = entry.raw;
        render();
        window.setTimeout(function () {
            var input = list.querySelector('.todo-edit-input');
            if (input) {
                input.focus();
                input.setSelectionRange(input.value.length, input.value.length);
            }
        }, 0);
    }

    function cancelEdit() {
        state.editingLine = null;
        state.editingRaw = '';
        render();
    }

    function saveEdit(entry) {
        var value = String(state.editingRaw == null ? '' : state.editingRaw)
            .replace(/\r$/, '');
        if (!value.trim()) {
            lines.splice(entry.line, 1);
        } else {
            lines[entry.line] = value;
        }
        state.editingLine = null;
        state.editingRaw = '';
        sendChange();
    }

    function renderEditRow(entry) {
        var row = el('li', 'todo-item todo-item-editing');
        var input = el('input', 'todo-edit-input');
        input.type = 'text';
        input.value = state.editingRaw;
        input.addEventListener('input', function () {
            state.editingRaw = input.value;
        });
        input.addEventListener('keydown', function (event) {
            if (event.key === 'Enter' || event.keyCode === 13) {
                event.preventDefault();
                state.editingRaw = input.value;
                saveEdit(entry);
            } else if (event.key === 'Escape' || event.keyCode === 27) {
                event.preventDefault();
                cancelEdit();
            }
        });
        var saveBtn = el('button', 'todo-edit-action todo-edit-save', 'Save');
        saveBtn.type = 'button';
        saveBtn.addEventListener('click', function () {
            state.editingRaw = input.value;
            saveEdit(entry);
        });
        var cancelBtn = el('button', 'todo-edit-action', 'Cancel');
        cancelBtn.type = 'button';
        cancelBtn.addEventListener('click', cancelEdit);
        row.appendChild(input);
        row.appendChild(saveBtn);
        row.appendChild(cancelBtn);
        return row;
    }

    function renderRow(entry) {
        if (state.editingLine === entry.line) {
            return renderEditRow(entry);
        }
        var task = entry.task;
        var row = el('li', 'todo-item' + (task.completed ? ' todo-done' : ''));

        var check = el(editable ? 'button' : 'span',
            'todo-check' + (task.completed ? ' checked' : ''),
            task.completed ? '✓' : '');
        if (editable) {
            check.type = 'button';
            check.title = task.completed ? 'Mark as open' : 'Mark as done';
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
        main.appendChild(el('span', 'todo-text', task.text || '(no description)'));
        if (editable) {
            main.title = 'Tap to edit';
            main.addEventListener('click', function () {
                startEdit(entry);
            });
        }
        body.appendChild(main);

        var chips = el('div', 'todo-chips');
        if (task.completionDate) chips.appendChild(dateChip('Done', task.completionDate));
        if (task.creationDate) chips.appendChild(dateChip('Created', task.creationDate));
        task.meta.forEach(function (token) {
            chips.appendChild(tagChip(token));
        });
        if (chips.childNodes.length) body.appendChild(chips);

        row.appendChild(body);
        if (editable) {
            var editBtn = el('button', 'todo-row-edit', 'Edit');
            editBtn.type = 'button';
            editBtn.title = 'Edit task';
            editBtn.addEventListener('click', function (event) {
                event.stopPropagation();
                startEdit(entry);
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
        var parts = [open + ' open', done + ' done'];
        if (dueToday) parts.push(dueToday + ' due today');
        if (overdue) parts.push(overdue + ' overdue');
        return parts.join(' · ');
    }

    var summaryNode = el('p', 'todo-summary');
    var list = el('ul', 'todo-list');
    var empty = el('p', 'todo-empty', 'No tasks match.');

    function render() {
        summaryNode.textContent = entries.length ? summary() : 'No tasks.';
        list.textContent = '';
        var visible = sortEntries(entries.filter(matches), state.sort);
        visible.forEach(function (entry) {
            list.appendChild(renderRow(entry));
        });
        if (!visible.length && state.editingLine != null) {
            entries.forEach(function (entry) {
                if (entry.line === state.editingLine) {
                    list.appendChild(renderRow(entry));
                }
            });
        }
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
        ['open', 'Open'], ['all', 'All'], ['today', 'Due today'], ['done', 'Done']
    ], state.filter, function (value) {
        state.filter = value;
    }));
    toolbar.appendChild(select([
        ['file', 'File order'], ['priority', 'Priority'], ['due', 'Due date'],
        ['newest', 'Newest'], ['oldest', 'Oldest'], ['alpha', 'A → Z']
    ], state.sort, function (value) {
        state.sort = value;
    }));
    var search = el('input', 'todo-search');
    search.type = 'search';
    search.placeholder = 'Search tasks';
    search.addEventListener('input', function () {
        state.query = search.value.trim().toLowerCase();
        render();
    });
    toolbar.appendChild(search);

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
        state.editingLine = null;
        state.editingRaw = '';
        root.classList.remove('todo-busy');
        render();
        return true;
    };
})();
