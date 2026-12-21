(function () {
    'use strict';

    var content = document.getElementById('content');

    function isEpub() {
        try {
            return !!(document.body && document.body.classList
                    && document.body.classList.contains('mode-epub'));
        } catch (error) {
            return false;
        }
    }

    function logEpub(name, detail) {
        if (!isEpub()) return;
        try {
            if (window.PreviewComments
                    && typeof window.PreviewComments.logEvent === 'function') {
                window.PreviewComments.logEvent(String(name),
                        detail == null ? '' : String(detail));
            }
        } catch (error) {
            // Logging must never affect the page.
        }
    }

    function epubMetrics() {
        try {
            var de = document.documentElement || {};
            var body = document.body;
            var sx = window.pageXOffset || de.scrollLeft || 0;
            var sy = window.pageYOffset || de.scrollTop || 0;
            var vh = window.innerHeight || de.clientHeight || 0;
            var vw = window.innerWidth || de.clientWidth || 0;
            var docH = Math.max(body ? body.scrollHeight : 0, de.scrollHeight || 0);
            var maxY = Math.max(0, docH - vh);
            var imgs = document.querySelectorAll('img');
            var done = 0;
            for (var i = 0; i < imgs.length; i++) {
                if (imgs[i].complete) done++;
            }
            var state = window.__appRestoreScrollState || null;
            return 'x=' + Math.round(sx) + ' y=' + Math.round(sy)
                    + ' docH=' + Math.round(docH) + ' vh=' + Math.round(vh)
                    + ' vw=' + Math.round(vw) + ' max=' + Math.round(maxY)
                    + ' ratio=' + (maxY > 0 ? (Math.round(sy / maxY * 10000) / 10000) : 0)
                    + ' imgs=' + done + '/' + imgs.length
                    + ' smooth=' + (state && state.active ? 1 : 0)
                    + ' target=' + (state ? state.targetY : 0)
                    + ' instant=' + (window.__appInstantScroll ? 1 : 0)
                    + ' ready=' + document.readyState;
        } catch (error) {
            return 'metrics_error=' + (error && error.message ? error.message : error);
        }
    }

    function instrumentEpub() {
        if (!isEpub()) return;
        var imageNodes = document.querySelectorAll('img');
        var complete = 0;
        for (var i = 0; i < imageNodes.length; i++) {
            (function (img, index) {
                if (img.complete) complete++;
                img.addEventListener('load', function () {
                    logEpub('epub_img_load', 'i=' + index + ' ' + epubMetrics());
                });
                img.addEventListener('error', function () {
                    logEpub('epub_img_error', 'i=' + index + ' ' + epubMetrics());
                });
            })(imageNodes[i], i);
        }
        var cssNodes = document.querySelectorAll('link[rel="stylesheet"]');
        for (var c = 0; c < cssNodes.length; c++) {
            (function (link, index) {
                link.addEventListener('load', function () {
                    logEpub('epub_css_load', 'i=' + index + ' ' + epubMetrics());
                });
                link.addEventListener('error', function () {
                    logEpub('epub_css_error', 'i=' + index + ' ' + epubMetrics());
                });
            })(cssNodes[c], c);
        }
        logEpub('epub_init', 'imgs=' + imageNodes.length + ' complete=' + complete
                + ' css=' + cssNodes.length + ' ' + epubMetrics());
        if (document.fonts && document.fonts.ready
                && typeof document.fonts.ready.then === 'function') {
            document.fonts.ready.then(function () {
                logEpub('epub_fonts_ready', epubMetrics());
            });
        }
        var delays = [120, 500, 1500, 3000];
        for (var d = 0; d < delays.length; d++) {
            (function (delay) {
                setTimeout(function () {
                    logEpub('epub_layout_t' + delay, epubMetrics());
                }, delay);
            })(delays[d]);
        }
    }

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
        var hadRestore = !!(window.__appRestoreScrollState
                && window.__appRestoreScrollState.active);
        var before = hadRestore ? epubMetrics() : '';
        cancelSmoothScrollImmediately();
        if (hadRestore) {
            logEpub('epub_touch_cancel', 'before=[' + before + '] after=['
                    + epubMetrics() + ']');
        }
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
        logEpub('epub_smooth_request', 'startY=' + Math.round(startY)
                + ' target=' + Math.round(target) + ' instant=' + (instant ? 1 : 0)
                + ' ' + epubMetrics());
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
        logEpub('epub_smooth_start', 'startY=' + Math.round(startY)
                + ' target=' + Math.round(target) + ' duration=' + duration);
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
                logEpub('epub_smooth_done', epubMetrics());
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
        logEpub('epub_anchor_click', 'href=' + href + ' top=' + Math.round(top)
                + ' ' + epubMetrics());
        smoothScrollToY(Math.max(0, top));
    }, false);

    instrumentEpub();

    if (isEpub()) {
        var scrollLogTimer = 0;
        window.addEventListener('scroll', function () {
            if (scrollLogTimer) clearTimeout(scrollLogTimer);
            scrollLogTimer = setTimeout(function () {
                scrollLogTimer = 0;
                logEpub('epub_scroll', epubMetrics());
            }, 120);
        }, { passive: true });
        var resizeLogTimer = 0;
        window.addEventListener('resize', function () {
            if (resizeLogTimer) clearTimeout(resizeLogTimer);
            resizeLogTimer = setTimeout(function () {
                resizeLogTimer = 0;
                logEpub('epub_resize', epubMetrics());
            }, 100);
        }, { passive: true });
        window.addEventListener('load', function () {
            logEpub('epub_window_load', epubMetrics());
        });
        document.addEventListener('readystatechange', function () {
            logEpub('epub_ready_state', epubMetrics());
        });
        window.addEventListener('pagehide', function () {
            logEpub('epub_pagehide', epubMetrics());
        });
        window.addEventListener('pageshow', function () {
            logEpub('epub_pageshow', epubMetrics());
        });
        document.addEventListener('visibilitychange', function () {
            logEpub('epub_visibility', 'hidden=' + (document.hidden ? 1 : 0)
                    + ' ' + epubMetrics());
        });
        window.addEventListener('error', function (event) {
            logEpub('epub_js_error', (event && event.message ? event.message : 'error')
                    + ' @' + (event && event.lineno ? event.lineno : 0)
                    + ' ' + epubMetrics());
        });
    }
})();
