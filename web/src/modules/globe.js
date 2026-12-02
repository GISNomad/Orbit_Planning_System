/* 由 scripts/split-modules.js 生成，请勿手工调整分组 */
import { updateModeBtn } from './geo-tools.js';
import { setGlobeStat } from '../core/nav.js';
import { MG } from './manage.js';
import { api } from '../core/api.js';
import { h, satColorOf } from '../core/utils.js';
import { state } from '../core/state.js';

const tStyle=PerspectiveTransform.transformStyleName;

function globeInit(){
  state.world=document.querySelector('.world');state.worldBg=document.querySelector('.world-bg');
  state.globe=document.querySelector('.world-globe');state.globeCtl=document.querySelector('.world-globe-doms-container');
  state.globePole=document.querySelector('.world-globe-pole');state.globeHalo=document.querySelector('.world-globe-halo');
  /* 底图/光晕只由 CSS 提供（原先 CSS 与 JS 各内嵌一份，产物白多 1.35MB base64） */
  const start=()=>{if(state.GLOBE_RUNNING)return;regenGlobe();state.GLOBE_RUNNING=true;state.gLast=0;requestAnimationFrame(globeLoop)};
  // 先解码贴图再开动画，避免首帧在主线程同步解码 700KB JPEG，肉眼能看到一顿
  const pre=new Image();
  pre.src=state.IMG.diffuse;
  if(pre.decode)pre.decode().then(start).catch(start);else{pre.onload=start;pre.onerror=start}
}

function regenGlobe(){
  state.gDoms=[];while(state.globeCtl.firstChild)state.globeCtl.removeChild(state.globeCtl.firstChild);
  const segX=state.GCFG.segX,segY=state.GCFG.segY;
  const bg='url('+state.IMG.diffuse+')',sw=1600/segX|0,sh=800/segY|0;
  state.gVerts=[];const radius=536/2,phiStart=0,phiLen=Math.PI*2,thetaStart=0,thetaLen=Math.PI;
  for(let y=0;y<=segY;y++){const row=[];for(let x=0;x<=segX;x++){
    const u=x/segX,v=0.05+y/segY*(1-0.1);
    row.push({x:-radius*Math.cos(phiStart+u*phiLen)*Math.sin(thetaStart+v*thetaLen),
      y:-radius*Math.cos(thetaStart+v*thetaLen),
      z:radius*Math.sin(phiStart+u*phiLen)*Math.sin(thetaStart+v*thetaLen),phi:phiStart+u*phiLen,theta:thetaStart+v*thetaLen});
  }state.gVerts.push(row)}
  for(let y=0;y<segY;y++)for(let x=0;x<segX;x++){
    const d=document.createElement('div'),s=d.style;
    s.position='absolute';s.width=sw+'px';s.height=sh+'px';s.overflow='hidden';
    s[PerspectiveTransform.transformOriginStyleName]='0 0';s.backgroundImage=bg;
    // 显式提升为合成层，让每帧的矩阵变化只走 GPU，避免整块重新光栅化
    s.willChange='transform';s.backfaceVisibility='hidden';s.contain='layout paint';
    d.perspectiveTransform=new PerspectiveTransform(d,sw,sh);
    d.tl=state.gVerts[y][x];d.tr=state.gVerts[y][x+1];d.bl=state.gVerts[y+1][x];d.br=state.gVerts[y+1][x+1];
    s.backgroundPosition=(-sw*x)+'px '+(-sh*y)+'px';state.globeCtl.appendChild(d);state.gDoms.push(d);
  }
}

function globeLoop(ts){
  if(!state.GLOBE_RUNNING)return;
  requestAnimationFrame(globeLoop);
  if(ts===undefined)ts=performance.now();
  const dt=ts-state.gLast;
  // 高档屏 120/144Hz 下每帧都重算 168 个矩阵纯属浪费，这里锁在 ~65fps 以内
  if(dt<15)return;
  state.gLast=ts;
  globeRender(Math.min(dt,60));
}

function globeRender(dt){
  if(state.GCFG.autoSpin)state.GCFG.lng=clampLng(state.GCFG.lng-0.012*dt);   // 0.012°/ms ≈ 12°/s，与原来 60fps 下 0.2°/帧 同速
  state.rX=state.GCFG.lat/180*Math.PI;state.rY=(clampLng(state.GCFG.lng)-270)/180*Math.PI;
  if(state.gPoleShown!==state.GCFG.isPoleVisible){state.globePole.style.display=state.GCFG.isPoleVisible?'block':'none';state.gPoleShown=state.GCFG.isPoleVisible}
  if(state.gHaloShown!==state.GCFG.isHaloVisible){state.globeHalo.style.display=state.GCFG.isHaloVisible?'block':'none';state.gHaloShown=state.GCFG.isHaloVisible}
  // 缩放只在变化时写 style：否则每帧给整屏大背景重写 scale3d，会触发大图反复光栅化
  if(state.gZoomCache!==state.GCFG.zoom){
    let ratio=Math.pow(state.GCFG.zoom,1.5);state.pixelExpandOffset=1.5+ratio*-1.25;ratio=1+ratio*3;
    state.globe.style[tStyle]='scale3d('+ratio+','+ratio+',1)';
    ratio=1+Math.pow(state.GCFG.zoom,3)*0.3;state.worldBg.style[tStyle]='scale3d('+ratio+','+ratio+',1)';
    state.gZoomCache=state.GCFG.zoom;
  }
  globeTransform();
}

function clampLng(l){return ((l+180)%360)-180}

function globeTransform(){
  let d,pt,x,y,v1,v2,v3,v4,v,i,len;
  if(state.tick^=1){
    state.sinRY=Math.sin(state.rY);state.sinRX=Math.sin(-state.rX);state.sinRZ=Math.sin(state.rZ);
    state.cosRY=Math.cos(state.rY);state.cosRX=Math.cos(-state.rX);state.cosRZ=Math.cos(state.rZ);
    const segX=state.GCFG.segX,segY=state.GCFG.segY;
    for(y=0;y<=segY;y++)for(x=0;x<=segX;x++){v=state.gVerts[y][x];gRotate(v,v.x,v.y,v.z)}
    for(y=0;y<segY;y++)for(x=0;x<segX;x++){
      d=state.gDoms[x+segX*y];v1=d.tl;v2=d.tr;v3=d.bl;v4=d.br;
      gExpand(v1,v2);gExpand(v2,v3);gExpand(v3,v4);gExpand(v4,v1);
      pt=d.perspectiveTransform;
      pt.topLeft.x=v1.tx;pt.topLeft.y=v1.ty;pt.topRight.x=v2.tx;pt.topRight.y=v2.ty;
      pt.bottomLeft.x=v3.tx;pt.bottomLeft.y=v3.ty;pt.bottomRight.x=v4.tx;pt.bottomRight.y=v4.ty;
      pt.hasError=pt.checkError();if(!pt.hasError)pt.calc();
    }
  }else{
    for(i=0,len=state.gDoms.length;i<len;i++){pt=state.gDoms[i].perspectiveTransform;
      if(!pt.hasError)pt.update();else pt.style[tStyle]='translate3d(-8192px,0,0)'}
  }
}

function gRotate(v,x,y,z){
  let x0=x*state.cosRY-z*state.sinRY,z0=z*state.cosRY+x*state.sinRY;
  let y0=y*state.cosRX-z0*state.sinRX;z0=z0*state.cosRX+y*state.sinRX;
  const off=1+z0/4000;const x1=x0*state.cosRZ-y0*state.sinRZ;y0=y0*state.cosRZ+x0*state.sinRZ;
  v.px=x1*off;v.py=y0*off;
}

function gExpand(v1,v2){
  const x=v2.px-v1.px,y=v2.py-v1.py,det=x*x+y*y;
  if(det===0){v1.tx=v1.px;v1.ty=v1.py;v2.tx=v2.px;v2.ty=v2.py;return}
  const idet=state.pixelExpandOffset/Math.sqrt(det);const xx=x*idet,yy=y*idet;
  v2.tx=v2.px+xx;v2.ty=v2.py+yy;v1.tx=v1.px-xx;v1.ty=v1.py-yy;
}

function loadCesium(){
  if(window.Cesium)return Promise.resolve();
  if(state.CESIUM_LOADING)return state.CESIUM_LOADING;
  window.CESIUM_BASE_URL='assets/cesium/';
  state.CESIUM_LOADING=new Promise((resolve,reject)=>{
    const css=document.createElement('link');
    css.rel='stylesheet';css.href='assets/cesium/Widgets/widgets.css';
    document.head.appendChild(css);
    const s=document.createElement('script');
    s.src='assets/cesium/Cesium.js';
    s.onload=()=>window.Cesium?resolve():reject(new Error('Cesium 初始化异常'));
    s.onerror=()=>reject(new Error('Cesium 资源加载失败'));
    document.head.appendChild(s);
  }).catch(e=>{state.CESIUM_LOADING=null;throw e});
  return state.CESIUM_LOADING;
}

function initCesium(){
  if(state.CESIUM_VIEWER||typeof Cesium==='undefined')return;
  const provider=new Cesium.UrlTemplateImageryProvider({
    url:'assets/cesium/tiles/{z}/{x}/{y}.jpg',
    tilingScheme:new Cesium.GeographicTilingScheme({numberOfLevelZeroTilesX:2,numberOfLevelZeroTilesY:1}),
    tileWidth:256,tileHeight:256,maximumLevel:3,
    credit:new Cesium.Credit('本地离线影像')
  });
  state.CESIUM_VIEWER=new Cesium.Viewer('cesiumContainer',{
    baseLayer:new Cesium.ImageryLayer(provider),
    imageryProvider:provider,
    animation:false,timeline:false,baseLayerPicker:false,geocoder:false,
    homeButton:false,sceneModePicker:false,navigationHelpButton:false,
    fullscreenButton:false,infoBox:false,selectionIndicator:false,
    shouldAnimate:true,terrainProvider:new Cesium.EllipsoidTerrainProvider()
  });
  state.CESIUM_VIEWER.scene.globe.baseColor=Cesium.Color.fromCssColorString('#061225');
  state.CESIUM_VIEWER.scene.backgroundColor=Cesium.Color.fromCssColorString('#030b16');
  state.CESIUM_VIEWER.scene.skyBox.show=false;
  state.CESIUM_VIEWER.scene.moon.show=false;
  state.CESIUM_VIEWER.scene.skyAtmosphere.show=true;
  state.CESIUM_VIEWER.camera.setView({destination:Cesium.Cartesian3.fromDegrees(105,36,13000000)});
  state.CESIUM_GROUPS={strips:[],mission:[],ground:[],trail:[],sensor:[],scope:[],mgDetail:[]};
  state.TRACK.trailOn=true;state.TRACK.orbitOn=true;state.TRACK.sensorOn=false;
  updateModeBtn();
  setGlobeStat('三维球已就绪','ONLINE');
}

function splitTop(s){const r=[];let d=0,st=0;for(let i=0;i<s.length;i++){const ch=s[i];if(ch==='(')d++;else if(ch===')')d--;else if(ch===','&&d===0){r.push(s.slice(st,i).trim());st=i+1}}r.push(s.slice(st).trim());return r.filter(x=>x)}

function stripOuter(s){let t=s.trim();while(t.startsWith('(')&&t.endsWith(')')){let d=0,ok=true;for(let i=0;i<t.length;i++){if(t[i]==='(')d++;else if(t[i]===')'){d--;if(d===0&&i!==t.length-1){ok=false;break}}}if(!ok)break;t=t.slice(1,-1).trim()}return t}

function parseWktPolygons(wkt){
  if(!wkt)return[];
  const s=String(wkt).trim(),o=s.indexOf('('),c=s.lastIndexOf(')');
  if(o<0||c<=o)return[];
  const u=s.toUpperCase(),body=s.slice(o+1,c);
  const groups=u.startsWith('MULTIPOLYGON')?splitTop(body):[body];
  const out=[];
  groups.forEach(g=>{
    const t=stripOuter(g);
    const rings=(t.includes('),(')?splitTop(t):[t]).map(stripOuter);
    const first=rings[0];if(!first)return;
    const ring=first.split(',').map(pair=>{const a=pair.trim().split(/[\s,]+/);return [parseFloat(a[0]),parseFloat(a[1])]})
      .filter(p=>!isNaN(p[0])&&!isNaN(p[1]));
    if(ring.length>=3)out.push(ring);
  });
  return out;
}

function clearGroup(name){
  if(!state.CESIUM_VIEWER)return;
  (state.CESIUM_GROUPS[name]||[]).forEach(e=>state.CESIUM_VIEWER.entities.remove(e));
  state.CESIUM_GROUPS[name]=[];
}

function drawWktCesium(group,wkt,css,alpha,height,ref){
  // mgDetail 是任务详情弹层专用组，不受图层开关控制
  if(!state.CESIUM_VIEWER||(group!=='mgDetail'&&!state.LAYER_STATE[group]))return;
  state.CESIUM_GROUPS[group]=state.CESIUM_GROUPS[group]||[];
  const hl=(ref&&ref.indexOf('sim-')===0&&state.SIM_HL===+ref.slice(4))
    ||(ref&&ref.indexOf('mg-')===0&&MG.detailHl===+ref.slice(3));
  parseWktPolygons(wkt).forEach((ring,j)=>{
    const hierarchy=ring.map(p=>Cesium.Cartesian3.fromDegrees(p[0],p[1]));
    // ref 供地图点击反查仿真列表；id 加序号避免多部件几何重复
    const e=state.CESIUM_VIEWER.entities.add({
      id:ref?ref+'-'+j:undefined,stripeRef:ref||undefined,
      polygon:{
        hierarchy,height:hl?Math.max(260,height||0):(height||0),
        material:Cesium.Color.fromCssColorString(css).withAlpha(hl?Math.min(0.7,alpha+0.3):alpha),
        outline:true,outlineWidth:hl?2:1,
        outlineColor:Cesium.Color.fromCssColorString(hl?'#ffffff':css).withAlpha(Math.min(1,alpha+0.4))
      }});
    state.CESIUM_GROUPS[group].push(e);
  });
}

async function loadGroundStations(){
  try{state.GROUND_STATIONS=await api('/api/resource/stations')||[]}catch(e){state.GROUND_STATIONS=[]}
  refreshGlobeLayers();
}

function drawGroundStations(){
  state.GROUND_STATIONS.forEach(g=>{
    const lon=parseFloat(g.longitude),lat=parseFloat(g.latitude);
    if(!isFinite(lon)||!isFinite(lat))return;
    const name=g.name||g.code||'地面站';
    state.CESIUM_GROUPS.ground.push(state.CESIUM_VIEWER.entities.add({
      position:Cesium.Cartesian3.fromDegrees(lon,lat),
      point:{pixelSize:8,color:Cesium.Color.fromCssColorString('#5dcaa5'),outlineColor:Cesium.Color.WHITE,outlineWidth:1},
      label:{text:name+' ('+lon.toFixed(2)+', '+lat.toFixed(2)+')',font:'12px sans-serif',
        fillColor:Cesium.Color.WHITE,pixelOffset:new Cesium.Cartesian2(10,0)}
    }));
    // 接收范围 WKT（如果有）
    if(g.scope&&/POLYGON|LINESTRING/i.test(g.scope)){
      try{drawWktCesium('ground',g.scope,'#5dcaa5',0.14,0)}catch(e){}
    }
  });
}

function refreshGlobeLayers(){
  if(!state.CESIUM_VIEWER)return;
  clearGroup('strips');clearGroup('mission');clearGroup('ground');clearGroup('scope');
  if(state.LAYER_STATE.strips)state.CACHED_STRIPS.slice(0,300).forEach(s=>drawWktCesium('strips',s.wkt,satColorOf(s.satId),0.15,500));
  if(state.LAYER_STATE.mission){
    if(state.LAST_MISSION_WKT)drawWktCesium('mission',state.LAST_MISSION_WKT,'#ff4d4f',0.14,100);
    if(state.LAST_SIM_RESULT){
      if(state.LAST_SIM_RESULT.remainWkt)drawWktCesium('mission',state.LAST_SIM_RESULT.remainWkt,'#7f8c8d',0.16,150);
      // 条带必须画在任务区上方，否则 scene.pick 会先命中任务区，地图反查失灵
      (state.LAST_SIM_RESULT.stripes||[]).slice(0,300).forEach((s,i)=>
        drawWktCesium('mission',s.stripeWkt,s.satColor||satColorOf(s.satId),0.3,200,'sim-'+i));
    }
  }
  if(state.LAYER_STATE.ground)drawGroundStations();
}

function toggleLayer(btn,name){
  state.LAYER_STATE[name]=!state.LAYER_STATE[name];
  btn.classList.toggle('on',state.LAYER_STATE[name]);
  if(name==='lighting'&&state.CESIUM_VIEWER)state.CESIUM_VIEWER.scene.globe.enableLighting=state.LAYER_STATE.lighting;
  refreshGlobeLayers();
}

function togglePanelFold(){
  const p=h('globePanel');if(!p)return;
  const c=p.classList.toggle('collapsed');
  const b=h('gpanFold');if(b){b.textContent=c?'+':'−';b.title=c?'展开':'收起'}
}

function drawCachedStrips(list){state.CACHED_STRIPS=list||[];refreshGlobeLayers()}

function drawWktCesiumRaw(group,wkt,css,alpha,height){
  if(!state.CESIUM_VIEWER)return;
  parseWktPolygons(wkt).forEach(ring=>{
    const e=state.CESIUM_VIEWER.entities.add({polygon:{hierarchy:ring.map(p=>Cesium.Cartesian3.fromDegrees(p[0],p[1])),height:height||0,
      material:Cesium.Color.fromCssColorString(css).withAlpha(alpha),outline:true,outlineColor:Cesium.Color.fromCssColorString(css)}});
    (state.CESIUM_GROUPS[group]=state.CESIUM_GROUPS[group]||[]).push(e);
  });
}

export { clampLng, clearGroup, drawCachedStrips, drawGroundStations, drawWktCesium, drawWktCesiumRaw, gExpand, gRotate, globeInit, globeLoop, globeRender, globeTransform, initCesium, loadCesium, loadGroundStations, parseWktPolygons, refreshGlobeLayers, regenGlobe, splitTop, stripOuter, tStyle, toggleLayer, togglePanelFold };
