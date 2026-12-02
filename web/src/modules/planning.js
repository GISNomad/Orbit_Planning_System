/* 由 scripts/split-modules.js 生成，请勿手工调整分组 */
import { cssColor, esc, fmtArea, fmtRange, fmtTilt, h, head, setHint } from '../core/utils.js';
import { satIsSync, satMaxTilt, satPeriodText, simFocus } from './simulation.js';
import { api } from '../core/api.js';
import { MG, mgDetailFocus } from './manage.js';
import { state } from '../core/state.js';

function viewPlanning(){return `
  ${head('任务区','与覆盖仿真同一个「当前范围」：可直接填 WKT，或用工具条的绘制 / 框选 / 上传，选完自动同步。')}
    <div class="frow"><label>任务区 WKT</label><input class="fld-in" id="plWkt" value="POLYGON((107.2 44.0,108.6 44.0,108.6 45.2,107.2 45.2,107.2 44.0))"></div>
    <div class="frow" style="gap:8px;flex-wrap:wrap">
      <button class="btn ghost" style="padding:6px 11px;font-size:12px" onclick="plUseScope()">取当前地图范围</button>
      <button class="btn ghost" style="padding:6px 11px;font-size:12px" onclick="mapTool('poly')">球上绘制</button>
      <button class="btn ghost" style="padding:6px 11px;font-size:12px" onclick="mapTool('upload')">上传 shp / GeoJSON</button>
      <span id="plScopeTag" style="font-size:11px;color:var(--dim)">未绑定范围</span>
    </div>
  </div>
  ${head('参与卫星','同步轨道卫星（GEO/IGSO）星下点几乎不动，不适用过境条带规划，列表里会标灰禁用。')}
    <div class="frow" style="gap:8px;margin-bottom:8px">
      <button class="btn ghost" style="padding:5px 10px;font-size:11px" onclick="plSelectAll(true)">全选</button>
      <button class="btn ghost" style="padding:5px 10px;font-size:11px" onclick="plSelectAll(false)">清空</button>
      <span id="plSatCount" style="font-size:11px;color:var(--dim)"></span>
    </div>
    <div id="plSatList" class="sim-sat"><div class="empty">加载中…</div></div>
  </div>
  ${head('取数方式','快速模式读条带缓存表（毫秒级），但缓存生成时做了日照过滤，只含白天过境；实时模式按 TLE 现算，覆盖全天，次数多但稍慢。两者产出的条带口径相同：都是零侧摆的整条过境带。')}
    <div class="algo-pick" id="plModePick">
      <label class="algo-opt on" onclick="pickPlMode(this)">
        <input type="radio" name="plMode" value="fast" checked>
        <span class="t">快速模式</span>
        <span class="d">查缓存条带，仅今天起 5 天内，只含白天过境</span>
      </label>
      <label class="algo-opt" onclick="pickPlMode(this)">
        <input type="radio" name="plMode" value="realtime">
        <span class="t">实时模式</span>
        <span class="d">按 TLE 实时推算，含凌晨与夜间过境</span>
      </label>
    </div>
    <div class="pl-time-row" id="plTimeRow">
      <label>起始</label><input type="date" id="plStart">
      <label>天数</label><input type="number" id="plDays" value="5" min="1" max="5">
    </div>
    <button class="btn" id="btnPlQuery" onclick="plQuery()" style="margin-top:4px">查询条带</button>
    <div id="plWarn" class="sim-warn" style="margin-top:10px"></div>
  </div>
  <div class="card" id="plResultCard" style="display:none">
    <h3>规划结果 <i class="qhint" title="查询结果全部为零侧摆条带。勾选的条带参与覆盖统计；调整侧摆或前后时间后，覆盖面积与比例立即重算。保存时只写入勾选的过轨条带，机会条带不进历史任务。">?</i></h3>
    <div class="pl-stats">
      <div class="stat"><div class="num" id="plCover">—</div><div class="lbl">覆盖率</div></div>
      <div class="stat"><div class="num" id="plCoverArea">—</div><div class="lbl">覆盖面积</div></div>
      <div class="stat"><div class="num" id="plSceneNum">—</div><div class="lbl">总景数</div></div>
    </div>
    <div class="pl-tabs">
      <div class="pl-tab active" data-kind="pass" onclick="plTab(this,'pass')">过轨条带 <b id="plPassNum">0</b></div>
      <div class="pl-tab" data-kind="chance" onclick="plTab(this,'chance')">机会条带 <b id="plChanceNum">0</b></div>
    </div>
    <div id="plTable"></div>
    <div class="pl-save">
      <input id="plName" class="fld-in" placeholder="任务名称（留空自动生成）">
      <button class="btn" onclick="plSave()">保存为任务</button>
    </div>
    <div class="pl-tip">保存时只写入勾选的过轨条带；机会条带与未勾选条带不会进历史任务。</div>
  </div>
  <div id="plDrawer" class="pl-drawer"></div>`}

function plUseScope(){
  if(!state.TRACK.scopeWkt){setHint('还没有范围：先用工具条绘制 / 框选 / 上传，或点「球上绘制」');return}
  h('plWkt').value=state.TRACK.scopeWkt;
  syncPlScopeTag();
  setHint('已把当前地图范围设为任务区');
}

function syncPlScopeTag(){
  const t=h('plScopeTag');if(!t)return;
  t.textContent=state.TRACK.scopeWkt?('已绑定 · '+(state.TRACK.scopeLabel||'自定义范围')):'未绑定范围';
  t.title=state.TRACK.scopeWkt?'规划将使用这个地图范围':'还没有从地图取范围，可直接在左侧填写 WKT';
  t.style.color=state.TRACK.scopeWkt?'var(--cyan)':'var(--dim)';
}

function plYmd(d){return d.getFullYear()+'-'+String(d.getMonth()+1).padStart(2,'0')+'-'+String(d.getDate()).padStart(2,'0')}

function plApplyTimeLimits(note){
  const ds=h('plStart'),dy=h('plDays');if(!ds||!dy)return;
  const today=new Date();today.setHours(0,0,0,0);
  if(state.PL.mode==='fast'){
    ds.min=plYmd(today);ds.max=plYmd(new Date(today.getTime()+4*86400000));dy.max=5;
    if(!ds.value)ds.value=ds.min;
    if(ds.value<ds.min||ds.value>ds.max){
      ds.value=ds.min;
      if(note)setHint('快速模式仅支持今天起 5 天内，起始日期已改为今天');
    }
    const start=new Date(ds.value+'T00:00:00').getTime();
    const maxDays=Math.max(1,Math.min(5,Math.floor((today.getTime()+5*86400000-start)/86400000)));
    if(+dy.value>maxDays){
      dy.value=maxDays;
      if(note)setHint('快速模式最多到今天起第 5 天，天数已改为 '+maxDays);
    }
  }else{
    ds.removeAttribute('min');ds.removeAttribute('max');dy.max=30;
  }
}

function pickPlMode(el){
  document.querySelectorAll('#plModePick .algo-opt').forEach(o=>o.classList.remove('on'));
  el.classList.add('on');
  const r=el.querySelector('input');if(r)r.checked=true;
  state.PL.mode=el.querySelector('input').value;
  plApplyTimeLimits(true);
}

function plSelectAll(on){
  document.querySelectorAll('#plSatList input[type=checkbox]').forEach(cb=>{
    if(cb.disabled)return;
    cb.checked=on;
    cb.closest('.sim-sat-row').classList.toggle('on',on);
  });
  plUpdateSatCount();
}

function plUpdateSatCount(){
  const all=[...document.querySelectorAll('#plSatList input[type=checkbox]')];
  const on=all.filter(c=>c.checked).length;
  const t=h('plSatCount');if(t)t.textContent=all.length?('已选 '+on+' / '+all.length):'';
}

function renderPlSats(){
  const box=h('plSatList');if(!box)return;
  if(!state.SATS||!state.SATS.length){box.innerHTML='<div class="empty">没有可用卫星</div>';return}
  box.innerHTML=state.SATS.map(s=>{
    const sync=satIsSync(s),per=satPeriodText(s),on=!sync;
    return `<label class="sim-sat-row ${on?'on':''} ${sync?'sync':''}">
      <input type="checkbox" data-id="${esc(s.satId)}" ${on?'checked':''} ${sync?'disabled':''}
        onchange="this.closest('.sim-sat-row').classList.toggle('on',this.checked);plUpdateSatCount()">
      <span class="nm"><i class="pl-dot" style="background:${esc(cssColor(s.satColor,'#5d84a4'))}"></i>${esc(s.satName||s.satId)}<i>${esc(s.senName||'')} · ${(s.senWidth/1000).toFixed(0)}km${per?' · '+per:''}</i></span>
      ${sync?'<span class="sync-tag">不适用</span>':'<span class="tilt">±<em>'+satMaxTilt(s)+'°</em></span>'}
    </label>`;
  }).join('');
  plUpdateSatCount();
}

async function plQuery(){
  const wktEl=h('plWkt');
  const wkt=(state.TRACK.scopeWkt&&!wktEl.value.trim())?state.TRACK.scopeWkt:wktEl.value.trim();
  if(!wkt){alert('请先设置任务区');return}
  state.LAST_MISSION_WKT=wkt;
  const ids=[...document.querySelectorAll('#plSatList input[type=checkbox]:checked')].map(c=>c.dataset.id);
  if(!ids.length){alert('请至少选择一颗卫星');return}
  plApplyTimeLimits(true);
  const days=Math.max(1,Math.min(+h('plDays').max||30,+h('plDays').value||5));
  const ds=h('plStart').value;
  const start=ds?new Date(ds+'T00:00:00').getTime():Date.now();
  const btn=h('btnPlQuery');btn.disabled=true;btn.textContent='查询中…';
  h('plWarn').style.display='none';
  try{
    const r=await api('/api/planning/query',{method:'POST',body:JSON.stringify({
      missionWkt:wkt,satIds:ids,mode:state.PL.mode,startMillis:start,days:days})});
    state.PL.sessionId=r.sessionId;state.PL.stripes=r.stripes||[];state.PL.coverPercent=r.coverPercent;
    state.PL.coverArea=r.coverArea;state.PL.missionArea=r.missionArea;
    state.PL.tab=(r.passCount>0?'pass':'chance');state.PL.hl=null;plCloseAdj();
    h('plResultCard').style.display='block';
    const w=r.warnings||[];
    h('plWarn').style.display=w.length?'block':'none';
    h('plWarn').innerHTML=w.map(t=>`<div>· ${esc(t)}</div>`).join('');
    document.querySelectorAll('.pl-tab').forEach(t=>t.classList.toggle('active',t.dataset.kind===state.PL.tab));
    plRender();
    setHint('查询完成：'+r.stripeCount+' 条（过轨 '+r.passCount+' / 机会 '+r.chanceCount+'），耗时 '+r.elapsedMs+' ms');
    if(state.CESIUM_VIEWER){drawPlScope(wkt);drawPlStripes();}
    setTimeout(()=>{const c=h('plResultCard');if(c)c.scrollIntoView({block:'start',behavior:'smooth'})},150);
  }catch(e){
    setHint('查询失败：'+e.message);
    h('plWarn').style.display='block';
    h('plWarn').innerHTML='<div>· '+esc(e.message)+'</div>';
  }finally{
    btn.disabled=false;btn.textContent='查询条带';
  }
}

function plTab(el,kind){
  state.PL.tab=kind;
  document.querySelectorAll('.pl-tab').forEach(t=>t.classList.toggle('active',t.dataset.kind===kind));
  plRender();
}

function plRender(){
  const list=state.PL.stripes.filter(s=>s.kind===state.PL.tab);
  let scene=0;state.PL.stripes.forEach(s=>{if(s.selected)scene+=s.sceneNum});
  h('plCover').textContent=state.PL.coverPercent.toFixed(1)+'%';
  h('plCoverArea').textContent=fmtArea(state.PL.coverArea,true);
  h('plCoverArea').title=fmtArea(state.PL.coverArea)+`  （任务区 ${fmtArea(state.PL.missionArea)}）`;
  h('plSceneNum').textContent=scene;
  h('plPassNum').textContent=state.PL.stripes.filter(s=>s.kind==='pass').length;
  h('plChanceNum').textContent=state.PL.stripes.filter(s=>s.kind==='chance').length;
  const box=h('plTable');
  if(!list.length){
    box.innerHTML='<div class="empty">该分组没有条带</div>';return;
  }
  box.innerHTML=`<div class="pl-tbl-wrap"><table class="pl-tbl">
    <colgroup><col style="width:22px"><col><col style="width:46px"><col style="width:44px"></colgroup>
    <tr><th></th><th>卫星 / 时间</th><th class="pl-r">覆盖</th><th></th></tr>`+
    list.map(s=>{
      const dur=Math.round((s.endMillis-s.startMillis)/1000);
      const hl=state.PL.hl===s.id;
      return `<tr class="${s.selected?'':'off'}${hl?' hl':''}" data-id="${s.id}" onclick="plFocus('${s.id}')" title="点击定位到该条带">
        <td><input type="checkbox" ${s.selected?'checked':''} onclick="event.stopPropagation()"
             onchange="plSelect('${s.id}',this.checked)"></td>
        <td class="pl-sat"><b><span class="pl-dot" style="background:${esc(s.satColor||'#5d84a4')}"></span>${esc(s.satName||s.satId)}${s.tilt?`<span class="pl-tilt">${fmtTilt(s.tilt)}</span>`:''}</b><i>${fmtRange(s.startMillis,s.endMillis)} · ${dur}s · ${s.sceneNum}景</i></td>
        <td class="pl-r ${s.coverPercent>0?'pl-cov':''}">${s.coverPercent.toFixed(2)}%</td>
        <td><button class="pl-adj-btn" onclick="event.stopPropagation();plOpenAdj('${s.id}')">调整</button></td>
      </tr>`;
    }).join('')+`</table></div>`+
    (state.PL.tab==='chance'?'<div class="pl-tip">机会条带是零侧摆时够不到任务区的过境，调侧摆通常能把它变成过轨条带；离任务区越近所需侧摆越小。</div>':'');
}

function plOpenAdj(id){
  const s=state.PL.stripes.find(x=>x.id===id);if(!s)return;
  state.PL.drawerId=id;
  const dr=h('plDrawer');
  if(!dr)return;
  dr.innerHTML=plDrawerHtml(s);
  dr.classList.add('show');
  state.PL.hl=id;plRender();drawPlStripes();
  clearPlPreview();  // 换条带时颜色/几何基线变了，重建实体
  drawPlPreview(s,s.tilt||0,s.startMillis,s.endMillis);
}

function plCloseAdj(){
  state.PL.drawerId=null;
  if(state.PL._previewRaf){cancelAnimationFrame(state.PL._previewRaf);state.PL._previewRaf=0}
  const d=h('plDrawer');if(d)d.classList.remove('show');
  clearPlPreview();
}

function plDrawerHtml(s){
  const cap=Math.max(1,Math.round(s.maxTilt));
  const dur=Math.round((s.endMillis-s.startMillis)/1000);
  const t=Math.round((s.tilt||0)*10)/10;
  const ticks=[-cap,-cap/2,0,cap/2,cap];
  const sgn=v=>(v>0?'+':v<0?'−':'')+Math.abs(v).toFixed(v%1?1:0)+'°';
  return `
  <div class="dr-head">
    <div class="dr-title"><b>调整条带</b><i style="background:${esc(s.satColor||'#5d84a4')}"></i>${esc(s.satName||s.satId)}</div>
    <button class="dr-close" onclick="plCloseAdj()">×</button>
  </div>
  <div class="dr-body">
    <div class="dr-kv"><span>时间窗</span><b id="drWin">${fmtRange(s.startMillis,s.endMillis)}</b></div>
    <div class="dr-kv"><span>时长 / 景数</span><b id="drDur">${dur}s / ${s.sceneNum} 景</b></div>
    <div class="dr-kv"><span>距任务区</span><b>${s.distDeg.toFixed(2)}°</b></div>
    <div class="dr-kv"><span>当前类型</span><b class="${s.kind==='pass'?'dr-pass':'dr-chance'}">${s.kind==='pass'?'过轨条带':'机会条带'}</b></div>

    <div class="dr-sec">侧摆角<span class="dr-sec-max">−${cap}° ~ +${cap}°</span></div>
    <div class="dr-tilt">
      <div class="dr-tilt-out"><b id="drTiltOut">${(t>0?'+':t<0?'−':'')+Math.abs(t).toFixed(1)}</b><em>°</em></div>
      <input type="range" id="drTilt" min="${-cap}" max="${cap}" step="0.5" value="${t}"
        oninput="plDrawerPreview()">
      <div class="dr-scale">
        ${ticks.map(v=>`<span style="left:${((v+cap)/(2*cap)*100).toFixed(2)}%">${sgn(v)}</span>`).join('')}
      </div>
      <div class="dr-step">
        <button class="dr-mini" onclick="plStepTilt(-5)" title="减少 5°">−5°</button>
        <button class="dr-mini" onclick="plStepTilt(-0.5)" title="减少 0.5°">−0.5°</button>
        <button class="dr-mini zero" onclick="plSetTilt(0)" title="回到 0°（星下点）">0°</button>
        <button class="dr-mini" onclick="plStepTilt(0.5)" title="增加 0.5°">+0.5°</button>
        <button class="dr-mini" onclick="plStepTilt(5)" title="增加 5°">+5°</button>
      </div>
      <div class="dr-flip">
        <button class="dr-mini" onclick="plFlipTilt(-1)">← 左摆</button>
        <button class="dr-mini" onclick="plFlipTilt(1)">右摆 →</button>
      </div>
    </div>
    <div class="dr-note">0° 是星下点，往左为负、往右为正，两端就是这颗星的 ±${cap}° 极限位置。可用 ±5° / ±0.5° 按钮微调，或点 0° 归零、左右摆按钮到极限；地图上的蓝/黄虚线是摆到两端的条带走向，长度随当前条带一起变；范围较大时超出视野，可缩小地图查看。任何调整都会实时预览，点「确定」才写回列表。</div>

    <div class="dr-sec">条带前后时间</div>
    <div class="dr-time">
      <label>起点偏移<input type="number" id="drDs" value="0" step="5" oninput="plDrawerPreview()">s</label>
      <label>终点偏移<input type="number" id="drDe" value="0" step="5" oninput="plDrawerPreview()">s</label>
    </div>
    <div class="dr-note">正数往后、负数往前。当前时长 ${dur}s，改过时间就不再按任务区四至自动裁剪。</div>
  </div>
  <div class="dr-foot">
    <button class="btn ghost" onclick="plCloseAdj()">取消</button>
    <button class="btn" id="drOk" onclick="plDrawerOk()">确定</button>
  </div>`;
}

function plSetTilt(v){
  const el=h('drTilt');if(!el)return;
  const lo=+el.min,hi=+el.max;
  let x=Math.round((+v||0)*2)/2;
  x=Math.min(hi,Math.max(lo,x));
  el.value=String(x);
  plDrawerPreview();
}

function plStepTilt(delta){
  const el=h('drTilt');if(!el)return;
  plSetTilt((+el.value||0)+delta);
}

function plFlipTilt(sign){
  const el=h('drTilt');if(!el)return;
  const v=Math.abs(+el.value)||Math.round((+el.max)/2);
  plSetTilt(sign*v);
}

function plDrawerPreview(){
  const id=state.PL.drawerId;if(!id)return;
  const s=state.PL.stripes.find(x=>x.id===id);if(!s)return;
  const el=h('drTilt');if(!el)return;
  const tilt=+el.value;
  const out=h('drTiltOut');
  if(out)out.textContent=(tilt>0?'+':tilt<0?'−':'')+Math.abs(tilt).toFixed(1);
  const ds=+(h('drDs')||{}).value||0, de=+(h('drDe')||{}).value||0;
  const w0=s.startMillis+ds*1000, w1=s.endMillis+de*1000;
  const dw=h('drWin'), dd=h('drDur');
  if(w0<w1){
    if(dw)dw.textContent=fmtRange(w0,w1);
    if(dd)dd.textContent=Math.round((w1-w0)/1000)+'s / ≈'+
      Math.max(1,Math.round(s.sceneNum*(w1-w0)/(s.endMillis-s.startMillis)))+' 景';
  }
  // 地图重绘按帧节流：拖动滑块时合并同一帧内的多次输入，条带多时也不卡
  if(state.PL._previewRaf)cancelAnimationFrame(state.PL._previewRaf);
  state.PL._previewRaf=requestAnimationFrame(()=>{
    state.PL._previewRaf=0;
    if(state.PL.drawerId===id)drawPlPreview(s,tilt,w0,w1);
  });
}

function plGeoOf(s){
  // WKT 解析与左右边缘拆分较贵，按 wkt 缓存；侧摆/时间变化都不需要重解析
  if(s._plGeo&&s._plWkt===s.wkt)return s._plGeo;
  const ring=wktToRing(s.wkt);if(!ring||ring.length<5)return null;
  const n=(ring.length-1)/2;
  const L=[],R=[];
  // 环 = 左边缘正序 + 右边缘逆序 + 闭合点(左起点)。右边缘起点在 2n-1，不是末位。
  for(let i=0;i<n;i++){L.push(ring[i]);R.push(ring[2*n-1-i])}
  const alt=s.altM,sw=s.swathM;
  const geo={L,R,n,dur:s.endMillis-s.startMillis,alt:alt,sw:sw,t0:s.tilt||0,
    half:alt>0&&sw>0?Math.atan(sw/alt)*180/Math.PI:0};
  s._plWkt=s.wkt;s._plGeo=geo;
  return geo;
}

function plShapeAt(s,tilt,fromMs,toMs){
  const geo=plGeoOf(s);if(!geo)return null;
  const {L,R,n,dur,alt,sw,t0,half}=geo;
  const interp=(arr,f)=>{
    const m=arr.length;
    if(f<=0){const a=arr[0],b=arr[1];return [a[0]+(b[0]-a[0])*f,a[1]+(b[1]-a[1])*f]}
    if(f>=m-1){const a=arr[m-2],b=arr[m-1];const k=f-(m-1);return [b[0]+(b[0]-a[0])*k,b[1]+(b[1]-a[1])*k]}
    const i=Math.floor(f),t2=f-i,a=arr[i],b=arr[i+1];
    return [a[0]+(b[0]-a[0])*t2,a[1]+(b[1]-a[1])*t2];
  };
  // 时间 -> 采样序号（采样沿窗口均匀分布）
  const f0=((fromMs-s.startMillis)/dur)*(n-1);
  const f1=((toMs-s.startMillis)/dur)*(n-1);
  if(!(f1-f0>0.2))return null;
  const steps=Math.max(2,Math.min(80,Math.round(f1-f0)+1));
  // 侧摆 -> 横向平移 + 幅宽变化（三角函数只算一次，供所有采样点复用）
  let dD=0,dW=0;
  if(alt>0&&sw>0){
    const T=t=>Math.tan(Math.min(85,(half+t))*Math.PI/180);
    const B=t=>Math.tan(Math.max(-85,(half-t))*Math.PI/180);
    const D=t=>alt*(T(t)-B(t))/2;
    const W=t=>alt*(T(t)+B(t));
    dD=D(tilt)-D(t0);
    dW=(W(tilt)-W(t0))/2;
  }
  const out=[],center=[];
  for(let k=0;k<steps;k++){
    const f=f0+(f1-f0)*k/(steps-1);
    const l=interp(L,f),r=interp(R,f);
    const latM=(l[1]+r[1])/2, lonM=(l[0]+r[0])/2;
    if(!dD&&!dW){out.push([l,r]);center.push([lonM,latM]);continue}
    const cos=Math.max(0.05,Math.cos(latM*Math.PI/180));
    // 横向单位向量：由右指向左
    let vx=(l[0]-r[0])*111320*cos, vy=(l[1]-r[1])*111320;
    const len=Math.hypot(vx,vy)||1;vx/=len;vy/=len;
    const put=(dist)=>[lonM+vx*dist/(111320*cos), latM+vy*dist/111320];
    out.push([put(dD+dW),put(dD-dW)]);
    center.push(put(dD));
  }
  const mk=arr=>arr.map(p=>p[0]).concat(arr.map(p=>p[1]).reverse(),[arr[0][0]]);
  return {ring:mk(out),center};
}

function clearPlPreview(){
  if(!state.CESIUM_VIEWER){state.PL_PREVIEW=[];return}
  state.PL_PREVIEW.forEach(e=>{try{state.CESIUM_VIEWER.entities.remove(e)}catch(x){}});
  state.PL_PREVIEW=[];
}

function plPreviewEntities(s){
  if(state.PL_PREVIEW.length===4&&state.CESIUM_VIEWER)return state.PL_PREVIEW;
  clearPlPreview();
  const col=Cesium.Color.fromCssColorString(s.satColor||'#2b8cbe');
  state.PL_PREVIEW=[
    state.CESIUM_VIEWER.entities.add({id:'plprev',polygon:{material:col.withAlpha(0.42)}}),
    state.CESIUM_VIEWER.entities.add({polyline:{width:2.5,material:Cesium.Color.WHITE.withAlpha(0.9)}}),
    state.CESIUM_VIEWER.entities.add({polyline:{width:2.6,material:new Cesium.PolylineDashMaterialProperty({
      color:Cesium.Color.fromCssColorString('#7fd1ff').withAlpha(0.95),dashLength:14})}}),
    state.CESIUM_VIEWER.entities.add({polyline:{width:2.6,material:new Cesium.PolylineDashMaterialProperty({
      color:Cesium.Color.fromCssColorString('#ffd166').withAlpha(0.95),dashLength:14})}})
  ];
  return state.PL_PREVIEW;
}

function drawPlPreview(s,tilt,fromMs,toMs){
  if(!state.CESIUM_VIEWER)return;
  const sh=plShapeAt(s,tilt,fromMs,toMs);if(!sh)return;
  const es=plPreviewEntities(s);
  // 只更新几何，不动相机——调整时保持用户当前视角
  es[0].polygon.hierarchy=new Cesium.PolygonHierarchy(sh.ring.map(p=>Cesium.Cartesian3.fromDegrees(p[0],p[1])));
  es[1].polyline.positions=sh.ring.map(p=>Cesium.Cartesian3.fromDegrees(p[0],p[1],700));
  // 两条辅助线：摆到 −cap / +cap 时条带中心线的走向
  const cap=Math.max(1,Math.round(s.maxTilt||0));
  [-cap,cap].forEach((t,k)=>{
    const g=plShapeAt(s,t,fromMs,toMs);
    es[2+k].polyline.positions=g&&g.center.length
      ? g.center.map(p=>Cesium.Cartesian3.fromDegrees(p[0],p[1],600)) : [];
  });
}

async function plDrawerOk(){
  const id=state.PL.drawerId;if(!id||!state.PL.sessionId)return;
  const s=state.PL.stripes.find(x=>x.id===id);if(!s)return;
  const tilt=+(h('drTilt').value);
  const ds=+(h('drDs').value||0), de=+(h('drDe').value||0);
  const body={sessionId:state.PL.sessionId,stripeId:id};
  let touched=false;
  if(Math.abs(tilt-(s.tilt||0))>1e-6){body.tilt=tilt;touched=true}
  if(ds||de){body.startMillis=s.startMillis+ds*1000;body.endMillis=s.endMillis+de*1000;touched=true}
  if(!touched){plCloseAdj();return}
  const btn=h('drOk');
  if(btn){btn.disabled=true;btn.textContent='应用中…'}
  const ok=await plApply(id,body);
  plCloseAdj();
  if(btn){btn.disabled=false;btn.textContent='确定'}
  return ok;
}

async function plApply(id,patch){
  if(!state.PL.sessionId)return false;
  const before=state.PL.stripes.find(x=>x.id===id);
  const oldKind=before?before.kind:null;
  const body=Object.assign({sessionId:state.PL.sessionId,stripeId:id},patch);
  try{
    const r=await api('/api/planning/adjust',{method:'POST',body:JSON.stringify(body)});
    plMerge(r);
    const cur=state.PL.stripes.find(x=>x.id===id)||before;
    if(!cur)return false;
    if(cur.kind!==oldKind){
      // 条带换了分组：跟着切过去，否则使用者以为它消失了
      state.PL.tab=cur.kind;
      document.querySelectorAll('.pl-tab').forEach(t=>t.classList.toggle('active',t.dataset.kind===state.PL.tab));
      plRender();
    }
    if(Math.abs(cur.tilt)>0.01&&cur.coverPercent<=0)
      setHint(`${cur.satName||cur.satId}：侧摆 ${fmtTilt(cur.tilt)} 后未覆盖任务区（距 ${cur.distDeg.toFixed(2)}°），可换方向或恢复时间窗 · 整体 ${r.coverPercent.toFixed(2)}%`);
    else
      setHint(`已更新 ${cur.satName||cur.satId}：侧摆 ${fmtTilt(cur.tilt)} · 本条覆盖 ${cur.coverPercent.toFixed(2)}% · 整体 ${r.coverPercent.toFixed(2)}%`);
    if(state.PL.hl===id)plFlyTo(cur);
    return true;
  }catch(e){setHint('调整失败：'+e.message);return false}
}

function plFocus(id,fromMap){
  const s=state.PL.stripes.find(x=>x.id===id);
  if(!s)return;
  // 从地图点进来的条带可能不在当前 tab 里：先切过去，否则列表里找不到它
  if(fromMap&&s.kind!==state.PL.tab){
    state.PL.tab=s.kind;
    document.querySelectorAll('.pl-tab').forEach(t=>t.classList.toggle('active',t.dataset.kind===state.PL.tab));
  }
  state.PL.hl=state.PL.hl===id?null:id;
  if(state.PL.hl&&state.PL.drawerId&&state.PL.drawerId!==state.PL.hl)plCloseAdj();
  plRender();drawPlStripes();
  if(state.PL.hl){
    plFlyTo(s);
    if(fromMap){
      const row=document.querySelector(`#plTable tr[data-id="${id}"]`);
      if(row)row.scrollIntoView({block:'nearest',behavior:'smooth'});
    }
  }
}

function plFlyTo(s){
  if(!state.CESIUM_VIEWER||!s)return;
  const ring=wktToRing(s.wkt);if(!ring||!ring.length)return;
  const lons=ring.map(p=>p[0]),lats=ring.map(p=>p[1]);
  const west=Math.min(...lons),east=Math.max(...lons);
  const south=Math.min(...lats),north=Math.max(...lats);
  const padX=Math.max((east-west)*0.35,0.06), padY=Math.max((north-south)*0.35,0.06);
  state.CESIUM_VIEWER.camera.flyTo({
    destination:Cesium.Rectangle.fromDegrees(west-padX,south-padY,east+padX,north+padY),
    duration:0.8});
}

function plFlyToPreview(sh){
  if(!state.CESIUM_VIEWER||!sh||!sh.ring.length)return;
  let pts=sh.ring.slice();
  const m=wktToRing(state.LAST_MISSION_WKT);
  if(m&&m.length)pts=pts.concat(m);
  const lo=pts.map(p=>p[0]),la=pts.map(p=>p[1]);
  const west=Math.min(...lo),east=Math.max(...lo),south=Math.min(...la),north=Math.max(...la);
  const dx=Math.max((east-west)*0.25,0.08),dy=Math.max((north-south)*0.25,0.08);
  state.CESIUM_VIEWER.camera.setView({
    destination:Cesium.Rectangle.fromDegrees(west-dx,south-dy,east+dx,north+dy)});
}

async function plSelect(id,on){
  if(!state.PL.sessionId)return;
  try{
    const r=await api('/api/planning/adjust',{method:'POST',body:JSON.stringify({
      sessionId:state.PL.sessionId,stripeId:id,selected:on})});
    plMerge(r);
  }catch(e){setHint('切换失败：'+e.message)}
}

function plMerge(r){
  if(r.stripe){
    const i=state.PL.stripes.findIndex(x=>x.id===r.stripe.id);
    if(i>=0)state.PL.stripes[i]=r.stripe;
  }
  state.PL.coverPercent=r.coverPercent;state.PL.coverArea=r.coverArea;
  plRender();
  clearPlPreview();
  if(state.CESIUM_VIEWER)drawPlStripes();
}

async function plSave(){
  if(!state.PL.sessionId){alert('请先查询条带');return}
  const picked=state.PL.stripes.filter(s=>s.selected);
  if(!picked.length){alert('没有勾选任何条带');return}
  const name=(h('plName').value||'').trim();
  try{
    const r=await api('/api/planning/save',{method:'POST',body:JSON.stringify({
      sessionId:state.PL.sessionId,name:name,operator:(state.USER&&state.USER.username)||'admin'})});
    setHint(`已保存任务「${r.name}」：${r.stripeNum} 条带，覆盖 ${r.coverPercent.toFixed(2)}%`);
    h('plName').value='';
  }catch(e){setHint('保存失败：'+e.message)}
}

function clearPlLayers(){
  if(!state.CESIUM_VIEWER)return;
  state.PL_LAYERS.forEach(e=>{try{state.CESIUM_VIEWER.entities.remove(e)}catch(x){}});
  state.PL_LAYERS=[];
}

function drawPlScope(wkt){
  if(!state.CESIUM_VIEWER)return;
  clearPlLayers();
  const ring=wktToRing(wkt);if(!ring)return;
  state.PL_LAYERS.push(state.CESIUM_VIEWER.entities.add({polygon:{
    hierarchy:new Cesium.PolygonHierarchy(ring.map(p=>Cesium.Cartesian3.fromDegrees(p[0],p[1]))),
    material:Cesium.Color.fromCssColorString('#c0392b').withAlpha(0.10)}}));
  state.PL_LAYERS.push(state.CESIUM_VIEWER.entities.add({polyline:{
    positions:ring.map(p=>Cesium.Cartesian3.fromDegrees(p[0],p[1],150)),width:2,
    material:Cesium.Color.fromCssColorString('#e74c3c')}}));
}

function drawPlStripes(){
  if(!state.CESIUM_VIEWER)return;
  // 保留任务区，只重画条带
  while(state.PL_LAYERS.length>2){try{state.CESIUM_VIEWER.entities.remove(state.PL_LAYERS.pop())}catch(x){}}
  state.PL.stripes.filter(s=>s.selected||s.id===state.PL.hl).forEach(s=>{
    const ring=wktToRing(s.wkt);if(!ring||ring.length<3)return;
    const hl=s.id===state.PL.hl;
    const col=Cesium.Color.fromCssColorString(s.satColor||'#2b8cbe');
    // stripeRef 供地图点击反查列表；id 必须唯一，否则 Cesium 会把后加的实体当重复项
    state.PL_LAYERS.push(state.CESIUM_VIEWER.entities.add({id:'pls-'+s.id+'-f',stripeRef:s.id,polygon:{
      hierarchy:new Cesium.PolygonHierarchy(ring.map(p=>Cesium.Cartesian3.fromDegrees(p[0],p[1]))),
      material:col.withAlpha(hl?0.55:0.24)}}));
    // 高亮：白描边 + 加粗，未选中的只画细边
    state.PL_LAYERS.push(state.CESIUM_VIEWER.entities.add({id:'pls-'+s.id+'-l',stripeRef:s.id,polyline:{
      positions:ring.map(p=>Cesium.Cartesian3.fromDegrees(p[0],p[1],hl?900:300)),
      width:hl?3:1.2,
      material:hl?Cesium.Color.WHITE.withAlpha(0.95):col.withAlpha(0.55)}}));
  });
}

function bindPlPick(){
  if(!state.CESIUM_VIEWER||state.PL.pickHandler)return;
  const hd=new Cesium.ScreenSpaceEventHandler(state.CESIUM_VIEWER.scene.canvas);
  state.PL.pickHandler=hd;
  hd.setInputAction(ev=>{
    if(state.SCOPE.mode||state.MEASURE.mode)return;           // 正在画范围/量算，交给它们
    // 任务区半透明面会盖住条带的 pick 结果，用 drillPick 取这一串里第一条带
    const hits=state.CESIUM_VIEWER.scene.drillPick(ev.position);
    let ref=null;
    for(const p of hits){ if(p.id&&p.id.stripeRef){ref=String(p.id.stripeRef);break} }
    if(!ref)return;                                // 点空处或预览层：不动
    if(ref.indexOf('mg-')===0){
      if(MG.detail)h('mgDrawer')&&h('mgDrawer').classList.contains('show')&&mgDetailFocus(+ref.slice(3),true);
      return;
    }
    if(ref.indexOf('sim-')===0){
      if(h('simResultCard'))simFocus(+ref.slice(4),true);
      return;
    }
    if(h('plResultCard'))plFocus(ref,true);
  },Cesium.ScreenSpaceEventType.LEFT_CLICK);
}

function wktToRing(wkt){
  if(!wkt)return null;
  const m=wkt.match(/\(\(([^()]+)\)\)/);
  if(!m)return null;
  return m[1].split(',').map(p=>{const xy=p.trim().split(/\s+/).map(Number);return [xy[0],xy[1]];});
}

function afterPlanning(){
  if(!state.SATS.length){api('/api/orbital/satellites').then(l=>{state.SATS=l;renderPlSats()}).catch(()=>{})}
  else renderPlSats();
  const d=h('plStart');
  if(d&&!d.value)d.value=plYmd(new Date());
  plApplyTimeLimits(false);
  syncPlScopeTag();
  bindPlPick();
}

export { afterPlanning, bindPlPick, clearPlLayers, clearPlPreview, drawPlPreview, drawPlScope, drawPlStripes, pickPlMode, plApply, plApplyTimeLimits, plCloseAdj, plDrawerHtml, plDrawerOk, plDrawerPreview, plFlipTilt, plFlyTo, plFlyToPreview, plFocus, plGeoOf, plMerge, plOpenAdj, plPreviewEntities, plQuery, plRender, plSave, plSelect, plSelectAll, plSetTilt, plShapeAt, plStepTilt, plTab, plUpdateSatCount, plUseScope, plYmd, renderPlSats, syncPlScopeTag, viewPlanning, wktToRing };
