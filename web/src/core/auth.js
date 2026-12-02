/* 由 scripts/split-modules.js 生成，请勿手工调整分组 */
import { h } from './utils.js';
import { globeLoop, initCesium, loadCesium } from '../modules/globe.js';
import { buildTabs, navigate } from './nav.js';
import { MG, mgCloseDetail } from '../modules/manage.js';
import { api } from './api.js';
import { state } from './state.js';

async function doLogin(){
  const err=h('loginErr');err.textContent='';
  const btn=h('btnLogin');btn.disabled=true;btn.textContent='登录中…';
  try{
    const res=await fetch(state.API+'/api/auth/login',{method:'POST',headers:{'Content-Type':'application/json'},
      body:JSON.stringify({username:h('loginUser').value,password:h('loginPass').value})});
    const d=await res.json();if(!res.ok)throw new Error(d.error||'登录失败');
    state.TOKEN=d.token;state.USER=d.user||d;
    localStorage.setItem(state.TOKEN_KEY,state.TOKEN);
    btn.textContent='加载三维场景…';
    await enterApp();
    startSessionTimer();
    btn.disabled=false;btn.textContent='登 录';
  }catch(e){err.textContent='登录失败：'+e.message;btn.disabled=false;btn.textContent='登 录'}
}

async function enterApp(){
  await loadCesium();
  h('loginView').classList.add('hide');h('appView').classList.add('show');
  const u=state.USER||{};
  h('userName').textContent=u.realname||u.realName||u.username||'用户';
  h('userDot').textContent=(u.username||'U')[0].toUpperCase();
  state.GLOBE_RUNNING=false;
  initCesium();
  buildTabs();navigate('track');
}

function doLogout(){
  if(state.SESSION_TIMER){clearInterval(state.SESSION_TIMER);state.SESSION_TIMER=null}
  const sl=h('sessionLeft');if(sl)sl.textContent='';
  state.TOKEN='';state.USER=null;localStorage.removeItem(state.TOKEN_KEY);
  if(state.SIM_POLL){clearInterval(state.SIM_POLL);state.SIM_POLL=null}
  if(MG.detailId)mgCloseDetail();
  h('appView').classList.remove('show');h('loginView').classList.remove('hide');
  state.GLOBE_RUNNING=true;state.gLast=0;requestAnimationFrame(globeLoop);
}

async function restoreSession(){
  if(!state.TOKEN){document.documentElement.classList.remove('restoring');return}
  try{
    const me=await api('/api/auth/me');
    state.USER=me||{username:'用户'};
    await enterApp();
    startSessionTimer();
  }catch(e){
    state.TOKEN='';state.USER=null;localStorage.removeItem(state.TOKEN_KEY);
  }finally{
    // 校验结束后才放行页面：成功时主界面已 show，失败时露出登录页
    document.documentElement.classList.remove('restoring');
  }
}

async function refreshMyPerms(){
  try{
    const me=await api('/api/auth/me');
    if(me)state.USER=me;
    const prev=state.CURRENT;
    const allowed=buildTabs();
    if(state.CURRENT!==prev)navigate(state.CURRENT);
    return allowed;
  }catch(e){return null}
}

function jwtExpOf(t){
  try{const p=String(t||'').split('.')[1];return JSON.parse(atob(p.replace(/-/g,'+').replace(/_/g,'/'))).exp*1000}catch(e){return 0}
}

function startSessionTimer(){
  if(state.SESSION_TIMER)clearInterval(state.SESSION_TIMER);
  const exp=jwtExpOf(state.TOKEN);
  const tick=()=>{
    const el=h('sessionLeft');if(!el)return;
    if(!exp){el.textContent='';return}
    const ms=exp-Date.now();
    if(ms<=0){doLogout();return}
    const hh=Math.floor(ms/3600000),mm=Math.floor(ms%3600000/60000),ss=Math.floor(ms%60000/1000);
    el.textContent=' · 剩余 '+String(hh).padStart(2,'0')+':'+String(mm).padStart(2,'0')+':'+String(ss).padStart(2,'0');
  };
  tick();if(exp)state.SESSION_TIMER=setInterval(tick,1000);
}

export { doLogin, doLogout, enterApp, jwtExpOf, refreshMyPerms, restoreSession, startSessionTimer };
