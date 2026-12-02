/* 由 scripts/split-modules.js 生成，请勿手工调整分组 */
import { TOOL_TIPS, clearToolBtns, esc, fmtArea, fmtDist, h, setHint, toolOn } from '../core/utils.js';
import { doOverhead, openCenterModal, openRegionModal, runPassForecast } from './forecast.js';
import { clearGroup, drawWktCesiumRaw, parseWktPolygons } from './globe.js';
import { setGlobeStat } from '../core/nav.js';
import { syncSimScopeTag } from './simulation.js';
import { syncPlScopeTag } from './planning.js';
import { state } from '../core/state.js';

function mapTool(m){
  if(m==='clear'){clearScope();clearMeasure();setHint('');unbindPick();return}
  if(m==='pass'){runPassForecast();return}
  if(m==='upload'){h('scopeFile').click();return}
  if(m==='region'){openRegionModal();return}
  if(m==='center'){openCenterModal();return}
  if(m==='dist'||m==='area'){startMeasure(m);return}
  startPick(m);
}

function pickLonLat(win){
  const v=state.CESIUM_VIEWER;if(!v)return null;
  const s=v.scene;let p=null;
  const ray=v.camera.getPickRay(win);
  if(ray)p=s.globe.pick(ray,s);                       // 二维 / 三维通用
  if(!p)p=v.camera.pickEllipsoid(win,s.globe.ellipsoid);
  if(!p)return null;
  const c=s.globe.ellipsoid.cartesianToCartographic(p);
  if(!c)return null;
  return [Cesium.Math.toDegrees(c.longitude),Cesium.Math.toDegrees(c.latitude)];
}

function unbindPick(){
  if(state.SCOPE.handler){state.SCOPE.handler.destroy();state.SCOPE.handler=null}
  state.TRACK.scopeHandler=null;
  document.removeEventListener('keydown',scopeKeydown);
  clearGroup('scopePreview');
  if(state.CESIUM_VIEWER)state.CESIUM_VIEWER.scene.canvas.style.cursor='';
  clearToolBtns();
  const th=h('toolHint');if(th)th.classList.remove('picking');
}

function scopeLinePos(){
  const ps=state.SCOPE.pts.slice();
  if(state.SCOPE.hover&&state.SCOPE.mode==='poly')ps.push(state.SCOPE.hover);
  if(ps.length<2){const p=ps[0]||[0,0];return [Cesium.Cartesian3.fromDegrees(p[0],p[1],380),Cesium.Cartesian3.fromDegrees(p[0],p[1],380)]}
  return ps.map(p=>Cesium.Cartesian3.fromDegrees(p[0],p[1],380));
}

function scopeClosePos(){
  const ps=state.SCOPE.pts;if(ps.length<2)return [];
  const a=state.SCOPE.hover||ps[ps.length-1],b=ps[0];
  return [Cesium.Cartesian3.fromDegrees(a[0],a[1],380),Cesium.Cartesian3.fromDegrees(b[0],b[1],380)];
}

function scopeRect(){
  const ps=state.SCOPE.pts;
  if(!ps.length)return Cesium.Rectangle.fromDegrees(0,0,1e-5,1e-5);
  const p0=ps[0],p1=state.SCOPE.hover||ps[1]||ps[0];
  const a=Math.min(p0[0],p1[0]),b=Math.max(p0[0],p1[0]),c=Math.min(p0[1],p1[1]),d=Math.max(p0[1],p1[1]);
  if(b-a<1e-5||d-c<1e-5)return Cesium.Rectangle.fromDegrees(a,c,a+1e-5,c+1e-5);
  return Cesium.Rectangle.fromDegrees(a,c,b,d);
}

function initScopePreview(){
  const V=state.CESIUM_VIEWER;if(!V)return;
  const line=V.entities.add({polyline:{
    positions:new Cesium.CallbackProperty(scopeLinePos,false),width:2,arcType:Cesium.ArcType.GEODESIC,
    material:new Cesium.PolylineDashMaterialProperty({color:Cesium.Color.fromCssColorString('#ffb020'),dashLength:14}),
    show:new Cesium.CallbackProperty(()=>state.SCOPE.mode==='poly'&&state.SCOPE.pts.length>0,false)}});
  const close=V.entities.add({polyline:{
    positions:new Cesium.CallbackProperty(scopeClosePos,false),width:1.4,arcType:Cesium.ArcType.GEODESIC,
    material:new Cesium.PolylineDashMaterialProperty({color:Cesium.Color.fromCssColorString('#ffb02099'),dashLength:10}),
    show:new Cesium.CallbackProperty(()=>state.SCOPE.mode==='poly'&&state.SCOPE.pts.length>1,false)}});
  const rect=V.entities.add({rectangle:{
    coordinates:new Cesium.CallbackProperty(scopeRect,false),
    material:Cesium.Color.fromCssColorString('#ffb0202b'),outline:true,
    outlineColor:Cesium.Color.fromCssColorString('#ffb020'),outlineWidth:2,height:300,
    show:new Cesium.CallbackProperty(()=>state.SCOPE.mode==='bbox'&&state.SCOPE.pts.length>0,false)}});
  state.CESIUM_GROUPS.scopePreview=[line,close,rect];
}

function addScopeVertex(p,i){
  const V=state.CESIUM_VIEWER;if(!V)return;
  state.CESIUM_GROUPS.scopePreview.push(V.entities.add({
    position:Cesium.Cartesian3.fromDegrees(p[0],p[1],380),
    point:{pixelSize:9,color:Cesium.Color.fromCssColorString('#ffb020'),
      outlineColor:Cesium.Color.fromCssColorString('#3a2200'),outlineWidth:1.5,
      disableDepthTestDistance:Number.POSITIVE_INFINITY},
    label:{text:String(i),font:'600 10px Consolas,monospace',fillColor:Cesium.Color.fromCssColorString('#ffcf6b'),
      showBackground:true,backgroundColor:Cesium.Color.fromCssColorString('#000000bb'),
      backgroundPadding:new Cesium.Cartesian2(4,2),pixelOffset:new Cesium.Cartesian2(0,-16),
      disableDepthTestDistance:Number.POSITIVE_INFINITY}}));
}

function scopeTickText(){
  const n=state.SCOPE.pts.length;
  if(state.SCOPE.mode==='bbox')return n<1?'点击矩形的一个角，再点对角 · Esc 取消':'已选 1 点，移动鼠标看预览，再点对角完成';
  return n<3?`已选 ${n} 点（至少 3 点）· 双击 / 右键 / 点「闭合」结束`:`已选 ${n} 点 · 双击 / 右键 / 点「闭合」结束`;
}

function startPick(mode){
  if(!state.CESIUM_VIEWER)return;
  clearMeasure();
  unbindPick();
  state.SCOPE={mode,pts:[],handler:null,hover:null,lastWin:null};
  clearGroup('scopePreview');
  initScopePreview();
  toolOn(mode==='overhead'?'mtOverhead':mode==='poly'?'mtPoly':'mtBbox',true);
  const ok=h('hintOk');if(ok)ok.textContent=mode==='poly'?'闭合':'完成';
  setHint(TOOL_TIPS[mode]||'',mode!=='overhead');
  state.CESIUM_VIEWER.scene.canvas.style.cursor='crosshair';
  const hd=new Cesium.ScreenSpaceEventHandler(state.CESIUM_VIEWER.scene.canvas);
  state.SCOPE.handler=hd;state.TRACK.scopeHandler=hd;
  hd.setInputAction(ev=>{
    const p=pickLonLat(ev.position);if(!p)return;
    if(state.SCOPE.mode==='overhead'){unbindPick();doOverhead(p[0],p[1]);return}
    // 双击会连发两次 LEFT_CLICK：同位置、短时间内的第二击丢掉
    const lw=state.SCOPE.lastWin;
    if(lw&&Date.now()-lw.t<900&&Math.hypot(ev.position.x-lw.x,ev.position.y-lw.y)<10)return;
    state.SCOPE.lastWin={x:ev.position.x,y:ev.position.y,t:Date.now()};
    state.SCOPE.pts.push(p);
    addScopeVertex(p,state.SCOPE.pts.length);
    if(state.SCOPE.mode==='bbox'&&state.SCOPE.pts.length>=2){finishScopePick();return}
    setHint(scopeTickText(),true);
  },Cesium.ScreenSpaceEventType.LEFT_CLICK);
  hd.setInputAction(ev=>{state.SCOPE.hover=pickLonLat(ev.endPosition)},Cesium.ScreenSpaceEventType.MOUSE_MOVE);
  hd.setInputAction(()=>finishScopePick(),Cesium.ScreenSpaceEventType.LEFT_DOUBLE_CLICK);
  hd.setInputAction(()=>finishScopePick(),Cesium.ScreenSpaceEventType.RIGHT_CLICK);
  document.addEventListener('keydown',scopeKeydown);
}

function scopeKeydown(e){
  // Esc 统一由全局键盘处理（那里还要兼顾量算），这里只接回车闭合
  if(e.key==='Enter'){finishScopePick();e.preventDefault()}
}

function finishScopePick(){
  const mode=state.SCOPE.mode;if(!mode||mode==='overhead')return;
  // 双击会多派发一次 click，末尾可能留下同位置的重叠点：按 5m 去重
  const near=(a,b)=>Math.abs(a[0]-b[0])<5e-5&&Math.abs(a[1]-b[1])<5e-5;
  const pts=[];
  state.SCOPE.pts.forEach(p=>{const q=pts[pts.length-1];if(!q||!near(q,p))pts.push(p)});
  if(pts.length>2&&near(pts[0],pts[pts.length-1]))pts.pop();
  if(mode==='poly'){
    if(pts.length<3){setHint('多边形至少需要 3 个顶点，继续点击',true);return}
    unbindPick();setScope(polyWkt(pts),'多边形范围');
    setHint(`多边形范围已生成（${pts.length} 个顶点）· 点工具条「过境」算各星入境/出境`);
  }else{
    if(pts.length<2){setHint('框选需要两个对角点',true);return}
    unbindPick();setScope(bboxWkt(pts),'框选范围');
    setHint('矩形范围已生成 · 点工具条「过境」算各星入境/出境');
  }
  state.SCOPE.mode=null;state.SCOPE.pts=[];state.SCOPE.hover=null;
}

function cancelScopePick(){
  const had=!!state.SCOPE.mode;
  unbindPick();
  state.SCOPE.mode=null;state.SCOPE.pts=[];state.SCOPE.hover=null;
  setHint(had?'已取消选点':'');
}

function boxWkt(lon,lat,halfKm){
  const dLat=halfKm/111.32, dLon=halfKm/(111.32*Math.max(0.08,Math.cos(lat*Math.PI/180)));
  const a=lon-dLon,b=lon+dLon,c=lat-dLat,d=lat+dLat;
  return `POLYGON((${a.toFixed(6)} ${c.toFixed(6)},${b.toFixed(6)} ${c.toFixed(6)},${b.toFixed(6)} ${d.toFixed(6)},${a.toFixed(6)} ${d.toFixed(6)},${a.toFixed(6)} ${c.toFixed(6)}))`;
}

function bboxWkt(pts){
  const lons=pts.map(p=>p[0]),lats=pts.map(p=>p[1]);
  const a=Math.min(...lons),b=Math.max(...lons),c=Math.min(...lats),d=Math.max(...lats);
  return `POLYGON((${a.toFixed(6)} ${c.toFixed(6)},${b.toFixed(6)} ${c.toFixed(6)},${b.toFixed(6)} ${d.toFixed(6)},${a.toFixed(6)} ${d.toFixed(6)},${a.toFixed(6)} ${c.toFixed(6)}))`;
}

function polyWkt(pts){
  const r=pts.concat([pts[0]]).map(p=>`${p[0].toFixed(6)} ${p[1].toFixed(6)}`).join(',');
  return `POLYGON((${r}))`;
}

function circleWkt(lon,lat,rKm){
  const dLat=rKm/111.32, dLon=rKm/(111.32*Math.max(0.08,Math.cos(lat*Math.PI/180)));
  const pts=[];
  for(let i=0;i<48;i++){const a=i/48*Math.PI*2;pts.push([lon+Math.cos(a)*dLon,lat+Math.sin(a)*dLat])}
  pts.push(pts[0]);
  return `POLYGON((${pts.map(p=>p[0].toFixed(6)+' '+p[1].toFixed(6)).join(',')}))`;
}

function setScope(wkt,label){
  state.TRACK.scopeWkt=wkt;state.TRACK.scopeLabel=label||'';
  clearGroup('scope');clearGroup('scopePreview');
  if(!state.CESIUM_VIEWER)return;
  drawWktCesiumRaw('scope',wkt,'#ffb020',.16,300);
  // 面轮廓单独描一条线，比 polygon.outline 更醒目
  parseWktPolygons(wkt).forEach(ring=>{
    state.CESIUM_GROUPS.scope.push(state.CESIUM_VIEWER.entities.add({polyline:{
      positions:ring.map(p=>Cesium.Cartesian3.fromDegrees(p[0],p[1],320)),width:2,
      material:Cesium.Color.fromCssColorString('#ffb020')}}));
  });
  setGlobeStat('当前范围',label||'已选');
  // 范围是全局唯一的一份：仿真页 / 规划页开着就同步过去
  const sw=h('simWkt');if(sw){sw.value=wkt;syncSimScopeTag()}
  const pw=h('plWkt');if(pw){pw.value=wkt;syncPlScopeTag()}
}

function clearScope(){
  state.TRACK.scopeWkt='';state.TRACK.scopeLabel='';
  clearGroup('scope');clearGroup('scopePreview');
  setGlobeStat('跟踪卫星',state.TRACK.selected.size);
}

function geoDist(a,b){
  return new Cesium.EllipsoidGeodesic(
    Cesium.Cartographic.fromDegrees(a[0],a[1]),
    Cesium.Cartographic.fromDegrees(b[0],b[1])).surfaceDistance;
}

function pathLen(pts){let s=0;for(let i=1;i<pts.length;i++)s+=geoDist(pts[i-1],pts[i]);return s}

function sphArea(pts){
  if(pts.length<3)return 0;
  let sum=0;
  for(let i=0;i<pts.length;i++){
    const a=pts[i],b=pts[(i+1)%pts.length];
    let dl=(b[0]-a[0])*Math.PI/180;
    while(dl>Math.PI)dl-=2*Math.PI;
    while(dl<-Math.PI)dl+=2*Math.PI;
    sum+=dl*(2+Math.sin(a[1]*Math.PI/180)+Math.sin(b[1]*Math.PI/180));
  }
  return Math.abs(sum)*state.R_MEAN*state.R_MEAN/2;
}

function measArr(hover){
  const a=state.MEASURE.pts.slice();
  if(hover)a.push(hover);
  return a;
}

function buildMeasureEnts(){
  const v=state.CESIUM_VIEWER,C=Cesium.Cartesian3;
  const cyan=Cesium.Color.fromCssColorString('#38d9ff');
  const line=v.entities.add({polyline:{
    positions:new Cesium.CallbackProperty(()=>measArr(state.MEASURE.hover).map(p=>C.fromDegrees(p[0],p[1],80)),false),
    width:2.5,arcType:Cesium.ArcType.GEODESIC,material:cyan,
    depthFailMaterial:new Cesium.PolylineDashMaterialProperty({color:cyan.withAlpha(.4)})
  }});
  state.MEASURE.ents.push(line);state.MEASURE.lineEnt=line;
  if(state.MEASURE.mode==='area'){
    const poly=v.entities.add({polygon:{
      hierarchy:new Cesium.CallbackProperty(()=>{
        const a=state.MEASURE.pts;
        return a.length<3?new Cesium.PolygonHierarchy([]):
          new Cesium.PolygonHierarchy(a.map(p=>C.fromDegrees(p[0],p[1],0)));
      },false),
      height:0,perPositionHeight:false,
      material:Cesium.Color.fromCssColorString('#38d9ff').withAlpha(.16)
    }});
    const ring=v.entities.add({polyline:{
      positions:new Cesium.CallbackProperty(()=>{
        const a=state.MEASURE.pts;
        if(a.length<3)return [];
        return a.concat([a[0]]).map(p=>C.fromDegrees(p[0],p[1],90));
      },false),
      width:1.5,arcType:Cesium.ArcType.GEODESIC,
      material:Cesium.Color.fromCssColorString('#7fe9ff').withAlpha(.7)
    }});
    state.MEASURE.ents.push(poly,ring);state.MEASURE.polyEnt=poly;state.MEASURE.ringEnt=ring;
  }
  const lab=v.entities.add({position:Cesium.Cartesian3.fromDegrees(0,0,0),label:{
    show:false,
    font:'600 14px "Microsoft YaHei",sans-serif',
    fillColor:Cesium.Color.fromCssColorString('#eaf6ff'),
    outlineColor:Cesium.Color.fromCssColorString('#00121f'),outlineWidth:4,
    style:Cesium.LabelStyle.FILL_AND_OUTLINE,
    showBackground:true,backgroundColor:Cesium.Color.fromCssColorString('#0a2a44').withAlpha(.88),
    backgroundPadding:new Cesium.Cartesian2(10,6),
    pixelOffset:new Cesium.Cartesian2(0,-24),
    horizontalOrigin:Cesium.HorizontalOrigin.CENTER,
    verticalOrigin:Cesium.VerticalOrigin.BOTTOM,
    disableDepthTestDistance:Number.POSITIVE_INFINITY
  }});
  state.MEASURE.ents.push(lab);state.MEASURE.labelEnt=lab;
}

function refreshMeasureDots(){
  const v=state.CESIUM_VIEWER;
  state.MEASURE.dots.forEach(e=>v.entities.remove(e));
  state.MEASURE.dots=state.MEASURE.pts.map(p=>v.entities.add({
    position:Cesium.Cartesian3.fromDegrees(p[0],p[1],80),
    point:{pixelSize:6,color:Cesium.Color.fromCssColorString('#38d9ff'),
      outlineColor:Cesium.Color.fromCssColorString('#00121f'),outlineWidth:2,
      disableDepthTestDistance:Number.POSITIVE_INFINITY}
  }));
}

function measAnchor(arr){
  if(!arr.length)return null;
  if(state.MEASURE.mode==='dist')return arr[Math.floor(arr.length/2)];
  let x=0,y=0;arr.forEach(p=>{x+=p[0];y+=p[1]});
  return [x/arr.length,y/arr.length];
}

function measText(arr){
  if(state.MEASURE.mode==='dist'){
    const L=pathLen(arr);
    state.MEASURE.value=L;
    return {txt:'总长 '+fmtDist(L),tip:fmtDist(L),sub:`${Math.max(0,arr.length-1)} 段 · ${arr.length} 节点`};
  }
  const A=sphArea(arr);
  const P=arr.length>2?pathLen(arr.concat([arr[0]])):0;
  state.MEASURE.value=A;
  return {txt:'面积 '+fmtArea(A,true),tip:fmtArea(A,true),sub:`${arr.length} 顶点${P?' · 周长 '+fmtDist(P):''}`};
}

function renderMeasure(hover){
  const v=state.CESIUM_VIEWER;if(!v||!state.MEASURE.mode)return;
  state.MEASURE.hover=hover||null;
  if(!state.MEASURE.lineEnt)buildMeasureEnts();
  const arr=measArr(state.MEASURE.hover);
  const t=measText(arr);
  const a=measAnchor(arr);
  if(a&&state.MEASURE.labelEnt){
    const lab=state.MEASURE.labelEnt.label;
    lab.show=true;
    state.MEASURE.labelEnt.position=Cesium.Cartesian3.fromDegrees(a[0],a[1],120);
    if(t.txt!==state.MEASURE.lastTxt){lab.text=t.txt;state.MEASURE.lastTxt=t.txt}
  }
  updateMeasTip(t);
  return t;
}

function updateMeasTip(t){
  const el=h('measTip');if(!el)return;
  if(!state.MEASURE.mode||!state.MEASURE.hover||!t){el.classList.remove('show');return}
  el.innerHTML=`<b>${esc(t.tip)}</b><div class="s">${esc(t.sub)} · 双击结束</div>`;
  el.classList.add('show');
}

function moveMeasTip(win){
  const el=h('measTip'),pane=h('globePane');
  if(!el||!pane||!el.classList.contains('show')||!win)return;
  const w=el.offsetWidth||150,hh=el.offsetHeight||40;
  const pw=pane.clientWidth,ph=pane.clientHeight;
  let x=win.x+18,y=win.y+20;
  if(x+w>pw-10)x=win.x-w-14;
  if(y+hh>ph-10)y=win.y-hh-14;
  el.style.left=Math.max(6,x)+'px';
  el.style.top=Math.max(6,y)+'px';
}

function unbindMeasure(){
  if(state.MEASURE.handler){try{state.MEASURE.handler.destroy()}catch(e){}state.MEASURE.handler=null}
  if(state.CESIUM_VIEWER)state.CESIUM_VIEWER.scene.canvas.style.cursor='';
}

function startMeasure(mode){
  if(!state.CESIUM_VIEWER)return;
  if(state.MEASURE.handler&&state.MEASURE.mode===mode){finishMeasure();return}
  unbindPick();
  clearMeasure();
  state.MEASURE.mode=mode;state.MEASURE.lastWin=null;state.MEASURE.lastTxt='';
  toolOn(mode==='dist'?'mtDist':'mtArea',true);
  setHint(mode==='dist'?'测距：单击地球添加节点，双击或右键结束，Esc 取消':'面积：单击添加顶点，双击或右键闭合，Esc 取消');
  state.CESIUM_VIEWER.scene.canvas.style.cursor='crosshair';
  const hd=new Cesium.ScreenSpaceEventHandler(state.CESIUM_VIEWER.scene.canvas);
  state.MEASURE.handler=hd;
  hd.setInputAction(ev=>{
    const p=pickLonLat(ev.position);if(!p)return;
    // 双击会连发两次 LEFT_CLICK：按屏幕像素去重，远视角下 1px 就是几十公里
    if(state.MEASURE.lastWin){
      const dx=ev.position.x-state.MEASURE.lastWin.x,dy=ev.position.y-state.MEASURE.lastWin.y;
      if(Date.now()-state.MEASURE.lastWin.t<800&&Math.hypot(dx,dy)<8)return;
    }
    state.MEASURE.lastWin={x:ev.position.x,y:ev.position.y,t:Date.now()};
    state.MEASURE.pts.push(p);
    refreshMeasureDots();
    renderMeasure(null);
    moveMeasTip(ev.position);
    setHint(mode==='dist'?`已测 ${state.MEASURE.pts.length} 点，双击结束`:`已选 ${state.MEASURE.pts.length} 顶点，双击闭合`);
  },Cesium.ScreenSpaceEventType.LEFT_CLICK);
  hd.setInputAction(ev=>{
    const p=pickLonLat(ev.endPosition);
    renderMeasure(p||null);
    moveMeasTip(ev.endPosition);
  },Cesium.ScreenSpaceEventType.MOUSE_MOVE);
  hd.setInputAction(()=>finishMeasure(),Cesium.ScreenSpaceEventType.LEFT_DOUBLE_CLICK);
  hd.setInputAction(()=>finishMeasure(),Cesium.ScreenSpaceEventType.RIGHT_CLICK);
}

function finishMeasure(){
  if(!state.MEASURE.mode)return;
  const mode=state.MEASURE.mode,need=mode==='dist'?2:3;
  const arr=state.MEASURE.pts.slice();
  unbindMeasure();
  state.MEASURE.hover=null;
  h('mtDist').classList.remove('on');h('mtArea').classList.remove('on');
  h('measTip').classList.remove('show');
  // 双击的两击都会进 LEFT_CLICK，落点重合时去掉多出来的那个
  while(arr.length>=2&&geoDist(arr[arr.length-1],arr[arr.length-2])<5)arr.pop();
  if(arr.length<need){clearMeasure();setHint('');return}
  state.MEASURE.pts=arr;
  refreshMeasureDots();
  const t=renderMeasure(null)||measText(arr);
  setHint(mode==='dist'?`测距完成：${fmtDist(state.MEASURE.value)}`:`面积量算完成：${fmtArea(state.MEASURE.value)}`);
}

function clearMeasure(){
  const v=state.CESIUM_VIEWER;
  unbindMeasure();
  if(v){
    state.MEASURE.ents.concat(state.MEASURE.dots).forEach(e=>{try{v.entities.remove(e)}catch(err){}});
  }
  state.MEASURE.ents=[];state.MEASURE.dots=[];
  state.MEASURE.lineEnt=state.MEASURE.polyEnt=state.MEASURE.ringEnt=state.MEASURE.labelEnt=null;
  state.MEASURE.pts=[];state.MEASURE.hover=null;state.MEASURE.mode=null;state.MEASURE.value=0;state.MEASURE.lastWin=null;state.MEASURE.lastTxt='';
  h('mtDist').classList.remove('on');h('mtArea').classList.remove('on');
  const el=h('measTip');if(el)el.classList.remove('show');
}

function goHome(){
  const v=state.CESIUM_VIEWER;if(!v)return;
  const fly=()=>v.camera.flyTo({
    destination:Cesium.Cartesian3.fromDegrees(state.HOME_VIEW.lon,state.HOME_VIEW.lat,state.HOME_VIEW.height),
    orientation:{heading:0,pitch:-Cesium.Math.PI_OVER_TWO,roll:0},
    duration:1.4
  });
  if(v.scene.mode===Cesium.SceneMode.SCENE2D){
    // morph 期间调用 flyTo 会被打断，等场景重建完再飞
    v.scene.morphTo3D(1.2);
    setTimeout(()=>{updateModeBtn();fly()},2200);
  }else fly();
}

function zoomView(dir){
  const v=state.CESIUM_VIEWER;if(!v)return;
  const c=v.camera;
  const hgt=Math.max(50,c.positionCartographic.height);
  try{
    if(dir>0)c.zoomIn(hgt*0.42);else c.zoomOut(hgt*0.55);
  }catch(e){
    // 二维模式兜底：直接移动相机高度
    if(v.scene.mode===Cesium.SceneMode.SCENE2D){
      const f=c.frustum;
      if(f.right&&f.left){const k=dir>0?0.65:1.6;f.right*=k;f.left*=k;f.top*=k;f.bottom*=k}
    }
  }
}

function updateModeBtn(){
  const b=h('mtMode'),t=h('mtModeTxt');if(!b||!t||!state.CESIUM_VIEWER)return;
  const is2d=state.CESIUM_VIEWER.scene.mode===Cesium.SceneMode.SCENE2D;
  t.textContent=is2d?'2D':'3D';
  b.title=is2d?'切换为三维球面视角':'切换为二维平面视角';
  b.classList.toggle('on',is2d);
}

function toggleModeView(){
  const v=state.CESIUM_VIEWER;if(!v)return;
  const s=v.scene;
  if(s.mode===Cesium.SceneMode.MORPHING)return;
  const cv=s.canvas;
  // morph 后 Cesium 会把 2D 视图拉回 (0,0)，先记住当前屏幕中心的地表点，切换后还原
  const ctr=pickLonLat(new Cesium.Cartesian2(cv.clientWidth/2,cv.clientHeight/2));
  const to2d=s.mode!==Cesium.SceneMode.SCENE2D;
  if(to2d){s.morphTo2D(1.8)}else{s.morphTo3D(1.8)}
  let n=0;
  const t=setInterval(()=>{
    updateModeBtn();
    if(++n>40||(n>3&&s.mode!==Cesium.SceneMode.MORPHING)){
      clearInterval(t);updateModeBtn();
      if(!ctr||s.mode===Cesium.SceneMode.MORPHING)return;
      try{
        if(to2d)v.camera.setView({destination:Cesium.Cartesian3.fromDegrees(ctr[0],ctr[1],2600000)});
        else v.camera.flyTo({
          destination:Cesium.Cartesian3.fromDegrees(ctr[0],ctr[1],3000000),
          orientation:{heading:0,pitch:-Cesium.Math.PI_OVER_TWO,roll:0},duration:1.2});
      }catch(e){}
    }
  },200);
}

function viewTool(a){
  if(!state.CESIUM_VIEWER)return;
  if(a==='zoomIn')zoomView(1);
  else if(a==='zoomOut')zoomView(-1);
  else if(a==='home')goHome();
  else if(a==='mode')toggleModeView();
}

export { addScopeVertex, bboxWkt, boxWkt, buildMeasureEnts, cancelScopePick, circleWkt, clearMeasure, clearScope, finishMeasure, finishScopePick, geoDist, goHome, initScopePreview, mapTool, measAnchor, measArr, measText, moveMeasTip, pathLen, pickLonLat, polyWkt, refreshMeasureDots, renderMeasure, scopeClosePos, scopeKeydown, scopeLinePos, scopeRect, scopeTickText, setScope, sphArea, startMeasure, startPick, toggleModeView, unbindMeasure, unbindPick, updateMeasTip, updateModeBtn, viewTool, zoomView };
