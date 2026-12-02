/* 由 scripts/split-modules.js 生成，请勿手工调整分组 */
import { clearGroup, initCesium, loadGroundStations } from './globe.js';
import { api } from '../core/api.js';
import { setGlobeStat } from '../core/nav.js';
import { cssColor, esc, h, satColorOf, satNameOf } from '../core/utils.js';
import { state } from '../core/state.js';

function viewTrack(){return `
  <div class="card">
    <div class="track-head"><span class="t">仿真时间</span><span class="sp"></span>
      <button class="btn ghost" style="padding:4px 9px;font-size:11px" onclick="trackResetTime()">回到实时</button></div>
    <div class="track-clock" id="trClock">—</div>
    <div class="speed-row">${[1,5,10,15,20,25,30].map((v,i)=>`<button class="sp ${i===0?'on':''}" data-sp="${v}" onclick="trackSpeed(${v})">x${v}</button>`).join('')}
      <button class="sp" onclick="trackTogglePlay()" id="trPlay" title="播放/暂停">⏸</button></div>
    <div class="track-tools">
      <button onclick="trackToggleHawk()" id="trHawkBtn">鹰眼星下点</button>
      <button onclick="trackToggleTrail()" id="trTrailBtn" class="on">星下点轨迹</button>
      <button onclick="trackToggleOrbit()" id="trOrbitBtn" class="on">轨道线</button>
      <button onclick="trackToggleSensor()" id="trSensorBtn">传感器锥</button>
    </div>
    <div class="filter-line">
      <label>轨道窗口</label>
      <select id="trSpan" onchange="trackSpanChange(this.value)">
        <option value="arc" selected>弧段 ±45min</option>
        <option value="3">近 3 小时</option>
        <option value="6">近 6 小时</option>
        <option value="24">全天 24h</option>
      </select>
    </div>
  </div>
  <div class="card grow">
    <div class="track-head"><span class="t">卫星列表 <i class="qhint" title="点卫星名锁定并跟随；左下角同步显示星下点。">?</i></span><span class="sp"></span>
      <button class="btn ghost" style="padding:3px 8px;font-size:10px" onclick="trackSelectAll(true)">全选</button>
      <button class="btn ghost" style="padding:3px 8px;font-size:10px" onclick="trackSelectAll(false)">清空</button></div>
    <div class="filter-line">
      <label>分辨率</label><select id="trRes" onchange="renderTrackSats()"><option value="">全部</option><option>0~0.5</option><option>0.5~1</option><option>1~2</option><option>2~3</option><option>其它</option></select>
      <label>类型</label><select id="trType" onchange="renderTrackSats()"><option value="">全部</option><option>光学</option><option>雷达</option></select>
      <label>搜索</label><input id="trSearch" placeholder="卫星名称" oninput="renderTrackSats()">
    </div>
    <div id="trSatList" style="overflow:auto"><div class="empty">加载中…</div></div>
  </div>`}

async function afterTrack(){
  try{
    if(!state.CESIUM_VIEWER)initCesium();
    loadGroundStations();
    state.TRACK.sats=await api('/api/orbital/satellites');
    state.TRACK.selected=new Set(state.TRACK.sats.slice(0,4).map(s=>s.satId));
    renderTrackSats();
    setGlobeStat('在轨卫星',state.TRACK.sats.length);
    const sub=h('trSub');if(sub)sub.style.display='';
    trackSyncSpeedUi();
    startTrackClock();
    // 加载初始 CZML + 鹰眼
    await trackReloadCzml();
    if(state.TRACK.hawkOn)trackReloadHawk();
  }catch(e){h('trSatList').innerHTML='<div class="empty">加载失败：'+esc(e.message)+'</div>'}
}

function trackSatFiltered(){
  const res=h('trRes').value,type=h('trType').value,q=(h('trSearch').value||'').trim().toLowerCase();
  const num=v=>{const m=String(v==null?'':v).match(/[\d.]+/);return m?parseFloat(m[0]):null};
  return state.TRACK.sats.filter(s=>{
    if(type&&String(s.satType||'')!==(type==='雷达'?'1':'0')&&!(type==='光学'&&String(s.satType||'')!=='1'))return false;
    if(res){
      const r=num(s.senResolution);
      if(r==null)return res==='其它';
      if(res==='0~0.5'&&!(r<=0.5))return false;
      if(res==='0.5~1'&&!(r>0.5&&r<=1))return false;
      if(res==='1~2'&&!(r>1&&r<=2))return false;
      if(res==='2~3'&&!(r>2&&r<=3))return false;
      if(res==='其它'&&!(r>3))return false;
    }
    if(q&&!(s.satId+' '+(s.satName||'')).toLowerCase().includes(q))return false;
    return true;
  });
}

function renderTrackSats(){
  const box=h('trSatList');if(!box)return;
  const list=trackSatFiltered();
  const tilt=s=>{const v=Number(s.senTilt||0)>0?s.senTilt:s.maxtilt;return (Number(v||0)).toFixed(0)};
  box.innerHTML=`<table class="sat-table"><thead><tr><th></th><th>卫星</th><th>侧摆</th><th>幅宽</th><th>详情</th></tr></thead><tbody>`+
    list.map(s=>`<tr data-sat="${esc(s.satId)}" class="${state.TRACK.selected.has(s.satId)?'sel':''} ${state.TRACK.focus===s.satId?'focus':''}">
      <td><input type="checkbox" ${state.TRACK.selected.has(s.satId)?'checked':''} onchange="trackToggleSat('${esc(s.satId)}',this.checked)"></td>
      <td class="nm" title="${esc(s.satName||'')}（点击锁定）" onclick="trackFocus('${esc(s.satId)}')"><i class="pl-dot" style="background:${esc(cssColor(s.satColor,'#5d84a4'))}"></i>${esc(s.satName||s.satId)}<div style="color:var(--dim);font-size:9px">${esc(s.satId)}</div></td>
      <td>${tilt(s)}°</td>
      <td>${(s.senWidth/1000).toFixed(0)}km</td>
      <td><span class="detail" onclick="trackDetail('${esc(s.satId)}')" title="卫星详情">▤</span></td></tr>`).join('')+`</tbody></table>`;
  if(!list.length)box.innerHTML='<div class="empty">无匹配卫星</div>';
}

function trackFocus(id){
  if(!state.CESIUM_VIEWER)return;
  state.TRACK.focus=id;
  state.TRACK.locked=true;
  renderTrackSats();
  const ent=state.TRACK_DS&&state.TRACK_DS.entities.getById('Satellite/'+id);
  if(!ent)return;
  state.CESIUM_VIEWER.trackedEntity=ent;
  state.CESIUM_VIEWER.flyTo(ent,{duration:1.2,offset:new Cesium.HeadingPitchRange(0,Cesium.Math.toRadians(-35),2.4e6)});
  const sub=h('trSub');if(sub)sub.style.display='';
}

function trackUnlock(){
  state.TRACK.locked=false;
  if(state.CESIUM_VIEWER)state.CESIUM_VIEWER.trackedEntity=undefined;
  renderTrackSats();
}

async function trackDetail(id){
  const s=state.TRACK.sats.find(x=>x.satId===id);if(!s)return;
  const m=h('satModal');
  h('smTitle').textContent=(s.satName||s.satId)+' · 卫星详情';
  const rows=[
    ['卫星编号',s.satId],
    ['卫星名称',s.satName||'—'],
    ['成像模式',s.senCxms||s.senName||'PMS'],
    ['传感器',s.senName||'—'],
    ['分辨率',s.senResolution?(String(s.senResolution).replace(/m$/,'')+' m'):'—'],
    ['幅宽',s.senWidth?((s.senWidth/1000).toFixed(0)+' km'):'—'],
    ['侧摆能力',(Number(s.maxtilt||0)).toFixed(0)+'°'],
    ['单景时长',(s.senSceneLength!=null?Number(s.senSceneLength).toFixed(2):'—')+' min'],
    ['最大侧摆成像',(s.maxAdjudgeTiltArea!=null?Number(s.maxAdjudgeTiltArea).toFixed(0):'—')+'°'],
    ['卫星类型',String(s.satType)==='1'?'雷达':'光学']
  ];
  h('smBody').innerHTML='<table>'+rows.map(r=>`<tr><td>${r[0]}</td><td>${esc(r[1])}</td></tr>`).join('')+'</table>'+
    `<div class="tle" id="smTle">${esc(s.satTle||'TLE 未提供')}</div>`+
    `<div class="tle" id="smSub" style="color:#8fb6d6">实时星下点计算中…</div>`;
  m.classList.add('show');
  try{
    const p=await api(`/api/orbital/track/subpoint?satId=${encodeURIComponent(id)}&millis=${trackSimTime()}`);
    const el=h('smSub');
    if(el&&p&&p.lon!=null)el.innerHTML=`实时星下点　经度 <b>${p.lon.toFixed(3)}°</b>　纬度 <b>${p.lat.toFixed(3)}°</b>　高度 <b>${p.altKm.toFixed(1)} km</b>　速度 <b>${p.speedKmS.toFixed(3)} km/s</b>`;
  }catch(e){}
}

function trackCloseDetail(){h('satModal').classList.remove('show')}

function trackToggleSat(id,on){  if(on)state.TRACK.selected.add(id);else state.TRACK.selected.delete(id);
  const tr=document.querySelector(`#trSatList tr[data-sat="${id}"]`);if(tr)tr.classList.toggle('sel',on);
  trackReloadCzml();if(state.TRACK.hawkOn)trackReloadHawk();
}

function trackSelectAll(on){
  const list=trackSatFiltered();
  list.forEach(s=>on?state.TRACK.selected.add(s.satId):state.TRACK.selected.delete(s.satId));
  if(!on){
    // 清空时同时清掉鹰眼与锁定，否则会残留上一次的星下点
    state.TRACK.focus=null;state.TRACK.locked=false;
    if(state.CESIUM_VIEWER)state.CESIUM_VIEWER.trackedEntity=undefined;
    state.TRACK.hawkData=null;
    const c=h('hawkCanvas');
    if(c){const g=c.getContext('2d');g.clearRect(0,0,c.width,c.height)}
  }
  renderTrackSats();trackReloadCzml();if(state.TRACK.hawkOn)trackReloadHawk();
}

function trackChangeSensor(id,v){/* 成像模式切换：后端 CZML 不带模式差异，仅记录选择 */}

function trackSpanCfg(){
  const s=state.TRACK.span||'arc';
  if(s==='arc')return{hours:24,lead:2700,trail:2700};
  const h=+s||24;return{hours:h,lead:0,trail:0};
}

function trackSpanChange(v){state.TRACK.span=v;trackReloadCzml()}

async function trackReloadCzml(){
  if(!state.CESIUM_VIEWER)return;
  const ids=[...state.TRACK.selected];
  if(!ids.length){if(state.TRACK_DS){state.CESIUM_VIEWER.dataSources.remove(state.TRACK_DS);state.TRACK_DS=null}return}
  const cfg=trackSpanCfg();
  try{
    const t=trackSimTime();
    const data=await api(`/api/orbital/track/czml?satIds=${encodeURIComponent(ids.join(','))}&startMillis=${t}&hours=${cfg.hours}`);
    if(state.TRACK_DS)state.CESIUM_VIEWER.dataSources.remove(state.TRACK_DS);
    state.TRACK_DS=await Cesium.CzmlDataSource.load(data);
    await state.CESIUM_VIEWER.dataSources.add(state.TRACK_DS);
    // 路径窗口：只在卫星附近画一段弧，避免 24h 多圈轨道叠成一团
    state.TRACK_DS.entities.values.forEach(e=>{
      if(!e.path)return;
      e.path.show=!!state.TRACK.orbitOn;
      if(cfg.lead>0){
        e.path.leadTime=new Cesium.ConstantProperty(cfg.lead);
        e.path.trailTime=new Cesium.ConstantProperty(cfg.trail);
      }
    });
    // 卫星图标：旧系统的 model.gltf（原版 minimumPixelSize 128 太大），缩到 30px；
    // 模型在亮色地表背景上几乎看不见，保留一个小亮点做定位锚
    state.TRACK_DS.entities.values.forEach(e=>{
      if(!e.id||!String(e.id).startsWith('Satellite/'))return;
      e.model=new Cesium.ModelGraphics({
        uri:'assets/track/satellite/model.gltf',
        minimumPixelSize:30,
        maximumScale:200000,
        scale:1,
        silhouetteColor:Cesium.Color.fromCssColorString('#00d4ff'),
        silhouetteSize:2.0
      });
      if(e.point){
        e.point.show=true;
        e.point.pixelSize=6;
        e.point.color=Cesium.Color.fromCssColorString('#7fe9ff');
        e.point.outlineColor=Cesium.Color.WHITE;
        e.point.outlineWidth=1;
      }
    });
    state.CESIUM_VIEWER.clock.startTime=Cesium.JulianDate.fromDate(new Date(t));
    state.CESIUM_VIEWER.clock.stopTime=Cesium.JulianDate.fromDate(new Date(t+cfg.hours*3600000));
    state.CESIUM_VIEWER.clock.currentTime=Cesium.JulianDate.fromDate(new Date(t));
    state.CESIUM_VIEWER.clock.loop=Cesium.ClockRange.LOOP_STOP;
    setGlobeStat('跟踪卫星',ids.length);
    if(state.TRACK.trailOn)trackDrawTrails();
  }catch(e){console.error('CZML 加载失败',e);setGlobeStat('CZML失败',e.message.slice(0,18))}
}

function trackSimTime(){return state.CESIUM_VIEWER?Cesium.JulianDate.toDate(state.CESIUM_VIEWER.clock.currentTime).getTime():Date.now()}

function trackSyncSpeedUi(){
  if(!state.CESIUM_VIEWER)return;
  const m=state.CESIUM_VIEWER.clock.multiplier;
  document.querySelectorAll('.speed-row .sp[data-sp]').forEach(b=>b.classList.toggle('on',Math.abs(+b.dataset.sp-m)<1e-6));
  const p=h('trPlay');if(p)p.textContent=state.CESIUM_VIEWER.clock.shouldAnimate?'⏸':'▶';
}

function trackSpeed(v){
  if(!state.CESIUM_VIEWER)return;
  state.CESIUM_VIEWER.clock.multiplier=v;state.CESIUM_VIEWER.clock.shouldAnimate=true;
  trackSyncSpeedUi();
}

function trackTogglePlay(){
  if(!state.CESIUM_VIEWER)return;
  state.CESIUM_VIEWER.clock.shouldAnimate=!state.CESIUM_VIEWER.clock.shouldAnimate;
  trackSyncSpeedUi();
}

function trackResetTime(){
  if(!state.CESIUM_VIEWER)return;
  state.CESIUM_VIEWER.clock.currentTime=Cesium.JulianDate.now();
  state.CESIUM_VIEWER.clock.multiplier=1;
  trackSyncSpeedUi();
}

function startTrackClock(){
  if(state.TRACK.timer)clearInterval(state.TRACK.timer);
  state.TRACK.timer=setInterval(()=>{
    const el=h('trClock');if(!el||!state.CESIUM_VIEWER)return;
    const d=Cesium.JulianDate.toDate(state.CESIUM_VIEWER.clock.currentTime);
    el.textContent=d.toISOString().replace('T',' ').slice(0,19)+' UTC';
    const alt=h('trSub');
    if(alt){
      // 优先显示「锁定」的卫星，其次是第一个勾选的；都不存在就隐藏
      const id=state.TRACK.focus||[...state.TRACK.selected][0];
      if(!id){alt.style.display='none'}
      else{
        alt.style.display='';
        api(`/api/orbital/track/subpoint?satId=${encodeURIComponent(id)}&millis=${d.getTime()}`).then(p=>{
          if(!p||p.lon==null)return;
          alt.innerHTML=`<div class="hdr"><span>${esc(satNameOf(id))}</span><span class="sp"></span>`+
            (state.TRACK.locked?`<button onclick="trackUnlock()">解除锁定</button>`:'')+`</div>
            <div>经度 <b>${p.lon.toFixed(2)}°</b>　纬度 <b>${p.lat.toFixed(2)}°</b></div>
            <div>高度 <b>${p.altKm.toFixed(0)} km</b>　速度 <b>${p.speedKmS.toFixed(2)} km/s</b></div>`;
        }).catch(()=>{});
      }
    }
    // 鹰眼已是内存数据，按时钟重绘即可，不再请求后端
    if(state.TRACK.hawkOn&&state.TRACK.hawkData)drawHawk();
  },1000);
}

function trackDrawTrails(){
  if(!state.CESIUM_VIEWER)return;
  clearGroup('trail');
  if(!state.TRACK.trailOn)return;
  const ids=[...state.TRACK.selected];if(!ids.length)return;
  const t=trackSimTime();
  // 轨迹窗口跟随「轨道窗口」：弧段模式只画 ±45min（1.5h），避免多条全天轨迹糊成一团
  const span=state.TRACK.span||'arc';
  const hours=span==='arc'?3:(+span||6);
  api(`/api/orbital/track/ground-track?satIds=${encodeURIComponent(ids.join(','))}&startMillis=${t}&hours=${hours}&stepSec=45`).then(list=>{
    list.forEach(g=>{
      const pos=g.points.map(p=>Cesium.Cartesian3.fromDegrees(p[0],p[1],30000));
      const col=Cesium.Color.fromCssColorString(g.color||satColorOf(g.satId));
      const e=state.CESIUM_VIEWER.entities.add({polyline:{positions:pos,width:2.4,
        material:new Cesium.PolylineGlowMaterialProperty({glowPower:.2,color:col.withAlpha(.75)})}});
      state.CESIUM_GROUPS.trail.push(e);
    });
  }).catch(()=>{});
}

function trackToggleTrail(){state.TRACK.trailOn=!state.TRACK.trailOn;h('trTrailBtn').classList.toggle('on',state.TRACK.trailOn);trackDrawTrails()}

function trackToggleOrbit(){
  if(!state.TRACK_DS)return;
  state.TRACK.orbitOn=state.TRACK.orbitOn===false;
  state.TRACK_DS.entities.values.forEach(e=>{if(e.path)e.path.show=state.TRACK.orbitOn});
  h('trOrbitBtn').classList.toggle('on',state.TRACK.orbitOn);
}

function trackToggleSensor(){
  if(!state.CESIUM_VIEWER)return;
  state.TRACK.sensorOn=!state.TRACK.sensorOn;h('trSensorBtn').classList.toggle('on',state.TRACK.sensorOn);
  clearGroup('sensor');
  if(!state.TRACK.sensorOn||!state.TRACK_DS)return;
  state.TRACK_DS.entities.values.forEach(e=>{
    if(!e.id||!e.id.startsWith('Satellite/'))return;
    const satId=e.id.slice(10);
    state.CESIUM_GROUPS.sensor.push(state.CESIUM_VIEWER.entities.add({
      position:e.position,
      ellipsoid:{radii:new Cesium.Cartesian3(1200000,1200000,2400000),
        material:Cesium.Color.fromCssColorString('#00d4ff').withAlpha(.12),
        outline:true,outlineColor:Cesium.Color.fromCssColorString('#00d4ff').withAlpha(.4)}
    }));
  });
}

function trackScreenshot(){try{state.CESIUM_VIEWER.scene.render();const c=document.querySelector('#cesiumContainer canvas');const a=document.createElement('a');a.download='satellite-track-'+Date.now()+'.png';a.href=c.toDataURL('image/png');a.click()}catch(e){alert('截图失败:'+e.message)}}

function ensureHawkDom(){
  if(h('hawkWrap'))return h('hawkWrap');
  const w=document.createElement('div');w.className='hawk-wrap';w.id='hawkWrap';
  w.innerHTML='<div class="hk-title">鹰眼 · 星下点 <span class="sp"></span><button onclick="trackToggleHawk()">×</button></div><canvas id="hawkCanvas"></canvas>';
  h('globePane').appendChild(w);return w;
}

function trackToggleHawk(){
  state.TRACK.hawkOn=!state.TRACK.hawkOn;
  h('trHawkBtn').classList.toggle('on',state.TRACK.hawkOn);
  const w=ensureHawkDom();w.classList.toggle('show',state.TRACK.hawkOn);
  if(state.TRACK.hawkOn)trackReloadHawk();
}

async function trackReloadHawk(){
  if(!state.TRACK.hawkOn)return;
  const ids=[...state.TRACK.selected];
  if(!ids.length){state.TRACK.hawkData=null;drawHawk();return}
  try{
    const t=trackSimTime();
    state.TRACK.hawkStart=t;state.TRACK.hawkStep=90;
    state.TRACK.hawkData=await api(`/api/orbital/track/ground-track?satIds=${encodeURIComponent(ids.join(','))}&startMillis=${t}&hours=6&stepSec=90`);
    drawHawk();
  }catch(e){console.error(e)}
}

function drawHawk(){
  const c=h('hawkCanvas');if(!c)return;
  ensureHawkDom();
  const dpr=window.devicePixelRatio||1,rect=c.getBoundingClientRect();
  const W=Math.max(40,rect.width),H=Math.max(40,rect.height);
  if(c.width!==Math.round(W*dpr)||c.height!==Math.round(H*dpr)){c.width=Math.round(W*dpr);c.height=Math.round(H*dpr)}
  const g=c.getContext('2d');g.setTransform(dpr,0,0,dpr,0,0);
  g.fillStyle='#04101e';g.fillRect(0,0,W,H);
  if(!state.TRACK.hawkData){ // 卫星清空后不留残影
    g.fillStyle='#3d5a7a';g.font='11px sans-serif';g.textAlign='center';
    g.fillText('无选中卫星',W/2,H/2);g.textAlign='left';return;
  }
  // 经纬网（等距圆柱投影，够看星下点方位即可）
  g.strokeStyle='#15314f';g.lineWidth=.5;
  for(let lon=-180;lon<=180;lon+=30){const x=(lon+180)/360*W;g.beginPath();g.moveTo(x,0);g.lineTo(x,H);g.stroke()}
  for(let lat=-60;lat<=60;lat+=30){const y=(90-lat)/180*H;g.beginPath();g.moveTo(0,y);g.lineTo(W,y);g.stroke()}
  g.strokeStyle='#24507a';g.beginPath();g.moveTo(0,H/2);g.lineTo(W,H/2);g.stroke();

  const colors=['#00d4ff','#ffb020','#5dcaa5','#ff6b9d','#ae7cff','#ffe066'];
  const px=p=>(p[0]+180)/360*W, py=p=>(90-p[1])/180*H;
  const now=trackSimTime(), t0=state.TRACK.hawkStart||now, step=state.TRACK.hawkStep||90;
  state.TRACK.hawkData.forEach((s,si)=>{
    const pts=s.points||[];if(pts.length<2)return;
    const col=colors[si%colors.length];
    // 断线：跨 ±180° 经线处断开，避免横穿全图的假线
    g.strokeStyle=col;g.lineWidth=1.1;g.beginPath();
    let started=false;
    for(let i=0;i<pts.length;i++){
      const p=pts[i],x=px(p),y=py(p);
      if(!started||Math.abs(p[0]-pts[i-1][0])>180){g.moveTo(x,y);started=true}else g.lineTo(x,y);
    }
    g.stroke();
    // 当前星下点（按仿真时钟插值到采样点）
    let k=Math.round((now-t0)/1000/step);k=Math.max(0,Math.min(pts.length-1,k));
    const cp=pts[k],cx=px(cp),cy=py(cp);
    g.save();g.shadowColor=col;g.shadowBlur=8;g.fillStyle=col;
    g.beginPath();g.arc(cx,cy,3,0,Math.PI*2);g.fill();g.restore();
    g.strokeStyle=col+'88';g.lineWidth=.8;
    g.beginPath();g.moveTo(cx-7,cy);g.lineTo(cx+7,cy);g.moveTo(cx,cy-7);g.lineTo(cx,cy+7);g.stroke();
    // 名称
    g.fillStyle=col;g.font='9px sans-serif';g.textBaseline='bottom';
    g.fillText(s.name||s.satId,cx+5,cy-4);
  });
}

export { afterTrack, drawHawk, ensureHawkDom, renderTrackSats, startTrackClock, trackChangeSensor, trackCloseDetail, trackDetail, trackDrawTrails, trackFocus, trackReloadCzml, trackReloadHawk, trackResetTime, trackSatFiltered, trackScreenshot, trackSelectAll, trackSimTime, trackSpanCfg, trackSpanChange, trackSpeed, trackSyncSpeedUi, trackToggleHawk, trackToggleOrbit, trackTogglePlay, trackToggleSat, trackToggleSensor, trackToggleTrail, trackUnlock, viewTrack };
