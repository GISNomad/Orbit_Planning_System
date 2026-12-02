/* 由 scripts/split-modules.js 生成，请勿手工调整分组 */
import { cssColor, esc, h, head, setHint } from '../core/utils.js';
import { api } from '../core/api.js';
import { loadGroundStations } from './globe.js';

const RS={tab:'sat',sats:[],stations:[],groups:[],kw:'',sel:null,draft:null,sens:[],stationSats:[]};

function viewResource(){return `
  ${head('资源管理','左侧选择卫星或地面站，右侧表单编辑；卫星与传感器一并保存。')}
    <div class="rs-tabs">
      <div class="rs-tab active" data-tab="sat" onclick="rsTab(this,'sat')">卫星 / 传感器</div>
      <div class="rs-tab" data-tab="station" onclick="rsTab(this,'station')">地面站</div>
    </div>
    <div class="rs-toolbar">
      <input id="rsKw" placeholder="搜索编号 / 名称" oninput="RS.kw=this.value.trim().toLowerCase();rsRenderList()">
      <button class="rs-btn pri" onclick="rsNew()">+ 新增</button>
    </div>
    <div id="rsList"></div>`}

async function afterResource(){
  await rsLoad();
}

async function rsLoad(){
  try{
    const [sats,stations,groups]=await Promise.all([
      api('/api/resource/satellites'),api('/api/resource/stations'),api('/api/resource/groups')]);
    RS.sats=sats||[];RS.stations=stations||[];RS.groups=groups||[];
    rsRenderList();
  }catch(e){const l=h('rsList');if(l)l.innerHTML='<div class="empty">加载失败：'+esc(e.message)+'</div>'}
}

function rsTab(el,t){RS.tab=t;RS.sel=null;RS.draft=null;
  document.querySelectorAll('.rs-tab').forEach(x=>x.classList.toggle('active',x===el));
  rsRenderList();rsCloseDetail();}

function rsRenderList(){
  const box=h('rsList');if(!box)return;
  const isSat=RS.tab==='sat';
  const src=isSat?RS.sats:RS.stations;
  const list=src.filter(x=>!RS.kw||((x.sat_id||x.name||'')+'').toLowerCase().includes(RS.kw)
    ||((x.sat_name||x.code||'')+'').toLowerCase().includes(RS.kw));
  if(!list.length){box.innerHTML='<div class="empty">'+(src.length?'没有匹配项':(isSat?'还没有卫星，点「+ 新增」':'还没有地面站，点「+ 新增」'))+'</div>';return}
  box.innerHTML=list.map(x=>{
    const id=x.id,name=isSat?(x.sat_name||x.sat_id):(x.name||x.code);
    const sub=isSat
      ? `<span>${esc(x.sat_id||'')}</span><span>${x.sensorNum||0} 载荷</span><span>${x.tle_len?'TLE '+x.tle_len:'无 TLE'}</span>`+(x.isdel==='1'?'<span class="rs-off">停用</span>':'')
      : `<span>${esc(x.code||'')}</span><span>${esc(x.longitude||'')},${esc(x.latitude||'')}</span><span>${(x.sats||[]).length} 星</span>`;
    const dot=isSat?`<i class="rs-dot" style="background:${esc(cssColor(x.sat_color,x.sat_id))}"></i>`:'';
    return `<div class="rs-item ${RS.sel===id?'on':''}" data-id="${id}" onclick="rsSelect('${id}')">
      <div class="rs-item-h">${dot}<b>${esc(name||'未命名')}</b>
        <button class="rs-item-del" title="删除" onclick="event.stopPropagation();rsDelete('${id}')">×</button></div>
      <div class="rs-item-sub">${sub}</div></div>`;
  }).join('');
}

async function rsSelect(id){
  RS.sel=id;rsRenderList();
  try{
    const d=await api('/api/resource/'+(RS.tab==='sat'?'satellites':'stations')+'/'+encodeURIComponent(id));
    RS.draft=Object.assign({},d);
    RS.sens=RS.tab==='sat'?JSON.parse(JSON.stringify(d.sensors||[])):[];
    RS.stationSats=RS.tab==='station'?(d.sats||[]).map(x=>x.satellite_id):[];
    rsRenderForm();
  }catch(e){rsMsg('加载失败：'+e.message,'err')}
}

function rsNew(){
  RS.sel=null;RS.draft=RS.tab==='sat'
    ?{satColor:'rgb(70,140,220)',type:'0',sat_group:'',sort:0}
    :{minrad:'5',longitude:'116.4',latitude:'39.9'};
  RS.sens=RS.tab==='sat'?[{}]:[];RS.stationSats=[];
  rsRenderList();rsRenderForm();
}

function rsCloseDetail(silent){
  if(silent)return;RS.sel=null;RS.draft=null;rsRenderList();
  h('rsBody').innerHTML='<div class="rs-empty">从左侧列表选择一条资源，或点「新增」</div>';
  h('rsHeadTitle').textContent='资源详情';h('rsHeadSub').textContent='';
  const d=h('rsHeadDel');if(d)d.style.display='none';
}

function rsF(label,key,val,opt){
  const o=opt||{};
  const attrs=(o.readonly?'readonly ':'')+(o.type==='number'?'step="any" ':'');
  if(o.options){
    return `<div class="rs-f"><label>${label}</label><select data-k="${key}">`+
      o.options.map(x=>{const v=typeof x==='object'?x.v:x,t=typeof x==='object'?x.t:x;
        return `<option value="${esc(v)}" ${String(val)==String(v)?'selected':''}>${esc(t)}</option>`}).join('')+`</select></div>`;
  }
  return `<div class="rs-f"><label>${label}</label><input data-k="${key}" type="${o.type||'text'}" ${attrs} value="${esc(val==null?'':val)}" placeholder="${esc(o.ph||'')}"></div>`;
}

function rsMsg(t,c){const m=h('rsMsg');if(m){m.textContent=t;m.className='rs-msg '+(c||'')}}

function rsVal(key){const el=document.querySelector('#rsBody [data-k="'+key+'"]');return el?el.value.trim():''}

function rsCollect(){
  const d=Object.assign({},RS.draft);
  // id 不参与表单收集：表单里没有 data-k=id 的输入，rsVal('id') 只会返回空串，
  // 曾导致编辑被当成新增、每保存一次就多一条同编号记录。编辑时沿用 RS.draft.id。
  ['satId','satName','satNameEn','satColor','satDate','satGroup','satOwner','noradcatid','type',
   'satRectype','satWorktime','satDataTransferSpeed','satHeight','description','sort','satTle',
   'name','code','longitude','latitude','theheight','scope','util','antenna','minrad'].forEach(k=>{d[k]=rsVal(k)});
  d.sensors=RS.sens;d.sats=RS.stationSats;
  return d;
}

function rsRenderForm(){
  const isSat=RS.tab==='sat',d=RS.draft||{};
  if(!d){rsCloseDetail();return}
  h('rsHeadTitle').textContent=(RS.sel?'编辑':'新增')+(isSat?'卫星':'地面站');
  h('rsHeadSub').textContent=isSat?(d.sat_id||''):(d.code||'');
  const del=h('rsHeadDel');if(del)del.style.display=RS.sel?'':'none';
  h('rsBody').innerHTML=isSat?rsSatForm(d):rsStationForm(d);
  if(isSat&&RS.sens.length)rsRenderSens();
}

function rsSatForm(d){
  const grp=[{v:'',t:'—'}].concat(RS.groups.map(g=>({v:g,t:g})));
  return `<div class="rs-sec">基本信息<span class="sp"></span></div>
  <div class="rs-grid">
    ${rsF('卫星编号 *','satId',d.sat_id,{ph:'如 beijing2-1'})}
    ${rsF('中文名称 *','satName',d.sat_name)}
    ${rsF('英文名称','satNameEn',d.sat_name_en)}
    ${rsF('NORAD 编号','noradcatid',d.noradcatid)}
    ${rsF('所属国家 / 机构','satOwner',d.sat_owner)}
    ${rsF('分组','satGroup',d.sat_group,{options:grp})}
    ${rsF('类型','type',d.type,{options:[{v:'0',t:'光学'},{v:'1',t:'雷达'}]})}
    ${rsF('接收类型','satRectype',d.sat_rectype)}
    ${rsF('发射日期','satDate',d.sat_date?String(d.sat_date).slice(0,10):'',{type:'date'})}
    ${rsF('数传速率 (Mbps)','satDataTransferSpeed',d.sat_datatransferspeed,{type:'number'})}
    ${rsF('工作时长 (min)','satWorktime',d.sat_worktime,{type:'number'})}
    ${rsF('轨道高度 (km)','satHeight',d.sat_height)}
    ${rsF('排序','sort',d.sort==null?0:d.sort,{type:'number'})}
    <div class="rs-f"><label>显示颜色</label><div style="display:flex;gap:6px;align-items:center">
      <input type="color" class="rs-color" id="rsColorPick" value="${esc(rsHex(d.sat_color))}" oninput="document.querySelector('#rsBody [data-k=satColor]').value=this.value">
      <input data-k="satColor" value="${esc(d.sat_color||'')}" placeholder="rgb(70,140,220)" style="flex:1"></div></div>
  </div>
  <div class="rs-sec">两行根数 TLE<span class="sp"></span><span class="rs-mini">轨道线 / 条带颜色与上方显示色一致</span></div>
  <div class="rs-grid c2">
    <div class="rs-f"><label>NORAD 编号（用于在线拉取）</label>
      <div style="display:flex;gap:6px"><input id="rsNorad" value="${esc(d.noradcatid||'')}" placeholder="如 48843" style="flex:1">
      <button class="rs-btn" onclick="rsFetchTle()">在线拉取</button></div></div>
    <div class="rs-f"><label>校验结果</label><div style="display:flex;gap:6px;align-items:center">
      <div class="rs-msg" id="rsTleMsg" style="flex:1"></div><button class="rs-btn" onclick="rsCheckTle()">校验格式</button></div></div>
  </div>
  <div class="rs-f" style="margin-bottom:14px"><label>TLE 内容（名称行 + 第 1 行 + 第 2 行）</label>
    <textarea id="rsTle" data-k="satTle" rows="3" placeholder="SAT-1&#10;1 48843U ...&#10;2 48843 ...">${esc(d.satTle||d.sat_tle||'')}</textarea></div>
  <div class="rs-sec">传感器 / 载荷 <span class="rs-mini">(${RS.sens.length})</span><span class="sp"></span>
    <button class="rs-btn" onclick="rsAddSen()">+ 添加载荷</button></div>
  <div class="rs-sens-wrap"><table class="rs-sens"><thead><tr>
    <th style="width:110px">载荷编号</th><th style="width:120px">名称</th><th style="width:90px">成像模式</th>
    <th style="width:90px">类型</th><th style="width:90px">分辨率</th><th style="width:90px">幅宽(km)</th>
    <th style="width:85px">景长(s)</th><th style="width:75px">侧摆(°)</th><th style="width:75px">入射角</th><th style="width:30px"></th>
  </tr></thead><tbody id="rsSenBody"></tbody></table></div>
  <div class="rs-acts"><button class="rs-btn pri" onclick="rsSave()">保存卫星</button>
    ${RS.sel?`<button class="rs-btn" onclick="rsToggle('${RS.sel}')">${d.isdel==='1'?'启用':'停用'}</button>
    <button class="rs-btn danger" onclick="rsDelete('${RS.sel}')">删除</button>`:''}
    <div class="rs-msg" id="rsMsg"></div></div>`;
}

function rsHex(color){
  if(!color)return '#468cdc';
  const m=String(color).match(/(\d+)\s*,\s*(\d+)\s*,\s*(\d+)/);
  if(!m)return /^#[0-9a-f]{6}$/i.test(color)?color:'#468cdc';
  return '#'+[m[1],m[2],m[3]].map(x=>(+x).toString(16).padStart(2,'0')).join('');
}

function rsStationForm(d){
  const satOpts=RS.sats.map(s=>({v:s.id,t:(s.sat_name||s.sat_id)+' ('+s.sat_id+')'}));
  return `<div class="rs-sec">基本信息<span class="sp"></span></div>
  <div class="rs-grid">
    ${rsF('名称 *','name',d.name)}
    ${rsF('编码','code',d.code)}
    ${rsF('经度','longitude',d.longitude)}
    ${rsF('纬度','latitude',d.latitude)}
    ${rsF('海拔 (m)','theheight',d.theheight)}
    ${rsF('最小仰角 (°)','minrad',d.minrad)}
    ${rsF('用途','util',d.util)}
  </div>
  <div class="rs-f" style="margin-bottom:12px"><label>天线配置</label><textarea id="x" rows="2" data-k="antenna">${esc(d.antenna||'')}</textarea></div>
  <div class="rs-f" style="margin-bottom:14px"><label>接收范围 WKT（可留空）</label><textarea rows="2" data-k="scope">${esc(d.scope||'')}</textarea></div>
  <div class="rs-sec">可接收卫星<span class="sp"></span></div>
  <div style="display:flex;flex-wrap:wrap;gap:6px 14px;margin-bottom:16px">`+
    (satOpts.length?satOpts.map(o=>`<label style="font-size:11px;color:var(--sub);display:flex;align-items:center;gap:5px">
      <input type="checkbox" class="rs-sat-chk" value="${esc(o.v)}" ${RS.stationSats.includes(o.v)?'checked':''}>${esc(o.t)}</label>`).join(''):'<span class="rs-mini">还没有卫星资源</span>')+`</div>
  <div class="rs-acts"><button class="rs-btn pri" onclick="rsSave()">保存地面站</button>
    ${RS.sel?`<button class="rs-btn danger" onclick="rsDelete('${RS.sel}')">删除</button>`:''}
    <div class="rs-msg" id="rsMsg"></div></div>`;
}

function rsAddSen(){RS.sens.push({});rsRenderSens()}

function rsRenderSens(){
  const tb=h('rsSenBody');if(!tb)return;
  const sr=RS.sens;
  tb.innerHTML=sr.map((s,i)=>`<tr data-i="${i}">
    <td><input data-s="senId" value="${esc(s.sen_id||s.senId||'')}"></td>
    <td><input data-s="senName" value="${esc(s.sen_name||s.senName||'')}"></td>
    <td><input data-s="senCxms" value="${esc(s.sen_cxms||s.senCxms||'')}"></td>
    <td><input data-s="senType" value="${esc(s.sen_type||s.senType||'')}"></td>
    <td><input data-s="senResolution" value="${esc(s.sen_resolution||s.senResolution||'')}"></td>
    <td><input data-s="senWidth" type="number" value="${esc(s.sen_width||s.senWidth||'')}"></td>
    <td><input data-s="senSceneLength" type="number" value="${esc(s.sen_scenelength||s.senSceneLength||'')}"></td>
    <td><input data-s="senTilt" type="number" value="${esc(s.sen_tilt||s.senTilt||'')}"></td>
    <td><input data-s="senAngle" value="${esc(s.sen_angle||s.senAngle||'')}"></td>
    <td><button class="del" onclick="rsDelSen(${i})" title="删除">×</button></td></tr>`).join('');
}

function rsSyncSens(){
  document.querySelectorAll('#rsSenBody tr').forEach(tr=>{
    const i=+tr.dataset.i;
    tr.querySelectorAll('input[data-s]').forEach(inp=>{
      RS.sens[i][inp.dataset.s]=inp.value.trim();
    });
  });
}

function rsDelSen(i){rsSyncSens();RS.sens.splice(i,1);rsRenderSens()}

async function rsSave(){
  rsSyncSens();
  const d=rsCollect();
  if(RS.tab==='sat'){
    if(!d.satId||!d.satName){rsMsg('卫星编号和名称必填','err');return}
    // 与后端 ResourceService.saveSatellite 读取的 key 保持一致（satTle），
    // 之前写成 sat_tle 导致后端读不到，每次保存都把 TLE 清空。
    d.satTle=h('rsTle')?h('rsTle').value.trim():'';
    const sens=RS.sens.filter(s=>s.sen_id||s.senId);
    if(!sens.length){rsMsg('至少填一个载荷编号','err');return}
    d.sensors=sens;
  }else{
    if(!d.name){rsMsg('地面站名称必填','err');return}
    d.sats=[...document.querySelectorAll('.rs-sat-chk:checked')].map(x=>x.value);
  }
  try{
    const r=await api('/api/resource/'+(RS.tab==='sat'?'satellites':'stations'),
      {method:'POST',body:JSON.stringify(d)});
    RS.sel=r.id;rsMsg('已保存','ok');await rsLoad();await rsSelect(RS.sel);
    // 地面站保存后同步刷新卫星跟踪页的地面站图层缓存
    if(RS.tab!=='sat'&&typeof loadGroundStations==='function')loadGroundStations();
  }catch(e){rsMsg('保存失败：'+e.message,'err')}
}

async function rsFetchTle(){
  const n=(h('rsNorad')||{}).value?h('rsNorad').value.trim():rsVal('noradcatid');
  if(!n){rsMsg('先填 NORAD 编号','err');return}
  const msg=h('rsTleMsg');if(msg){msg.textContent='拉取中…';msg.className='rs-msg'}
  try{
    const d=await api('/api/resource/tle/fetch?norad='+encodeURIComponent(n));
    h('rsTle').value=String(d.tle||'').replace(/\r/g,'');
    if(msg){msg.textContent='拉取成功';msg.className='rs-msg ok'}
    rsCheckTle();
  }catch(e){if(msg){msg.textContent=e.message;msg.className='rs-msg err'}}
}

async function rsCheckTle(){
  const tle=h('rsTle')?h('rsTle').value:'';
  const msg=h('rsTleMsg');if(!msg)return;
  try{
    const d=await api('/api/resource/tle/check',{method:'POST',body:JSON.stringify({tle})});
    msg.textContent='✓ 有效 · NORAD '+d.norad+(d.periodMin?' · 周期 '+d.periodMin+'min':'');
    msg.className='rs-msg ok';
  }catch(e){msg.textContent='✗ '+e.message;msg.className='rs-msg err'}
}

async function rsToggle(id){
  try{await api('/api/resource/satellites/'+id+'/toggle',{method:'POST'});await rsLoad();await rsSelect(id)}catch(e){rsMsg('操作失败：'+e.message,'err')}
}

async function rsDelete(id){
  if(!id)return;
  const isSat=RS.tab==='sat';
  const item=(isSat?RS.sats:RS.stations).find(x=>x.id===id);
  const label=item?((isSat?item.sat_name:item.name)||item.sat_id||item.code||''):'';
  if(!confirm('确认删除'+(label?'「'+label+'」':'')+'？删除后不可恢复。'))return;
  try{
    await api('/api/resource/'+(isSat?'satellites':'stations')+'/'+encodeURIComponent(id),{method:'DELETE'});
    await rsLoad();
    rsCloseDetail();
    setHint('已删除'+(label?'「'+label+'」':''));
    if(!isSat&&typeof loadGroundStations==='function')loadGroundStations();
  }catch(e){rsMsg('删除失败：'+e.message,'err')}
}

export { RS, afterResource, rsAddSen, rsCheckTle, rsCloseDetail, rsCollect, rsDelSen, rsDelete, rsF, rsFetchTle, rsHex, rsLoad, rsMsg, rsNew, rsRenderForm, rsRenderList, rsRenderSens, rsSatForm, rsSave, rsSelect, rsStationForm, rsSyncSens, rsTab, rsToggle, rsVal, viewResource };
