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
    var state = { filter: 'open', sort: 'file', query: '' };

    var overlay = null;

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

    function textInput(value, placeholder, type) {
        var input = el('input', 'todo-field-input');
        input.type = type || 'text';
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

    function parseTagInput(value, prefix) {
        return uniqueTokens(String(value || '').split(/\s+/).filter(Boolean).map(function (token) {
            var body = token.replace(/^[+@]+/, '').trim();
            return body ? prefix + body : '';
        }).filter(Boolean));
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

    function dateChip(label, value, entry, dateKind) {
        var chip = el('span',
            'todo-chip todo-date-chip' + (editable ? ' todo-clickable' : ''));
        chip.appendChild(el('span', 'todo-date-label', label));
        chip.appendChild(el('span', 'todo-date-value', value));
        if (editable) {
            chip.title = 'Change date';
            chip.setAttribute('role', 'button');
            chip.addEventListener('click', function (event) {
                event.stopPropagation();
                openDateDialog(entry, dateKind, null);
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
                chip.title = kind === 'project' ? 'Change project' : 'Change context';
                chip.setAttribute('role', 'button');
                chip.addEventListener('click', function (event) {
                    event.stopPropagation();
                    openTagPicker(entry, token, kind === 'project' ? '+' : '@');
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
                chip.title = 'Change date';
                chip.setAttribute('role', 'button');
                chip.addEventListener('click', function (event) {
                    event.stopPropagation();
                    openDateDialog(entry, 'meta', token);
                });
            } else {
                chip.title = 'Edit tag';
                chip.setAttribute('role', 'button');
                chip.addEventListener('click', function (event) {
                    event.stopPropagation();
                    openMetaTagDialog(entry, token);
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

    function ensureOverlay() {
        if (overlay) return overlay;
        overlay = el('div', 'todo-overlay');
        overlay.hidden = true;
        overlay.addEventListener('click', function (event) {
            if (event.target === overlay) closeDialog();
        });
        document.body.appendChild(overlay);
        return overlay;
    }

    function openDialog(build) {
        var host = ensureOverlay();
        host.textContent = '';
        var card = el('div', 'todo-modal');
        host.appendChild(card);
        host.hidden = false;
        document.body.classList.add('todo-dialog-open');
        build(card);
    }

    function closeDialog() {
        if (!overlay) return;
        overlay.hidden = true;
        overlay.textContent = '';
        document.body.classList.remove('todo-dialog-open');
    }

    document.addEventListener('keydown', function (event) {
        if (event.key === 'Escape' && overlay && !overlay.hidden) {
            event.preventDefault();
            closeDialog();
        }
    });

    function markInvalid(input) {
        input.classList.add('todo-invalid');
        input.focus();
    }

    function openTaskDialog(entry, isNew) {
        if (!editable) return;
        var lineIndex = isNew ? -1 : entry.line;
        var task = isNew ? {
            completed: false,
            completionDate: null,
            priority: null,
            creationDate: today(),
            text: '',
            meta: []
        } : parseTask(lines[lineIndex]);
        if (!task) return;

        openDialog(function (card) {
            card.appendChild(el('h3', 'todo-modal-title', isNew ? 'New task' : 'Edit task'));

            var textFieldInput = textInput(task.text || '', 'Task description');
            card.appendChild(field('Task', textFieldInput));
            textFieldInput.addEventListener('input', function () {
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
            var none = el('option', null, 'None');
            none.value = '';
            prioritySelect.appendChild(none);
            for (var code = 65; code <= 90; code++) {
                var letter = String.fromCharCode(code);
                var opt = el('option', null, letter);
                opt.value = letter;
                prioritySelect.appendChild(opt);
            }
            prioritySelect.value = task.priority || '';
            row.appendChild(field('Priority', prioritySelect));

            var doneLabel = el('label', 'todo-checkbox-field');
            var doneInput = el('input');
            doneInput.type = 'checkbox';
            doneInput.checked = !!task.completed;
            doneLabel.appendChild(doneInput);
            doneLabel.appendChild(el('span', null, 'Completed'));
            row.appendChild(doneLabel);
            card.appendChild(row);

            var projectsInput = textInput(
                task.meta.filter(isProjectToken).join(' '), '+work +home');
            card.appendChild(field('Projects', projectsInput));

            var contextsInput = textInput(
                task.meta.filter(isContextToken).join(' '), '@phone @errands');
            card.appendChild(field('Contexts', contextsInput));

            var dueInput = textInput(metaValue(task, 'due'), null, 'date');
            if (!ISO_DATE.test(dueInput.value)) dueInput.value = '';
            card.appendChild(field('Due date', dueInput));

            var actions = el('div', 'todo-modal-actions');
            if (!isNew) {
                actions.appendChild(button('Delete', 'danger', function () {
                    deleteTask(lineIndex);
                }));
                var nav = el('div', 'todo-modal-nav');
                var up = button('↑ Move up', '', function () {
                    moveTask(lineIndex, -1);
                });
                up.disabled = adjacentTaskLine(lineIndex, -1) < 0;
                var down = button('↓ Move down', '', function () {
                    moveTask(lineIndex, 1);
                });
                down.disabled = adjacentTaskLine(lineIndex, 1) < 0;
                nav.appendChild(up);
                nav.appendChild(down);
                actions.appendChild(nav);
            }
            actions.appendChild(spacer());
            actions.appendChild(button('Cancel', '', closeDialog));

            function save() {
                var text = textFieldInput.value.trim();
                if (!text) {
                    markInvalid(textFieldInput);
                    return;
                }
                var wasCompleted = !!task.completed;
                task.text = text;
                task.priority = prioritySelect.value || null;
                task.completed = doneInput.checked;
                if (task.completed && !wasCompleted) {
                    task.completionDate = today();
                } else if (!task.completed) {
                    task.completionDate = null;
                }
                var otherMeta = task.meta.filter(function (token) {
                    return !isProjectToken(token) && !isContextToken(token)
                        && !/^due:/i.test(token);
                });
                var meta = parseTagInput(projectsInput.value, '+')
                    .concat(parseTagInput(contextsInput.value, '@'));
                if (dueInput.value && ISO_DATE.test(dueInput.value)) {
                    meta.push('due:' + dueInput.value);
                }
                task.meta = uniqueTokens(meta.concat(otherMeta));
                var serialized = serializeTask(task);
                if (isNew) insertNewTaskLine(serialized);
                else lines[lineIndex] = serialized;
                closeDialog();
                sendChange();
            }

            var saveButton = button(isNew ? 'Add' : 'Save', 'primary', save);
            actions.appendChild(saveButton);
            card.appendChild(actions);

            window.setTimeout(function () {
                textFieldInput.focus();
                textFieldInput.setSelectionRange(
                    textFieldInput.value.length, textFieldInput.value.length);
            }, 0);
        });
    }

    function deleteTask(lineIndex) {
        if (lineIndex < 0 || lineIndex >= lines.length) return;
        lines.splice(lineIndex, 1);
        closeDialog();
        sendChange();
    }

    function moveTask(lineIndex, direction) {
        var target = adjacentTaskLine(lineIndex, direction);
        if (target < 0) return;
        var temp = lines[lineIndex];
        lines[lineIndex] = lines[target];
        lines[target] = temp;
        closeDialog();
        sendChange();
    }

    function updateTaskToken(lineIndex, oldToken, newToken) {
        if (lineIndex < 0 || lineIndex >= lines.length) return;
        lines[lineIndex] = replaceRawToken(lines[lineIndex], oldToken, newToken);
        closeDialog();
        sendChange();
    }

    function openTagPicker(entry, token, prefix) {
        if (!editable) return;
        var options = collectTags(prefix).filter(function (option) {
            return option !== token;
        });
        openDialog(function (card) {
            card.appendChild(el('h3', 'todo-modal-title',
                prefix === '+' ? 'Change project' : 'Change context'));
            card.appendChild(el('p', 'todo-modal-current', 'Current: ' + token));

            var list = el('div', 'todo-picker-list');
            if (!options.length) {
                list.appendChild(el('p', 'todo-modal-hint',
                    prefix === '+' ? 'No other projects yet.' : 'No other contexts yet.'));
            }
            options.forEach(function (option) {
                var item = button(option, 'todo-picker-item', function () {
                    updateTaskToken(entry.line, token, option);
                });
                list.appendChild(item);
            });
            card.appendChild(list);

            var newInput = textInput('',
                prefix === '+' ? '+newproject' : '@newcontext');
            card.appendChild(field(prefix === '+' ? 'New project' : 'New context', newInput));
            newInput.addEventListener('input', function () {
                newInput.classList.remove('todo-invalid');
            });

            var actions = el('div', 'todo-modal-actions');
            actions.appendChild(button('Remove', 'danger', function () {
                updateTaskToken(entry.line, token, '');
            }));
            actions.appendChild(spacer());
            actions.appendChild(button('Cancel', '', closeDialog));
            var changeButton = button('Change', 'primary', function () {
                var body = newInput.value.trim().replace(/^[+@]+/, '');
                if (!body) {
                    markInvalid(newInput);
                    return;
                }
                updateTaskToken(entry.line, token, prefix + body);
            });
            newInput.addEventListener('keydown', function (event) {
                if (event.key === 'Enter') {
                    event.preventDefault();
                    changeButton.click();
                }
            });
            actions.appendChild(changeButton);
            card.appendChild(actions);
            window.setTimeout(function () {
                newInput.focus();
            }, 0);
        });
    }

    function openDateDialog(entry, kind, token) {
        if (!editable) return;
        var task = parseTask(lines[entry.line]);
        if (!task) return;
        var initial = '';
        var title = 'Date';
        if (kind === 'creation') {
            initial = task.creationDate || '';
            title = 'Created date';
        } else if (kind === 'completion') {
            initial = task.completionDate || '';
            title = 'Completed date';
        } else {
            var kv = metaKeyValue(token);
            initial = kv ? kv.value : '';
            var keyName = kv ? kv.key : 'due';
            title = keyName.charAt(0).toUpperCase() + keyName.slice(1) + ' date';
        }
        openDialog(function (card) {
            card.appendChild(el('h3', 'todo-modal-title', title));
            var dateInput = textInput(ISO_DATE.test(initial) ? initial : '', null, 'date');
            card.appendChild(field('Choose date', dateInput));

            function apply(value) {
                var next = value && ISO_DATE.test(value) ? value : '';
                if (kind === 'creation') {
                    task.creationDate = next || null;
                    lines[entry.line] = serializeTask(task);
                } else if (kind === 'completion') {
                    task.completionDate = next || null;
                    lines[entry.line] = serializeTask(task);
                } else {
                    var kv = metaKeyValue(token);
                    var key = kv ? kv.key : 'due';
                    lines[entry.line] = replaceRawToken(
                        lines[entry.line], token, next ? key + ':' + next : '');
                }
                closeDialog();
                sendChange();
            }

            var actions = el('div', 'todo-modal-actions');
            if (initial) {
                actions.appendChild(button('Clear', 'danger', function () {
                    apply('');
                }));
            }
            actions.appendChild(spacer());
            actions.appendChild(button('Cancel', '', closeDialog));
            var applyButton = button('Apply', 'primary', function () {
                apply(dateInput.value);
            });
            dateInput.addEventListener('keydown', function (event) {
                if (event.key === 'Enter') {
                    event.preventDefault();
                    applyButton.click();
                }
            });
            actions.appendChild(applyButton);
            card.appendChild(actions);
            window.setTimeout(function () {
                dateInput.focus();
            }, 0);
        });
    }

    function openMetaTagDialog(entry, token) {
        if (!editable) return;
        var kv = metaKeyValue(token);
        if (!kv) return;
        openDialog(function (card) {
            card.appendChild(el('h3', 'todo-modal-title', 'Edit tag'));
            var keyInput = textInput(kv.key, 'key');
            var valueInput = textInput(kv.value, 'value');
            card.appendChild(field('Name', keyInput));
            card.appendChild(field('Value', valueInput));

            function clearInvalid() {
                keyInput.classList.remove('todo-invalid');
                valueInput.classList.remove('todo-invalid');
            }
            keyInput.addEventListener('input', clearInvalid);
            valueInput.addEventListener('input', clearInvalid);

            var actions = el('div', 'todo-modal-actions');
            actions.appendChild(button('Remove', 'danger', function () {
                updateTaskToken(entry.line, token, '');
            }));
            actions.appendChild(spacer());
            actions.appendChild(button('Cancel', '', closeDialog));
            var saveButton = button('Save', 'primary', function () {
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
                updateTaskToken(entry.line, token, key + ':' + value);
            });
            actions.appendChild(saveButton);
            card.appendChild(actions);
            window.setTimeout(function () {
                keyInput.focus();
            }, 0);
        });
    }

    function renderRow(entry) {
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
            main.title = 'Edit task';
            main.addEventListener('click', function () {
                openTaskDialog(entry, false);
            });
        }
        body.appendChild(main);

        var chips = el('div', 'todo-chips');
        if (task.completionDate) {
            chips.appendChild(dateChip('Done', task.completionDate, entry, 'completion'));
        }
        if (task.creationDate) {
            chips.appendChild(dateChip('Created', task.creationDate, entry, 'creation'));
        }
        task.meta.forEach(function (token) {
            chips.appendChild(tagChip(token, entry));
        });
        if (chips.childNodes.length) body.appendChild(chips);

        row.appendChild(body);
        if (editable) {
            var editBtn = el('button', 'todo-row-edit', 'Edit');
            editBtn.type = 'button';
            editBtn.title = 'Edit task';
            editBtn.addEventListener('click', function (event) {
                event.stopPropagation();
                openTaskDialog(entry, false);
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
    if (editable) {
        toolbar.appendChild(button('+ Add task', 'primary todo-add-button', function () {
            openTaskDialog(null, true);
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
        closeDialog();
        root.classList.remove('todo-busy');
        render();
        return true;
    };
})();
