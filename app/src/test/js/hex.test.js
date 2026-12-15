const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const script = fs.readFileSync(path.join(__dirname, '../../main/assets/hex.js'), 'utf8');

function openHex(bytes, editable) {
    class Element {
        constructor(tag) {
            this.tag = tag;
            this.attributes = {};
            this.children = [];
            this.handlers = {};
            this.style = {};
            this.innerHTML = '';
            this.textContent = '';
        }
        setAttribute(name, value) { this.attributes[name] = String(value); }
        getAttribute(name) { return this.attributes[name] ?? null; }
        appendChild(child) { this.children.push(child); }
        addEventListener(name, callback) { this.handlers[name] = callback; }
        getBoundingClientRect() { return { top: 0, height: 18, width: 70 }; }
        trigger(name, event = {}) { this.handlers[name](event); }
    }
    const root = new Element('div');
    root.setAttribute('data-size', bytes.length);
    root.setAttribute('data-editable', editable);
    const encoded = new Element('script');
    encoded.textContent = Buffer.from(bytes).toString('base64');
    const calls = [];
    const window = {
        pageYOffset: 0,
        innerHeight: 600,
        addEventListener() {},
        requestAnimationFrame(callback) { callback(); },
        scrollTo() {},
        HexEditor: { request(...args) { calls.push(args); } }
    };
    const document = {
        documentElement: { clientWidth: 1000 },
        getElementById(id) { return id === 'hex' ? root : encoded; },
        createElement(tag) { return new Element(tag); }
    };
    vm.runInNewContext(script, {
        window, document, Uint8Array, TextEncoder, atob, isFinite
    });
    const find = (element, className) => {
        if (element.className === className) return element;
        for (const child of element.children) {
            const result = find(child, className);
            if (result) return result;
        }
        return null;
    };
    return { window, calls, rows: find(root, 'hex-rows'),
        insert: find(root, 'hex-button hex-insert'),
        append: find(root, 'hex-button hex-append'), Element };
}

test('editable hex shows byte colors and ASCII, and edits both columns', () => {
    const { window, calls, rows, insert, append, Element } = openHex([0, 65, 255], true);
    assert.match(rows.innerHTML, /class="b0" data-index="0">00/);
    assert.match(rows.innerHTML, /class="bp" data-index="1" data-ascii="true">A/);
    assert.match(rows.innerHTML, /class="bx" data-index="2">ff/);
    const ascii = new Element('span');
    ascii.setAttribute('data-index', 1);
    ascii.setAttribute('data-ascii', 'true');
    rows.trigger('click', { target: ascii });
    assert.deepEqual(calls.pop(), [1, true, false]);
    insert.trigger('click');
    assert.deepEqual(calls.pop(), [1, false, true]);
    append.trigger('click');
    assert.deepEqual(calls.pop(), [3, false, true]);
    window.hexReplaceByte(1, 1, 66);
    assert.match(rows.innerHTML, /data-index="1">42/);
    assert.match(rows.innerHTML, /data-index="1" data-ascii="true">B/);
    window.hexReplaceByte(1, 0, 67);
    assert.match(rows.innerHTML, /data-index="1" data-ascii="true">C/);
    window.hexReplaceByte(1, 1, -1);
    assert.match(rows.innerHTML, /data-index="1" data-ascii="true">B/);
});

test('preview has no editing controls, and empty files allow insertion', () => {
    const preview = openHex([65], false);
    assert.equal(preview.insert, null);
    assert.equal(preview.window.hexReplaceByte, undefined);
    assert.doesNotMatch(preview.rows.innerHTML, /data-index/);
    const empty = openHex([], true);
    empty.insert.trigger('click');
    assert.deepEqual(empty.calls.pop(), [0, false, true]);
    empty.window.hexReplaceByte(0, 0, 90);
    assert.match(empty.rows.innerHTML, /data-index="0" data-ascii="true">Z/);
});
