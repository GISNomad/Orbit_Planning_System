/* 由 scripts/split-modules.js 生成，请勿手工调整分组 */
import { cssColor, esc, fmtArea, fmtDate, fmtRange, fmtTilt, fmtTime, h, head, setHint } from '../core/utils.js';
import { api } from '../core/api.js';
import { clearGroup, drawWktCesium } from './globe.js';
import { wktToRing } from './planning.js';
import { state } from '../core/state.js';

const MG={plans:[],sims:[],filter:'',type:'all',open:null,detail:null,detailId:null,detailHl:null};

function viewManage(){return `
  ${head('任务查询','名称做不区分大小写的包含匹配；类型用来在「规划任务」和「仿真任务」之间筛选。两者完成/保存后都写入 vgs_plan_task，刷新不丢。')}
    <div class="frow mg-query"><label>任务名称</label>
      <input id="mgName" placeholder="模糊匹配" oninput="MG.filter=this.value.trim().toLowerCase();renderMg()">
      <label>类型</label>
      <select id="mgType" onchange="MG.type=this.value;renderMg()">
        <option value="all">全部</option><option value="plan">任务规划</option><option value="sim">任务仿真</option></select>
      <button class="btn ghost" onclick="loadTasks()">刷新</button></div>
  </div>
  <div id="mgPlanWrap">
  ${head('历史任务 <span id="mgPlanNum" style="color:#4d6d8a;font-weight:400">·</span>','点「详情」展开任务区 WKT、选中的卫星与传感器配置、最终条带明细（序号、卫星、时间窗、侧摆、覆盖率、景数、条带类型）。规划只保存过轨条带；仿真结果需在结果页点「保存为任务」才会落库。')}
    <div id="mgPlanList" class="empty">加载中…</div>
  </div></div>`}

function afterManage(){loadTasks()}

async function loadTasks(){
  MG.open=null;
  try{
    MG.plans=await api('/api/planning/tasks?limit=200');
    if(MG.plans&&MG.plans.data)MG.plans=MG.plans.data;
  }catch(e){MG.plans=[];h('mgPlanList').textContent='历史任务加载失败：'+e.message}
  renderMg();
}

function renderMg(){
  const kw=MG.filter;
  const keep=n=>!kw||(n||'').toLowerCase().includes(kw);
  const byType=p=>MG.type==='all'||(MG.type==='sim'?p.source==='sim':p.source!=='sim');
  const plans=MG.plans.filter(p=>byType(p)&&keep(p.name));
  const pn=h('mgPlanNum');if(pn)pn.textContent='· '+plans.length+' 条';
  const pb=h('mgPlanList');
  if(!plans.length){pb.className='empty';pb.innerHTML=MG.plans.length?'没有匹配的历史任务':'还没有历史任务，去「任务规划」保存过轨条带，或跑一次全覆盖仿真并点「保存为任务」'}
  else{
    pb.className='';
    pb.innerHTML=plans.map(p=>{
        const open=MG.open===p.planId;
        const isSim=p.source==='sim';
        const modeTag=isSim?'<span class="pill run">仿真</span>'
          :(p.mode==='fast'?'<span class="pill ok">快速</span>':'<span class="pill run">实时</span>');
        return `<div class="mg-item ${open?'on':''}" data-pid="${p.planId}">
          <div class="mg-item-h"><b>${esc(p.name)}</b>${modeTag}</div>
          <div class="mg-item-sub">${fmtDate(p.start)} → ${fmtDate(p.end)} · ${p.stripeNum} 条 / ${p.sceneNum} 景 · ${isSim?esc(p.mode||'仿真'):'已保存'}</div>
          <div class="mg-item-kv">
            <span>覆盖率 <b class="mg-cov">${(p.coverPercent||0).toFixed(2)}%</b></span>
            <span>面积 <b>${fmtArea(p.coverArea||0,true)}</b></span>
          </div>
          <div class="mg-item-ft">
            <span class="mg-dim">${fmtTime(p.createdAt)}</span>
            <span class="mg-acts">
              <button class="pl-adj-btn" onclick="mgDetail('${p.planId}')">详情</button>
              <button class="pl-adj-btn mg-del" onclick="mgDelete('${p.planId}','${esc(p.name).replace(/'/g,'')}')">删除</button>
            </span>
          </div>
        </div>`;
      }).join('');
  }
}

async function mgDetail(pid){
  MG.open=pid;MG.detailId=pid;MG.detailHl=null;
  const box=h('mgBody');if(!box)return;
  box.innerHTML='<div class="empty">加载中…</div>';
  h('mgTitle').textContent='任务详情';
  const dr=h('mgDrawer');dr.classList.add('show');dr.classList.remove('folded');
  const fb=h('mgDrFold');if(fb){fb.textContent='›';fb.title='收起详情'}
  mgClearDetailMap();
  try{
    const d=await api('/api/planning/tasks/'+pid);
    if(MG.detailId!==pid)return;          // 期间切到了别的任务
    MG.detail=d;
    const ss=d.stripes||[], sats=d.sats||[];
    const isSim=d.source==='sim';
    const satCfg=sats.length
      ? sats.map(s=>`<span class="mg-sat-row" style="display:inline-flex;margin-right:14px"><b><span class="pl-dot" style="background:${esc(cssColor(s.satColor,s.satId))}"></span>${esc(s.satName||s.satId)}</b></span>`).join('')
      : '<span class="mg-dim">未记录卫星配置（历史任务）</span>';
    box.innerHTML=`<div class="mg-detail-hd">
        <span class="pill ${isSim?'run':'ok'}">${isSim?'仿真任务':'规划任务'}</span>
        <span>任务区 <b>${fmtArea(d.missionArea,true)}</b></span>
        <span>覆盖 <b>${fmtArea(d.coverArea,true)}（${(d.coverPercent||0).toFixed(2)}%）</b></span>
        <span>${ss.length} 条带 / ${d.sceneNum||0} 景</span>
        ${d.remark?'<span>备注 '+esc(d.remark)+'</span>':''}
      </div>
      <div class="mg-detail-sec">选中的卫星与配置（${sats.length}）</div>
      <div style="font-size:10.5px;color:#7fa8c8;line-height:1.8">${satCfg}</div>
      <div class="mg-detail-sec">最终条带结果（${ss.length}）<span class="mg-tip">点行定位地图条带，也可直接点地图条带反查</span></div>
      <div style="max-height:44vh;overflow:auto;border:1px solid #173857;border-radius:6px">
      <table class="mg-detail-tbl">
        <thead><tr><th style="width:30px">#</th><th>卫星 / 时间窗</th><th class="r" style="width:48px">侧摆</th><th class="r" style="width:54px">覆盖</th></tr></thead>
        <tbody>`+
        ss.map(s=>`<tr data-sid="${s.seq}" onclick="mgDetailFocus(${s.seq})">
          <td class="mg-dim">${s.seq}</td>
          <td><span class="sat"><span class="pl-dot" style="background:${esc(s.satColor||'#5d84a4')}"></span>${esc(s.satName||s.satId)}</span>
              <i>${fmtRange(s.startMillis,s.endMillis)} · ${s.sceneNum}景 · ${s.kind==='pass'?'过轨':'机会'}</i></td>
          <td class="r ${Math.abs(s.tilt)>0.01?'pl-tilt-on':''}">${Math.abs(s.tilt)>0.01?fmtTilt(s.tilt):'0°'}</td>
          <td class="r ${s.coverPercent>0?'pl-cov':''}">${(s.coverPercent||0).toFixed(2)}%</td>
        </tr>`).join('')+`</tbody></table></div>`;
    mgDrawDetailMap(d);
    mgFlyToAll();
  }catch(e){
    if(MG.detailId!==pid)return;
    box.innerHTML='<div class="empty">明细加载失败：'+esc(e.message)+'</div>';
  }
}

function mgCloseDetail(){
  const dr=h('mgDrawer');if(dr){dr.classList.remove('show');dr.classList.remove('folded')}
  const fb=h('mgDrFold');if(fb){fb.textContent='›';fb.title='收起详情'}
  MG.detailId=null;MG.detail=null;MG.detailHl=null;MG.open=null;
  mgClearDetailMap();
}

function toggleMgDrawer(){
  const dr=h('mgDrawer');if(!dr||!dr.classList.contains('show'))return;
  const c=dr.classList.toggle('folded');
  const fb=h('mgDrFold');if(fb){fb.textContent=c?'‹':'›';fb.title=c?'展开详情':'收起详情'}
  if(state.CESIUM_VIEWER)setTimeout(()=>state.CESIUM_VIEWER.resize(),240);
}

function mgClearDetailMap(){
  clearGroup('mgDetail');
}

function mgDrawDetailMap(d){
  if(!state.CESIUM_VIEWER)return;
  mgClearDetailMap();
  // 任务区：红色半透明面 + 描边
  if(d.missionWkt){
    drawWktCesium('mgDetail',d.missionWkt,'#e74c3c',0.16,100);
  }
  // 条带：按卫星配色，高度 200 在任务区之上，保证 drillPick 能命中
  (d.stripes||[]).forEach(s=>{
    if(!s.wkt)return;
    const hl=MG.detailHl===s.seq;
    drawWktCesium('mgDetail',s.wkt,s.satColor||'#5d84a4',hl?0.55:0.3,200,'mg-'+s.seq);
  });
}

function mgFlyToAll(){
  const d=MG.detail;if(!d||!state.CESIUM_VIEWER)return;
  const pts=[];
  if(d.missionWkt){const r=wktToRing(d.missionWkt);if(r)r.forEach(p=>pts.push(p))}
  (d.stripes||[]).forEach(s=>{const r=wktToRing(s.wkt);if(r)r.forEach(p=>pts.push(p))});
  if(pts.length){
    const lo=pts.map(p=>p[0]),la=pts.map(p=>p[1]);
    state.CESIUM_VIEWER.camera.flyTo({destination:Cesium.Rectangle.fromDegrees(
      Math.min(...lo)-0.15,Math.min(...la)-0.15,Math.max(...lo)+0.15,Math.max(...la)+0.15),duration:0.8});
  }
}

function mgDetailFocus(seq,fromMap){
  if(!MG.detail)return;
  const s=(MG.detail.stripes||[]).find(x=>x.seq===seq);if(!s)return;
  MG.detailHl=MG.detailHl===seq&&!fromMap?null:seq;
  // 重绘详情图层（高亮变化）+ 列表高亮
  mgDrawDetailMap(MG.detail);
  document.querySelectorAll('#mgBody tr[data-sid]').forEach(tr=>
    tr.classList.toggle('on',+tr.dataset.sid===MG.detailHl));
  if(MG.detailHl){
    if(s.wkt){
      const r=wktToRing(s.wkt);
      if(r&&r.length){
        const lo=r.map(p=>p[0]),la=r.map(p=>p[1]);
        state.CESIUM_VIEWER.camera.flyTo({destination:Cesium.Rectangle.fromDegrees(
          Math.min(...lo)-0.08,Math.min(...la)-0.08,Math.max(...lo)+0.08,Math.max(...la)+0.08),duration:0.6});
      }
    }
    if(fromMap){
      const row=document.querySelector(`#mgBody tr[data-sid="${seq}"]`);
      if(row)row.scrollIntoView({block:'nearest'});
    }
  }
}

async function mgDelete(pid,name){
  if(!confirm(`确认删除规划任务「${name}」？删除后条带明细一并归档，不可在列表恢复。`))return;
  try{
    await api('/api/planning/tasks/'+pid,{method:'DELETE'});
    if(MG.open===pid)MG.open=null;
    setHint('已删除规划任务「'+name+'」');
    loadTasks();
  }catch(e){setHint('删除失败：'+e.message)}
}

export { MG, afterManage, loadTasks, mgClearDetailMap, mgCloseDetail, mgDelete, mgDetail, mgDetailFocus, mgDrawDetailMap, mgFlyToAll, renderMg, toggleMgDrawer, viewManage };
