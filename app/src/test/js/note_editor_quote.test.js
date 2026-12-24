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
        }
        setAttribute(name, value) { this.attributes[name] = String(value); }
        getAttribute(name) { return name in this.attributes ? this.attributes[name] : null; }
        hasAttribute(name) { return name in this.attributes; }
        removeAttribute(name) { delete this.attributes[name]; }
        get className() { return this.attributes.class || ''; }
        set className(value) { this.attributes.class = value; }
        get classList() {
            const self = this;
            return {
                add() {}, remove() {}, contains() { return false; }
            };
        }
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
        set innerHTML(value) { this._innerHTML = String(value); }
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
        closest() { return null; }
        querySelector() { return null; }
        querySelectorAll(selector) {
            const found = [];
            const walk = (node) => {
                for (const child of node.childNodes) {
                    if (child.nodeType !== 1) continue;
                    if (child.nodeName.toLowerCase() === selector.toLowerCase()) found.push(child);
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
        documentElement: { lang: 'en' },
        body,
        getElementById(id) { return id === 'note-content' ? content : null; },
        createElement(tag) { return new Element(tag); },
        createTextNode(text) { return new TextNode(text); },
        createRange() { return new Range(); },
        addEventListener() {},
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
    return { content, selection, setContent, placeCaret, pressEnter, pressBackspace,
        logEvents, Element, Range, TextNode };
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
