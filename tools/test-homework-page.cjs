// Run with node tools/test-homework-page.cjs. Set CHROMIUM_BIN to a local Chromium executable if needed.
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { pathToFileURL } = require('node:url');
const { spawnSync } = require('node:child_process');
const assert = require('node:assert/strict');

const kotlin = fs.readFileSync(path.join(__dirname, '../app/app/src/main/java/com/example/homeworkreminder/ui/HomeworkPage.kt'), 'utf8');
const source = kotlin.match(/val extract = """([\s\S]+?)"""\.trimIndent\(\)/)[1];
const row = (title, status) => `<dt><h3>${title}</h3><b class="status">${status}</b></dt>`;
const list = (...rows) => `<dl class="worksList">${rows.join('')}</dl>`;
const done = row('完成', '已交');
const encode = value => JSON.stringify(value).replace(/</g, '\\u003c');
const tests = [
  ['nested', list(done, `<div>${row('实验', '未交')}</div>`, row('实验', '待提交'), `<section hidden>${row('隐藏', '未交')}</section>`)],
  ['overlap', list(`<div>${list(row('内层', '未交'))}</div>`, done)],
  ['unmapped', list(done, '<div class="status">待交</div>')],
  ['conflict', list('<dt><h3>需重交</h3><b class="status">已提交</b><b class="status">待提交</b></dt>')],
  ['statusUnknown', list('<dt><h3>状态未知</h3><b class="status">已提交</b><b class="status">已退回</b></dt>')],
  ['error', '<main><h1>系统错误</h1>' + list(done) + '</main>'],
  ['title', list(row('系统错误', '未交'))],
  ['busy', '<main aria-busy="true">加载</main>' + list(done)],
  ['login', '<input type="password">' + list(done)],
  ['empty', list('<div class="empty">暂无作业</div>')],
  ['none', '<main>课程首页</main>'],
  ['newList', '<ul><li onclick="goTask()"><p>报告</p><span class="status">未交</span></li><li><p>另一行</p></li></ul>'],
  ['sameFrame', '', list(row('同源框内', '未交'))],
  ['loginFrame', list(done), '<input type="password">' + list(row('登录框内', '未交'))],
  ['opaqueFrame', list(done), list(row('不透明框内', '未交'))],
];
const html = `<!doctype html><meta charset="utf-8"><pre id="output"></pre><script>
const extract = new Function('location', 'return ' + ${encode(source.trim())});
const suites = ${encode(tests)}.map(([name,html,frame]) => {
  const section = document.createElement('section'); section.hidden = true;
  document.body.append(section); section.innerHTML = html;
  if (frame) {
    const iframe = document.createElement('iframe');
    if (name === 'opaqueFrame') iframe.setAttribute('sandbox','');
    iframe.srcdoc = frame; section.append(iframe);
  }
  return [name,section];
});
window.onload = () => {
  const results = {};
  for (const [name,section] of suites) {
    section.hidden = false;
    // srcdoc has a null URL origin in this file-only harness; native contentDocument still enforces same-origin access.
    results[name] = extract({protocol:'https:',hostname:'i.xuexitong.com',port:'',origin:'null'});
    section.remove();
  }
  document.getElementById('output').textContent = encodeURIComponent(JSON.stringify(results));
};
</script>`;
const edge = path.join(process.env['ProgramFiles(x86)'] || '', 'Microsoft/Edge/Application/msedge.exe');
const bin = process.env.CHROMIUM_BIN || (fs.existsSync(edge) ? edge : 'chromium');
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'homework-dom-'));
try {
  const fixture = path.join(tmp, 'fixture.html');
  fs.writeFileSync(fixture, html);
  const run = spawnSync(bin, ['--headless', '--disable-gpu', '--disable-background-networking', '--no-first-run',
    '--no-proxy-server', '--host-resolver-rules=MAP * ~NOTFOUND', `--user-data-dir=${path.join(tmp, 'profile')}`,
    '--dump-dom', pathToFileURL(fixture).href], { encoding: 'utf8', timeout: 30000 });
  if (run.error) throw run.error;
  assert.equal(run.status, 0, run.stderr);
  const report = run.stdout.match(/<pre id="output">([^<]+)<\/pre>/);
  assert.ok(report, 'Chromium did not emit fixture results');
  const results = JSON.parse(decodeURIComponent(report[1]));
  const todos = name => results[name].rows.filter(r => r.status === 'todo').map(r => r.title);
  assert.deepEqual(todos('nested'), ['实验', '实验']);
  assert.deepEqual(todos('overlap'), ['内层']);
  assert.equal(results.unmapped.partial, true);
  for (const name of ['conflict', 'statusUnknown']) {
    assert.equal(results[name].partial, true);
    assert.equal(results[name].rows[0].status, 'unknown');
  }
  for (const name of ['error', 'busy', 'login']) {
    assert.equal(results[name].pending, true);
    assert.deepEqual(results[name].rows, []);
  }
  assert.deepEqual(todos('title'), ['系统错误']);
  assert.equal(results.empty.empty, 1);
  assert.equal(results.none.lists, 0);
  assert.deepEqual(todos('newList'), ['报告']);
  assert.equal(results.newList.partial, true);
  assert.deepEqual(todos('sameFrame'), ['同源框内']);
  assert.deepEqual(todos('loginFrame'), []);
  assert.equal(results.loginFrame.pending, true);
  assert.deepEqual(todos('opaqueFrame'), []);
  assert.equal(results.opaqueFrame.partial, true);
  console.log(`${tests.length} production DOM fixtures passed`);
} finally {
  fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 4, retryDelay: 100 });
}
