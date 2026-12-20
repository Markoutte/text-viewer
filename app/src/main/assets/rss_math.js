(function () {
    'use strict';

    function shouldSkip(parent) {
        var node = parent;
        while (node && node.nodeType === 1) {
            var tag = node.nodeName ? node.nodeName.toUpperCase() : '';
            if (tag === 'CODE' || tag === 'PRE' || tag === 'SCRIPT'
                    || tag === 'STYLE' || tag === 'TEXTAREA') return true;
            if (node.classList && (node.classList.contains('katex')
                    || node.classList.contains('rss-math-display'))) return true;
            node = node.parentNode;
        }
        return false;
    }

    function renderTextNode(node) {
        var text = node.nodeValue;
        if (!text || text.indexOf('$') < 0) return;
        var pattern = /\$\$([\s\S]+?)\$\$|\$([^$\n]+?)\$/g;
        var matches = [];
        var match;
        while ((match = pattern.exec(text)) !== null) matches.push(match);
        if (matches.length === 0) return;
        var fragment = document.createDocumentFragment();
        var last = 0;
        for (var i = 0; i < matches.length; i++) {
            match = matches[i];
            if (match.index > last) {
                fragment.appendChild(document.createTextNode(text.slice(last, match.index)));
            }
            var display = match[1] != null;
            var tex = (display ? match[1] : match[2]).trim();
            if (!tex) {
                fragment.appendChild(document.createTextNode(match[0]));
            } else {
                var container = document.createElement(display ? 'div' : 'span');
                if (display) container.className = 'rss-math-display';
                try {
                    window.katex.render(tex, container, {
                        displayMode: display,
                        throwOnError: false
                    });
                } catch (error) {
                    container.textContent = match[0];
                }
                fragment.appendChild(container);
            }
            last = match.index + match[0].length;
        }
        if (last < text.length) {
            fragment.appendChild(document.createTextNode(text.slice(last)));
        }
        if (node.parentNode) node.parentNode.replaceChild(fragment, node);
    }

    function renderMathIn(root) {
        if (!root || !window.katex) return;
        var walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT, null, false);
        var nodes = [];
        var current;
        while ((current = walker.nextNode())) {
            if (current.nodeValue && current.nodeValue.indexOf('$') >= 0
                    && !shouldSkip(current.parentNode)) {
                nodes.push(current);
            }
        }
        for (var i = 0; i < nodes.length; i++) renderTextNode(nodes[i]);
    }

    function run() {
        renderMathIn(document.body || document.documentElement);
    }

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', run);
    } else {
        run();
    }
})();
