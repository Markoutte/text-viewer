(function () {
    'use strict';

    var dark = document.documentElement.getAttribute('data-theme') === 'dark';

    if (!window.marked || !window.DOMPurify) {
        document.getElementById('content').innerHTML =
            '<p class="error">Preview assets could not be loaded.</p>';
        return;
    }

    function escapeHtml(value) {
        return String(value == null ? '' : value)
            .replace(/&/g, '&amp;')
            .replace(/</g, '&lt;')
            .replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;')
            .replace(/'/g, '&#39;');
    }

    var renderer = new marked.Renderer();

    // Markdown files are untrusted input: never inject raw HTML.
    renderer.html = function (html) {
        return escapeHtml(html);
    };

    renderer.link = function (href, title, text) {
        if (!/^(https?:\/\/|mailto:)/i.test(href)) {
            return text;
        }
        var titleAttribute = title ? ' title="' + escapeHtml(title) + '"' : '';
        return '<a href="' + escapeHtml(href) + '"' + titleAttribute + '>' + text + '</a>';
    };

    // Images stay offline: show the alt text instead of fetching the source.
    renderer.image = function (href, title, text) {
        return '<span class="image-alt">' + escapeHtml(text || href) + '</span>';
    };

    renderer.code = function (code, infostring) {
        var language = (infostring || '').trim().split(/\s+/)[0].toLowerCase();
        if (language === 'mermaid') {
            return '<div class="mermaid">' + escapeHtml(code) + '</div>';
        }
        return '<pre><code>' + escapeHtml(code) + '</code></pre>';
    };

    marked.setOptions({
        gfm: true,
        breaks: false,
        headerIds: false,
        mangle: false,
        renderer: renderer
    });

    var raw = document.getElementById('markdown-source').textContent;
    var html;
    try {
        html = marked.parse(raw);
    } catch (error) {
        html = '<p class="error">Markdown error: '
            + escapeHtml(error && error.message ? error.message : error) + '</p>';
    }

    // DOMPurify is a second line of defence after escaping raw HTML above.
    var clean = DOMPurify.sanitize(html, {
        USE_PROFILES: { html: true },
        FORBID_TAGS: ['img', 'style']
    });
    document.getElementById('content').innerHTML = clean;

    var blocks = Array.prototype.slice.call(document.querySelectorAll('.mermaid'));
    if (blocks.length && window.mermaid) {
        blocks.forEach(function (block) {
            block.classList.add('mermaid-pending');
        });
        try {
            mermaid.initialize({
                startOnLoad: false,
                securityLevel: 'strict',
                theme: dark ? 'dark' : 'neutral',
                fontFamily: '-apple-system, Roboto, sans-serif'
            });
            mermaid.run({ querySelector: '.mermaid' }).then(function () {
                blocks.forEach(function (block) {
                    block.classList.remove('mermaid-pending');
                });
            }).catch(function (error) {
                blocks.forEach(function (block) {
                    block.classList.remove('mermaid-pending');
                    block.classList.add('mermaid-error');
                    block.textContent = 'Mermaid error: '
                        + (error && error.message ? error.message : error);
                });
            });
        } catch (error) {
            blocks.forEach(function (block) {
                block.classList.remove('mermaid-pending');
                block.classList.add('mermaid-error');
                block.textContent = 'Mermaid error: '
                    + (error && error.message ? error.message : error);
            });
        }
    }
})();
