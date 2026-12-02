import './vendor/PerspectiveTransform.js';
import { state } from './core/state.js';
import { h } from './core/utils.js';
import { globeInit } from './modules/globe.js';
import { restoreSession } from './core/auth.js';
import * as utils from './core/utils.js';
import * as api from './core/api.js';
import * as auth from './core/auth.js';
import * as nav from './core/nav.js';
import * as globe from './modules/globe.js';
import * as track from './modules/track.js';
import * as geoTools from './modules/geo-tools.js';
import * as forecast from './modules/forecast.js';
import * as simulation from './modules/simulation.js';
import * as planning from './modules/planning.js';
import * as manage from './modules/manage.js';
import * as resource from './modules/resource.js';
import * as system from './modules/system.js';

/* ===== 兼容 HTML onclick 与既有 E2E：把模块导出挂到 window ===== */
Object.assign(window, utils);
Object.assign(window, api);
Object.assign(window, auth);
Object.assign(window, nav);
Object.assign(window, globe);
Object.assign(window, track);
Object.assign(window, geoTools);
Object.assign(window, forecast);
Object.assign(window, simulation);
Object.assign(window, planning);
Object.assign(window, manage);
Object.assign(window, resource);
Object.assign(window, system);

const __stateGetters = {
  API:()=>state.API,
  TOKEN_KEY:()=>state.TOKEN_KEY,
  TOKEN:()=>state.TOKEN,
  USER:()=>state.USER,
  MAP:()=>state.MAP,
  GLOBE_RUNNING:()=>state.GLOBE_RUNNING,
  SIM_POLL:()=>state.SIM_POLL,
  CESIUM_VIEWER:()=>state.CESIUM_VIEWER,
  CESIUM_GROUPS:()=>state.CESIUM_GROUPS,
  LAYER_STATE:()=>state.LAYER_STATE,
  LAST_SIM_RESULT:()=>state.LAST_SIM_RESULT,
  CACHED_STRIPS:()=>state.CACHED_STRIPS,
  LAST_MISSION_WKT:()=>state.LAST_MISSION_WKT,
  SIM_HL:()=>state.SIM_HL,
  SIM_REQUEST:()=>state.SIM_REQUEST,
  CESIUM_LOADING:()=>state.CESIUM_LOADING,
  GCFG:()=>state.GCFG,
  IMG:()=>state.IMG,
  MEASURE:()=>state.MEASURE,
  R_MEAN:()=>state.R_MEAN,
  HOME_VIEW:()=>state.HOME_VIEW,
  SCOPE:()=>state.SCOPE,
  FC:()=>state.FC,
  SHP_LIB:()=>state.SHP_LIB,
  RG:()=>state.RG,
  SATS:()=>state.SATS,
  PL_PREVIEW:()=>state.PL_PREVIEW,
  PL_LAYERS:()=>state.PL_LAYERS,
  gDoms:()=>state.gDoms,
  gVerts:()=>state.gVerts,
  world:()=>state.world,
  worldBg:()=>state.worldBg,
  globe:()=>state.globe,
  globeCtl:()=>state.globeCtl,
  globePole:()=>state.globePole,
  globeHalo:()=>state.globeHalo,
  rX:()=>state.rX,
  rY:()=>state.rY,
  rZ:()=>state.rZ,
  sinRX:()=>state.sinRX,
  sinRY:()=>state.sinRY,
  sinRZ:()=>state.sinRZ,
  cosRX:()=>state.cosRX,
  cosRY:()=>state.cosRY,
  cosRZ:()=>state.cosRZ,
  pixelExpandOffset:()=>state.pixelExpandOffset,
  tick:()=>state.tick,
  gLast:()=>state.gLast,
  gZoomCache:()=>state.gZoomCache,
  gPoleShown:()=>state.gPoleShown,
  gHaloShown:()=>state.gHaloShown,
  CURRENT:()=>state.CURRENT,
  SESSION_TIMER:()=>state.SESSION_TIMER,
  GROUND_STATIONS:()=>state.GROUND_STATIONS,
  TRACK:()=>state.TRACK,
  TRACK_DS:()=>state.TRACK_DS,
  HINT_TIMER:()=>state.HINT_TIMER,
  curTaskId:()=>state.curTaskId,
  PL:()=>state.PL
};
for (const k in __stateGetters) Object.defineProperty(window, k, { configurable: true, get: __stateGetters[k] });
/* ===== 时钟与启动 ===== */
window.addEventListener('resize',()=>{if(TRACK.hawkOn)drawHawk()});
document.addEventListener('keydown',e=>{
  if(e.key!=='Escape')return;
  if(MEASURE.handler)finishMeasure();
  else if(SCOPE.handler)cancelScopePick();
});
setInterval(()=>{const d=h('clock');if(d)d.textContent=new Date().toLocaleString('zh-CN',{hour12:false})},1000);
function boot(){ globeInit(); restoreSession(); }
if(document.readyState==='loading')window.addEventListener('DOMContentLoaded',boot);else boot();
