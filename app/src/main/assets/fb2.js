(function () {
    'use strict';

    var content = document.getElementById('content');

    window.markdownGetHeadings = function () {
        var result = [];
        if (!content) return result;
        var nodes = content.querySelectorAll('h1, h2, h3, h4, h5, h6');
        for (var i = 0; i < nodes.length; i++) {
            var node = nodes[i];
            var text = String(node.textContent || '').replace(/\s+/g, ' ').trim();
            if (!text) continue;
            var id = node.getAttribute('id') || '';
            if (!id) {
                id = 'fb2-heading-auto-' + i;
                node.setAttribute('id', id);
            }
            result.push({
                id: id,
                text: text,
                level: Number(node.tagName.charAt(1)) || 1
            });
        }
        return result;
    };

    function cancelSmoothScrollImmediately() {
        var state = window.__appRestoreScrollState;
        if (state) {
            state.active = false;
            if (state.raf) cancelAnimationFrame(state.raf);
        }
        window.__appRestoreScrollState = null;
        notifySmoothScroll(false);
    }

    window.addEventListener('touchstart', function () {
        cancelSmoothScrollImmediately();
    }, { capture: true, passive: true });

    function notifySmoothScroll(active) {
        try {
            if (window.PreviewComments
                    && typeof window.PreviewComments.setSmoothScrolling === 'function') {
                window.PreviewComments.setSmoothScrolling(!!active);
            }
        } catch (error) {
            // Ignore bridge failures.
        }
    }

    function smoothScrollToY(target, instant) {
        var startY = window.pageYOffset || document.documentElement.scrollTop || 0;
        target = Math.max(0, target);
        var state = window.__appRestoreScrollState;
        if (instant || window.__appInstantScroll) {
            if (state && state.raf) cancelAnimationFrame(state.raf);
            window.__appRestoreScrollState = null;
            window.scrollTo(0, target);
            return;
        }
        if (state && state.x === 0 && state.targetY === target
                && (state.active || Math.abs(startY - target) <= 2)) {
            return;
        }
        if (state && state.raf) cancelAnimationFrame(state.raf);
        if (!window.requestAnimationFrame) {
            window.scrollTo(0, target);
            window.__appRestoreScrollState = null;
            return;
        }
        var dist = Math.abs(target - startY);
        if (dist < 2) {
            window.scrollTo(0, target);
            window.__appRestoreScrollState = null;
            return;
        }
        var duration = Math.min(650, Math.max(360, Math.round(320 + dist / 10)));
        var next = { x: 0, targetY: target, active: true, raf: 0 };
        window.__appRestoreScrollState = next;
        notifySmoothScroll(true);
        var startTime = -1;
        function step(now) {
            if (window.__appRestoreScrollState !== next || !next.active) return;
            if (startTime < 0) startTime = now;
            var t = Math.min(1, (now - startTime) / duration);
            var e = 1 - Math.pow(1 - t, 3);
            window.scrollTo(0, Math.round(startY + (target - startY) * e));
            if (t < 1) {
                next.raf = requestAnimationFrame(step);
            } else {
                next.active = false;
                next.raf = 0;
                notifySmoothScroll(false);
            }
        }
        next.raf = requestAnimationFrame(step);
    }

    window.markdownJumpToHeading = function (id, instant) {
        var target = document.getElementById(id);
        if (!target) return false;
        var top = target.getBoundingClientRect().top
                + (window.pageYOffset || document.documentElement.scrollTop || 0) - 8;
        smoothScrollToY(Math.max(0, top), instant === true);
        return true;
    };

    document.addEventListener('click', function (event) {
        var node = event.target;
        while (node && node !== document && !(node.nodeType === 1 && node.tagName === 'A')) {
            node = node.parentNode;
        }
        if (!node || node.nodeType !== 1 || node.tagName !== 'A') return;
        var href = node.getAttribute('href') || '';
        if (href.charAt(0) !== '#') return;
        event.preventDefault();
        var id;
        try {
            id = decodeURIComponent(href.slice(1));
        } catch (error) {
            id = href.slice(1);
        }
        var target = document.getElementById(id);
        if (!target) return;
        var top = target.getBoundingClientRect().top
                + (window.pageYOffset || document.documentElement.scrollTop || 0) - 8;
        smoothScrollToY(Math.max(0, top));
    }, false);
})();
