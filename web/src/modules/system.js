/* 由 scripts/split-modules.js 生成，请勿手工调整分组 */
import { esc, h, head, setHint } from '../core/utils.js';
import { api } from '../core/api.js';
import { PERM_MODULE, canModule } from '../core/nav.js';
import { refreshMyPerms } from '../core/auth.js';

const SYS={logType:'op',logKw:'',logFrom:'',logTo:'',logPage:1,logSize:20,logData:null,
  users:[],roles:[],perms:[],userSel:null,roleSel:null,subTab:'user',tree:'log',sub:'op'};

function viewSystem(){return `
  <div class="pane active" id="sysLog">
    ${head('日志审计','读取老库 sys_log（操作日志）与 sys_log_login（登录日志），支持关键字、时间范围过滤与分页。4.9 万条操作日志按页加载。')}
    <div class="frow mg-query">
      <label>类型</label><select id="sysLogType" onchange="SYS.logType=this.value;SYS.logPage=1;sysLoadLogs()">
        <option value="op">操作日志</option><option value="login">登录日志</option></select>
      <label>关键字</label><input id="sysLogKw" placeholder="接口 / 用户 / IP" onkeydown="if(event.key==='Enter')sysLoadLogs()">
      <label>起止</label><input id="sysLogFrom" type="date" style="flex:0 0 120px;min-width:120px">
      <input id="sysLogTo" type="date" style="flex:0 0 120px;min-width:120px">
      <button class="btn ghost" onclick="sysLoadLogs()">查询</button></div>
    <div id="sysLogStats" class="rs-mini" style="margin-bottom:8px"></div>
    <div id="sysLogTable" class="empty">加载中…</div>
    <div id="sysLogPager" class="rs-acts" style="justify-content:flex-end"></div>
    </div>
  </div>
  <div class="pane" id="sysUser">
    ${head('用户与权限','本地实现读 sys_user / sys_role / sys_permission；密码沿用老系统双重 MD5 算法，重置后旧密码立即失效。')}
    <div class="grid3" style="margin-bottom:14px">
      <div class="stat"><div class="num" id="sysUserNum">—</div><div class="lbl">用户数</div></div>
      <div class="stat"><div class="num" id="sysRoleNum">—</div><div class="lbl">角色数</div></div>
      <div class="stat"><div class="num" id="sysPermNum">—</div><div class="lbl">权限项</div></div></div>
    <div class="tabs" style="margin-bottom:8px">
      <div class="tab active" data-sub="user" onclick="sysSetSub('user')">用户</div>
      <div class="tab" data-sub="role" onclick="sysSetSub('role')">角色</div>
      <div class="tab" data-sub="perm" onclick="sysSetSub('perm')">权限项</div></div>
    <div id="sysSubUser">
      <div class="rs-acts" style="margin-bottom:8px"><button class="btn ghost" onclick="sysOpenUserForm()">+ 新增用户</button></div>
      <div id="sysUserTable" class="empty">加载中…</div>
    </div>
    <div id="sysSubRole" style="display:none">
      <div class="rs-acts" style="margin-bottom:8px"><button class="btn ghost" onclick="sysOpenRoleForm()">+ 新增角色</button></div>
      <div id="sysRoleTable" class="empty">加载中…</div>
    </div>
    <div id="sysSubPerm" style="display:none"><div id="sysPermTable" class="empty">加载中…</div></div>
    </div>
  </div>
  <div class="pane" id="sysinteg">
    ${head('统一认证 / 权限集成扩展点')}
    <div class="log-box" style="height:auto">
      <div class="ok">认证：AuthProvider 策略（auth.mode: local | sso）— SSO Provider 骨架已留</div>
      <div class="ok">权限：JWT claims 携带 sys_permission.perms，前端据此过滤模块，后端按路径校验；admin 角色用 * 绕过</div>
      <div class="ok">审计：AuditLogPublisher 接口 — 本地落库，可加 MQ 上报大系统审计中心</div></div>
    <div id="sysAuthMode" class="rs-mini" style="margin-top:10px">认证模式探测中…</div>
    </div>
  </div>`}

function sysRenderTree(){
  const box=h('sysTree');if(!box)return;
  const nodes=[
    {k:'log',t:'日志审计',icon:'≡',children:[{k:'op',t:'操作日志'},{k:'login',t:'登录日志'}]},
    {k:'user',t:'用户与权限',icon:'◈',children:[{k:'user',t:'用户管理'},{k:'role',t:'角色管理'},{k:'perm',t:'权限项'}]},
    {k:'integ',t:'大系统集成',icon:'⬡',children:[]}
  ];
  box.innerHTML=nodes.map(n=>`
    <div class="sy-tree-n ${SYS.tree===n.k?'on':''}" onclick="sysGo('${n.k}','${n.children[0]?n.children[0].k:''}')">
      <span class="sy-ic">${n.icon}</span>${esc(n.t)}</div>
    ${n.children.map(c=>`<div class="sy-tree-c ${SYS.tree===n.k&&SYS.sub===c.k?'on':''}" onclick="sysGo('${n.k}','${c.k}')">${esc(c.t)}</div>`).join('')}
  `).join('');
}

function sysGo(tab,sub){
  SYS.tree=tab;SYS.sub=sub||'';
  const pane=tab==='log'?'sysLog':tab==='user'?'sysUser':'sysinteg';
  ['sysLog','sysUser','sysinteg'].forEach(id=>{const e=h(id);if(e)e.classList.toggle('active',id===pane)});
  if(tab==='log'){
    SYS.logType=sub==='login'?'login':'op';
    const sel=h('sysLogType');if(sel)sel.value=SYS.logType;
    SYS.logPage=1;sysLoadLogs();
  }
  if(tab==='user'&&sub)sysSetSub(sub);
  sysRenderTree();
}

function sysSetSub(t){
  SYS.subTab=t;SYS.sub=t;
  h('sysSubUser').style.display=t==='user'?'':'none';
  h('sysSubRole').style.display=t==='role'?'':'none';
  h('sysSubPerm').style.display=t==='perm'?'':'none';
  const tabs=document.querySelectorAll('#sysUser > .tabs .tab');
  tabs.forEach(x=>x.classList.toggle('active',x.dataset.sub===t));
  sysRenderTree();
}

async function afterSystem(){
  SYS.tree=SYS.tree||'log';SYS.sub=SYS.sub||'op';
  sysRenderTree();sysSetSub(SYS.subTab||'user');
  try{
    const [stats,mode]=await Promise.all([api('/api/system/logs/stats'),api('/api/auth/mode').catch(()=>null)]);
    h('sysLogStats').textContent='操作日志 '+stats.opTotal+' 条 · 登录日志 '+stats.loginTotal+' 条 · 最近操作 '+(stats.lastOp||'—')+' · 最近登录 '+(stats.lastLogin||'—');
    if(h('sysAuthMode'))h('sysAuthMode').textContent='当前认证模式：'+(mode&&mode.mode||'local');
  }catch(e){}
  await Promise.all([sysLoadLogs(),sysLoadUsers(),sysLoadRoles(),sysLoadPerms()]);
}

async function sysLoadLogs(){
  const box=h('sysLogTable');if(!box)return;
  box.className='empty';box.textContent='加载中…';
  SYS.logKw=(h('sysLogKw')||{}).value?h('sysLogKw').value.trim():'';
  SYS.logFrom=(h('sysLogFrom')||{}).value||'';
  SYS.logTo=(h('sysLogTo')||{}).value||'';
  const q=new URLSearchParams({type:SYS.logType,kw:SYS.logKw,from:SYS.logFrom,to:SYS.logTo,page:SYS.logPage,size:SYS.logSize});
  try{
    const d=await api('/api/system/logs?'+q);SYS.logData=d;
    box.className='';
    if(!d.rows.length){box.innerHTML='<div class="empty">没有匹配的日志</div>'}
    else if(SYS.logType==='op'){
      box.innerHTML='<table><tr><th>时间</th><th>方法</th><th>操作</th><th>路径</th><th>用户</th><th>IP</th><th>状态</th></tr>'+
        d.rows.map(r=>`<tr><td>${esc(String(r.acttime||'').slice(0,19))}</td><td>${esc(r.method||'')}</td>
          <td>${esc(r.actionkey||'')}</td><td title="${esc(r.requestpath||'')}">${esc(String(r.requestpath||'').slice(-42))}</td>
          <td>${esc(r.username||'')}</td><td>${esc(r.ipaddress||'')}</td><td>${r.status==='true'?'<span class="pill ok">成功</span>':'<span class="pill fail">失败</span>'}</td></tr>`).join('')+'</table>';
    }else{
      box.innerHTML='<table><tr><th>时间</th><th>用户名</th><th>类型</th><th>IP</th><th>状态</th><th>备注</th></tr>'+
        d.rows.map(r=>`<tr><td>${esc(String(r.addtime||'').slice(0,19))}</td><td>${esc(r.username||'')}</td>
          <td>${r.type==='0'?'登录':'登出'}</td><td>${esc(r.ipaddress||'')}</td>
          <td>${r.status==='0'?'<span class="pill ok">成功</span>':'<span class="pill fail">失败</span>'}</td>
          <td>${esc(r.remark||'')}</td></tr>`).join('')+'</table>';
    }
    const pages=Math.max(1,Math.ceil(d.total/d.size));
    h('sysLogPager').innerHTML=`<span class="rs-mini">共 ${d.total} 条 · 第 ${d.page}/${pages} 页</span>
      <button class="rs-btn" onclick="sysLogPage(${d.page-1})" ${d.page<=1?'disabled':''}>上一页</button>
      <button class="rs-btn" onclick="sysLogPage(${d.page+1})" ${d.page>=pages?'disabled':''}>下一页</button>`;
  }catch(e){box.textContent='加载失败：'+e.message}
}

function sysLogPage(p){SYS.logPage=Math.max(1,p);sysLoadLogs()}

async function sysLoadUsers(){
  try{SYS.users=await api('/api/system/users');
    h('sysUserNum').textContent=SYS.users.length;
    h('sysUserTable').className='';
    h('sysUserTable').innerHTML='<table><tr><th>账号</th><th>姓名</th><th>邮箱</th><th>角色</th><th>状态</th><th style="width:190px">操作</th></tr>'+
      SYS.users.map(u=>`<tr><td>${esc(u.username)}</td><td>${esc(u.realname||'')}</td><td>${esc(u.email||'')}</td>
        <td>${(u.roles||[]).map(esc).join('、')}</td><td>${u.status==='0'?'<span class="pill ok">启用</span>':'<span class="pill fail">停用</span>'}</td>
        <td><button class="rs-btn" onclick="sysOpenUserForm('${u.id}')">编辑</button>
          <button class="rs-btn" onclick="sysResetPwd('${u.id}')">密码</button>
          <button class="rs-btn danger" onclick="sysDelUser('${u.id}')">删</button></td></tr>`).join('')+'</table>';
  }catch(e){h('sysUserTable').textContent='加载失败：'+e.message}
}

async function sysLoadRoles(){
  try{SYS.roles=await api('/api/system/roles');
    h('sysRoleNum').textContent=SYS.roles.length;
    h('sysRoleTable').className='';
    h('sysRoleTable').innerHTML='<table><tr><th>名称</th><th>标识</th><th>用户</th><th>权限</th><th>备注</th><th style="width:110px">操作</th></tr>'+
      SYS.roles.map(r=>`<tr><td>${esc(r.name)}</td><td>${esc(r.value||'')}</td>
        <td>${(r.users||[]).length} 人</td><td>${(r.perms||[]).map(esc).join('、')||'—'}</td><td>${esc(r.remark||'')}</td>
        <td><button class="rs-btn" onclick="sysOpenRoleForm('${r.id}')">编辑</button>
          <button class="rs-btn danger" onclick="sysDelRole('${r.id}')">删</button></td></tr>`).join('')+'</table>';
  }catch(e){h('sysRoleTable').textContent='加载失败：'+e.message}
}

async function sysLoadPerms(){
  try{SYS.perms=await api('/api/system/permissions');
    h('sysPermNum').textContent=SYS.perms.length;
    h('sysPermTable').className='';
    h('sysPermTable').innerHTML='<table><tr><th>名称</th><th>标识</th><th>URL</th><th>权限码</th><th>排序</th><th style="width:80px">对应模块</th></tr>'+
      SYS.perms.map(p=>`<tr><td>${esc(p.name)}</td><td>${esc(p.value||'')}</td><td>${esc(p.url||'')}</td>
        <td>${esc(p.perms||'')}</td><td>${esc(p.sort==null?'':p.sort)}</td>
        <td>${esc(PERM_MODULE[p.perms||p.value]||'—')}</td></tr>`).join('')+'</table>';
  }catch(e){h('sysPermTable').textContent='加载失败：'+e.message}
}

function sysOpenModal(title,html){h('sysModalTitle').textContent=title;h('sysModalBody').innerHTML=html;h('sysModal').classList.add('show')}

function sysCloseModal(){const m=h('sysModal');if(m)m.classList.remove('show');const b=h('sysModalBody');if(b)b.innerHTML=''}

function sysF(label,key,val,opt){const o=opt||{};
  return `<div class="rs-f"><label>${label}</label><input data-k="${key}" type="${o.type||'text'}" value="${esc(val==null?'':val)}" placeholder="${esc(o.ph||'')}"></div>`}

function sysV(k){const e=document.querySelector('#sysModalBody [data-k="'+k+'"]');return e?e.value.trim():''}

function sysMsg(t,c){const m=h('sysMsg');if(m){m.textContent=t;m.className='rs-msg '+(c||'')}}

function sysRoleChecks(selected){
  return (SYS.roles||[]).map(r=>`<label class="rs-mini" style="display:flex;align-items:center;gap:5px">
    <input type="checkbox" class="sys-role-chk" value="${r.id}" ${(selected||[]).includes(r.name)?'checked':''}>${esc(r.name)}</label>`).join('');
}

function sysPermChecks(selected){
  // 按 pid 组成两级树；父节点不在权限表内时平铺展示
  const ps=SYS.perms||[];
  const roots=ps.filter(p=>!ps.some(x=>x.id===p.pid));
  const node=p=>`<div class="sy-perm-n"><label class="rs-mini" style="display:flex;align-items:center;gap:5px">
    <input type="checkbox" class="sys-perm-chk" value="${p.id}" ${(selected||[]).includes(p.perms||p.value)?'checked':''}>${esc(p.name)}</label>
    ${ps.filter(c=>c.pid===p.id).map(node).join('')}</div>`;
  return roots.map(node).join('')||'<span class="rs-mini">还没有权限项</span>';
}

function sysOpenUserForm(id){
  SYS.userSel=id||null;
  const u=id?SYS.users.find(x=>x.id===id):null;
  sysOpenModal(u?'编辑用户 · '+u.username:'新增用户', `
    <div class="rs-grid">${sysF('账号 *','username',u?u.username:'')}${sysF('姓名 *','realname',u?u.realname:'')}
      ${sysF(u?'新密码(留空不改)':'初始密码 *','password','')}${sysF('邮箱','email',u?u.email:'')}
      ${sysF('电话','phone',u?u.phone:'')}${sysF('状态(0启用/1停用)','status',u?u.status:'0')}
      ${sysF('排序','sort',u?u.sort:'0',{type:'number'})}</div>
    <div class="rs-sec">角色<span class="sp"></span></div>
    <div style="display:flex;flex-wrap:wrap;gap:6px 14px;margin-bottom:12px">${sysRoleChecks(u?u.roles:[])}</div>
    <div class="rs-acts"><button class="btn" onclick="sysSaveUser()">保存用户</button>
      <button class="rs-btn" onclick="sysCloseModal()">取消</button><div class="rs-msg" id="sysMsg"></div></div>`);
}

function sysOpenRoleForm(id){
  SYS.roleSel=id||null;
  const r=id?SYS.roles.find(x=>x.id===id):null;
  sysOpenModal(r?'编辑角色 · '+r.name:'新增角色', `
    <div class="rs-grid">${sysF('名称 *','name',r?r.name:'')}${sysF('标识','value',r?r.value:'')}
      ${sysF('备注','remark',r?r.remark:'')}${sysF('状态(0启用/1停用)','status',r?r.status:'0')}
      ${sysF('排序','sort',r?r.sort:'0',{type:'number'})}</div>
    <div class="rs-sec">权限<span class="sp"></span><span class="rs-mini">勾选后该角色用户自动获得对应模块访问权</span></div>
    <div style="display:flex;flex-wrap:wrap;gap:6px 14px;margin-bottom:12px">${sysPermChecks(r?r.perms:[])}</div>
    <div class="rs-acts"><button class="btn" onclick="sysSaveRole()">保存角色</button>
      <button class="rs-btn" onclick="sysCloseModal()">取消</button><div class="rs-msg" id="sysMsg"></div></div>`);
}

async function sysSaveUser(){
  const d={id:SYS.userSel,username:sysV('username'),realname:sysV('realname'),email:sysV('email'),phone:sysV('phone'),
    status:sysV('status'),sort:sysV('sort'),password:sysV('password'),
    roles:[...document.querySelectorAll('#sysModalBody .sys-role-chk:checked')].map(x=>x.value)};
  try{await api('/api/system/users',{method:'POST',body:JSON.stringify(d)});
    sysCloseModal();await refreshMyPerms();
    if(canModule('system')){await sysLoadUsers();await sysLoadRoles()}
    setHint('用户已保存');
  }catch(e){sysMsg('保存失败：'+e.message,'err')}
}

async function sysSaveRole(){
  const d={id:SYS.roleSel,name:sysV('name'),value:sysV('value'),remark:sysV('remark'),status:sysV('status'),sort:sysV('sort'),
    perms:[...document.querySelectorAll('#sysModalBody .sys-perm-chk:checked')].map(x=>x.value)};
  try{await api('/api/system/roles',{method:'POST',body:JSON.stringify(d)});
    sysCloseModal();await refreshMyPerms();
    if(canModule('system')){await sysLoadRoles();await sysLoadUsers()}
    setHint('角色已保存');
  }catch(e){sysMsg('保存失败：'+e.message,'err')}
}

async function sysResetPwd(id){
  const u=SYS.users.find(x=>x.id===id);
  const pwd=prompt('为「'+(u?u.username:id)+'」设置新密码（至少 6 位）：');
  if(!pwd)return;
  try{await api('/api/system/users/'+encodeURIComponent(id)+'/password',{method:'POST',body:JSON.stringify({password:pwd})});setHint('密码已重置')}
  catch(e){setHint('重置失败：'+e.message)}
}

async function sysDelUser(id){
  const u=SYS.users.find(x=>x.id===id);
  if(!confirm('确认删除用户「'+(u?u.username:id)+'」？'))return;
  try{await api('/api/system/users/'+encodeURIComponent(id),{method:'DELETE'});await refreshMyPerms();
    setHint('用户已删除');if(canModule('system'))await sysLoadUsers()}
  catch(e){setHint('删除失败：'+e.message)}
}

async function sysDelRole(id){
  const r=SYS.roles.find(x=>x.id===id);
  if(!confirm('确认删除角色「'+(r?r.name:id)+'」？'))return;
  try{await api('/api/system/roles/'+encodeURIComponent(id),{method:'DELETE'});await refreshMyPerms();
    setHint('角色已删除');if(canModule('system')){await sysLoadRoles();await sysLoadUsers()}
  }catch(e){setHint('删除失败：'+e.message)}
}

export { SYS, afterSystem, sysCloseModal, sysDelRole, sysDelUser, sysF, sysGo, sysLoadLogs, sysLoadPerms, sysLoadRoles, sysLoadUsers, sysLogPage, sysMsg, sysOpenModal, sysOpenRoleForm, sysOpenUserForm, sysPermChecks, sysRenderTree, sysResetPwd, sysRoleChecks, sysSaveRole, sysSaveUser, sysSetSub, sysV, viewSystem };
