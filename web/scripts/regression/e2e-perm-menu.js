/* 回归：系统管理改权限后，前端菜单按最新权限显示，无需重新登录 */
const http = require('http');
const get = p => new Promise((res, rej) => { http.get({ host: '127.0.0.1', port: 9222, path: p }, r => { let b = ''; r.on('data', c => b += c); r.on('end', () => res(JSON.parse(b))); }).on('error', rej); });
const sleep = ms => new Promise(r => setTimeout(r, ms));
const BASE = 'http://127.0.0.1:8081';

async function j(method, path, body, token) {
  const headers = {};
  if (token) headers.Authorization = 'Bearer ' + token;
  if (body) headers['Content-Type'] = 'application/json';
  const r = await fetch(BASE + path, { method, headers, body: body ? JSON.stringify(body) : undefined });
  const d = await r.json();
  return d && d.data !== undefined ? d.data : d;
}
function ck(n, ok, extra) { console.log((ok ? 'PASS ' : 'FAIL ') + n + (extra ? ' — ' + extra : '')); if (!ok) process.exitCode = 1; }

(async () => {
  let page;
  for (let i = 0; i < 40; i++) { try { page = (await get('/json/list')).find(t => t.type === 'page'); } catch (e) {} if (page) break; await sleep(300); }
  if (!page) throw new Error('CDP 无页面');
  const ws = new WebSocket(page.webSocketDebuggerUrl); let id = 0; const pend = new Map();
  const send = (m, p = {}) => new Promise((res, rej) => { const i = ++id; pend.set(i, { res, rej }); ws.send(JSON.stringify({ id: i, method: m, params: p })); });
  ws.addEventListener('message', ev => { const m = JSON.parse(ev.data); if (m.id && pend.has(m.id)) { const { res, rej } = pend.get(m.id); pend.delete(m.id); m.error ? rej(new Error(m.error.message)) : res(m.result); } });
  await new Promise(r => ws.addEventListener('open', r));
  const ev = async (e, ap = false) => { const r = await send('Runtime.evaluate', { expression: e, returnByValue: true, awaitPromise: ap }); if (r.exceptionDetails) throw new Error((r.exceptionDetails.exception || {}).description || r.exceptionDetails.text); return r.result.value; };
  await send('Runtime.enable'); await send('Page.enable');
  await send('Page.navigate', { url: 'http://127.0.0.1:8090/index.html' });
  await sleep(1200);

  const login = await j('POST', '/api/auth/login', { username: 'admin', password: '111111' });
  const token = login.token;
  ck('登录取得 token', !!token);
  await ev("localStorage.setItem('vgs_token'," + JSON.stringify(token) + ")");

  const snap = async () => {
    await ev('location.reload()');
    // 等主界面真正起来再读，避免 Cesium 加载期间读到中间态
    for (let i = 0; i < 40; i++) {
      await sleep(500);
      const ready = await ev("document.getElementById('appView').classList.contains('show') && document.querySelectorAll('#modtabbar .modtab').length>0");
      if (ready) break;
    }
    await sleep(600);
    return ev("({tabs:[...document.querySelectorAll('#modtabbar .modtab')].map(e=>e.textContent), perms:(typeof USER!=='undefined'&&USER&&USER.permissions)||[], app:document.getElementById('appView').className})");
  };

  const s1 = await snap();
  console.log('初始菜单：' + s1.tabs.join(' | '));
  ck('admin 菜单按数据库权限显示（当前无「任务规划」）', !s1.tabs.includes('任务规划') && s1.tabs.length === 5, s1.tabs.join(','));
  ck('无 "*" 权限码', !s1.perms.includes('*'), s1.perms.join(','));

  const roles = await j('GET', '/api/system/roles', null, token);
  const allPerms = await j('GET', '/api/system/permissions', null, token);
  const role = roles.find(r => r.value === 'admin');
  const original = role.perms.slice();
  // roles() 返回的 perms 是权限码（value），saveRole 接口要的是 sys_permission.id，必须转换
  const idOf = v => { const p = allPerms.find(x => x.perms === v || x.value === v); return p && p.id; };
  const saveRole = async vals => j('POST', '/api/system/roles',
    Object.assign({}, role, { perms: vals.map(idOf).filter(Boolean) }), token);

  await saveRole(original.concat('track'));
  const s2 = await snap();
  console.log('加 track 后菜单：' + s2.tabs.join(' | '));
  ck('不重新登录，刷新页面即出现「任务规划」', s2.tabs.includes('任务规划') && s2.tabs.length === 6, s2.tabs.join(','));

  await saveRole(original);
  const s3 = await snap();
  console.log('恢复后菜单：' + s3.tabs.join(' | '));
  ck('恢复原权限后菜单回到 5 项', !s3.tabs.includes('任务规划') && s3.tabs.length === 5, s3.tabs.join(','));

  ws.close();
})().catch(e => { console.error('ERROR', e); process.exit(1); });
