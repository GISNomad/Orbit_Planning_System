/**
 * 回归：保存卫星不会让卫星跟踪列表多出重复项。
 * 用临时卫星验证，不碰用户已落盘的数据。
 */
const BASE = 'http://127.0.0.1:8081';
async function j(method, path, body, token) {
  const headers = {};
  if (token) headers.Authorization = 'Bearer ' + token;
  if (body) headers['Content-Type'] = 'application/json';
  const r = await fetch(BASE + path, { method, headers, body: body ? JSON.stringify(body) : undefined });
  const txt = await r.text(); let d; try { d = JSON.parse(txt); } catch (e) { d = txt; }
  if (!r.ok) throw new Error(method + ' ' + path + ' → ' + r.status + ' ' + txt);
  return d && d.data !== undefined ? d.data : d;
}
function ck(name, ok, extra) { console.log((ok ? 'PASS ' : 'FAIL ') + name + (extra ? ' — ' + extra : '')); if (!ok) process.exitCode = 1; }
const sats = token => j('GET', '/api/orbital/satellites', null, token);
const count = (list, id) => list.filter(s => s.satId === id).length;

async function main() {
  const login = await j('POST', '/api/auth/login', { username: 'admin', password: '111111' });
  const token = login.token;
  const before = await sats(token);
  const unique = new Set(before.map(s => s.satId));
  console.log('修复后接口行数 ' + before.length + '，卫星数 ' + unique.size);
  ck('接口按卫星去重（一星一行）', before.length === unique.size);
  ck('原有重复卫星已不再重复', count(before, 'beijing-3a') === 1 && count(before, 'beijing-3b') === 1,
    'beijing-3a=' + count(before, 'beijing-3a') + ' beijing-3b=' + count(before, 'beijing-3b'));

  const src = before.find(s => s.satTle);
  ck('找到带 TLE 的卫星供临时数据使用', !!src);
  if (!src) return;
  const payload = { satId: 'e2e-tmp-dup', satName: 'E2E临时', satTle: src.satTle,
    sensors: [{ senId: 'e2e-sen-1', senName: 'E2E载荷' }] };
  const created = await j('POST', '/api/resource/satellites', payload, token);
  const id = created.id;
  ck('临时卫星创建成功', !!id);

  const a1 = await sats(token);
  ck('新建后跟踪列表只出现一次', count(a1, 'e2e-tmp-dup') === 1, '出现 ' + count(a1, 'e2e-tmp-dup') + ' 次');
  for (let i = 2; i <= 4; i++) {
    await j('POST', '/api/resource/satellites', Object.assign({}, payload, { id }), token);
    const ai = await sats(token);
    ck('第 ' + i + ' 次保存后仍只有一条且总数不变',
      count(ai, 'e2e-tmp-dup') === 1 && ai.length === a1.length,
      '该星 ' + count(ai, 'e2e-tmp-dup') + ' 次 / 总数 ' + ai.length);
  }

  await j('DELETE', '/api/resource/satellites/' + id, null, token);
  const after = await sats(token);
  ck('清理临时卫星后回到原状', after.length === before.length, after.length + ' vs ' + before.length);
}
main().catch(e => { console.error('ERROR', e); process.exitCode = 1; });
