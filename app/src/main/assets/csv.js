(function () {
    'use strict';

    var trText = window.appT || function (text, params) {
        var value = String(text);
        if (params) {
            for (var i = 0; i < params.length; i++) {
                value = value.split('{' + i + '}').join(String(params[i]));
            }
        }
        return value;
    };

    var root = document.getElementById('csv-root');
    var source = document.getElementById('csv-source').value;
    var tsvPreferred = root.getAttribute('data-tsv') === 'true';
    var NUMERIC_RE = /^[+-]?(?:\d+\.?\d*|\.\d+)$/;
    var CSV_MAX_ROWS = 2000;
    var CSV_MAX_COLS = 200;
    var CHART_COLORS = ['#3584e4', '#2ec27e', '#e5a50a', '#9141ac',
        '#e01b24', '#26a269', '#c64600', '#1c71d8'];
    var SVG_NS = 'http://www.w3.org/2000/svg';

    var settings = {
        delimiter: 'auto',
        quote: '"',
        header: true,
        trim: false,
        skipEmpty: true,
        rowNumbers: false,
        wrap: true
    };
    var customDelimiter = ',';
    var sort = null;
    var selectedColumns = [];
    var filters = {};
    var filtersVisible = false;
    var settingsVisible = false;
    var chartOpen = false;
    var chartX = 'row';
    var cache = null;

    function el(tag, className, text) {
        var node = document.createElement(tag);
        if (className) node.className = className;
        if (text != null) node.textContent = text;
        return node;
    }

    function svgEl(tag, attrs) {
        var node = document.createElementNS(SVG_NS, tag);
        if (attrs) {
            Object.keys(attrs).forEach(function (key) {
                node.setAttribute(key, String(attrs[key]));
            });
        }
        return node;
    }

    function svgText(parent, x, y, text, className, anchor) {
        var node = svgEl('text', {
            x: x, y: y, 'class': className || 'chart-label',
            'text-anchor': anchor || 'start'
        });
        node.textContent = text;
        parent.appendChild(node);
        return node;
    }

    function formatCount(value) {
        try {
            return Number(value).toLocaleString('en-US');
        } catch (e) {
            return String(value);
        }
    }

    function parseDelimited(text, options) {
        var delimiter = options.delimiter || ',';
        var quote = options.quote || '';
        var trim = !!options.trim;
        var skipEmpty = !!options.skipEmpty;
        var src = text.charCodeAt(0) === 0xfeff ? text.slice(1) : text;
        var rows = [];
        var row = [];
        var field = '';
        var fieldStarted = false;
        var inQuotes = false;
        var i = 0;

        function endField() {
            var value = field;
            if (trim) value = value.trim();
            row.push(value);
            field = '';
            fieldStarted = false;
        }

        function endRow() {
            if (!(skipEmpty && row.length === 1 && row[0].trim() === '')) {
                rows.push(row);
            }
            row = [];
        }

        while (i < src.length) {
            var ch = src[i];
            if (inQuotes) {
                if (quote && ch === quote) {
                    if (src[i + 1] === quote) {
                        field += quote;
                        i += 2;
                        continue;
                    }
                    inQuotes = false;
                    i++;
                    continue;
                }
                field += ch;
                i++;
                continue;
            }
            var atFieldStart = trim ? field.trim() === '' : field === '';
            if (quote && ch === quote && atFieldStart) {
                if (trim) field = '';
                inQuotes = true;
                fieldStarted = true;
                i++;
                continue;
            }
            if (delimiter && src.indexOf(delimiter, i) === i) {
                endField();
                i += delimiter.length;
                continue;
            }
            if (ch === '\r' || ch === '\n') {
                if (ch === '\r' && src[i + 1] === '\n') i++;
                endField();
                endRow();
                i++;
                continue;
            }
            field += ch;
            fieldStarted = true;
            i++;
        }
        if (field !== '' || fieldStarted || row.length > 0) {
            endField();
            endRow();
        }
        return rows;
    }

    function detectDelimiter(text, quote, preferred) {
        var sampleLines = text.split(/\r?\n/).filter(function (line) {
            return line.trim() !== '';
        }).slice(0, 40);
        if (!sampleLines.length) return preferred;
        var sample = sampleLines.join('\n');
        var best = preferred;
        var bestScore = -1;
        ['\t', ',', ';', '|'].forEach(function (delimiter) {
            var rows = parseDelimited(sample, {
                delimiter: delimiter, quote: quote, trim: false, skipEmpty: true
            });
            if (!rows.length) return;
            var counts = rows.map(function (row) { return row.length; })
                .filter(function (count) { return count > 1; });
            if (!counts.length) return;
            var frequency = {};
            counts.forEach(function (count) {
                frequency[count] = (frequency[count] || 0) + 1;
            });
            var modal = 0;
            var modalCount = 0;
            Object.keys(frequency).forEach(function (key) {
                if (frequency[key] > modalCount) {
                    modal = Number(key);
                    modalCount = frequency[key];
                }
            });
            if (modal < 2) return;
            var consistency = modalCount / rows.length;
            var score = consistency * 100 + Math.min(modal, 25)
                + (delimiter === preferred ? 0.5 : 0);
            if (score > bestScore) {
                bestScore = score;
                best = delimiter;
            }
        });
        return best;
    }

    function effectiveDelimiterOption() {
        if (settings.delimiter === 'custom') return customDelimiter || ',';
        return settings.delimiter;
    }

    function resolveDelimiter(text) {
        var option = effectiveDelimiterOption();
        if (option !== 'auto') return option || ',';
        return detectDelimiter(text, settings.quote, tsvPreferred ? '\t' : ',');
    }

    function delimiterName(delimiter) {
        if (!delimiter) return trText('comma');
        if (delimiter === '\t') return trText('tab');
        if (delimiter === ',') return trText('comma');
        if (delimiter === ';') return trText('semicolon');
        if (delimiter === '|') return trText('pipe');
        return trText('custom "{0}"', [delimiter]);
    }

    function columnName(index) {
        var value = index + 1;
        var name = '';
        while (value > 0) {
            value--;
            name = String.fromCharCode(65 + (value % 26)) + name;
            value = Math.floor(value / 26);
        }
        return name;
    }

    function computeData(text) {
        var delimiter = resolveDelimiter(text);
        var rows = parseDelimited(text, {
            delimiter: delimiter,
            quote: settings.quote,
            trim: settings.trim,
            skipEmpty: settings.skipEmpty
        });
        var cols = rows.reduce(function (max, row) {
            return Math.max(max, row.length);
        }, 0);
        var header = settings.header && rows.length ? rows[0] : null;
        var dataRows = header ? rows.slice(1) : rows;
        var ragged = rows.reduce(function (count, row) {
            return count + (row.length !== cols ? 1 : 0);
        }, 0);
        return {
            delimiter: delimiter,
            rows: rows,
            header: header,
            dataRows: dataRows,
            cols: cols,
            ragged: ragged
        };
    }

    function getData() {
        if (!cache) cache = computeData(source);
        return cache;
    }

    function invalidate() {
        cache = null;
    }

    function cellText(entry, column) {
        var value = entry.cells[column];
        return value === undefined || value === null ? '' : String(value);
    }

    function columnLabel(data, column) {
        var header = data.header ? data.header[column] : '';
        return header !== undefined && header !== null && String(header).trim() !== ''
            ? String(header) : columnName(column);
    }

    function parseNumber(value) {
        var text = String(value == null ? '' : value).trim();
        if (!NUMERIC_RE.test(text)) return null;
        var number = Number(text);
        return isFinite(number) ? number : null;
    }

    function columnIsNumeric(entries, column) {
        var seen = 0;
        for (var i = 0; i < entries.length; i++) {
            var text = cellText(entries[i], column).trim();
            if (text === '') continue;
            seen++;
            if (!NUMERIC_RE.test(text)) return false;
        }
        return seen > 0;
    }

    function analyzeColumn(entries, column) {
        var values = [];
        entries.forEach(function (entry) {
            var text = cellText(entry, column).trim();
            if (text === '') return;
            values.push({
                text: text,
                value: parseNumber(text),
                sourceIndex: entry.sourceIndex
            });
        });
        if (values.length < 2) return null;
        var numericValues = values.filter(function (item) {
            return item.value !== null;
        });
        if (numericValues.length / values.length >= 0.8) {
            return {
                type: 'numeric',
                label: columnLabel(getData(), column),
                values: numericValues,
                total: values.length,
                skipped: values.length - numericValues.length,
                blanks: entries.length - values.length
            };
        }
        var counts = {};
        values.forEach(function (item) {
            counts[item.text] = (counts[item.text] || 0) + 1;
        });
        var keys = Object.keys(counts);
        if (keys.length < 2 || keys.length >= values.length) return null;
        var items = keys.map(function (key) {
            return { label: key, count: counts[key] };
        }).sort(function (a, b) {
            return b.count - a.count || a.label.localeCompare(b.label);
        });
        var grouped = 0;
        if (items.length > 12) {
            var rest = items.slice(10);
            grouped = rest.length;
            items = items.slice(0, 10);
            items.push({
                label: trText('Other'),
                count: rest.reduce(function (sum, item) { return sum + item.count; }, 0),
                other: true
            });
        }
        return {
            type: 'categorical',
            label: columnLabel(getData(), column),
            items: items,
            total: values.length,
            categories: keys.length,
            grouped: grouped,
            blanks: entries.length - values.length
        };
    }

    function activeFilterCount() {
        return Object.keys(filters).filter(function (key) {
            return String(filters[key] || '').trim() !== '';
        }).length;
    }

    function matchFilter(text, query) {
        var raw = String(query == null ? '' : query).trim();
        if (!raw) return true;
        var lower = text.toLowerCase();
        if (raw.length > 2 && raw.charAt(0) === '/' && raw.charAt(raw.length - 1) === '/') {
            try {
                return new RegExp(raw.slice(1, -1), 'i').test(text);
            } catch (e) {
                return false;
            }
        }
        var match = raw.match(/^(>=|<=|!=|=|>|<)\s*(.*)$/);
        if (match) {
            var op = match[1];
            var operand = match[2];
            var number = parseNumber(text);
            var target = parseNumber(operand);
            if (number !== null && target !== null) {
                if (op === '>') return number > target;
                if (op === '>=') return number >= target;
                if (op === '<') return number < target;
                if (op === '<=') return number <= target;
                if (op === '=') return number === target;
                return number !== target;
            }
            if (op === '=') return lower === operand.trim().toLowerCase();
            if (op === '!=') return lower !== operand.trim().toLowerCase();
            return false;
        }
        return lower.indexOf(raw.toLowerCase()) !== -1;
    }

    function filteredEntries(data) {
        var entries = data.dataRows.map(function (cells, sourceIndex) {
            return { cells: cells, sourceIndex: sourceIndex };
        });
        var keys = Object.keys(filters).filter(function (key) {
            return String(filters[key] || '').trim() !== '';
        });
        if (!keys.length) return entries;
        return entries.filter(function (entry) {
            for (var i = 0; i < keys.length; i++) {
                var column = Number(keys[i]);
                if (!matchFilter(cellText(entry, column).trim(), filters[keys[i]])) {
                    return false;
                }
            }
            return true;
        });
    }

    function sortEntries(entries, data) {
        var rows = entries.slice();
        if (!sort) return rows;
        var numeric = columnIsNumeric(entries, sort.column);
        var column = sort.column;
        var direction = sort.direction;
        rows.sort(function (a, b) {
            var av = cellText(a, column).trim();
            var bv = cellText(b, column).trim();
            var aEmpty = av === '';
            var bEmpty = bv === '';
            if (aEmpty || bEmpty) {
                if (aEmpty && bEmpty) return a.sourceIndex - b.sourceIndex;
                return aEmpty ? 1 : -1;
            }
            var comparison;
            if (numeric) {
                comparison = Number(av) - Number(bv);
            } else {
                comparison = av.localeCompare(bv, undefined, {
                    numeric: true, sensitivity: 'base'
                });
            }
            if (comparison === 0) comparison = a.sourceIndex - b.sourceIndex;
            return comparison * direction;
        });
        return rows;
    }

    function chartNumber(value) {
        if (!isFinite(value)) return '';
        var rounded = Math.round(value * 100) / 100;
        return Math.abs(rounded) >= 1000
            ? rounded.toLocaleString('en-US', { maximumFractionDigits: 1 })
            : String(rounded);
    }

    function chartExact(value) {
        if (!isFinite(value)) return '';
        return Number.isInteger(value)
            ? value.toLocaleString('en-US') : String(value);
    }

    function truncateLabel(value, max) {
        var text = String(value);
        return text.length > max ? text.slice(0, max - 1) + '…' : text;
    }

    function numericLineChart(info) {
        var values = info.values.slice(0, 1000);
        var W = 760, H = 360, L = 60, R = 24, T = 24, B = 52;
        var plotW = W - L - R, plotH = H - T - B;
        var numbers = values.map(function (item) { return item.value; });
        var min = Math.min.apply(null, numbers);
        var max = Math.max.apply(null, numbers);
        var padding = (max - min) * 0.08;
        if (!padding) padding = Math.max(1, Math.abs(max) * 0.05 || 1);
        var yMin = min - padding;
        var yMax = max + padding;
        var xFor = function (index) {
            return values.length === 1 ? L + plotW / 2
                : L + (index / (values.length - 1)) * plotW;
        };
        var yFor = function (value) {
            return T + ((yMax - value) / (yMax - yMin)) * plotH;
        };
        var svg = svgEl('svg', { viewBox: '0 0 ' + W + ' ' + H, role: 'img' });
        var desc = svgEl('desc');
        desc.textContent = trText('Line chart of {0} numeric values.', [info.total]);
        svg.appendChild(desc);
        for (var tick = 0; tick <= 4; tick++) {
            var value = yMin + ((yMax - yMin) * tick) / 4;
            var y = yFor(value);
            svg.appendChild(svgEl('line', {
                x1: L, y1: y, x2: W - R, y2: y, 'class': 'chart-grid'
            }));
            svgText(svg, L - 8, y + 3, chartNumber(value), 'chart-label', 'end');
        }
        svg.appendChild(svgEl('line', {
            x1: L, y1: T, x2: L, y2: T + plotH, 'class': 'chart-axis'
        }));
        svg.appendChild(svgEl('line', {
            x1: L, y1: T + plotH, x2: W - R, y2: T + plotH, 'class': 'chart-axis'
        }));
        var points = values.map(function (item, index) {
            return { x: xFor(index), y: yFor(item.value), item: item };
        });
        if (points.length) {
            var line = 'M' + points.map(function (point) {
                return point.x.toFixed(1) + ',' + point.y.toFixed(1);
            }).join(' L');
            var area = 'M' + points[0].x.toFixed(1) + ',' + (T + plotH).toFixed(1)
                + ' L' + points.map(function (point) {
                    return point.x.toFixed(1) + ',' + point.y.toFixed(1);
                }).join(' L')
                + ' L' + points[points.length - 1].x.toFixed(1) + ','
                + (T + plotH).toFixed(1) + ' Z';
            svg.appendChild(svgEl('path', { d: area, 'class': 'chart-area' }));
            svg.appendChild(svgEl('path', { d: line, 'class': 'chart-line' }));
            if (points.length <= 200) {
                points.forEach(function (point) {
                    svg.appendChild(svgEl('circle', {
                        cx: point.x, cy: point.y, r: 2.6, 'class': 'chart-point'
                    }));
                });
            }
        }
        var labels = [0, values.length - 1];
        var step = Math.max(1, Math.ceil(values.length / 6));
        for (var index = step; index < values.length - 1; index += step) {
            labels.push(index);
        }
        labels.filter(function (v, i, arr) {
            return arr.indexOf(v) === i;
        }).sort(function (a, b) { return a - b; }).forEach(function (idx) {
            svgText(svg, xFor(idx), H - B + 22,
                String(values[idx].sourceIndex + 1), 'chart-label', 'middle');
        });
        return svg;
    }

    function categoricalBarChart(info) {
        var items = info.items;
        var W = 760, L = 190, R = 90, T = 16, B = 24;
        var rowHeight = 32, barHeight = 20;
        var H = Math.max(220, T + B + items.length * rowHeight);
        var plotW = W - L - R;
        var maxCount = Math.max.apply(null, items.map(function (item) {
            return item.count;
        }).concat([1]));
        var svg = svgEl('svg', { viewBox: '0 0 ' + W + ' ' + H, role: 'img' });
        var desc = svgEl('desc');
        desc.textContent = trText('Frequency chart of {0} categories.', [info.categories]);
        svg.appendChild(desc);
        svg.appendChild(svgEl('line', {
            x1: L, y1: T, x2: L, y2: H - B, 'class': 'chart-axis'
        }));
        items.forEach(function (item, index) {
            var y = T + index * rowHeight + (rowHeight - barHeight) / 2;
            var barWidth = Math.max(1, (item.count / maxCount) * plotW);
            svgText(svg, L - 10, y + barHeight * 0.72,
                truncateLabel(item.label, 28), 'chart-label-strong', 'end');
            svg.appendChild(svgEl('rect', {
                x: L, y: y, width: barWidth, height: barHeight, rx: 3,
                'class': 'chart-bar' + (item.other ? ' other' : '')
            }));
            svgText(svg, L + barWidth + 8, y + barHeight * 0.72,
                formatCount(item.count), 'chart-value');
        });
        return svg;
    }

    function chartYColumns(entries, selected, x) {
        var xColumn = x === 'row' ? null : Number(x);
        return selected.filter(function (column) {
            if (xColumn !== null && column === xColumn) return false;
            var info = analyzeColumn(entries, column);
            return info && info.type === 'numeric';
        });
    }

    function multiLineChart(entries, x, yColumns, data) {
        if (!entries.length || !yColumns.length) return null;
        var xLabels = entries.map(function (entry) {
            if (x === 'row') return String(entry.sourceIndex + 1);
            var text = cellText(entry, x).trim();
            return text || '#' + (entry.sourceIndex + 1);
        });
        var series = yColumns.map(function (column, index) {
            var points = [];
            entries.forEach(function (entry, rowIndex) {
                var value = parseNumber(cellText(entry, column));
                if (value !== null) points.push({ index: rowIndex, value: value });
            });
            return {
                column: column,
                label: columnLabel(data, column),
                color: CHART_COLORS[index % CHART_COLORS.length],
                points: points
            };
        });
        var allValues = [];
        series.forEach(function (item) {
            item.points.forEach(function (point) { allValues.push(point.value); });
        });
        if (!allValues.length) return null;
        var W = 760, H = 360, L = 64, R = 28, T = 24, B = 56;
        var plotW = W - L - R, plotH = H - T - B;
        var min = Math.min.apply(null, allValues);
        var max = Math.max.apply(null, allValues);
        var padding = (max - min) * 0.08;
        if (!padding) padding = Math.max(1, Math.abs(max) * 0.05 || 1);
        var yMin = min - padding, yMax = max + padding;
        var xFor = function (index) {
            return entries.length === 1 ? L + plotW / 2
                : L + (index / (entries.length - 1)) * plotW;
        };
        var yFor = function (value) {
            return T + ((yMax - value) / (yMax - yMin)) * plotH;
        };
        var svg = svgEl('svg', { viewBox: '0 0 ' + W + ' ' + H, role: 'img' });
        var desc = svgEl('desc');
        desc.textContent = trText('Line chart by {0}.', [x === 'row'
            ? trText('row number') : columnLabel(data, Number(x))]);
        svg.appendChild(desc);
        for (var tick = 0; tick <= 4; tick++) {
            var value = yMin + ((yMax - yMin) * tick) / 4;
            var y = yFor(value);
            svg.appendChild(svgEl('line', {
                x1: L, y1: y, x2: W - R, y2: y, 'class': 'chart-grid'
            }));
            svgText(svg, L - 8, y + 3, chartNumber(value), 'chart-label', 'end');
        }
        svg.appendChild(svgEl('line', {
            x1: L, y1: T, x2: L, y2: T + plotH, 'class': 'chart-axis'
        }));
        svg.appendChild(svgEl('line', {
            x1: L, y1: T + plotH, x2: W - R, y2: T + plotH, 'class': 'chart-axis'
        }));
        series.forEach(function (item) {
            var byIndex = {};
            item.points.forEach(function (point) { byIndex[point.index] = point; });
            var segment = [];
            var flush = function () {
                if (segment.length > 1) {
                    var path = svgEl('path', {
                        d: segment.map(function (point, idx) {
                            return (idx === 0 ? 'M' : 'L') + xFor(point.index).toFixed(1)
                                + ',' + yFor(point.value).toFixed(1);
                        }).join(' '),
                        'class': 'chart-line'
                    });
                    path.style.stroke = item.color;
                    svg.appendChild(path);
                }
                segment = [];
            };
            for (var i = 0; i < entries.length; i++) {
                if (byIndex[i]) segment.push(byIndex[i]);
                else flush();
            }
            flush();
            if (entries.length <= 200) {
                item.points.forEach(function (point) {
                    var circle = svgEl('circle', {
                        cx: xFor(point.index), cy: yFor(point.value), r: 2.6,
                        'class': 'chart-point'
                    });
                    circle.style.fill = item.color;
                    svg.appendChild(circle);
                });
            }
        });
        var labels = [0, entries.length - 1];
        var step = Math.max(1, Math.ceil(entries.length / 6));
        for (var idx = step; idx < entries.length - 1; idx += step) {
            labels.push(idx);
        }
        labels.filter(function (v, i, arr) {
            return arr.indexOf(v) === i;
        }).sort(function (a, b) { return a - b; }).forEach(function (index) {
            svgText(svg, xFor(index), H - B + 22,
                truncateLabel(xLabels[index], 20), 'chart-label', 'middle');
        });
        return svg;
    }

    var topBar = el('div', 'csv-top');
    var summaryNode = el('span', 'csv-summary');
    var filtersButton = el('button', 'csv-btn', trText('Filters'));
    filtersButton.type = 'button';
    var settingsButton = el('button', 'csv-btn', trText('Settings'));
    settingsButton.type = 'button';
    var chartButton = el('button', 'csv-btn csv-chart-btn', trText('Chart'));
    chartButton.type = 'button';
    chartButton.hidden = true;
    topBar.appendChild(summaryNode);
    topBar.appendChild(filtersButton);
    topBar.appendChild(settingsButton);
    topBar.appendChild(chartButton);

    var settingsPanel = el('div', 'csv-settings-panel');
    settingsPanel.hidden = true;

    var noticeNode = el('div', 'csv-notice');
    noticeNode.hidden = true;
    var tableWrap = el('div', 'csv-table-wrap');
    var table = el('table', 'csv-table');
    var thead = el('thead');
    var tbody = el('tbody');
    table.appendChild(thead);
    table.appendChild(tbody);
    tableWrap.appendChild(table);
    var emptyNode = el('div', 'csv-empty', trText('No rows to preview.'));
    emptyNode.hidden = true;

    var overlay = el('div', 'chart-overlay');
    overlay.hidden = true;
    var chartCard = el('div', 'chart-card');
    var chartHead = el('div', 'chart-head');
    var chartTitleWrap = el('div', 'chart-title-wrap');
    var chartTitle = el('h2', 'chart-title');
    var chartSubtitle = el('p', 'chart-subtitle');
    chartTitleWrap.appendChild(chartTitle);
    chartTitleWrap.appendChild(chartSubtitle);
    var chartClose = el('button', 'chart-close', '×');
    chartClose.type = 'button';
    chartClose.setAttribute('aria-label', trText('Close chart'));
    chartHead.appendChild(chartTitleWrap);
    chartHead.appendChild(chartClose);
    var chartControls = el('div', 'chart-controls');
    var chartXLabel = el('label', 'chart-controls-label', trText('X axis'));
    var chartXSelect = el('select', 'chart-select');
    chartXLabel.appendChild(chartXSelect);
    chartControls.appendChild(chartXLabel);
    chartControls.hidden = true;
    var chartBody = el('div', 'chart-body');
    var chartLegend = el('div', 'chart-legend');
    chartLegend.hidden = true;
    var chartNote = el('p', 'chart-note');
    chartCard.appendChild(chartHead);
    chartCard.appendChild(chartControls);
    chartCard.appendChild(chartBody);
    chartCard.appendChild(chartLegend);
    chartCard.appendChild(chartNote);
    overlay.appendChild(chartCard);

    root.appendChild(topBar);
    root.appendChild(settingsPanel);
    root.appendChild(noticeNode);
    root.appendChild(tableWrap);
    root.appendChild(emptyNode);
    root.appendChild(overlay);

    function makeField(labelText, control) {
        var field = el('label', 'csv-field');
        field.appendChild(el('span', 'csv-field-label', labelText));
        field.appendChild(control);
        return field;
    }

    function makeCheck(labelText, key, onChange) {
        var label = el('label', 'csv-check');
        var input = el('input');
        input.type = 'checkbox';
        input.checked = !!settings[key];
        input.addEventListener('change', function () {
            settings[key] = input.checked;
            invalidate();
            renderAll();
        });
        label.appendChild(input);
        label.appendChild(el('span', null, labelText));
        return label;
    }

    var delimiterSelect = el('select', 'csv-select');
    [['auto', trText('Auto detect')], [',', trText('Comma ,')], [';', trText('Semicolon ;')],
        ['\t', trText('Tab')], ['|', trText('Pipe |')], ['custom', trText('Custom')]]
        .forEach(function (item) {
            var option = el('option', null, item[1]);
            option.value = item[0];
            delimiterSelect.appendChild(option);
        });
    delimiterSelect.value = settings.delimiter;
    var customInput = el('input', 'csv-custom-delimiter');
    customInput.type = 'text';
    customInput.maxLength = 3;
    customInput.value = customDelimiter;
    var customField = makeField(trText('Custom separator'), customInput);
    customField.hidden = settings.delimiter !== 'custom';
    delimiterSelect.addEventListener('change', function () {
        settings.delimiter = delimiterSelect.value;
        customField.hidden = settings.delimiter !== 'custom';
        invalidate();
        renderAll();
    });
    customInput.addEventListener('input', function () {
        customDelimiter = customInput.value || ',';
        invalidate();
        renderAll();
    });

    var quoteSelect = el('select', 'csv-select');
    [['"', trText('Double quote "')], ["'", trText("Single quote '")], ['', trText('None')]]
        .forEach(function (item) {
            var option = el('option', null, item[1]);
            option.value = item[0];
            quoteSelect.appendChild(option);
        });
    quoteSelect.value = settings.quote;
    quoteSelect.addEventListener('change', function () {
        settings.quote = quoteSelect.value;
        invalidate();
        renderAll();
    });

    var detectedNote = el('p', 'csv-detected-note');
    var panelHead = el('div', 'csv-settings-head');
    panelHead.appendChild(el('strong', null, trText('CSV settings')));
    var resetButton = el('button', 'csv-btn', trText('Reset'));
    resetButton.type = 'button';
    resetButton.addEventListener('click', function () {
        settings = {
            delimiter: 'auto', quote: '"', header: true, trim: false,
            skipEmpty: true, rowNumbers: false, wrap: true
        };
        customDelimiter = ',';
        delimiterSelect.value = 'auto';
        quoteSelect.value = '"';
        customInput.value = ',';
        customField.hidden = true;
        Array.prototype.slice.call(
            settingsPanel.querySelectorAll('input[type="checkbox"]')
        ).forEach(function (box) {
            box.checked = settings[box.getAttribute('data-key')];
        });
        invalidate();
        renderAll();
    });
    panelHead.appendChild(resetButton);
    settingsPanel.appendChild(panelHead);
    settingsPanel.appendChild(makeField(trText('Separator'), delimiterSelect));
    settingsPanel.appendChild(customField);
    settingsPanel.appendChild(makeField(trText('Quote character'), quoteSelect));
    [
        [trText('First row is header'), 'header'],
        [trText('Trim field whitespace'), 'trim'],
        [trText('Skip empty rows'), 'skipEmpty'],
        [trText('Show row numbers'), 'rowNumbers'],
        [trText('Wrap long cells'), 'wrap']
    ].forEach(function (item) {
        var check = makeCheck(item[0], item[1]);
        check.querySelector('input').setAttribute('data-key', item[1]);
        settingsPanel.appendChild(check);
    });
    settingsPanel.appendChild(detectedNote);

    function toggleFilters() {
        filtersVisible = !filtersVisible;
        filtersButton.classList.toggle('active', filtersVisible);
        renderAll();
    }

    function toggleSettings() {
        settingsVisible = !settingsVisible;
        settingsPanel.hidden = !settingsVisible;
        settingsButton.classList.toggle('active', settingsVisible);
    }

    filtersButton.addEventListener('click', toggleFilters);
    settingsButton.addEventListener('click', toggleSettings);

    function openChart() {
        if (!selectedColumns.length) return;
        chartOpen = true;
        overlay.hidden = false;
        renderChart();
        try { chartClose.focus(); } catch (e) {}
    }

    function closeChart() {
        chartOpen = false;
        overlay.hidden = true;
        chartBody.textContent = '';
        chartLegend.textContent = '';
        chartLegend.hidden = true;
    }

    chartButton.addEventListener('click', openChart);
    chartClose.addEventListener('click', closeChart);
    overlay.addEventListener('click', function (event) {
        if (event.target === overlay) closeChart();
    });
    chartXSelect.addEventListener('change', function () {
        chartX = chartXSelect.value;
        renderChart();
    });

    function chartEmpty(text) {
        return el('div', 'chart-empty', text);
    }

    function renderChart() {
        if (!chartOpen) return;
        var data = getData();
        var entries = sortEntries(filteredEntries(data), data);
        if (!selectedColumns.length) {
            closeChart();
            return;
        }
        if (selectedColumns.length === 1) {
            var column = selectedColumns[0];
            var info = analyzeColumn(entries, column);
            if (!info) {
                closeChart();
                return;
            }
            chartControls.hidden = true;
            chartTitle.textContent = info.label;
            chartSubtitle.textContent = info.type === 'numeric'
                ? trText('Line chart · numeric values in table order')
                : trText('Frequency chart · category counts');
            chartBody.textContent = '';
            chartBody.appendChild(info.type === 'numeric'
                ? numericLineChart(info) : categoricalBarChart(info));
            chartLegend.hidden = true;
            chartLegend.textContent = '';
            if (info.type === 'numeric') {
                var note = trText('{0} numeric values', [formatCount(info.values.length)]);
                if (info.skipped) note += trText(' · {0} non-numeric skipped', [formatCount(info.skipped)]);
                if (info.blanks) note += trText(' · {0} blanks skipped', [formatCount(info.blanks)]);
                chartNote.textContent = note;
            } else {
                var noteCat = trText('{0} values · {1} categories',
                    [formatCount(info.total), formatCount(info.categories)]);
                if (info.grouped) noteCat += trText(' · {0} smaller categories grouped as Other',
                    [formatCount(info.grouped)]);
                chartNote.textContent = noteCat;
            }
            return;
        }

        chartControls.hidden = false;
        chartXSelect.textContent = '';
        var rowOption = el('option', null, trText('Row number'));
        rowOption.value = 'row';
        chartXSelect.appendChild(rowOption);
        selectedColumns.forEach(function (column) {
            var option = el('option', null, columnLabel(data, column));
            option.value = String(column);
            chartXSelect.appendChild(option);
        });
        var validX = chartX === 'row' || selectedColumns.indexOf(Number(chartX)) >= 0;
        if (!validX) chartX = 'row';
        chartXSelect.value = String(chartX);
        var yColumns = chartYColumns(entries, selectedColumns, chartX);
        var xLabel = chartX === 'row' ? trText('Row number')
            : columnLabel(data, Number(chartX));
        var yLabels = yColumns.map(function (column) {
            return columnLabel(data, column);
        });
        chartTitle.textContent = chartX === 'row'
            ? (yLabels.length === 1 ? yLabels[0] : trText('Column chart')) : xLabel;
        chartSubtitle.textContent = trText('Line chart · {0} · table order',
            [yLabels.join(', ')]);
        chartBody.textContent = '';
        chartLegend.textContent = '';
        if (!yColumns.length) {
            chartBody.appendChild(chartEmpty(
                trText('Choose "Row number" as X or select another numeric column.')));
            chartLegend.hidden = true;
            chartNote.textContent = trText('No numeric Y series selected.');
            return;
        }
        var svg = multiLineChart(entries, chartX === 'row' ? 'row' : Number(chartX),
            yColumns, data);
        if (!svg) {
            chartBody.appendChild(chartEmpty(trText('No numeric values to plot.')));
            chartLegend.hidden = true;
            chartNote.textContent = trText('Blank or non-numeric cells are skipped.');
            return;
        }
        chartBody.appendChild(svg);
        yColumns.forEach(function (column, index) {
            var item = el('span', 'chart-legend-item');
            var swatch = el('span', 'chart-swatch');
            swatch.style.backgroundColor = CHART_COLORS[index % CHART_COLORS.length];
            item.appendChild(swatch);
            item.appendChild(el('span', null, columnLabel(data, column)));
            chartLegend.appendChild(item);
        });
        chartLegend.hidden = false;
        chartNote.textContent = trText(
            '{0} rows · {1} series · x: {2} · blank or non-numeric cells skipped',
            [formatCount(entries.length), formatCount(yColumns.length), xLabel]);
    }

    function renderNotice(data, filteredCount, shownRowsCount, shownCols) {
        var messages = [];
        if (filteredCount > shownRowsCount) {
            messages.push(trText('Showing the first {0} of {1} matching data rows.',
                [formatCount(shownRowsCount), formatCount(filteredCount)]));
        }
        if (data.cols > shownCols) {
            messages.push(trText('Showing the first {0} of {1} columns.',
                [formatCount(shownCols), formatCount(data.cols)]));
        }
        if (data.ragged > 0) {
            messages.push(data.ragged === 1
                ? trText('{0} row has a different number of columns.', [formatCount(data.ragged)])
                : trText('{0} rows have a different number of columns.', [formatCount(data.ragged)]));
        }
        noticeNode.textContent = '';
        if (messages.length) {
            messages.forEach(function (message) {
                noticeNode.appendChild(el('div', null, message));
            });
            noticeNode.hidden = false;
        } else {
            noticeNode.hidden = true;
        }
    }

    function updateChartButton(data, entries) {
        var available = false;
        if (selectedColumns.length === 1) {
            available = !!analyzeColumn(entries, selectedColumns[0]);
        } else if (selectedColumns.length > 1) {
            available = selectedColumns.some(function (column) {
                var info = analyzeColumn(entries, column);
                return info && info.type === 'numeric';
            });
        }
        chartButton.hidden = !available;
        if (!available) return;
        chartButton.textContent = selectedColumns.length === 1
            ? trText('Chart') : trText('Chart · {0}', [selectedColumns.length]);
        chartButton.title = trText('Chart selected columns');
    }

    function renderTableBody(data) {
        var filtered = filteredEntries(data);
        var sorted = sortEntries(filtered, data);
        var shownRows = sorted.slice(0, CSV_MAX_ROWS);
        var shownCols = Math.min(data.cols, CSV_MAX_COLS);
        tbody.textContent = '';
        var fragment = document.createDocumentFragment();
        shownRows.forEach(function (entry) {
            var tr = el('tr');
            if (settings.rowNumbers) {
                var num = el('td', 'rownum', String(entry.sourceIndex + 1));
                tr.appendChild(num);
            }
            for (var column = 0; column < shownCols; column++) {
                var td = el('td', null, cellText(entry, column));
                if (selectedColumns.indexOf(column) >= 0) td.classList.add('col-selected');
                if (NUMERIC_RE.test(cellText(entry, column).trim())) {
                    td.classList.add('numeric');
                }
                tr.appendChild(td);
            }
            fragment.appendChild(tr);
        });
        tbody.appendChild(fragment);

        var filtering = activeFilterCount() > 0;
        summaryNode.textContent = trText('{0} columns · {1} rows',
            [formatCount(data.cols), formatCount(data.dataRows.length)])
            + (filtering ? trText(' · {0} match', [formatCount(filtered.length)]) : '')
            + (sort ? trText(' · sorted') : '');
        filtersButton.textContent = activeFilterCount()
            ? trText('Filters · {0}', [activeFilterCount()]) : trText('Filters');
        renderNotice(data, filtered.length, shownRows.length, shownCols);
        var emptyTable = !data.rows.length || data.cols === 0;
        tableWrap.style.display = emptyTable ? 'none' : '';
        emptyNode.hidden = !emptyTable && shownRows.length > 0;
        if (emptyTable) {
            emptyNode.textContent = trText('No rows to preview.');
        } else if (!shownRows.length) {
            emptyNode.textContent = trText('No rows match the current filters.');
        } else {
            emptyNode.hidden = true;
        }
        updateChartButton(data, sorted);
        if (chartOpen) renderChart();
    }

    function renderAll() {
        var data = getData();
        var seen = {};
        selectedColumns = selectedColumns.filter(function (column) {
            if (column < 0 || column >= data.cols || seen[column]) return false;
            seen[column] = true;
            return true;
        });
        if (sort && (sort.column < 0 || sort.column >= data.cols)) sort = null;
        Object.keys(filters).forEach(function (key) {
            var column = Number(key);
            if (column < 0 || column >= data.cols) delete filters[key];
        });
        if (!selectedColumns.length && chartOpen) closeChart();
        if (chartOpen) renderChart();

        thead.textContent = '';
        if (data.cols > 0) {
            var headRow = el('tr');
            if (settings.rowNumbers) {
                headRow.appendChild(el('th', 'rownum', '#'));
            }
            var shownCols = Math.min(data.cols, CSV_MAX_COLS);
            for (var column = 0; column < shownCols; column++) {
                var th = el('th');
                var label = columnLabel(data, column);
                var selected = selectedColumns.indexOf(column) >= 0;
                var sortState = sort && sort.column === column ? sort : null;
                if (selected) th.classList.add('selected');
                th.setAttribute('aria-sort', sortState
                    ? (sortState.direction === 1 ? 'ascending' : 'descending')
                    : 'none');
                var inner = el('div', 'csv-th-inner');
                var sortButton = el('button', 'csv-sort');
                sortButton.type = 'button';
                sortButton.title = trText('Sort by {0}', [label]);
                sortButton.appendChild(el('span', 'csv-sort-label', label));
                var indicator = el('span',
                    'csv-sort-indicator' + (sortState ? ' active' : ''),
                    sortState ? (sortState.direction === 1 ? '↑' : '↓') : '↕');
                indicator.setAttribute('aria-hidden', 'true');
                sortButton.appendChild(indicator);
                (function (col) {
                    sortButton.addEventListener('click', function () {
                        if (!sort || sort.column !== col) {
                            sort = { column: col, direction: 1 };
                        } else if (sort.direction === 1) {
                            sort = { column: col, direction: -1 };
                        } else {
                            sort = null;
                        }
                        renderAll();
                    });
                })(column);
                inner.appendChild(sortButton);
                var pickButton = el('button',
                    'csv-pick' + (selected ? ' active' : ''), '▥');
                pickButton.type = 'button';
                pickButton.title = selected
                    ? trText('Remove column from chart') : trText('Select column for chart');
                pickButton.setAttribute('aria-pressed', selected ? 'true' : 'false');
                (function (col) {
                    pickButton.addEventListener('click', function (event) {
                        event.stopPropagation();
                        var idx = selectedColumns.indexOf(col);
                        if (idx >= 0) selectedColumns.splice(idx, 1);
                        else selectedColumns.push(col);
                        renderAll();
                    });
                })(column);
                inner.appendChild(pickButton);
                th.appendChild(inner);
                if (filtersVisible) {
                    var filterWrap = el('div', 'csv-filter-wrap');
                    var filterInput = el('input', 'csv-filter');
                    filterInput.type = 'search';
                    filterInput.placeholder = trText('Filter');
                    filterInput.value = filters[column] || '';
                    filterInput.setAttribute('aria-label', trText('Filter by {0}', [label]));
                    (function (col) {
                        filterInput.addEventListener('input', function () {
                            if (filterInput.value.trim() === '') {
                                delete filters[col];
                            } else {
                                filters[col] = filterInput.value;
                            }
                            renderTableBody(data);
                        });
                    })(column);
                    filterWrap.appendChild(filterInput);
                    th.appendChild(filterWrap);
                }
                headRow.appendChild(th);
            }
            thead.appendChild(headRow);
        }
        table.className = 'csv-table' + (settings.wrap ? '' : ' no-wrap');
        filtersButton.classList.toggle('active', filtersVisible);
        filtersButton.textContent = activeFilterCount()
            ? trText('Filters · {0}', [activeFilterCount()]) : trText('Filters');
        settingsButton.classList.toggle('active', settingsVisible);
        detectedNote.textContent = trText(
            'Detected separator: {0} · {1} columns · {2} rows',
            [delimiterName(data.delimiter), formatCount(data.cols),
                formatCount(data.dataRows.length)]);
        renderTableBody(data);
    }

    renderAll();
})();
