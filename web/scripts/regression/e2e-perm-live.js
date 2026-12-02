/**
 * 验证权限配置实时生效（无需重新登录）：
 * 1. admin 登录后的权限 = 数据库 sys_role_permission 实际配置（不再写死 "*"）
 * 2. 改 admin 角色权限后，同一个 token 调 /api/auth/me 立即看到新权限
 * 3. 接口鉴权也按最新权限放行/拒绝
 * 4. 测试结束恢复原权限，不留残留数据
 */
const BASE = 'http://127.0.0.1:8081';

async function call(method, path, body, token) {
  const headers = {};
  if (token) headers.Authorization = 'Bearer ' + token;
  if (body) headers['Content-Type'] = 'application/json';
  const res = await fetch(BASE + path, { method, headers, body: body ? JSON.stringify(body) : undefined });
  const txt = await res.text();
  let d; try { d = JSON.parse(txt); } catch (e) { d = txt; }
  return { status: res.status, data: d && d.data !== undefined ? d.data : d };
}
function ck(name, ok, extra) { console.log((ok ? 'PASS ' : 'FAIL ') + name + (extra ? ' — ' + extra : '')); if (!ok) process.exitCode = 1; }

async function main() {
  const login = await call('POST', '/api/auth/login', { username: 'admin', password: '111111' });
  if (login.status !== 200 || !login.data.token) { ck('admin 登录', false, JSON.stringify(login.data)); return; }
  const token = login.data.token;

  const me0 = await call('GET', '/api/auth/me', null, token);
  const p0 = (me0.data.permissions || []).slice().sort();
  console.log('admin 当前权限：' + p0.join(', '));
  ck('admin 权限来自数据库（无 "*" 后门）', !p0.includes('*'), p0.join(','));

  const roles = await call('GET', '/api/system/roles', null, token);
  const adminRole = roles.data.find(r => r.value === 'admin');
  ck('找到 admin 角色', !!adminRole);
  if (!adminRole) return;
  const perms = (await call('GET', '/api/system/permissions', null, token)).data;
  const idOf = v => { const p = perms.find(x => x.perms === v || x.value === v); return p && p.id; };

  const hadTrack = p0.includes('track');
  // 先验证无 track 时接口被拒（仅验证拒绝场景，不会真的生成条带）
  if (!hadTrack) {
    const strip = await call('POST', '/api/tasks/strip/generate', {}, token);
    ck('无 track 权限时受限接口返回 403', strip.status === 403, 'status=' + strip.status + ' body=' + JSON.stringify(strip.data));
  } else {
    console.log('SKIP 无 track 权限的接口拒绝验证（当前 admin 已配置 track）');
  }
  // 当前库里 admin 缺 track：验证加入后同 token 立刻生效
  const newVals = hadTrack ? p0.filter(x => x !== 'track') : p0.concat('track');
  const newIds = newVals.map(idOf).filter(Boolean);
  const payload = { id: adminRole.id, name: adminRole.name, value: adminRole.value,
    remark: adminRole.remark, status: adminRole.status, sort: adminRole.sort, perms: newIds };

  const saved = await call('POST', '/api/system/roles', payload, token);
  ck('保存角色权限', saved.status === 200 && saved.data && saved.data.id, JSON.stringify(saved.data));

  const me1 = await call('GET', '/api/auth/me', null, token);
  const p1 = (me1.data.permissions || []).slice().sort();
  ck('不重新登录，权限立即变化', JSON.stringify(p1) === JSON.stringify(newVals), '期望 ' + newVals.join(',') + ' 实际 ' + p1.join(','));

  // 恢复原权限
  const restore = await call('POST', '/api/system/roles', Object.assign({}, payload, { perms: p0.map(idOf).filter(Boolean) }), token);
  const me2 = await call('GET', '/api/auth/me', null, token);
  const p2 = (me2.data.permissions || []).slice().sort();
  ck('测试后恢复原权限', restore.status === 200 && JSON.stringify(p2) === JSON.stringify(p0), '实际 ' + p2.join(','));
}
main().catch(e => { console.error('ERROR', e); process.exitCode = 1; });
