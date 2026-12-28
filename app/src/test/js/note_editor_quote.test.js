const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const script = fs.readFileSync(
    path.join(__dirname, '../../main/assets/note_editor.js'), 'utf8');

// Minimal DOM good enough for the note editor's quote Enter handling.
// `breakMode` simulates what WebView's insertLineBreak does:
//   'same'  - inserts a <br> inside the current blockquote (normal)
//   'split' - splits the blockquote and moves the caret into the new one
//   'fail'  - execCommand returns false and changes nothing
function createEditor(breakMode = 'same') {
    class NodeBase {
        constructor(type) { this.nodeType = type; this.parentNode = null; this.childNodes = []; }
    }
    class TextNode extends NodeBase {
        constructor(value) { super(3); this.nodeValue = String(value); }
        get textContent() { return this.nodeValue; }
        get parentElement() {
            return this.parentNode && this.parentNode.nodeType === 1 ? this.parentNode : null;
        }
        splitText(offset) {
            offset = Math.max(0, Math.min(offset, this.nodeValue.length));
            const tail = new TextNode(this.nodeValue.slice(offset));
            this.nodeValue = this.nodeValue.slice(0, offset);
            const parent = this.parentNode;
            if (parent) {
                const index = parent.childNodes.indexOf(this);
                parent.insertBefore(tail, parent.childNodes[index + 1] || null);
            }
            return tail;
        }
    }
    class Element extends NodeBase {
        constructor(tag) {
            super(1);
            this.nodeName = String(tag).toUpperCase();
            this.attributes = {};
            this.listeners = {};
            this.style = {};
            this.offsetWidth = 0;
            this.offsetHeight = 0;
            this._rect = { left: 0, top: 0, right: 0, bottom: 0, width: 0, height: 0 };
        }
        setAttribute(name, value) { this.attributes[name] = String(value); }
        getAttribute(name) { return name in this.attributes ? this.attributes[name] : null; }
        hasAttribute(name) { return name in this.attributes; }
        removeAttribute(name) { delete this.attributes[name]; }
        get id() { return this.attributes.id || ''; }
        set id(value) { this.attributes.id = String(value); }
        get type() { return this.attributes.type || ''; }
        set type(value) { this.attributes.type = String(value); }
        get title() { return this.attributes.title || ''; }
        set title(value) { this.attributes.title = String(value); }
        get className() { return this.attributes.class || ''; }
        set className(value) { this.attributes.class = value; }
        get tagName() { return this.nodeName; }
        get children() {
            return this.childNodes.filter(child => child.nodeType === 1);
        }
        get classList() {
            const self = this;
            const list = () => String(self.attributes.class || '')
                    .split(/\s+/).filter(Boolean);
            return {
                add(...names) {
                    const current = list();
                    for (const name of names) {
                        if (!current.includes(name)) current.push(name);
                    }
                    self.attributes.class = current.join(' ');
                },
                remove(...names) {
                    self.attributes.class = list()
                            .filter(name => !names.includes(name)).join(' ');
                },
                contains(name) { return list().includes(name); }
            };
        }
        matches(selector) {
            return String(selector).split(',').some(part => {
                let rest = part.trim();
                if (!rest) return false;
                const tag = rest.match(/^([a-zA-Z][\w-]*)/);
                if (tag) {
                    if (this.nodeName.toLowerCase() !== tag[1].toLowerCase()) return false;
                    rest = rest.slice(tag[0].length);
                }
                let match;
                while ((match = rest.match(/^#([\w-]+)/))) {
                    if (this.id !== match[1]) return false;
                    rest = rest.slice(match[0].length);
                }
                while ((match = rest.match(/^\.([\w-]+)/))) {
                    if (!this.classList.contains(match[1])) return false;
                    rest = rest.slice(match[0].length);
                }
                while ((match = rest.match(/^\[([\w-]+)(?:=["']?([^\]"']+)["']?)?\]/))) {
                    if (match[2] === undefined) {
                        if (!this.hasAttribute(match[1])) return false;
                    } else if (this.getAttribute(match[1]) !== match[2]) {
                        return false;
                    }
                    rest = rest.slice(match[0].length);
                }
                return rest === '';
            });
        }
        get rows() {
            if (this.nodeName !== 'TABLE') return [];
            const result = [];
            for (const child of this.childNodes) {
                if (child.nodeType !== 1) continue;
                if (child.nodeName === 'TR') result.push(child);
                else if (child.nodeName === 'THEAD' || child.nodeName === 'TBODY'
                        || child.nodeName === 'TFOOT') {
                    for (const row of child.childNodes) {
                        if (row.nodeType === 1 && row.nodeName === 'TR') result.push(row);
                    }
                }
            }
            return result;
        }
        get tBodies() {
            if (this.nodeName !== 'TABLE') return [];
            return this.childNodes.filter(child => child.nodeType === 1
                    && child.nodeName === 'TBODY');
        }
        get cells() {
            if (this.nodeName !== 'TR') return [];
            return this.childNodes.filter(child => child.nodeType === 1
                    && (child.nodeName === 'TD' || child.nodeName === 'TH'));
        }
        get cellIndex() {
            const row = this.parentNode;
            if (!row || row.nodeName !== 'TR') return -1;
            return row.cells.indexOf(this);
        }
        getBoundingClientRect() { return this._rect; }
        appendChild(child) { return this.insertBefore(child, null); }
        insertBefore(child, ref) {
            if (child.parentNode) child.parentNode.removeChild(child);
            child.parentNode = this;
            const index = ref ? this.childNodes.indexOf(ref) : -1;
            if (index < 0) this.childNodes.push(child);
            else this.childNodes.splice(index, 0, child);
            return child;
        }
        removeChild(child) {
            const index = this.childNodes.indexOf(child);
            if (index >= 0) this.childNodes.splice(index, 1);
            child.parentNode = null;
            return child;
        }
        remove() { if (this.parentNode) this.parentNode.removeChild(this); }
        get textContent() {
            return this.childNodes.map(child => child.textContent).join('');
        }
        set textContent(value) {
            this.childNodes = [];
            if (value) this.appendChild(new TextNode(String(value)));
        }
        get innerHTML() { return this._innerHTML || ''; }
        set innerHTML(value) {
            this._innerHTML = String(value);
            if (!this._innerHTML) this.childNodes = [];
        }
        get firstChild() { return this.childNodes[0] || null; }
        get lastChild() { return this.childNodes[this.childNodes.length - 1] || null; }
        get nextSibling() {
            const parent = this.parentNode;
            if (!parent) return null;
            return parent.childNodes[parent.childNodes.indexOf(this) + 1] || null;
        }
        get previousSibling() {
            const parent = this.parentNode;
            if (!parent) return null;
            const index = parent.childNodes.indexOf(this);
            return index > 0 ? parent.childNodes[index - 1] : null;
        }
        contains(node) {
            for (let current = node; current; current = current.parentNode) {
                if (current === this) return true;
            }
            return false;
        }
        addEventListener(name, callback) {
            (this.listeners[name] = this.listeners[name] || []).push(callback);
        }
        focus() {}
        closest(selector) {
            let current = this;
            while (current && current.nodeType === 1) {
                if (current.matches(selector)) return current;
                current = current.parentNode;
            }
            return null;
        }
        querySelector(selector) {
            return this.querySelectorAll(selector)[0] || null;
        }
        querySelectorAll(selector) {
            const found = [];
            const walk = (node) => {
                for (const child of node.childNodes) {
                    if (child.nodeType !== 1) continue;
                    if (child.matches(selector)) found.push(child);
                    walk(child);
                }
            };
            walk(this);
            return found;
        }
        get isConnected() { return true; }
        cloneNode(deep) {
            const clone = new Element(this.nodeName);
            clone.attributes = { ...this.attributes };
            if (deep) {
                for (const child of this.childNodes) {
                    clone.appendChild(child.nodeType === 3
                            ? new TextNode(child.nodeValue) : child.cloneNode(true));
                }
            }
            return clone;
        }
    }
    class Range {
        constructor() {
            this.startContainer = null;
            this.startOffset = 0;
            this.endContainer = null;
            this.endOffset = 0;
        }
        get collapsed() {
            return this.startContainer === this.endContainer
                    && this.startOffset === this.endOffset;
        }
        setStart(node, offset) {
            this.startContainer = node;
            this.startOffset = offset;
            if (!this.endContainer) { this.endContainer = node; this.endOffset = offset; }
        }
        setEnd(node, offset) { this.endContainer = node; this.endOffset = offset; }
        setStartAfter(node) {
            const parent = node.parentNode;
            const index = parent.childNodes.indexOf(node);
            this.startContainer = parent;
            this.startOffset = index + 1;
            this.endContainer = parent;
            this.endOffset = index + 1;
        }
        selectNodeContents(node) {
            this._root = node;
            this.startContainer = node;
            this.startOffset = 0;
            this.endContainer = node;
            this.endOffset = node.childNodes.length;
        }
        toString() {
            const root = this._root || this.startContainer;
            if (!root) return '';
            const textLength = (node) => {
                if (!node) return 0;
                if (node.nodeType === 3) return (node.nodeValue || '').length;
                let total = 0;
                for (const child of node.childNodes) total += textLength(child);
                return total;
            };
            const locate = (node, target, offset) => {
                if (node === target) {
                    if (node.nodeType === 3) return [textLength(node), offset];
                    let before = 0;
                    for (let i = 0; i < offset && i < node.childNodes.length; i++) {
                        before += textLength(node.childNodes[i]);
                    }
                    return [textLength(node), before];
                }
                let total = 0;
                if (node.nodeType === 1) {
                    for (const child of node.childNodes) {
                        const inside = locate(child, target, offset);
                        if (inside[1] >= 0) return [total + inside[0], total + inside[1]];
                        total += inside[0];
                    }
                }
                return [total, -1];
            };
            const start = locate(root, this.startContainer, this.startOffset);
            const end = locate(root, this.endContainer, this.endOffset);
            if (start[1] < 0 || end[1] < 0) return '';
            const text = root.textContent || '';
            return text.slice(start[1], Math.max(start[1], end[1]));
        }
        collapse(toStart) {
            if (toStart === false) {
                this.startContainer = this.endContainer;
                this.startOffset = this.endOffset;
            } else {
                this.endContainer = this.startContainer;
                this.endOffset = this.startOffset;
            }
        }
        cloneRange() {
            const copy = new Range();
            copy.startContainer = this.startContainer;
            copy.startOffset = this.startOffset;
            copy.endContainer = this.endContainer;
            copy.endOffset = this.endOffset;
            return copy;
        }
        cloneContents() {
            const fragment = new Element('#fragment');
            fragment.querySelectorAll = () => [];
            return fragment;
        }
    }

    const content = new Element('main');
    content.setAttribute('contenteditable', 'true');
    const body = new Element('body');
    body.appendChild(content);

    const selection = {
        ranges: [],
        get rangeCount() { return this.ranges.length; },
        get isCollapsed() {
            return !this.ranges[0] || this.ranges[0].collapsed;
        },
        toString() {
            return this.ranges[0] ? this.ranges[0].toString() : '';
        },
        get anchorNode() {
            const range = this.ranges[0];
            if (!range) return null;
            if (range.startContainer.nodeType === 3) return range.startContainer;
            return range.startContainer.childNodes[range.startOffset]
                || range.startContainer.childNodes[0] || range.startContainer;
        },
        getRangeAt(index) { return this.ranges[index]; },
        removeAllRanges() { this.ranges = []; },
        addRange(range) { this.ranges = [range]; }
    };

    const document = {
        documentElement: { lang: 'en', clientWidth: 0, clientHeight: 0,
            scrollLeft: 0, scrollTop: 0 },
        body,
        listeners: {},
        getElementById(id) {
            if (id === 'note-content') return content;
            return body.childNodes.find(node => node.nodeType === 1
                    && node.id === id) || null;
        },
        createElement(tag) { return new Element(tag); },
        createTextNode(text) { return new TextNode(text); },
        createRange() { return new Range(); },
        addEventListener(name, callback) {
            (this.listeners[name] = this.listeners[name] || []).push(callback);
        },
        execCommand(command) {
            if (command !== 'insertLineBreak') return false;
            if (breakMode === 'fail') return false;
            const range = selection.getRangeAt(0);
            let textNode = range.startContainer;
            let offset = range.startOffset;
            if (textNode.nodeType === 1) {
                const previous = textNode.childNodes[offset - 1];
                if (previous && previous.nodeType === 3) {
                    textNode = previous;
                    offset = previous.nodeValue.length;
                }
            }
            const blockquote = content.childNodes[0];
            const br = new Element('br');
            if (breakMode === 'split') {
                let tail = '';
                if (textNode.nodeType === 3) {
                    tail = textNode.nodeValue.slice(offset);
                    textNode.nodeValue = textNode.nodeValue.slice(0, offset);
                }
                const nextQuote = new Element('blockquote');
                const paragraph = new Element('p');
                if (tail) paragraph.appendChild(new TextNode(tail));
                nextQuote.appendChild(paragraph);
                content.insertBefore(nextQuote, blockquote.nextSibling);
                const nextRange = new Range();
                nextRange.setStart(nextQuote, 0);
                selection.removeAllRanges();
                selection.addRange(nextRange);
                return true;
            }
            if (textNode.nodeType === 3 && textNode.parentNode) {
                const tail = textNode.splitText(Math.min(offset, textNode.nodeValue.length));
                textNode.parentNode.insertBefore(br, tail);
            } else {
                textNode.insertBefore(br, textNode.childNodes[offset] || null);
            }
            const nextRange = new Range();
            nextRange.setStartAfter(br);
            selection.removeAllRanges();
            selection.addRange(nextRange);
            return true;
        }
    };

    const logEvents = [];
    const window = {
        getSelection: () => selection,
        addEventListener() {},
        innerWidth: 400,
        innerHeight: 800,
        pageXOffset: 0,
        pageYOffset: 0,
        NoteEditor: {
            onContentChanged() {},
            onHistoryChanged() {},
            onHeadingLevelChanged() {},
            logEvent(name, detail) { logEvents.push([name, detail]); }
        }
    };
    const context = {
        window,
        document,
        navigator: {},
        setTimeout: () => 0,
        clearTimeout() {},
        marked: { setOptions() {}, parse: () => '' },
        DOMPurify: { addHook() {}, sanitize: html => html }
    };
    window.marked = context.marked;
    window.DOMPurify = context.DOMPurify;
    vm.runInNewContext(script, context);

    const setContent = (html) => {
        const tokens = html.replace(/<br>/g, '<br/>').match(/<[^>]+>|[^<]+/g) || [];
        const stack = [content];
        content.childNodes = [];
        for (const token of tokens) {
            if (token.startsWith('</')) {
                stack.pop();
            } else if (token.startsWith('<')) {
                const selfClosing = token.endsWith('/>');
                const tag = token.slice(1, token.length - (selfClosing ? 2 : 1))
                        .split(/\s/)[0].toLowerCase();
                const element = new Element(tag);
                stack[stack.length - 1].appendChild(element);
                if (!selfClosing) stack.push(element);
            } else {
                stack[stack.length - 1].appendChild(new TextNode(token));
            }
        }
    };
    const placeCaret = (node, offset) => {
        const range = new Range();
        range.setStart(node, offset);
        range.setEnd(node, offset);
        selection.removeAllRanges();
        selection.addRange(range);
    };
    const pressKey = (key, keyCode) => {
        const event = {
            key,
            keyCode,
            shiftKey: false,
            ctrlKey: false,
            altKey: false,
            metaKey: false,
            isComposing: false,
            defaultPrevented: false,
            preventDefault() { this.defaultPrevented = true; }
        };
        content.listeners.keydown[0](event);
        return event;
    };
    const pressEnter = () => pressKey('Enter', 13);
    const pressBackspace = () => pressKey('Backspace', 8);
    const fireDocumentEvent = (name, event) => {
        for (const callback of document.listeners[name] || []) callback(event || {});
    };
    return { content, selection, body, document, window, setContent, placeCaret,
        pressEnter, pressBackspace, fireDocumentEvent, logEvents, Element, Range,
        TextNode };
}

function dump(node) {
    if (node.nodeType === 3) return JSON.stringify(node.nodeValue);
    return node.nodeName.toLowerCase() + '(' + node.childNodes.map(dump).join('') + ')';
}

function countBreaks(node) {
    let total = 0;
    for (const child of node.childNodes) {
        if (child.nodeType !== 1) continue;
        if (child.nodeName === 'BR') total++;
        else total += countBreaks(child);
    }
    return total;
}

for (const mode of ['same', 'split', 'fail']) {
    test(`Enter on a filled quote line continues the quote (${mode})`, () => {
        const editor = createEditor(mode);
        editor.setContent('<blockquote><p>hello</p></blockquote>');
        const paragraph = editor.content.childNodes[0].childNodes[0];
        editor.placeCaret(paragraph.childNodes[0], 5);
        const event = editor.pressEnter();
        assert.equal(event.defaultPrevented, true);
        const quotes = editor.content.childNodes.filter(node => node.nodeName === 'BLOCKQUOTE');
        assert.ok(quotes.length >= 1, 'still quoted: ' + dump(editor.content));
        const caret = editor.selection.getRangeAt(0);
        assert.ok(quotes.some(quote => quote.contains(caret.startContainer)),
                'caret stays in quote: ' + dump(editor.content));
        assert.ok(editor.content.textContent.includes('hello'));
    });

    test(`Enter on an empty quote line ends the quote (${mode})`, () => {
        const editor = createEditor(mode);
        editor.setContent('<blockquote><p>hello<br></p></blockquote>');
        const paragraph = editor.content.childNodes[0].childNodes[0];
        editor.placeCaret(paragraph, 2);
        const event = editor.pressEnter();
        assert.equal(event.defaultPrevented, true);
        assert.deepEqual(editor.content.childNodes.map(node => node.nodeName),
                ['BLOCKQUOTE', 'P'], dump(editor.content));
        assert.equal(editor.content.childNodes[0].textContent, 'hello');
        const caret = editor.selection.getRangeAt(0);
        assert.ok(editor.content.childNodes[1].contains(caret.startContainer));
    });

    test(`Enter on a completely empty quote leaves a paragraph (${mode})`, () => {
        const editor = createEditor(mode);
        editor.setContent('<blockquote><p><br></p></blockquote>');
        const paragraph = editor.content.childNodes[0].childNodes[0];
        editor.placeCaret(paragraph, 1);
        editor.pressEnter();
        assert.deepEqual(editor.content.childNodes.map(node => node.nodeName),
                ['P'], dump(editor.content));
    });

    test(`Enter on a filled second line continues the quote (${mode})`, () => {
        const editor = createEditor(mode);
        editor.setContent('<blockquote><p>first<br>second</p></blockquote>');
        const paragraph = editor.content.childNodes[0].childNodes[0];
        editor.placeCaret(paragraph.childNodes[2], 6);
        editor.pressEnter();
        const quotes = editor.content.childNodes.filter(node => node.nodeName === 'BLOCKQUOTE');
        assert.ok(quotes.length >= 1, dump(editor.content));
        const caret = editor.selection.getRangeAt(0);
        assert.ok(quotes.some(quote => quote.contains(caret.startContainer)),
                dump(editor.content));
        assert.ok(countBreaks(editor.content) >= 2 || quotes.length >= 2,
                dump(editor.content));
    });

    test(`Enter inside a quote line keeps the rest quoted (${mode})`, () => {
        const editor = createEditor(mode);
        editor.setContent('<blockquote><p>hello world</p></blockquote>');
        const paragraph = editor.content.childNodes[0].childNodes[0];
        editor.placeCaret(paragraph.childNodes[0], 5);
        editor.pressEnter();
        const quotes = editor.content.childNodes.filter(node => node.nodeName === 'BLOCKQUOTE');
        assert.ok(quotes.length >= 1, dump(editor.content));
        const caret = editor.selection.getRangeAt(0);
        assert.ok(quotes.some(quote => quote.contains(caret.startContainer)),
                dump(editor.content));
    });
}

test('Enter with the caret between children still sees the line text', () => {
    const editor = createEditor('same');
    editor.setContent('<blockquote><p>hello<br></p></blockquote>');
    const paragraph = editor.content.childNodes[0].childNodes[0];
    editor.placeCaret(paragraph, 1); // between "hello" and <br>
    editor.pressEnter();
    const quotes = editor.content.childNodes.filter(node => node.nodeName === 'BLOCKQUOTE');
    assert.ok(quotes.length >= 1, dump(editor.content));
    const caret = editor.selection.getRangeAt(0);
    assert.ok(quotes.some(quote => quote.contains(caret.startContainer)),
            dump(editor.content));
});

test('Enter events are reported to the note event log', () => {
    const editor = createEditor('same');
    editor.setContent('<blockquote><p>hello</p></blockquote>');
    const paragraph = editor.content.childNodes[0].childNodes[0];
    editor.placeCaret(paragraph.childNodes[0], 5);
    editor.pressEnter();
    const names = editor.logEvents.map(item => item[0]);
    assert.ok(names.includes('enter_quote'), names.join(','));
    assert.ok(names.includes('enter_quote_continue'), names.join(','));
    assert.ok(names.includes('quote_break'), names.join(','));

    editor.setContent('<blockquote><p>hello<br></p></blockquote>');
    editor.placeCaret(editor.content.childNodes[0].childNodes[0], 2);
    editor.pressEnter();
    const exitNames = editor.logEvents.map(item => item[0]);
    assert.ok(exitNames.includes('enter_quote_exit'), exitNames.join(','));
    assert.ok(exitNames.includes('quote_exit'), exitNames.join(','));

    const plain = createEditor('same');
    plain.setContent('<p>plain</p>');
    plain.placeCaret(plain.content.childNodes[0].childNodes[0], 5);
    plain.pressEnter();
    assert.ok(plain.logEvents.some(item => item[0] === 'enter_default'),
            plain.logEvents.map(item => item[0]).join(','));
});

test('Enter inside a list within a quote is not hijacked by the quote handler', () => {
    const editor = createEditor('same');
    editor.setContent('<blockquote><ul><li>item</li></ul></blockquote>');
    const item = editor.content.childNodes[0].childNodes[0].childNodes[0];
    editor.placeCaret(item.childNodes[0], 4);
    const event = editor.pressEnter();
    assert.equal(event.defaultPrevented, false);
});

test('Enter on an empty second paragraph in a quote ends the quote', () => {
    const editor = createEditor('same');
    editor.setContent('<blockquote><p>first</p><p><br></p></blockquote>');
    const quote = editor.content.childNodes[0];
    const emptyParagraph = quote.childNodes[1];
    editor.placeCaret(emptyParagraph, 1);
    editor.pressEnter();
    assert.deepEqual(editor.content.childNodes.map(node => node.nodeName),
            ['BLOCKQUOTE', 'P'], dump(editor.content));
    assert.deepEqual(quote.childNodes.map(node => node.nodeName), ['P'],
            dump(editor.content));
});

test('Exiting an image-only quote keeps the quoted image', () => {
    const editor = createEditor('same');
    editor.setContent('<blockquote><img src="x"/><p><br></p></blockquote>');
    const quote = editor.content.childNodes[0];
    const emptyParagraph = quote.childNodes[1];
    editor.placeCaret(emptyParagraph, 1);
    editor.pressEnter();
    assert.ok(editor.content.childNodes.some(node => node.nodeName === 'BLOCKQUOTE'),
            dump(editor.content));
    assert.ok(dump(editor.content).includes('img'), dump(editor.content));
});

test('Enter in a code block adds a line and keeps editing code', () => {
    const editor = createEditor('same');
    editor.setContent('<pre><code>let x = 1;</code></pre>');
    const code = editor.content.childNodes[0].childNodes[0];
    editor.placeCaret(code.childNodes[0], 10);
    const event = editor.pressEnter();
    assert.equal(event.defaultPrevented, true);
    assert.equal(editor.content.childNodes[0].nodeName, 'PRE');
    assert.equal(code.textContent, 'let x = 1;\n'.slice(0, 10) + 'let x = 1;'.slice(10) + '\n');
    const caret = editor.selection.getRangeAt(0);
    assert.ok(code.contains(caret.startContainer));
});

test('Enter on an empty code line exits the code block and removes the line', () => {
    const editor = createEditor('same');
    editor.setContent('<pre><code>line1</code></pre>');
    const pre = editor.content.childNodes[0];
    const code = pre.childNodes[0];
    editor.placeCaret(code.childNodes[0], 5);
    editor.pressEnter();
    assert.equal(pre.nodeName, 'PRE');
    assert.equal(code.textContent, 'line1\n');
    editor.pressEnter();
    assert.deepEqual(editor.content.childNodes.map(node => node.nodeName),
            ['PRE', 'P'], dump(editor.content));
    assert.equal(code.textContent, 'line1');
    const caret = editor.selection.getRangeAt(0);
    assert.ok(editor.content.childNodes[1].contains(caret.startContainer));
});

test('Enter in an empty code block exits and removes the code block', () => {
    const editor = createEditor('same');
    editor.setContent('<pre><code></code></pre>');
    const pre = editor.content.childNodes[0];
    const code = pre.childNodes[0];
    editor.placeCaret(code, 0);
    editor.pressEnter();
    assert.deepEqual(editor.content.childNodes.map(node => node.nodeName),
            ['P'], dump(editor.content));
});

test('Enter at the start of a filled code line does not exit the code block', () => {
    const editor = createEditor('same');
    editor.setContent('<pre><code>abc</code></pre>');
    const pre = editor.content.childNodes[0];
    const code = pre.childNodes[0];
    editor.placeCaret(code.childNodes[0], 0);
    editor.pressEnter();
    assert.equal(editor.content.childNodes.length, 1);
    assert.equal(editor.content.childNodes[0].nodeName, 'PRE');
    assert.equal(code.textContent, '\nabc');
});

test('Backspace in an empty quote removes the quote and restores caret', () => {
    const editor = createEditor('same');
    editor.setContent('<p>before</p><blockquote><p><br></p></blockquote><p>after</p>');
    const quote = editor.content.childNodes[1];
    editor.placeCaret(quote.childNodes[0], 1);
    const event = editor.pressBackspace();
    assert.equal(event.defaultPrevented, true);
    assert.deepEqual(editor.content.childNodes.map(node => node.nodeName),
            ['P', 'P'], dump(editor.content));
    const caret = editor.selection.getRangeAt(0);
    assert.equal(caret.startContainer, editor.content.childNodes[0]);
    assert.equal(caret.startOffset, 1);
});

test('Backspace in an empty code block removes the block and restores caret', () => {
    const editor = createEditor('same');
    editor.setContent('<p>before</p><pre><code></code></pre><p>after</p>');
    const pre = editor.content.childNodes[1];
    editor.placeCaret(pre.childNodes[0], 0);
    const event = editor.pressBackspace();
    assert.equal(event.defaultPrevented, true);
    assert.deepEqual(editor.content.childNodes.map(node => node.nodeName),
            ['P', 'P'], dump(editor.content));
    const caret = editor.selection.getRangeAt(0);
    assert.equal(caret.startContainer, editor.content.childNodes[0]);
});

test('Backspace in the only empty quote leaves an editable paragraph', () => {
    const editor = createEditor('same');
    editor.setContent('<blockquote><p><br></p></blockquote>');
    const quote = editor.content.childNodes[0];
    editor.placeCaret(quote.childNodes[0], 1);
    const event = editor.pressBackspace();
    assert.equal(event.defaultPrevented, true);
    assert.deepEqual(editor.content.childNodes.map(node => node.nodeName),
            ['P'], dump(editor.content));
    const caret = editor.selection.getRangeAt(0);
    assert.equal(caret.startContainer, editor.content.childNodes[0]);
});

test('Backspace in non-empty quote or code block is not intercepted', () => {
    const editor = createEditor('same');
    editor.setContent('<blockquote><p>text</p></blockquote><pre><code>code</code></pre>');
    const quote = editor.content.childNodes[0];
    editor.placeCaret(quote.childNodes[0].childNodes[0], 4);
    assert.equal(editor.pressBackspace().defaultPrevented, false);
    assert.equal(editor.content.childNodes[0].nodeName, 'BLOCKQUOTE');
    const pre = editor.content.childNodes[1];
    editor.placeCaret(pre.childNodes[0].childNodes[0], 4);
    assert.equal(editor.pressBackspace().defaultPrevented, false);
    assert.equal(editor.content.childNodes[1].nodeName, 'PRE');
});

function appendTaskList(editor, itemTexts) {
    const p1 = new editor.Element('p');
    p1.appendChild(new editor.TextNode('before'));
    const ul = new editor.Element('ul');
    const items = [];
    for (const text of itemTexts) {
        const li = new editor.Element('li');
        const checkbox = new editor.Element('input');
        checkbox.setAttribute('type', 'checkbox');
        li.appendChild(checkbox);
        const body = new editor.TextNode(text || '\u00a0');
        li.appendChild(body);
        ul.appendChild(li);
        items.push({ li, checkbox, body });
    }
    const p2 = new editor.Element('p');
    p2.appendChild(new editor.TextNode('after'));
    editor.content.appendChild(p1);
    editor.content.appendChild(ul);
    editor.content.appendChild(p2);
    return { p1, ul, p2, items };
}

test('Backspace in a single empty task item removes the task list', () => {
    const editor = createEditor('same');
    const task = appendTaskList(editor, ['']);
    editor.placeCaret(task.items[0].body, 1);
    const event = editor.pressBackspace();
    assert.equal(event.defaultPrevented, true);
    assert.deepEqual(editor.content.childNodes.map(node => node.nodeName),
            ['P', 'P'], dump(editor.content));
    const caret = editor.selection.getRangeAt(0);
    assert.equal(caret.startContainer, task.p1);
});

test('Backspace in a non-empty task item is not intercepted', () => {
    const editor = createEditor('same');
    const task = appendTaskList(editor, ['task']);
    editor.placeCaret(task.items[0].body, 4);
    const event = editor.pressBackspace();
    assert.equal(event.defaultPrevented, false);
    assert.equal(editor.content.childNodes[1].nodeName, 'UL');
});

test('Backspace in an empty task item removes only that item', () => {
    const editor = createEditor('same');
    const task = appendTaskList(editor, ['first', '']);
    editor.placeCaret(task.items[1].body, 1);
    const event = editor.pressBackspace();
    assert.equal(event.defaultPrevented, true);
    assert.equal(editor.content.childNodes[1].nodeName, 'UL');
    assert.equal(editor.content.childNodes[1].childNodes.length, 1);
    assert.equal(editor.content.childNodes[1].textContent, 'first');
    const caret = editor.selection.getRangeAt(0);
    assert.ok(task.items[0].li.contains(caret.startContainer)
            || caret.startContainer === task.items[0].li);
});

test('Backspace in an empty first task item moves to previous block when available', () => {
    const editor = createEditor('same');
    const task = appendTaskList(editor, ['', 'second']);
    editor.placeCaret(task.items[0].body, 1);
    const event = editor.pressBackspace();
    assert.equal(event.defaultPrevented, true);
    assert.equal(editor.content.childNodes[1].childNodes.length, 1);
    assert.equal(editor.content.childNodes[1].textContent, 'second');
    const caret = editor.selection.getRangeAt(0);
    assert.equal(caret.startContainer, task.p1);
});

function appendTable(editor, bodyRows, cols) {
    const table = new editor.Element('table');
    const thead = new editor.Element('thead');
    const headRow = new editor.Element('tr');
    const allRows = [headRow];
    const cells = [];
    for (let c = 0; c < cols; c++) {
        const cell = new editor.Element('th');
        const text = new editor.TextNode('H' + c);
        cell.appendChild(text);
        headRow.appendChild(cell);
        if (!cells[0]) cells[0] = [];
        cells[0].push({ cell, text });
    }
    thead.appendChild(headRow);
    table.appendChild(thead);
    for (let r = 0; r < bodyRows; r++) {
        const row = new editor.Element('tr');
        const rowCells = [];
        for (let c = 0; c < cols; c++) {
            const cell = new editor.Element('td');
            const text = new editor.TextNode('R' + r + 'C' + c);
            cell.appendChild(text);
            row.appendChild(cell);
            rowCells.push({ cell, text });
        }
        const tbody = table.tBodies[0] || table.appendChild(new editor.Element('tbody'));
        tbody.appendChild(row);
        allRows.push(row);
        cells.push(rowCells);
    }
    editor.content.appendChild(table);
    return { table, allRows, cells };
}

function findTableHandle(editor, kind) {
    return editor.body.childNodes.find(node => node.nodeType === 1
            && node.classList.contains('note-table-handle')
            && node.classList.contains(kind));
}

function activateTableCell(editor, entry) {
    editor.placeCaret(entry.text, entry.text.nodeValue.length);
    editor.fireDocumentEvent('selectionchange');
}

function clickElement(element) {
    const event = {
        defaultPrevented: false,
        preventDefault() { this.defaultPrevented = true; },
        stopPropagation() {}
    };
    for (const callback of element.listeners.click || []) callback(event);
    return event;
}

test('Table row and column handles are shown for the active cell', () => {
    const editor = createEditor('same');
    const table = appendTable(editor, 1, 2);
    activateTableCell(editor, table.cells[1][0]);
    const rowHandle = findTableHandle(editor, 'row');
    const colHandle = findTableHandle(editor, 'col');
    assert.ok(rowHandle && colHandle);
    assert.equal(rowHandle.classList.contains('visible'), true);
    assert.equal(colHandle.classList.contains('visible'), true);
    assert.equal(rowHandle.childNodes.length, 3);
    assert.equal(colHandle.childNodes.length, 3);
    assert.ok(rowHandle.childNodes.every(dot => dot.classList.contains('note-table-dot')));
    assert.ok(colHandle.childNodes.every(dot => dot.classList.contains('note-table-dot')));
    assert.equal(table.cells[1][0].cell.classList.contains('note-table-active'), true);
});

test('Row handle opens a menu and inserts or deletes rows', () => {
    const editor = createEditor('same');
    const table = appendTable(editor, 1, 2);
    activateTableCell(editor, table.cells[1][0]);
    const rowHandle = findTableHandle(editor, 'row');
    const menu = editor.body.childNodes.find(node => node.nodeType === 1
            && node.id === 'note-table-menu');
    clickElement(rowHandle);
    assert.equal(menu.classList.contains('visible'), true);
    assert.equal(menu.childNodes.length, 3);

    clickElement(menu.childNodes[0]); // add row above
    assert.equal(table.table.rows.length, 3);
    assert.equal(table.table.rows[1].cells.length, 2);
    assert.equal(menu.classList.contains('visible'), false);

    // The new row is active now; add a row below it.
    clickElement(rowHandle);
    clickElement(menu.childNodes[1]);
    assert.equal(table.table.rows.length, 4);
    assert.equal(table.table.rows[2].cells.length, 2);

    // Delete the active row.
    clickElement(rowHandle);
    clickElement(menu.childNodes[2]);
    assert.equal(table.table.rows.length, 3);
    assert.equal(menu.classList.contains('visible'), false);
});

test('Column handle opens a menu and inserts or deletes columns', () => {
    const editor = createEditor('same');
    const table = appendTable(editor, 1, 2);
    activateTableCell(editor, table.cells[1][0]);
    const colHandle = findTableHandle(editor, 'col');
    const menu = editor.body.childNodes.find(node => node.nodeType === 1
            && node.id === 'note-table-menu');
    clickElement(colHandle);
    assert.equal(menu.classList.contains('visible'), true);
    assert.equal(menu.childNodes.length, 3);

    clickElement(menu.childNodes[1]); // add column right
    assert.equal(table.table.rows.length, 2);
    assert.equal(table.table.rows[0].cells.length, 3);
    assert.equal(table.table.rows[1].cells.length, 3);

    clickElement(colHandle);
    clickElement(menu.childNodes[0]); // add column left
    assert.equal(table.table.rows[0].cells.length, 4);
    assert.equal(table.table.rows[1].cells.length, 4);

    clickElement(colHandle);
    clickElement(menu.childNodes[2]); // delete column
    assert.equal(table.table.rows[0].cells.length, 3);
    assert.equal(table.table.rows[1].cells.length, 3);
});

test('Deleting the only row or column removes the table and leaves a paragraph', () => {
    const editor = createEditor('same');
    const table = appendTable(editor, 0, 1);
    activateTableCell(editor, table.cells[0][0]);
    const rowHandle = findTableHandle(editor, 'row');
    const menu = editor.body.childNodes.find(node => node.nodeType === 1
            && node.id === 'note-table-menu');
    clickElement(rowHandle);
    clickElement(menu.childNodes[menu.childNodes.length - 1]);
    assert.equal(editor.content.childNodes.some(node => node.nodeName === 'TABLE'), false);
    assert.equal(editor.content.childNodes.some(node => node.nodeName === 'P'), true);
});

test('Toggle header is offered for the first table row and moves the row between thead and tbody', () => {
    const editor = createEditor('same');
    const table = appendTable(editor, 1, 2);
    const menu = editor.body.childNodes.find(node => node.nodeType === 1
            && node.id === 'note-table-menu');
    const rowHandle = findTableHandle(editor, 'row');

    // Body row: no header toggle.
    activateTableCell(editor, table.cells[1][0]);
    clickElement(rowHandle);
    assert.equal(menu.childNodes.length, 3);
    assert.equal(menu.childNodes.some(button => /header/i.test(button.textContent)), false);

    // First (header) row: toggle item is present.
    activateTableCell(editor, table.cells[0][0]);
    clickElement(rowHandle);
    assert.equal(menu.childNodes.length, 4);
    const toggleItem = menu.childNodes.find(button => /header/i.test(button.textContent));
    assert.ok(toggleItem);

    clickElement(toggleItem);
    assert.equal(table.table.querySelector('thead'), null);
    assert.equal(table.table.tBodies.length, 1);
    assert.equal(table.table.tBodies[0].childNodes.length, 2);
    assert.equal(table.table.rows[0].parentNode, table.table.tBodies[0]);
    assert.deepEqual(table.table.rows[0].cells.map(cell => cell.nodeName),
            ['TD', 'TD']);
    assert.equal(table.table.rows[0].textContent, 'H0H1');

    // Toggle back: row returns to thead with TH cells.
    clickElement(rowHandle);
    const toggleBack = menu.childNodes.find(button => /header/i.test(button.textContent));
    assert.ok(toggleBack);
    clickElement(toggleBack);
    assert.equal(table.table.querySelector('thead').firstChild, table.table.rows[0]);
    assert.deepEqual(table.table.rows[0].cells.map(cell => cell.nodeName),
            ['TH', 'TH']);
    assert.equal(table.table.tBodies[0].childNodes.length, 1);
});

test('To-do on a non-empty line converts that line into the first task item', () => {
    const editor = createEditor('same');
    editor.setContent('<p>buy milk</p>');
    const paragraph = editor.content.childNodes[0];
    editor.placeCaret(paragraph.childNodes[0], 3);
    editor.window.noteFormat('todo');
    assert.deepEqual(editor.content.childNodes.map(node => node.nodeName),
            ['UL'], dump(editor.content));
    const list = editor.content.childNodes[0];
    assert.equal(list.childNodes.length, 1, dump(editor.content));
    const item = list.childNodes[0];
    assert.equal(item.nodeName, 'LI');
    assert.equal(item.classList.contains('note-task-item'), true);
    const checkbox = item.querySelector('input[type="checkbox"]');
    assert.ok(checkbox, dump(editor.content));
    assert.equal(checkbox.classList.contains('md-task'), true);
    assert.ok(item.textContent.includes('buy milk'), dump(editor.content));
    const caret = editor.selection.getRangeAt(0);
    assert.ok(item.contains(caret.startContainer), dump(editor.content));
});
