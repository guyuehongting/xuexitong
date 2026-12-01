const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');
const script = fs.readFileSync(path.join(__dirname, '../app/app/src/main/assets/homework-answer-click.js'), 'utf8');

const shim = `
  const page = 'https://mooc1.chaoxing.com/mooc-ans/work/phone/task-work?workId=fixture&courseId=c&classId=b';
  const answer = 'https://mooc1.chaoxing.com/mooc-ans/work/phone/doHomeWork?workId=fixture&courseId=c&classId=b&sig=a%2fb';
  const nodes = [];
  const navigated = [];
  let handlers = [];
  let replacedCount = 0;
  class Element {
    constructor(tag = 'DIV') {
      this.tagName = tag; this.attrs = {}; this.value = '';
      this.parentElement = null; this.hidden = false; this.disabled = false; this.form = null;
      this.childNodes = tag === 'INPUT' ? [] : [{nodeType: 3, nodeValue: '继续答题'}];
      const self = this;
      this.parentNode = { replaceChild(next, old) {
        if (old !== self) return;
        const index = nodes.indexOf(self);
        if (index < 0) return;
        nodes[index] = next; next.parentElement = self.parentElement; replacedCount += 1;
      } };
    }
    get textContent() { return this.childNodes.map(node => node.nodeValue).join(''); }
    getAttribute(name) { return this.attrs[name] ?? null; }
    setAttribute(name, value) { this.attrs[name] = String(value); }
    hasAttribute(name) { return name in this.attrs; }
    get attributes() { return Object.entries(this.attrs).map(([name, value]) => ({name, value})); }
    closest() { return null; }
    querySelector() { return null; }
    contains(node) { for (; node; node = node.parentElement) if (node === this) return true; return false; }
    getClientRects() { return this.hidden ? [] : [{width: 80, height: 32}]; }
    matches(selector) { return selector === ':disabled' ? this.disabled : false; }
  }
  const window = { addEventListener(name, fn) { if (name === 'click') handlers.push(fn); }, removeEventListener() {} };
  window.top = window;
  const location = { href: page, assign(value) { navigated.push(value); } };
  const document = {
    querySelectorAll: () => nodes,
    createElement: () => new Element('INPUT'),
    elementFromPoint: () => nodes[0],
  };
  const getComputedStyle = () => ({ visibility: 'visible', display: 'block', opacity: '1', pointerEvents: 'auto' });
  const install = (${script});
  function addButton(value = '继续答题', type = 'button') {
    const element = new Element('INPUT');
    element.attrs = { type, value, onclick: 'site()' };
    element.value = value;
    nodes.push(element);
    return element;
  }
  function click(target, overrides = {}) {
    let prevented = false;
    for (const handler of handlers) handler(Object.assign({
      isTrusted: true, cancelable: true, button: 0, detail: 0,
      composedPath: () => { const out = []; for (let node = target; node; node = node.parentElement) out.push(node); return out; },
      preventDefault() { prevented = true; }, stopImmediatePropagation() {},
    }, overrides));
    return prevented;
  }
`;

function setup() {
  const context = vm.createContext({URL});
  vm.runInContext(shim, context);
  return {
    install: () => vm.runInContext('install(page, answer)', context),
    addButton: (...args) => vm.runInContext(`addButton(${args.map(a => JSON.stringify(a)).join(',')})`, context),
    click: (index, overrides = {}) => vm.runInContext(`click(nodes[${index}], ${JSON.stringify(overrides)})`, context),
    node: index => vm.runInContext(`nodes[${index}]`, context),
    count: () => vm.runInContext('nodes.length', context),
    replaced: () => vm.runInContext('replacedCount', context),
    navigated: () => vm.runInContext('navigated', context),
    form: () => vm.runInContext('nodes[0].form = {}', context),
    disable: () => vm.runInContext('nodes[0].disabled = true', context),
    hide: () => vm.runInContext('nodes[0].hidden = true', context),
    tamper: () => vm.runInContext("location.href = page + '&tampered=1'", context),
  };
}

test('replaces the unique visible input[type=button] with a safe control', () => {
  const f = setup();
  f.addButton();
  assert.equal(f.install(), 'installed:replaced');
  assert.equal(f.replaced(), 1);
  const safe = f.node(0);
  assert.equal(safe.getAttribute('onclick'), null);
  assert.equal(safe.getAttribute('value'), '继续答题');
  assert.equal(safe.getAttribute('data-profer-answer-control'), '1');
  assert.equal(f.click(0), true);
  assert.equal(f.navigated().join('|'), 'https://mooc1.chaoxing.com/mooc-ans/work/phone/doHomeWork?workId=fixture&courseId=c&classId=b&sig=a%2fb');
  // 重复挂载不再替换，也不会重复导航拦截。
  assert.equal(f.install(), 'installed:kept');
  assert.equal(f.replaced(), 1);
});

test('fails closed on submit, form-bound, disabled, hidden or ambiguous controls', () => {
  let f = setup(); f.addButton('继续答题', 'submit'); assert.equal(f.install(), 'missing:kept');
  assert.equal(f.replaced(), 0);
  f = setup(); f.addButton(); f.form(); assert.equal(f.install(), 'missing:kept');
  f = setup(); f.addButton(); f.disable(); assert.equal(f.install(), 'missing:kept');
  f = setup(); f.addButton(); f.hide(); assert.equal(f.install(), 'missing:kept');
  f = setup(); f.addButton('提交'); assert.equal(f.install(), 'missing:kept');
  const other = setup(); other.addButton(); other.addButton(); assert.equal(other.install(), 'ambiguous:kept');
  assert.equal(other.replaced(), 0);
});

test('ignores untrusted clicks and identity-mismatched pages', () => {
  const f = setup();
  f.addButton();
  f.install();
  assert.equal(f.click(0, {isTrusted: false}), false);
  assert.equal(f.click(0, {detail: 1}), true);
  assert.equal(f.navigated().length, 1);
  f.tamper();
  assert.equal(f.click(0), false);
  assert.equal(f.navigated().length, 1);
  assert.equal(f.count(), 1);
});
