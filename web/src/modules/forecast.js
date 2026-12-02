/* 由 scripts/split-modules.js 生成，请勿手工调整分组 */
import { esc, fmtCountdown, fmtTime, h, setHint } from '../core/utils.js';
import { trackSimTime } from './track.js';
import { boxWkt, circleWkt, setScope } from './geo-tools.js';
import { api } from '../core/api.js';
import { parseWktPolygons } from './globe.js';
import { state } from '../core/state.js';

function openFcDock(title,sub){
  h('fcTitle').textContent=title;
  h('fcSub').textContent=sub||'';
  h('fcDock').classList.add('show');
}

function closeFcDock(){
  h('fcDock').classList.remove('show');
  if(state.FC.timer){clearInterval(state.FC.timer);state.FC.timer=null}
  state.FC.data=[];
}

function renderFc(){
  const box=h('fcList')||h('fcBody');if(!box)return;
  if(!state.FC.data.length){box.innerHTML='<div class="fc-empty">预报期内没有卫星经过该区域<br><span style="font-size:10px">10km 的方框很小，可把上面的区域调大一些</span></div>';return}
  const now=trackSimTime();
  box.innerHTML=state.FC.data.map((r,i)=>{
    const cd=r.enter-now,inside=now>=r.enter&&now<=r.exit,soon=!inside&&cd<3600000;
    return `<div class="fc-row ${inside?'flying':soon?'soon':''}" onclick="fcFocus(${i})">
      <span class="nm">${esc(r.satName||r.satId)}</span>
      <span class="tm">${fmtTime(r.enter).slice(5)}<br>${fmtTime(r.exit).slice(5)}</span>
      <span class="cd">${inside?'区域内':fmtCountdown(cd)}</span>
    </div>`;
  }).join('');
}

function fcFocus(i){
  const r=state.FC.data[i];if(!r||!state.CESIUM_VIEWER)return;
  const ent=state.TRACK_DS&&state.TRACK_DS.entities.getById('Satellite/'+r.satId);
  state.CESIUM_VIEWER.clock.currentTime=Cesium.JulianDate.fromDate(new Date(Math.max(r.enter,trackSimTime())));
  if(ent)state.CESIUM_VIEWER.flyTo(ent,{duration:1.2,offset:new Cesium.HeadingPitchRange(0,Cesium.Math.toRadians(-35),2.4e6)});
}

async function doOverhead(lon,lat,halfKm){
  halfKm=halfKm||5;
  state.TRACK.ohPoint=[lon,lat];
  setScope(boxWkt(lon,lat,halfKm),`过顶 ${halfKm*2}km×${halfKm*2}km`);
  openFcDock('过顶预报',`${lat.toFixed(3)}°, ${lon.toFixed(3)}°`);
  const box=h('fcBody');
  box.innerHTML=`<div class="mini-fld" style="margin-bottom:8px"><label>区域</label>
      <select onchange="doOverhead(TRACK.ohPoint[0],TRACK.ohPoint[1],+this.value)">
        ${[5,10,25,50].map(v=>`<option value="${v}" ${v===halfKm?'selected':''}>${v*2}km×${v*2}km</option>`).join('')}
      </select><span style="font-size:10px;color:var(--dim)">未来 7 天 · 每星最近一次</span></div>
    <div id="fcList"><div class="fc-empty">计算中…</div></div>`;
  const ids=[...state.TRACK.selected];
  if(!ids.length){h('fcList').innerHTML='<div class="fc-empty">请先勾选卫星</div>';return}
  try{
    const list=await api(`/api/orbital/track/overhead?satIds=${encodeURIComponent(ids.join(','))}`
      +`&lat=${lat}&lon=${lon}&halfKm=${halfKm}&startMillis=${trackSimTime()}&days=7`);
    state.FC.data=(list||[]).sort((a,b)=>a.enter-b.enter);
    renderFc();
    if(state.FC.timer)clearInterval(state.FC.timer);
    state.FC.timer=setInterval(()=>{if(!h('fcDock').classList.contains('show')){clearInterval(state.FC.timer);state.FC.timer=null;return}renderFc()},1000);
  }catch(e){h('fcList').innerHTML='<div class="fc-empty">计算失败：'+esc(e.message)+'</div>'}
}

async function runPassForecast(){
  if(!state.TRACK.scopeWkt){setHint('请先绘制或选择一个范围（绘制 / 框选 / 上传 / 中心点 / 行政区划）');return}
  const ids=[...state.TRACK.selected];
  openFcDock('过境预报',state.TRACK.scopeLabel||'当前范围');
  const box=h('fcBody');
  if(!ids.length){box.innerHTML='<div class="fc-empty">请先勾选卫星</div>';return}
  box.innerHTML='<div id="fcList"><div class="fc-empty">计算中…</div></div>';
  try{
    const list=await api('/api/orbital/track/region-passes',{method:'POST',body:JSON.stringify({
      satIds:ids,wkt:state.TRACK.scopeWkt,startMillis:trackSimTime(),days:7,maxPerSat:3})});
    state.FC.data=(list||[]).sort((a,b)=>a.enter-b.enter);
    renderFc();
    if(state.FC.timer)clearInterval(state.FC.timer);
    state.FC.timer=setInterval(()=>{if(!h('fcDock').classList.contains('show')){clearInterval(state.FC.timer);state.FC.timer=null;return}renderFc()},1000);
  }catch(e){h('fcList').innerHTML='<div class="fc-empty">计算失败：'+esc(e.message)+'</div>'}
}

function geojsonToWkt(text){
  const j=typeof text==='string'?JSON.parse(text):text;
  const feats=j.type==='FeatureCollection'?(j.features||[]):(j.type==='Feature'?[j]:[j]);
  const rings=[];
  feats.forEach(f=>geoRings(f.geometry||f).forEach(r=>{if(r&&r.length>=4)rings.push(r)}));
  if(!rings.length)throw new Error('没有可用的面要素（需要 Polygon / MultiPolygon）');
  const fmt=r=>r.map(c=>`${(+c[0]).toFixed(6)} ${(+c[1]).toFixed(6)}`).join(',');
  return rings.length===1?`POLYGON((${fmt(rings[0])}))`:`MULTIPOLYGON(${rings.map(r=>`((${fmt(r)}))`).join(',')})`;
}

function geoRings(g){
  if(!g)return [];
  if(g.type==='Polygon')return g.coordinates[0]?[g.coordinates[0]]:[];
  if(g.type==='MultiPolygon')return g.coordinates.map(p=>p[0]).filter(Boolean);
  if(g.type==='GeometryCollection')return (g.geometries||[]).flatMap(geoRings);
  return [];
}

function geoFeatureCount(j){
  return j.type==='FeatureCollection'?(j.features||[]).length:1;
}

function checkLonLat(wkt){
  const nums=wkt.match(/-?\d+(\.\d+)?/g)||[];
  for(let i=0;i+1<nums.length;i+=2){
    const x=+nums[i],y=+nums[i+1];
    if(Math.abs(x)>180.0001||Math.abs(y)>90.0001)
      throw new Error('坐标超出经纬度范围（疑似投影坐标未转换）：请在 zip 里带上 .prj，或先转成 WGS84 GeoJSON');
  }
}

function flyToWkt(wkt){
  if(!state.CESIUM_VIEWER)return;
  const ring=parseWktPolygons(wkt)[0];
  if(!ring||ring.length<3)return;
  const lons=ring.map(p=>p[0]),lats=ring.map(p=>p[1]);
  const w=Math.min(...lons),e=Math.max(...lons),s=Math.min(...lats),n=Math.max(...lats);
  const pad=Math.max(0.05,(e-w)*0.25,(n-s)*0.25);
  state.CESIUM_VIEWER.camera.flyTo({destination:Cesium.Rectangle.fromDegrees(w-pad,s-pad,e+pad,n+pad),duration:1.4});
}

function onScopeFile(input){
  const f=input.files&&input.files[0];if(!f)return;
  const label=f.name.replace(/\.[^.]+$/,'');
  const done=w=>{
    setScope(w,label);
    flyToWkt(w);
    input.value='';
  };
  const fail=e=>{setHint('解析失败：'+e.message);input.value=''};
  if(/\.(zip|shp)$/i.test(f.name)){
    loadShpLib().then(lib=>f.arrayBuffer().then(buf=>lib(buf)))
      .then(json=>{
        const fc=Array.isArray(json)?json[0]:json;
        if(!fc)throw new Error('压缩包里没有找到 .shp');
        const n=geoFeatureCount(fc);
        const wkt=geojsonToWkt(fc);
        checkLonLat(wkt);
        done(wkt);
        setHint(`已导入 ${f.name}（${n} 个面要素，按 .prj 转为 WGS84）· 点「过境」算入境/出境`);
      }).catch(fail);
  }else{
    f.text().then(txt=>{
      const wkt=geojsonToWkt(txt);
      checkLonLat(wkt);
      done(wkt);
      setHint(`已导入 ${f.name}（GeoJSON）· 点「过境」算入境/出境`);
    }).catch(fail);
  }
}

function loadShpLib(){
  if(state.SHP_LIB)return state.SHP_LIB;
  state.SHP_LIB=new Promise((res,rej)=>{
    const s=document.createElement('script');
    s.src='assets/vendor/shp.min.js';
    s.onload=()=>window.shp?res(window.shp):(state.SHP_LIB=null,rej(new Error('shp 库异常')));
    s.onerror=()=>{state.SHP_LIB=null;rej(new Error('shp 解析库加载失败'))};
    document.head.appendChild(s);
  });
  return state.SHP_LIB;
}

function openCenterModal(){h('centerModal').classList.add('show')}

function closeCenterModal(){h('centerModal').classList.remove('show')}

function applyCenterScope(){
  const lon=parseFloat(h('ctLon').value),lat=parseFloat(h('ctLat').value),r=parseFloat(h('ctR').value);
  if(isNaN(lon)||isNaN(lat)||isNaN(r)||r<=0){alert('请填写有效的经纬度和半径');return}
  setScope(circleWkt(lon,lat,r),`${lon.toFixed(2)},${lat.toFixed(2)} ±${r}km`);
  closeCenterModal();
  if(state.CESIUM_VIEWER)state.CESIUM_VIEWER.camera.flyTo({destination:Cesium.Cartesian3.fromDegrees(lon,lat,r*4000)});
}

function openRegionModal(){h('regionModal').classList.add('show');state.RG.stack=[];regionLoad('185','中国')}

function closeRegionModal(){h('regionModal').classList.remove('show')}

async function regionLoad(pid,title){
  const list=h('rgList');list.innerHTML='<div class="empty" style="padding:18px">加载中…</div>';
  try{
    const rows=await api('/api/geo/regions?pid='+encodeURIComponent(pid));
    if(title)state.RG.stack.push({id:pid,title});
    renderRegionList(rows);
  }catch(e){list.innerHTML='<div class="empty">加载失败：'+esc(e.message)+'</div>'}
}

async function regionSearch(){
  const q=(h('rgSearch').value||'').trim();if(!q)return;
  const list=h('rgList');list.innerHTML='<div class="empty" style="padding:18px">搜索中…</div>';
  try{renderRegionList(await api('/api/geo/regions?q='+encodeURIComponent(q)))}catch(e){list.innerHTML='<div class="empty">搜索失败</div>'}
}

function renderRegionCrumb(){
  const c=h('rgCrumb');
  c.innerHTML=state.RG.stack.map((s,i)=>`<b onclick="regionJump(${i})">${esc(s.title)}</b>`).join(' / ');
}

function regionJump(i){const s=state.RG.stack[i];state.RG.stack=state.RG.stack.slice(0,i);regionLoad(s.id,null)}

function renderRegionList(rows){
  const list=h('rgList');
  if(!rows||!rows.length){list.innerHTML='<div class="empty" style="padding:18px">无数据</div>';renderRegionCrumb();return}
  list.innerHTML=rows.map(r=>`<div class="region-item">
      <span onclick="${r.hasChild?`regionInto('${esc(r.id)}','${esc(r.title)}')`:`regionPick('${esc(r.id)}')`}" style="flex:1">${esc(r.title)}</span>
      <span class="lv">L${esc(r.level||'')}</span>
      <span class="go" onclick="regionPick('${esc(r.id)}')">选择</span>
    </div>`).join('');
  renderRegionCrumb();
}

function regionInto(id,title){regionLoad(id,title)}

async function regionPick(id){
  try{
    const r=await api('/api/geo/region-wkt?id='+encodeURIComponent(id));
    if(!r||!r.wkt)throw new Error('该区域没有面数据');
    setScope(r.wkt,r.title);
    closeRegionModal();
    if(state.CESIUM_VIEWER&&r.centerLon!=null){
      const ring=parseWktPolygons(r.wkt)[0]||[];
      const lons=ring.map(p=>p[0]),lats=ring.map(p=>p[1]);
      if(lons.length){
        state.CESIUM_VIEWER.camera.flyTo({destination:Cesium.Cartesian3.fromDegrees(
          (Math.min(...lons)+Math.max(...lons))/2,(Math.min(...lats)+Math.max(...lats))/2, 2200000)});
      }
    }
  }catch(e){alert('选取失败：'+e.message)}
}

export { applyCenterScope, checkLonLat, closeCenterModal, closeFcDock, closeRegionModal, doOverhead, fcFocus, flyToWkt, geoFeatureCount, geoRings, geojsonToWkt, loadShpLib, onScopeFile, openCenterModal, openFcDock, openRegionModal, regionInto, regionJump, regionLoad, regionPick, regionSearch, renderFc, renderRegionCrumb, renderRegionList, runPassForecast };
