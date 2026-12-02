/* 由 scripts/split-modules.js 生成，请勿手工调整分组 */
import { state } from './state.js';

function h(id){return document.getElementById(id)}

function esc(s){return (s==null?'':String(s)).replace(/[&<>"]/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[c]))}

function fmtTime(ms){return new Date(ms).toLocaleString('zh-CN',{hour12:false})}

function satNameOf(id){const s=(state.TRACK.sats||[]).find(x=>x.satId===id);return s?(s.satName||s.satId):id}

function head(title,help,todo){
  let icons='';
  if(help)icons+=`<i class="qhint" title="${esc(help)}">?</i>`;
  if(todo)icons+=`<i class="qhint warn" title="${esc('TODO '+todo)}">!</i>`;
  return `<div class="card"><h3>${title}${icons}</h3>`;
}

function satColorOf(satId){
  const s=(state.SATS||[]).find(x=>x.satId===satId);
  return cssColor(s&&s.satColor,'#00d4ff');
}

function cssColor(v,fallback){
  if(!v)return fallback||'#00d4ff';
  const t=String(v).trim();
  if(t[0]==='#')return t.length>=7?t.slice(0,7):t;
  const m=t.match(/rgba?\s*\(\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)/i);
  if(m)return '#'+[1,2,3].map(i=>(+m[i]).toString(16).padStart(2,'0')).join('');
  const p=t.split(',');
  if(p.length>=3&&p.every(x=>/^\s*\d+\s*$/.test(x)))
    return '#'+p.slice(0,3).map(x=>(+x).toString(16).padStart(2,'0')).join('');
  return fallback||'#00d4ff';
}

const TOOL_TIPS={
  overhead:'在地球上点选目标点，自动扩成 10km×10km 区域，算各星最近一次星下点穿越',
  poly:'依次点击地球表面的顶点，双击闭合',
  bbox:'点击矩形的一个角，再点对角',
};

function setHint(t,picking){
  const e=h('toolHint');if(!e)return;
  if(state.HINT_TIMER){clearTimeout(state.HINT_TIMER);state.HINT_TIMER=null}
  const txt=h('toolHintTxt');
  if(!t){if(txt)txt.textContent='';e.classList.remove('show');e.classList.remove('picking');return}
  if(txt)txt.textContent=t;
  e.classList.add('show');
  e.classList.toggle('picking',!!picking);
  if(picking)return;   // 选点进行中不自动收起
  // 操作类提示 12s 后自动收起，避免长期占画面
  state.HINT_TIMER=setTimeout(()=>{const el=h('toolHint');if(el){el.classList.remove('show')}state.HINT_TIMER=null},12000);
}

function toolOn(id,on){const b=h(id);if(b)b.classList.toggle('on',!!on)}

function clearToolBtns(){['mtOverhead','mtPoly','mtBbox'].forEach(id=>toolOn(id,false))}

function fmtDist(m){
  if(!isFinite(m)||m<=0)return '0 m';
  if(m<1000)return (m<10?m.toFixed(2):m.toFixed(1))+' m';
  return (m/1000).toFixed(m<10000?3:2)+' km';
}

function fmtArea(m2,short){
  if(!isFinite(m2)||m2<=0)return '0 m²';
  const km2=m2/1e6;
  const main=km2<1?m2.toFixed(0)+' m²':(km2<100?km2.toFixed(2):km2<10000?km2.toFixed(1):Math.round(km2).toLocaleString('zh-CN'))+' km²';
  if(short)return main;
  return main+'（'+Math.round(m2/666.67).toLocaleString('zh-CN')+' 亩）';
}

function fmtCountdown(ms){
  if(ms==null)return '—';
  if(ms<=0)return '已过';
  const s=Math.floor(ms/1000);
  const d=Math.floor(s/86400),hh=Math.floor(s%86400/3600),mm=Math.floor(s%3600/60),ss=s%60;
  if(d>0)return `${d}天 ${String(hh).padStart(2,'0')}:${String(mm).padStart(2,'0')}`;
  return `${String(hh).padStart(2,'0')}:${String(mm).padStart(2,'0')}:${String(ss).padStart(2,'0')}`;
}

function fmtRange(a,b){
  const p=n=>String(n).padStart(2,'0');
  const d1=new Date(a),d2=new Date(b);
  const md=d=>p(d.getMonth()+1)+'-'+p(d.getDate());
  const withSec=(b-a)<600000;
  const hms=d=>p(d.getHours())+':'+p(d.getMinutes())+(withSec?':'+p(d.getSeconds()):'');
  return d1.toDateString()===d2.toDateString()
    ? md(d1)+' '+hms(d1)+' → '+hms(d2)
    : md(d1)+' '+hms(d1)+' → '+md(d2)+' '+hms(d2);
}

function fmtTilt(t){
  const a=Math.abs(t).toFixed(1);
  return (t>0?'+':'-')+a+'°';
}

function fmtDate(ms){if(!ms)return '—';const d=new Date(ms),p=n=>String(n).padStart(2,'0');
  return d.getFullYear()+'-'+p(d.getMonth()+1)+'-'+p(d.getDate())}

export { TOOL_TIPS, clearToolBtns, cssColor, esc, fmtArea, fmtCountdown, fmtDate, fmtDist, fmtRange, fmtTilt, fmtTime, h, head, satColorOf, satNameOf, setHint, toolOn };
