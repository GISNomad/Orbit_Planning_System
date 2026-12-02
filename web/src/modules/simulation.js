/* 由 scripts/split-modules.js 生成，请勿手工调整分组 */
import { cssColor, esc, fmtTilt, fmtTime, h, head, satColorOf, setHint } from '../core/utils.js';
import { api } from '../core/api.js';
import { bindPlPick } from './planning.js';
import { setGlobeStat } from '../core/nav.js';
import { parseWktPolygons, refreshGlobeLayers } from './globe.js';
import { state } from '../core/state.js';

function viewSimulation(){return `
  ${head('任务区','工具条的绘制 / 框选 / 上传 / 行政区划与这里是同一个「当前范围」，选完自动同步到本页。')}
    <div class="frow"><label>任务区 WKT</label><input class="fld-in" id="simWkt" value="POLYGON((107.2 44.0,108.6 44.0,108.6 45.2,107.2 45.2,107.2 44.0))"></div>
    <div class="frow" style="gap:8px;flex-wrap:wrap">
      <button class="btn ghost" style="padding:6px 11px;font-size:12px" onclick="simUseScope()">取当前地图范围</button>
      <button class="btn ghost" style="padding:6px 11px;font-size:12px" onclick="mapTool('poly')">球上绘制</button>
      <button class="btn ghost" style="padding:6px 11px;font-size:12px" onclick="mapTool('upload')">上传 shp / GeoJSON</button>
      <span id="simScopeTag" style="font-size:11px;color:var(--dim)"></span>
    </div>
  </div>
  ${head('参与卫星与侧摆上限','侧摆上限默认取该星登记的最大侧摆角，由使用者按任务需要自行调小。不同轨道高度的最佳侧摆范围不同，系统不替你收窄；填 0 表示只拍星下点。')}
    <div id="simSatList" class="sim-sat"><div class="empty">加载中…</div></div>
  </div>
  ${head('运行','从当前时刻起持续规划，直到任务区被完全覆盖（最长 30 天）。顺序与贪心按轮次推进；第三种在贪心解上再做冗余剔除、碎带合并，并把最后零点几个百分点的碎块补到 100%，覆盖率不低于前两种，条带数一般更少。仿真完成后自动保存为历史任务，可在「任务管理」查看任务区、卫星配置与条带明细。')}
    <div class="algo-pick" id="simAlgoPick">
      <label class="algo-opt on" onclick="pickAlgo(this)">
        <input type="radio" name="simAlgo" value="sequential" checked>
        <span class="t">顺序算法</span>
        <span class="d">按过境时间逐次取最优条带，时间严格递增</span>
      </label>
      <label class="algo-opt" onclick="pickAlgo(this)">
        <input type="radio" name="simAlgo" value="greedy">
        <span class="t">贪心算法</span>
        <span class="d">每轮取新增覆盖最多的条带，条带数通常更少</span>
      </label>
      <label class="algo-opt" onclick="pickAlgo(this)">
        <input type="radio" name="simAlgo" value="greedy-ls">
        <span class="t">贪心 + 局部搜索 <i class="tag-rec">推荐</i></span>
        <span class="d">贪心解再做冗余剔除与碎带合并，补全最后碎块到 100%，条带数最少</span>
      </label>
    </div>
    <div style="display:flex;gap:10px;align-items:center;margin-bottom:10px">
      <button class="btn" id="btnSim" onclick="submitSim()">开始全覆盖仿真</button>
      <button class="btn ghost" id="btnCancel" onclick="cancelSim()" disabled>取消任务</button>
    </div>
  </div>
  <div class="card" id="simProgressCard" style="display:none">
    <h3>任务进度</h3>
    <div class="progress-wrap"><div class="progress"><div class="bar" id="simBar"></div></div>
      <div class="progress-txt"><span id="simMsg">—</span><span id="simPct">0%</span></div></div>
    <div id="simTaskMeta" style="font-size:11px;color:var(--dim)"></div>
  </div>
  <div class="card" id="simResultCard" style="display:none">
    <h3>仿真结果</h3>
    <div class="sim-algo-tag" id="simAlgoTag"></div>
    <div class="sim-warn" id="simWarn"></div>
    <div class="sim-optlog" id="simOptLog" style="display:none"></div>
    <div class="grid3">
      <div class="stat"><div class="num" id="rCover">—</div><div class="lbl">覆盖率</div></div>
      <div class="stat"><div class="num" id="rStripe">—</div><div class="lbl">条带数</div></div>
      <div class="stat"><div class="num" id="rScene">—</div><div class="lbl">总景数</div></div>
    </div>
    <div class="mapbox" id="simMap" style="margin-top:14px"><div class="ph" id="simMapPh">地图初始化中…</div>
      <div class="legend"><div><i style="background:#c0392b"></i>任务区</div><div><i style="background:#2b8cbe"></i>覆盖条带(相交后)</div><div><i style="background:#7f8c8d"></i>未覆盖区</div></div>
    </div>
    <div id="simStripeTable" style="margin-top:14px"></div>
    <div class="sim-save" id="simSaveRow">
      <input id="simName" class="fld-in" placeholder="任务名称（留空自动生成）">
      <button class="btn" id="btnSimSave" onclick="simSave()">保存为任务</button>
    </div>
    <div class="sim-saved" id="simSavedTag"></div>
  </div>`}

async function afterSimulation(){
  try{
    state.SATS=await api('/api/orbital/satellites');
    renderSimSats();
    syncSimScopeTag();
  }catch(e){}
  bindPlPick();
}

function satMaxTilt(s){
  const v=Number(s.senTilt||0)>0?s.senTilt:(Number(s.senAngle||0)>0?s.senAngle:5);
  return Math.max(1,Math.round(v));
}

function satRevPerDay(s){
  const raw=String(s.satTle||'').replace(/\r/g,'').split('\n').map(x=>x.trim()).filter(Boolean);
  if(!raw.length)return null;
  let l2='';
  if(raw.length>=3&&raw[0].startsWith('1 '))l2=raw[1];
  else if(raw.length>=2)l2=raw[raw.length-1];
  const rev=parseFloat((l2||'').substr(52,11));
  return isFinite(rev)&&rev>0?rev:null;
}

function satIsSync(s){
  const r=satRevPerDay(s);
  return r!==null&&r>=0.9&&r<=1.1;
}

function satPeriodText(s){
  const r=satRevPerDay(s);if(r===null)return '';
  const min=1440/r;
  return min>=180?(min/60).toFixed(1)+'h':Math.round(min)+'min';
}

function pickAlgo(el){
  document.querySelectorAll('#simAlgoPick .algo-opt').forEach(o=>o.classList.remove('on'));
  el.classList.add('on');
  const r=el.querySelector('input');if(r)r.checked=true;
}

function curAlgo(){
  const r=document.querySelector('#simAlgoPick input[name=simAlgo]:checked');
  return r?r.value:'sequential';
}

function renderSimSats(){
  const box=h('simSatList');if(!box)return;
  if(!state.SATS||!state.SATS.length){box.innerHTML='<div class="empty">没有可用卫星</div>';return}
  box.innerHTML=state.SATS.map(s=>{
    const mx=satMaxTilt(s),sync=satIsSync(s),per=satPeriodText(s);
    const on=!sync;
    const meta=[esc(s.senName||''),(s.senWidth/1000).toFixed(0)+'km',per,sync?'同步轨道':''].filter(Boolean).join(' · ');
    const right=sync
      ? `<span class="sync-tag" title="星下点近乎静止，条带会退化成零长度，不参与过境覆盖仿真">不适用</span>`
      : `<span class="tilt">±<input type="number" class="tilt-in" data-id="${esc(s.satId)}" value="${mx}" min="0" max="${mx}" step="1" title="侧摆上限，最大 ${mx}°">°<em style="color:var(--dim);font-style:normal;font-size:10px">/ ${mx}</em></span>`;
    return `<label class="sim-sat-row ${on?'on':''} ${sync?'sync':''}">
      <input type="checkbox" data-id="${esc(s.satId)}" ${on?'checked':''} ${sync?'disabled':''} onchange="this.closest('.sim-sat-row').classList.toggle('on',this.checked)">
      <span class="nm">${esc(s.satName||s.satId)}<i>${meta}</i></span>
      ${right}
    </label>`;
  }).join('');
}

function simUseScope(){
  if(!state.TRACK.scopeWkt){setHint('还没有范围：先用工具条绘制 / 框选 / 上传，或点「球上绘制」');return}
  h('simWkt').value=state.TRACK.scopeWkt;
  syncSimScopeTag();
  setHint('已把当前地图范围设为任务区');
}

function syncSimScopeTag(){
  const t=h('simScopeTag');if(!t)return;
  // 只报状态，不复述用法（用法见标题问号）
  t.textContent=state.TRACK.scopeWkt?('已绑定 · '+(state.TRACK.scopeLabel||'自定义范围')):'未绑定范围';
  t.title=state.TRACK.scopeWkt?'仿真将使用这个地图范围':'还没有从地图取范围，可直接在左侧填写 WKT';
  t.style.color=state.TRACK.scopeWkt?'var(--cyan)':'var(--dim)';
}

async function submitSim(){
  const picks=[...document.querySelectorAll('#simSatList input[type=checkbox]:checked')];
  if(!picks.length){alert('请至少勾选一颗卫星');return}
  const sats=picks.map(cb=>{
    const s=state.SATS.find(x=>String(x.satId)===cb.dataset.id);
    const inp=document.querySelector(`.tilt-in[data-id="${cb.dataset.id}"]`);
    const mx=satMaxTilt(s);
    let t=inp?+inp.value:mx;
    if(isNaN(t))t=mx;
    t=Math.max(0,Math.min(t,mx));
    return Object.assign({},s,{maxtilt:t});
  });
  const wktEl=h('simWkt');
  if(!state.TRACK.scopeWkt&&!wktEl.value.trim()){alert('还没有任务区范围');return}
  state.LAST_MISSION_WKT=wktEl.value.trim();
  const now=Date.now();
  const req={missionWkt:state.LAST_MISSION_WKT,
    satellites:sats,misTilt:Math.max.apply(null,sats.map(s=>s.maxtilt||0)),
    algorithm:curAlgo(),
    startMillis:now,endMillis:now+30*86400000,
    startDay:'00:00:00',endDay:'23:59:59',
    requestId:'sim-'+now,operator:(state.USER&&state.USER.username)||'admin'};
  h('btnSim').disabled=true;h('btnCancel').disabled=false;
  h('simResultCard').style.display='none';h('simProgressCard').style.display='block';
  h('simBar').style.width='0%';h('simPct').textContent='0%';h('simMsg').textContent='提交中…';
  h('simFloat').style.display='block';h('simFloatBar').style.width='0%';
  h('simFloatPct').textContent='0%';h('simFloatMsg').textContent='提交仿真任务…';
  setGlobeStat('仿真任务','运行中');
  try{
    state.SIM_REQUEST=req;
    const r=await api('/api/tasks/simulation',{method:'POST',body:JSON.stringify(req)});
    state.curTaskId=r.taskId;h('simTaskMeta').textContent='任务ID：'+r.taskId;
    if(state.SIM_POLL)clearInterval(state.SIM_POLL);
    state.SIM_POLL=setInterval(pollSim,1500);pollSim();
  }catch(e){h('simMsg').textContent='提交失败：'+e.message;h('btnSim').disabled=false;h('btnCancel').disabled=true;h('simFloat').style.display='none';setGlobeStat('仿真任务','提交失败')}
}

async function pollSim(){
  if(!state.curTaskId)return;
  try{
    const s=await api('/api/tasks/'+state.curTaskId);
    const p=s.progress||{},pct=p.percent||0;
    h('simBar').style.width=pct+'%';h('simPct').textContent=pct+'%';
    h('simMsg').textContent=s.message||s.status;
    h('simFloatBar').style.width=pct+'%';h('simFloatPct').textContent=pct+'%';
    h('simFloatMsg').textContent=s.message||s.status;
    if(s.status==='SUCCEEDED'){
      clearInterval(state.SIM_POLL);state.SIM_POLL=null;h('btnSim').disabled=false;h('btnCancel').disabled=true;
      const res=await api('/api/tasks/'+state.curTaskId+'/result');renderSimResult(res);
      h('simFloat').style.display='none';
    }else if(s.status==='FAILED'||s.status==='CANCELLED'){
      clearInterval(state.SIM_POLL);state.SIM_POLL=null;h('btnSim').disabled=false;h('btnCancel').disabled=true;
      h('simMsg').textContent='任务'+s.status+'：'+(s.message||'');
      h('simFloat').style.display='none';setGlobeStat('仿真任务',s.status);
    }
  }catch(e){h('simMsg').textContent='轮询失败：'+e.message}
}

async function cancelSim(){if(state.curTaskId){try{await api('/api/tasks/'+state.curTaskId+'/cancel',{method:'POST'})}catch(e){}}}

function renderSimResult(res){
  state.LAST_SIM_RESULT=res;state.SIM_HL=null;
  h('simResultCard').style.display='block';
  setGlobeStat('覆盖率',res.coveragePercent.toFixed(1)+'%');
  refreshGlobeLayers();
  const rc=h('simResultCard');if(rc)setTimeout(()=>rc.scrollIntoView({block:'start',behavior:'smooth'}),120);
  const algoName=res.algorithm==='greedy-ls'?'贪心 + 局部搜索':(res.algorithm==='greedy'?'贪心算法':'顺序算法');
  h('simAlgoTag').innerHTML=`本次算法：<b>${algoName}</b>`+
    (res.fullCovered?' · 已实现全覆盖':` · 未覆盖 ${(100-res.coveragePercent).toFixed(2)}%`);
  updateSimSaveState();
  const w=res.warnings||[];
  h('simWarn').style.display=w.length?'block':'none';
  h('simWarn').innerHTML=w.map(t=>`<div>· ${esc(t)}</div>`).join('');
  const lg=res.optimizeLog||[];
  const lgb=h('simOptLog');
  if(lgb){lgb.style.display=lg.length?'block':'none';lgb.innerHTML=lg.map(t=>`<div>· ${esc(t)}</div>`).join('');}
  h('rCover').textContent=res.coveragePercent.toFixed(1)+'%';
  h('rStripe').textContent=res.totalStripeNum;
  h('rScene').textContent=res.totalSceneNum;
  h('simStripeTable').innerHTML=`<div class="pl-tbl-wrap"><table class="pl-tbl"><colgroup><col style="width:26px"><col><col style="width:44px"><col style="width:40px"><col style="width:48px"><col style="width:88px"></colgroup>
    <tr><th>#</th><th>卫星</th><th>侧摆</th><th>景数</th><th>覆盖</th><th>起始</th></tr>`+
    res.stripes.map((s,i)=>`<tr data-sid="${i}" onclick="simFocus(${i})" title="点击定位到该条带">
      <td>${i+1}</td>
      <td class="pl-sat"><b><span class="pl-dot" style="background:${esc(cssColor(s.satColor||satColorOf(s.satId)))}"></span>${esc(s.satName||s.satId)}</b><i>${esc(s.senName||'')}</i></td>
      <td>${fmtTilt(s.tilt)}</td><td>${s.sceneNum}</td><td>${Number(s.areaPercent).toFixed(1)}%</td><td>${fmtTime(s.startMillis)}</td></tr>`).join('')+
    `</table></div><div class="pl-tip">点列表行或地图上的条带可双向定位高亮</div>`;
  drawSimMap(res);
}

function updateSimSaveState(){
  const res=state.LAST_SIM_RESULT,saved=!!(res&&res.planId);
  const row=h('simSaveRow'),tag=h('simSavedTag');
  if(row)row.style.display=saved?'none':'flex';
  if(tag){
    tag.style.display=saved?'block':'none';
    tag.textContent=saved?('已保存到任务管理（'+String(res.planId).slice(0,8)+'），可在「任务管理」查看'):'';
  }
}

async function simSave(){
  if(!state.curTaskId||!state.LAST_SIM_RESULT){setHint('没有可保存的仿真结果');return}
  const btn=h('btnSimSave');if(!btn)return;
  btn.disabled=true;btn.textContent='保存中…';
  try{
    const name=h('simName')?h('simName').value.trim():'';
    const d=await api('/api/tasks/'+state.curTaskId+'/save-plan',{method:'POST',body:JSON.stringify({name})});
    state.LAST_SIM_RESULT.planId=d.planId;
    updateSimSaveState();
    setHint('仿真结果已保存到任务管理');
  }catch(e){
    alert('保存失败：'+e.message);
    btn.disabled=false;btn.textContent='保存为任务';
  }
}

function simFocus(i,fromMap){
  const res=state.LAST_SIM_RESULT,s=res&&res.stripes[i];if(!s)return;
  state.SIM_HL=i;
  document.querySelectorAll('#simStripeTable tr[data-sid]').forEach(r=>r.classList.toggle('hl',+r.dataset.sid===i));
  refreshGlobeLayers();
  const row=document.querySelector('#simStripeTable tr[data-sid="'+i+'"]');
  if(row)row.scrollIntoView({block:'nearest'});
  if(state.CESIUM_VIEWER){
    const p=parseWktPolygons(s.stripeWkt)[0];
    if(p&&p.length){
      const lo=p.map(x=>x[0]),la=p.map(x=>x[1]);
      const dx=Math.max((Math.max(...lo)-Math.min(...lo))*0.3,0.05);
      const dy=Math.max((Math.max(...la)-Math.min(...la))*0.3,0.05);
      state.CESIUM_VIEWER.camera.flyTo({destination:Cesium.Rectangle.fromDegrees(
        Math.min(...lo)-dx,Math.min(...la)-dy,Math.max(...lo)+dx,Math.max(...la)+dy),duration:0.6});
    }
  }
  if(fromMap)setHint('已定位到仿真条带 #'+(i+1)+' · '+(s.satName||s.satId));
}

function drawSimMap(res){
  state.LAST_SIM_RESULT=res;
  refreshGlobeLayers();
  if(state.CESIUM_VIEWER&&state.LAST_MISSION_WKT){
    const p=parseWktPolygons(state.LAST_MISSION_WKT)[0];
    if(p){
      const lons=p.map(x=>x[0]),lats=p.map(x=>x[1]);
      const west=Math.min(...lons),east=Math.max(...lons),south=Math.min(...lats),north=Math.max(...lats);
      state.CESIUM_VIEWER.camera.flyTo({destination:Cesium.Rectangle.fromDegrees(west-0.2,south-0.2,east+0.2,north+0.2)});
    }
  }
}

export { afterSimulation, cancelSim, curAlgo, drawSimMap, pickAlgo, pollSim, renderSimResult, renderSimSats, satIsSync, satMaxTilt, satPeriodText, satRevPerDay, simFocus, simSave, simUseScope, submitSim, syncSimScopeTag, updateSimSaveState, viewSimulation };
