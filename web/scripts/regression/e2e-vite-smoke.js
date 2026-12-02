/* Vite 拆包后冒烟：登录 → 恢复 → 菜单 → 卫星跟踪列表 → 模块切换 */
const http = require('http');
const get = p => new Promise((res, rej) => { http.get({ host: '127.0.0.1', port: 9222, path: p }, r => { let b = ''; r.on('data', c => b += c); r.on('end', () => res(JSON.parse(b))); }).on('error', rej); });
const sleep = ms => new Promise(r => setTimeout(r, ms));
function ck(n, ok, extra) { console.log((ok ? 'PASS ' : 'FAIL ') + n + (extra ? ' — ' + extra : '')); if (!ok) process.exitCode = 1; }

(async () => {
  let page;
  for (let i = 0; i < 40; i++) { try { page = (await get('/json/list')).find(t => t.type === 'page'); } catch (e) {} if (page) break; await sleep(300); }
  const ws = new WebSocket(page.webSocketDebuggerUrl); let id = 0; const pend = new Map();
  const errors = [];
  const send = (m, p = {}) => new Promise((res, rej) => { const i = ++id; pend.set(i, { res, rej }); ws.send(JSON.stringify({ id: i, method: m, params: p })); });
  ws.addEventListener('message', ev => {
    const m = JSON.parse(ev.data);
    if (m.method === 'Runtime.exceptionThrown') errors.push((m.params.exceptionDetails.exception || {}).description || m.params.exceptionDetails.text);
    if (m.method === 'Runtime.consoleAPICalled' && m.params.type === 'error') errors.push(m.params.args.map(a => a.value || a.description).join(' '));
    if (m.id && pend.has(m.id)) { const { res, rej } = pend.get(m.id); pend.delete(m.id); m.error ? rej(new Error(m.error.message)) : res(m.result); }
  });
  await new Promise(r => ws.addEventListener('open', r));
  const ev = async (e, ap = false) => { const r = await send('Runtime.evaluate', { expression: e, returnByValue: true, awaitPromise: ap }); if (r.exceptionDetails) throw new Error((r.exceptionDetails.exception || {}).description || r.exceptionDetails.text); return r.result.value; };
  await send('Runtime.enable'); await send('Page.enable');
  await send('Page.navigate', { url: 'http://127.0.0.1:8090/index.html' }); await sleep(1500);
  const token = await ev(`fetch('http://127.0.0.1:8081/api/auth/login',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({username:'admin',password:'111111'})}).then(r=>r.json()).then(d=>{localStorage.setItem('vgs_token',d.token);return d.token})`, true);
  ck('登录取得 token', !!token);
  await ev('location.reload()');
  for (let i = 0; i < 40; i++) { await sleep(500); const ok = await ev("document.getElementById('appView').classList.contains('show') && document.querySelectorAll('#modtabbar .modtab').length>0"); if (ok) break; }
  await sleep(1500);
  const s = await ev(`({
    app:document.getElementById('appView').className,
    tabs:[...document.querySelectorAll('#modtabbar .modtab')].map(e=>e.textContent),
    satRows:document.querySelectorAll('#trSatList .sat-table tbody tr').length,
    user:document.getElementById('userName').textContent,
    cesium:typeof CESIUM_VIEWER!=='undefined'&&!!CESIUM_VIEWER,
    globe:typeof PerspectiveTransform!=='undefined'
  })`);
  console.log('状态：' + JSON.stringify(s));
  ck('主界面显示', s.app.includes('show'));
  const needed = ['卫星跟踪', '覆盖仿真', '任务管理', '资源管理', '系统管理'];
  ck('菜单按权限渲染', needed.every(t => s.tabs.includes(t)) && s.tabs.length >= needed.length, s.tabs.join('/'));
  ck('卫星列表已渲染', s.satRows > 0, s.satRows + ' 行');
  ck('Cesium 初始化', s.cesium);
  ck('PerspectiveTransform 模块加载', s.globe);
  // 切到资源管理再切回跟踪，验证模块切换桥接
  await ev(`navigate('resource')`); await sleep(800);
  const rs = await ev(`document.getElementById('rsPane').classList.contains('show')`);
  ck('资源管理面板可切换', rs);
  await ev(`navigate('track')`); await sleep(800);
  await ev(`navigate('system')`); await sleep(800);
  const sy = await ev(`document.getElementById('sysPane').classList.contains('show')`);
  ck('系统管理面板可切换', sy);
  ck('无 JS 运行时错误', errors.length === 0, errors.slice(0, 3).join(' | '));
  ws.close();
})().catch(e => { console.error('ERROR', e); process.exit(1); });
