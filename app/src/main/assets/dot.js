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

    var dark = document.documentElement.getAttribute('data-theme') === 'dark';
    var canvas = document.getElementById('dot-canvas');
    var layoutSelect = document.getElementById('dot-layout');
    var source = document.getElementById('dot-source').value;
    var network = null;
    var graph = null;

    function escapeHtml(value) {
        return String(value == null ? '' : value)
            .replace(/&/g, '&amp;')
            .replace(/</g, '&lt;')
            .replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;')
            .replace(/'/g, '&#39;');
    }

    function palette() {
        return dark ? {
            canvas: '#121212',
            nodeFill: '#1e1e20',
            filledFill: '#1e1e20',
            border: '#7aa7ff',
            text: '#e8e8ea',
            edge: '#9a9aa2',
            edgeText: '#a8a8b0',
            edgeBackground: '#121212'
        } : {
            canvas: '#ffffff',
            nodeFill: '#ffffff',
            filledFill: '#f3f3f0',
            border: '#2f6feb',
            text: '#1c1c1e',
            edge: '#6e6e76',
            edgeText: '#6e6e76',
            edgeBackground: '#ffffff'
        };
    }

    function engineFor(text) {
        var match = text.match(/(?:^|\s)layout\s*=\s*"?([A-Za-z0-9]+)"?/);
        var engines = ['circo', 'dot', 'fdp', 'neato', 'osage', 'patchwork',
            'sfdp', 'twopi'];
        return match && engines.indexOf(match[1].toLowerCase()) >= 0
            ? match[1].toLowerCase() : 'dot';
    }

    function labelSource(value) {
        if (typeof value !== 'string') return '';
        return value
            .replace(/\\\//g, '/')
            .replace(/\\"/g, '"')
            .replace(/\\\\/g, '\\');
    }

    function decodeEntities(text) {
        var entities = {
            amp: '&', lt: '<', gt: '>', quot: '"',
            '#39': "'", apos: "'", nbsp: ' '
        };
        return text.replace(/&(amp|lt|gt|quot|#39|apos|nbsp);/gi, function (match, name) {
            return entities[name.toLowerCase()] || match;
        });
    }

    function labelPlain(value) {
        var text = labelSource(value)
            .replace(/<br\s*\/?>/gi, '\n')
            .replace(/<\/(?:tr|div|p|li|table)>/gi, '\n')
            .replace(/<\/td>/gi, ' ');
        text = text.replace(/<\/?[^>]+>/g, '');
        text = decodeEntities(text);
        return text.replace(/[ \t]+\n/g, '\n').replace(/\n{3,}/g, '\n\n').trim();
    }

    function graphLabel(value, fallback) {
        if (typeof value !== 'string') return fallback;
        var label = labelSource(value).trim();
        if (!label || label === '\\N' || label === '\\E') return fallback;
        return label.replace(/\\n/g, '\n');
    }

    function nodeShape(shape) {
        switch (String(shape || '').toLowerCase()) {
            case 'circle':
            case 'point':
                return 'dot';
            case 'ellipse':
                return 'ellipse';
            case 'diamond':
            case 'mdiamond':
                return 'diamond';
            case 'plaintext':
            case 'none':
                return 'text';
            case 'triangle':
                return 'triangle';
            case 'hexagon':
                return 'hexagon';
            case 'star':
                return 'star';
            default:
                return 'box';
        }
    }

    function parsePosition(value) {
        if (typeof value !== 'string') return null;
        var parts = value.split(',').map(Number);
        if (parts.length < 2 || !isFinite(parts[0]) || !isFinite(parts[1])) return null;
        // Graphviz's Y axis points up; Vis.js's points down.
        return { x: parts[0], y: -parts[1] };
    }

    function directEdgeColor(edge) {
        if (typeof edge.color === 'string') return edge.color;
        var ops = edge._draw_ || [];
        for (var i = 0; i < ops.length; i++) {
            if (ops[i] && ops[i].op === 'c' && typeof ops[i].color === 'string') {
                return ops[i].color;
            }
        }
        return null;
    }

    function readableText(fill, fallback) {
        if (typeof fill !== 'string') return fallback;
        var text = fill.trim();
        var hex = text.match(/^#([0-9a-f]{6})$/i);
        if (!hex) return fallback;
        var value = hex[1];
        var r = parseInt(value.slice(0, 2), 16);
        var g = parseInt(value.slice(2, 4), 16);
        var b = parseInt(value.slice(4, 6), 16);
        var luminance = 0.299 * r + 0.587 * g + 0.114 * b;
        return luminance > 150 ? '#1c1c1e' : '#e8e8ea';
    }

    function parseGraph(data) {
        var nodeMap = {};
        var nodes = [];
        var objects = data.objects || [];
        for (var i = 0; i < objects.length; i++) {
            var object = objects[i];
            if (object.pos === undefined) continue;
            var id = String(object._gvid);
            var name = object.name == null ? id : String(object.name);
            var label = graphLabel(object.label, name);
            var style = String(object.style || '').toLowerCase();
            var filled = style.indexOf('filled') >= 0;
            var fill = null;
            if (filled && typeof object.fillcolor === 'string'
                    && object.fillcolor !== '#fffffe00'
                    && object.fillcolor !== 'transparent') {
                fill = object.fillcolor;
            }
            var border = object.color;
            if (Array.isArray(border)) border = border[0];
            if (typeof border !== 'string' || !border) border = null;
            var width = parseFloat(object.width);
            var height = parseFloat(object.height);
            var plain = labelPlain(label);
            var node = {
                id: id,
                name: name,
                label: plain || name,
                plainLabel: plain || name,
                filled: filled,
                fill: fill,
                border: border,
                fontColor: typeof object.fontcolor === 'string' ? object.fontcolor : null,
                shape: nodeShape(object.shape),
                position: parsePosition(object.pos),
                width: isFinite(width) ? width * 72 : null,
                height: isFinite(height) ? height * 72 : null,
                rounded: style.indexOf('rounded') >= 0,
                dashed: style.indexOf('dashed') >= 0,
                title: plain || name
            };
            nodeMap[id] = node;
            nodes.push(node);
        }

        var edges = [];
        (data.edges || []).forEach(function (edge, index) {
            var from = String(edge.tail);
            var to = String(edge.head);
            var fromNode = nodeMap[from];
            var toNode = nodeMap[to];
            if (!fromNode || !toNode) return;
            var label = labelPlain(graphLabel(edge.label, ''));
            var id = 'e' + (edge._gvid == null ? index : edge._gvid);
            edges.push({
                id: id,
                from: from,
                to: to,
                label: label,
                title: fromNode.plainLabel + ' → ' + toNode.plainLabel
                    + (label ? '\n' + label : ''),
                color: directEdgeColor(edge) || null,
                fontColor: typeof edge.fontcolor === 'string' ? edge.fontcolor : null
            });
        });

        var backgroundColor = null;
        if (typeof data.bgcolor === 'string') {
            var bg = data.bgcolor.trim();
            if (bg && bg !== 'transparent' && bg !== '#fffffe00') {
                backgroundColor = bg;
            }
        }
        return {
            nodes: nodes,
            edges: edges,
            nodeMap: nodeMap,
            backgroundColor: backgroundColor,
            rankdir: String(data.rankdir || 'TB').toUpperCase(),
            directed: !!data.directed
        };
    }

    function hierarchicalDirection(rankdir) {
        switch (rankdir) {
            case 'LR': return 'LR';
            case 'RL': return 'RL';
            case 'BT': return 'DU';
            default: return 'UD';
        }
    }

    function buildNodes(current, layout) {
        var colors = palette();
        return current.nodes.map(function (node, index) {
            var fill = node.filled ? (node.fill || colors.filledFill) : colors.nodeFill;
            var border = node.border || colors.border;
            var fontColor = node.fontColor
                || (node.fill ? readableText(node.fill, colors.text) : colors.text);
            var result = {
                id: node.id,
                label: node.label,
                title: escapeHtml(node.title || node.label),
                shape: node.shape,
                borderWidth: 1.4,
                borderWidthSelected: 2,
                font: { face: 'Roboto, sans-serif', size: 12, color: fontColor },
                color: {
                    background: fill,
                    border: border,
                    highlight: { background: fill, border: '#3584e4' },
                    hover: { background: fill, border: colors.border }
                }
            };
            if (node.rounded) {
                result.shapeProperties = { borderRadius: 6 };
            }
            if (node.dashed) {
                result.shapeProperties = Object.assign({}, result.shapeProperties, {
                    borderDashes: [5, 5]
                });
            }
            if (layout === 'graphviz' && node.position) {
                result.x = node.position.x;
                result.y = node.position.y;
                result.fixed = { x: true, y: true };
                if (node.width) result.width = node.width;
                if (node.height) result.height = node.height;
            } else if (layout === 'circular') {
                var count = current.nodes.length;
                var radius = Math.max(220, count * 36);
                var angle = (2 * Math.PI * index) / Math.max(1, count);
                result.x = Math.cos(angle) * radius;
                result.y = Math.sin(angle) * radius;
                result.fixed = { x: true, y: true };
            } else {
                result.margin = { top: 10, bottom: 10, left: 14, right: 14 };
            }
            return result;
        });
    }

    function buildEdges(current, layout) {
        var colors = palette();
        var labelBackground = current.backgroundColor || colors.edgeBackground;
        return current.edges.map(function (edge) {
            return {
                id: edge.id,
                from: edge.from,
                to: edge.to,
                label: edge.label || undefined,
                title: escapeHtml(edge.title || edge.label || ''),
                width: 1.3,
                selectionWidth: 2.2,
                hoverWidth: 1.8,
                arrows: {
                    to: { enabled: current.directed, scaleFactor: 0.7 },
                    from: { enabled: false }
                },
                color: {
                    color: edge.color || colors.edge,
                    highlight: '#3584e4',
                    hover: colors.border
                },
                font: {
                    face: 'Roboto, sans-serif',
                    size: 10,
                    color: edge.fontColor || colors.edgeText,
                    background: labelBackground,
                    strokeWidth: 0,
                    align: 'horizontal'
                },
                smooth: {
                    enabled: true,
                    type: layout === 'hierarchical' ? 'cubicBezier' : 'dynamic',
                    roundness: 0.45,
                    forceDirection: 'vertical'
                }
            };
        });
    }

    function networkOptions(current, layout) {
        var colors = palette();
        var options = {
            autoResize: true,
            nodes: {
                borderWidth: 1.4,
                borderWidthSelected: 2,
                font: { face: 'Roboto, sans-serif', size: 12, color: colors.text }
            },
            edges: { selectionWidth: 2.2, hoverWidth: 1.8 },
            interaction: {
                hover: true,
                tooltipDelay: 160,
                navigationButtons: false,
                keyboard: false,
                multiselect: true
            },
            layout: {
                improvedLayout: layout === 'force' || layout === 'hierarchical'
            },
            physics: { enabled: false }
        };
        if (layout === 'hierarchical') {
            options.layout.hierarchical = {
                enabled: true,
                direction: hierarchicalDirection(current.rankdir),
                sortMethod: 'directed',
                levelSeparation: 130,
                nodeSpacing: 110,
                treeSpacing: 160,
                blockShifting: true,
                edgeMinimization: true,
                parentCentralization: true
            };
            options.physics = {
                enabled: true,
                hierarchicalRepulsion: {
                    nodeDistance: 130,
                    centralGravity: 0,
                    springLength: 110,
                    springConstant: 0.01,
                    damping: 0.09
                },
                stabilization: { enabled: true, iterations: 350, updateInterval: 25, fit: true }
            };
        } else if (layout === 'force') {
            options.physics = {
                enabled: true,
                barnesHut: {
                    gravitationalConstant: -9000,
                    centralGravity: 0.25,
                    springLength: 110,
                    springConstant: 0.04,
                    damping: 0.08,
                    avoidOverlap: 0.15
                },
                stabilization: { enabled: true, iterations: 400, updateInterval: 25, fit: true }
            };
        }
        return options;
    }

    function cleanup() {
        if (network) {
            try {
                network.destroy();
            } catch (error) {
                // ignore
            }
            network = null;
        }
    }

    function renderNetwork() {
        cleanup();
        if (!graph || !window.vis || !window.vis.Network) return;
        var layout = layoutSelect ? layoutSelect.value : 'graphviz';
        canvas.className = 'dot-canvas';
        canvas.style.background = graph.backgroundColor || '';
        canvas.textContent = '';
        network = new window.vis.Network(canvas, {
            nodes: new window.vis.DataSet(buildNodes(graph, layout)),
            edges: new window.vis.DataSet(buildEdges(graph, layout))
        }, networkOptions(graph, layout));
        var current = network;
        var fit = function () {
            if (network !== current) return;
            network.fit({ animation: false, maxZoomLevel: 1.6 });
        };
        if (layout === 'force' || layout === 'hierarchical') {
            current.once('stabilized', fit);
            window.setTimeout(fit, 1200);
        } else {
            fit();
            window.setTimeout(fit, 40);
        }
    }

    function showError(error) {
        cleanup();
        canvas.className = 'dot-canvas error';
        canvas.textContent = '';
        var title = document.createElement('div');
        title.className = 'dot-error-title';
        title.textContent = tr('Graphviz error');
        var detail = document.createElement('div');
        detail.className = 'dot-error-detail';
        detail.textContent = String((error && error.message) || error || tr('Invalid DOT source'));
        var pre = document.createElement('pre');
        var code = document.createElement('code');
        code.textContent = source;
        pre.appendChild(code);
        canvas.appendChild(title);
        canvas.appendChild(detail);
        canvas.appendChild(pre);
    }

    function renderDot() {
        if (!source.trim()) {
            canvas.className = 'dot-canvas empty';
            canvas.textContent = tr('This DOT file is empty.');
            return;
        }
        if (!window.Viz) {
            showError(new Error(tr('Graphviz renderer could not be loaded')));
            return;
        }
        var engine = engineFor(source);
        window.Viz.instance().then(function (viz) {
            var result = viz.render(source, { format: 'json0', engine: engine });
            if (result.status !== 'success') {
                var details = (result.errors || []).map(function (item) {
                    return item && item.message;
                }).filter(Boolean).join('\n');
                throw new Error(details || tr('Invalid DOT source'));
            }
            var data = JSON.parse(result.output);
            graph = parseGraph(data);
            graph.engine = engine;
            if (!graph.nodes.length) {
                canvas.className = 'dot-canvas empty';
                canvas.textContent = tr('This DOT file has no nodes.');
                return;
            }
            if (!window.vis || !window.vis.Network) {
                throw new Error(tr('Graph visualization library could not be loaded'));
            }
            renderNetwork();
        }).catch(showError);
    }

    if (layoutSelect) {
        layoutSelect.addEventListener('change', function () {
            if (graph) renderNetwork();
        });
    }
    var zoomIn = document.getElementById('dot-zoom-in');
    if (zoomIn) zoomIn.addEventListener('click', function () {
        if (network) network.moveTo({ scale: network.getScale() * 1.25,
            animation: { duration: 150 } });
    });
    var zoomOut = document.getElementById('dot-zoom-out');
    if (zoomOut) zoomOut.addEventListener('click', function () {
        if (network) network.moveTo({ scale: network.getScale() / 1.25,
            animation: { duration: 150 } });
    });
    var fitBtn = document.getElementById('dot-fit');
    if (fitBtn) fitBtn.addEventListener('click', function () {
        if (network) network.fit({ animation: { duration: 200 } });
    });

    var resizeTimer = null;
    window.addEventListener('resize', function () {
        clearTimeout(resizeTimer);
        resizeTimer = setTimeout(function () {
            if (network) {
                try {
                    network.redraw();
                } catch (error) {
                    // ignore
                }
            }
        }, 120);
    });

    renderDot();
})();
