const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');

const source = fs.readFileSync('src/main/resources/eu/startales/spacepixels/transients/transient-report.js', 'utf8');

test('Blink compares the selected crop with its neighbours and restores it when stopped or replaced', () => {
  function pick(event) {
    const image = {src: event};
    return {
      image, dataset: {event},
      closest: () => ({querySelector: () => image, getClientRects: () => [1]}),
      addEventListener(name, fn) { this[name] = fn; },
      setAttribute(name, value) { this[name] = value; },
      getAttribute(name) { return this[name]; }
    };
  }
  const first = pick('e1'), second = pick('e2');
  const document = {
    documentElement: {removeAttribute() {}, setAttribute() {}},
    querySelectorAll: () => [first, second],
    getElementById: id => /^e\d+$/.test(id) ? {
      querySelectorAll: () => [{src: 'before'}, {src: id}, {src: 'after'}]
    } : null
  };
  let tick;
  const window = {
    document, addEventListener() {},
    setInterval(fn) { assert.equal(tick, undefined); tick = fn; return 1; },
    clearInterval() { tick = undefined; }
  };
  vm.runInNewContext(source, {window});
  first.click();
  for (const src of ['before', 'e1', 'after']) {
    tick();
    assert.equal(first.image.src, src);
  }
  second.click();
  assert.equal(first.image.src, 'e1');
  assert.equal(first['aria-pressed'], 'false');
  tick();
  second.click();
  assert.equal(second.image.src, 'e2');
  assert.equal(tick, undefined);
  first.click();
  document.hidden = true;
  tick();
  assert.equal(tick, undefined);
});

test('Detected pixels are independent of outlines and remember the selected visibility', () => {
  const values = new Map([['spacepixels.transients.outlines', 'on']]);
  const attributes = new Map();
  const control = {addEventListener(name, fn) { this[name] = fn; }};
  const document = {
    documentElement: {
      setAttribute: (key, value) => attributes.set(key, value),
      removeAttribute: key => attributes.delete(key)
    },
    querySelectorAll: () => [],
    getElementById: id => id === 'report-pixels' ? control : null
  };
  const window = {
    document, addEventListener() {},
    localStorage: {getItem: key => values.get(key), setItem: (key, value) => values.set(key, value)}
  };
  vm.runInNewContext(source, {window});
  assert.equal(control.value, 'hover');
  for (const mode of ['on', 'off', 'hover']) {
    control.value = mode;
    control.change();
    assert.equal(attributes.get('data-pixels'), mode);
    assert.equal(attributes.get('data-outlines'), 'on');
    assert.equal(values.get('spacepixels.transients.pixels'), mode);
  }
});
