// Run from any directory: node tools/test-homework-worklink.cjs
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const { runInNewContext } = require('node:vm');
const assert = require('node:assert/strict');
const source = readFileSync(join(__dirname, '../app/app/src/main/java/com/example/homeworkreminder/ui/HomeworkPage.kt'), 'utf8')
  .split('val findWorkLink = """')[1].split('"""')[0];
const location = new URL('https://i.xuexitong.com/base');
const document = { location, defaultView: { getComputedStyle: () => ({ visibility: 'visible', opacity: '1' }) } };
const link = (innerText, href, hidden = false) => ({ innerText, href, hidden, ownerDocument: document,
  getClientRects: () => [{}], closest: () => null, hasAttribute: () => false });
function run(links) {
  document.querySelectorAll = selector => selector === 'a[href]' ? links : [];
  return runInNewContext(source, { URL, location, window: { document } });
}
const work = new URL('/work', location).href;
assert.equal(run([link('作业说明', work), link('作业列表', work, true)]), null);
const chosen = run([link('我的作业', new URL('/other', location).href), link('作业（2）', work)]);
assert.equal(chosen.href, work);
assert.equal(chosen.category, '作业');
console.log('2 production work-link fixtures passed');
