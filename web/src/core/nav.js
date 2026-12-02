/* 由 scripts/split-modules.js 生成，请勿手工调整分组 */
import { h } from './utils.js';
import { afterPlanning, clearPlLayers, clearPlPreview, viewPlanning } from '../modules/planning.js';
import { clearGroup, refreshGlobeLayers } from '../modules/globe.js';
import { finishMeasure } from '../modules/geo-tools.js';
import { afterResource, rsCloseDetail, viewResource } from '../modules/resource.js';
import { afterTrack, viewTrack } from '../modules/track.js';
import { afterSimulation, viewSimulation } from '../modules/simulation.js';
import { MG, afterManage, mgCloseDetail, viewManage } from '../modules/manage.js';
import { afterSystem, sysRenderTree, viewSystem } from '../modules/system.js';
import { state } from './state.js';

const MODULES=[
  {id:'track',name:'卫星跟踪',desc:'卫星轨道实时跟踪与 CZML 轨迹播放',icon:'<circle cx="12" cy="12" r="3"/><path d="M12 2a10 10 0 0110 10M12 22A10 10 0 012 12M12 5a7 7 0 017 7M12 19a7 7 0 01-7-7"/>'},
  {id:'simulation',name:'覆盖仿真',desc:'全区域覆盖仿真 · 长任务一次性出结果',icon:'<path d="M12 2L2 7v10l10 5 10-5V7z"/><path d="M2 7l10 5 10-5M12 12v10"/>'},
  {id:'planning',name:'任务规划',desc:'快速规划 / 高级规划，直接查条带缓存',icon:'<path d="M4 19h16M6 16V8h6v8M14 16V5h4v11"/>'},
  {id:'manage',name:'任务管理',desc:'任务列表、查询、详情与导出',icon:'<rect x="3" y="4" width="18" height="16" rx="2"/><path d="M3 10h18M9 4v16"/>'},
  {id:'resource',name:'资源管理',desc:'卫星注册、TLE 校验、传感器与地面站',icon:'<circle cx="12" cy="12" r="3"/><path d="M12 2v4M12 18v4M2 12h4M18 12h4M5 5l3 3M16 16l3 3M19 5l-3 3M8 16l-3 3"/>'},
  {id:'system',name:'系统管理',desc:'日志审计、用户与权限（预留大系统集成）',icon:'<path d="M12 2l8 4v6c0 5-3.5 8-8 10-4.5-2-8-5-8-10V6z"/><path d="M9 12l2 2 4-4"/>'},
];

const PERM_MODULE={planning:'track',track:'planning',simulation:'simulation',manage:'manage',management:'resource','ok-admin':'system'};

const MODULE_PERM=Object.fromEntries(Object.entries(PERM_MODULE).map(([perm,mod])=>[mod,perm]));

function myPerms(){return (state.USER&&state.USER.permissions)||[]}

function canModule(id){const p=myPerms();return p.includes('*')||p.includes(MODULE_PERM[id])}

function buildTabs(){
  const allowed=MODULES.filter(m=>canModule(m.id));
  h('modtabbar').innerHTML=allowed.map(m=>
    `<div class="modtab ${m.id===state.CURRENT?'active':''}" data-id="${m.id}" onclick="navigate('${m.id}')">${m.name}</div>`).join('');
  if(allowed.length&&!allowed.some(m=>m.id===state.CURRENT))state.CURRENT=allowed[0].id;
  return allowed;
}

function resetPlResult(){
  clearPlLayers();clearPlPreview();
  if(state.PL._previewRaf){cancelAnimationFrame(state.PL._previewRaf);state.PL._previewRaf=0}
  state.PL.sessionId='';state.PL.stripes=[];state.PL.tab='pass';
  state.PL.coverPercent=0;state.PL.coverArea=0;state.PL.missionArea=0;
  state.PL.hl=null;state.PL.drawerId=null;
  state.LAST_MISSION_WKT='';
}

function resetSimResult(){
  if(state.SIM_POLL){clearInterval(state.SIM_POLL);state.SIM_POLL=null}
  state.LAST_SIM_RESULT=null;state.SIM_HL=null;state.SIM_REQUEST=null;state.curTaskId=null;
  const f=h('simFloat');if(f)f.style.display='none';
  clearGroup('mission');
  state.LAST_MISSION_WKT='';
}

function navigate(id){
  // 无权限模块直接跳到第一个有权限的模块（菜单本身也已按权限过滤）
  if(!canModule(id)){
    const allowed=MODULES.filter(m=>canModule(m.id));
    if(allowed.length)id=allowed[0].id;
  }
  const prev=state.CURRENT;
  state.CURRENT=id;
  document.querySelectorAll('.modtab').forEach(e=>e.classList.toggle('active',e.dataset.id===id));
  // 离开卫星跟踪时收起跟踪态浮层
  const sub=h('trSub');if(sub)sub.style.display=id==='track'?'':'none';
  const hw=h('hawkWrap');if(hw&&id!=='track')hw.classList.remove('show');
  if(id!=='track'&&state.TRACK.scopeHandler){state.TRACK.scopeHandler.destroy();state.TRACK.scopeHandler=null}
  if(id!=='track'&&state.MEASURE.handler)finishMeasure();
  // 轨道线属于跟踪页：离开就整体隐藏（含星下点轨迹与传感器锥），仿真页只看任务区与条带
  if(state.TRACK_DS)state.TRACK_DS.show=id==='track';
  if(id!=='track'){
    clearGroup('trail');clearGroup('sensor');
    if(state.CESIUM_VIEWER)state.CESIUM_VIEWER.trackedEntity=undefined;
  }
  if(id!=='track'&&state.TRACK.hawkOn){const hw2=h('hawkWrap');if(hw2)hw2.classList.remove('show')}
  // 资源管理是纯表单页：显示右侧详情面板并盖住地图；离开时收起
  const rp=h('rsPane');if(rp)rp.classList.toggle('show',id==='resource');
  if(id!=='resource'&&typeof rsCloseDetail==='function')rsCloseDetail(true);
  const sp=h('sysPane');if(sp)sp.classList.toggle('show',id==='system');
  const m=MODULES.find(x=>x.id===id);
  const R={track:viewTrack,simulation:viewSimulation,planning:viewPlanning,manage:viewManage,resource:viewResource,system:viewSystem};
  if(id==='system'){
    h('content').innerHTML=`<div class="page-head"><h2>${m.name}</h2></div>
      <div class="card"><div class="rs-sec">导航权限树<span class="sp"></span><span class="rs-mini">点击切换</span></div>
        <div id="sysTree"></div></div>`;
    h('sysBody').innerHTML=viewSystem();
    if(typeof sysRenderTree==='function')sysRenderTree();
  }else{
    h('content').innerHTML=`<div class="page-head"><h2>${m.name}</h2></div>`+(R[id]||(()=>'<div class="empty">建设中</div>'))();
  }
  h('content').classList.toggle('fill',id==='track');
  const after={track:afterTrack,simulation:afterSimulation,planning:afterPlanning,resource:afterResource,manage:afterManage,system:afterSystem}[id];
  if(after)after();
  // 规划与仿真互切（或重新进入）时都从干净状态开始：结果、会话、地图实体、轮询一起清
  if(prev!==id&&(prev==='planning'||id==='planning'))resetPlResult();
  if(prev!==id&&(prev==='simulation'||id==='simulation'))resetSimResult();
  if(id!=='planning'){
    clearPlLayers();clearPlPreview();
    state.PL.hl=null;state.PL.drawerId=null;
  }
  // 离开任务管理时收起详情弹层并清掉专属图层
  if(prev==='manage'&&id!=='manage'&&MG.detailId)mgCloseDetail();
  refreshGlobeLayers();
}

function startResize(e){
  e.preventDefault();
  const d=h('dock'),startX=e.clientX,startW=d.getBoundingClientRect().width;
  const move=ev=>{const w=Math.max(320,Math.min(680,startW+ev.clientX-startX));d.style.width=w+'px';d.style.flexBasis=w+'px'};
  const up=()=>{document.removeEventListener('mousemove',move);document.removeEventListener('mouseup',up);if(state.CESIUM_VIEWER)state.CESIUM_VIEWER.resize()};
  document.addEventListener('mousemove',move);document.addEventListener('mouseup',up);
}

function toggleDock(){
  const d=h('dock');if(!d)return;
  const c=d.classList.toggle('collapsed');
  const b=h('dockToggle');if(b){b.textContent=c?'›':'‹';b.title=c?'展开左面板':'收起左面板'}
  if(state.CESIUM_VIEWER)setTimeout(()=>state.CESIUM_VIEWER.resize(),220);
}

function setGlobeStat(k,v){h('globeStat').querySelector('.k').textContent=k;h('globeStatValue').textContent=v}

function switchPane(el,id){document.querySelectorAll('.tabs .tab').forEach(t=>t.classList.remove('active'));el.classList.add('active');document.querySelectorAll('.pane').forEach(p=>p.classList.remove('active'));h(id).classList.add('active')}

export { MODULES, MODULE_PERM, PERM_MODULE, buildTabs, canModule, myPerms, navigate, resetPlResult, resetSimResult, setGlobeStat, startResize, switchPane, toggleDock };
