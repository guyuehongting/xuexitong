const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');
const script = fs.readFileSync(path.join(__dirname,'../app/app/src/main/assets/homework-answer-click.js'),'utf8');
function setup() {
  const page = 'https://mooc1.chaoxing.com/mooc-ans/work/phone/task-work?workId=fixture';
  const answer = 'https://mooc1.chaoxing.com/mooc-ans/work/phone/doHomeWork?workId=fixture&sig=a%2fb';
  class Element {
    textContent = '继续答题';
    hidden = false;
    parentElement = null;
    closest(selector) { return selector.startsWith('[') ? null : this; }
    getAttribute(name) { return this.attrs?.[name] ?? null; }
    getClientRects() { return this.hidden ? [] : [{}]; }
    matches(selector) { return this.kind === "div" && selector.startsWith("div[onclick]"); }
  }
  const button = new Element(), unrelated = new Element(); unrelated.textContent = '提交';
  const nodes = [button, unrelated], handlers = new Set(), navigated = [];
  const window = {addEventListener: (_, fn) => handlers.add(fn), removeEventListener: (_, fn) => handlers.delete(fn)};
  window.top = window;
  const location = {href: page, assign: value => navigated.push(value)};
  const install = vm.runInNewContext(`(${script})`, {URL, window, location, Element, document: {querySelectorAll: () => nodes}, getComputedStyle: () => ({visibility:'visible', display:'block', opacity:'1', pointerEvents:'auto'})});
  function click(target, overrides = {}) {
    let prevented = false;
    for (const handler of handlers) handler({isTrusted:true, cancelable:true, button:0, composedPath:()=>[target], preventDefault:()=>{prevented=true;}, stopImmediatePropagation(){}, ...overrides});
    return prevented;
  }
  return {install: () => install(page, answer), window, location, nodes, button, unrelated, navigated, answer, click, Element};
}
test('installs once and intercepts only the trusted direct click', () => {
  const f = setup();
  assert.equal(f.install(), 'installed'); assert.equal(f.install(), 'installed');
  assert.equal(f.click(f.button,{isTrusted:false}), false);
  assert.equal(f.click(f.unrelated), false);
  assert.equal(f.click(f.button), true);
  assert.deepEqual(f.navigated,[f.answer]);
});
test('fails closed for invisible, ambiguous, replaced or wrong-page controls', () => {
  const f = setup();
  f.button.hidden = true; assert.equal(f.install(),'missing');
  f.button.hidden = false; f.nodes.push(new f.Element()); assert.equal(f.install(),'ambiguous');
  f.nodes.pop(); assert.equal(f.install(),'installed');
  f.nodes[0] = new f.Element(); assert.equal(f.click(f.nodes[0]),false);
  f.nodes[0] = f.button; f.location.href += '&changed=1'; assert.equal(f.click(f.button),false);
  assert.deepEqual(f.navigated,[]);
});
test('inline div needs a nonblank handler and a nonblank exact label', () => {
  const f = setup();
  f.button.kind = 'div';
  f.button.attrs = {onclick:' '}; assert.equal(f.install(), 'missing');
  f.button.attrs = {onclick:'fixture()', 'aria-label':'继续答题'};
  f.button.textContent = ' '; assert.equal(f.install(), 'missing');
  f.button.textContent = '继续答题'; assert.equal(f.install(), 'installed');
  assert.equal(f.click(f.button), true);
});
