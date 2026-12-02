/* 由 scripts/split-modules.js 生成，请勿手工调整分组 */

const API='http://127.0.0.1:8081';

const TOKEN_KEY='vgs_token';

let TOKEN=localStorage.getItem(TOKEN_KEY)||'', USER=null, MAP=null, GLOBE_RUNNING=false;

let SIM_POLL=null, CESIUM_VIEWER=null, CESIUM_GROUPS={}, LAYER_STATE={strips:true,mission:true,lighting:false,ground:true};

let LAST_SIM_RESULT=null, CACHED_STRIPS=[], LAST_MISSION_WKT='';

let SIM_HL=null, SIM_REQUEST=null;

const GCFG={percent:0,lat:0,lng:0,segX:14,segY:12,isHaloVisible:true,isPoleVisible:true,autoSpin:true,zoom:0};

let gDoms,gVerts,world,worldBg,globe,globeCtl,globePole,globeHalo;

let rX=0,rY=0,rZ=0,sinRX,sinRY,sinRZ,cosRX,cosRY,cosRZ,pixelExpandOffset=1.5,tick=1;

const IMG={diffuse:'__IMG_DIFFUSE__'};

let gLast=0,gZoomCache=null,gPoleShown=null,gHaloShown=null;

let CESIUM_LOADING=null;

let CURRENT='track';

let SESSION_TIMER=null;

let GROUND_STATIONS=[];

let TRACK={sats:[],selected:new Set(),viewerClock:null,hawkOn:false,passes:[],scopeWkt:'',scopeLabel:'',scopeMode:'',timer:null,span:'arc',trailOn:true,orbitOn:true,sensorOn:false,focus:null,locked:false};

let TRACK_DS=null;

let SCOPE={mode:null,pts:[],handler:null};

let FC={data:[],timer:null};

let HINT_TIMER=null;

const MEASURE={mode:null,pts:[],hover:null,handler:null,ents:[],dots:[],value:0,lastWin:null,lastTxt:''};

const R_MEAN=6371008.8;

const HOME_VIEW={lon:105,lat:36,height:13000000};

let SHP_LIB=null;

let RG={stack:[]};

let SATS=[];

let curTaskId=null;

let PL={sessionId:'',stripes:[],tab:'pass',mode:'fast',coverPercent:0,coverArea:0,missionArea:0,
        hl:null,drawerId:null,pickHandler:null};

let PL_PREVIEW=[];

let PL_LAYERS=[];

/* 统一访问入口：其他模块通过 state.xxx 读写，赋值会写回上面的模块变量 */
export const state = {
  get API(){return API},
  get TOKEN_KEY(){return TOKEN_KEY},
  get TOKEN(){return TOKEN}, set TOKEN(v){TOKEN=v},
  get USER(){return USER}, set USER(v){USER=v},
  get MAP(){return MAP}, set MAP(v){MAP=v},
  get GLOBE_RUNNING(){return GLOBE_RUNNING}, set GLOBE_RUNNING(v){GLOBE_RUNNING=v},
  get SIM_POLL(){return SIM_POLL}, set SIM_POLL(v){SIM_POLL=v},
  get CESIUM_VIEWER(){return CESIUM_VIEWER}, set CESIUM_VIEWER(v){CESIUM_VIEWER=v},
  get CESIUM_GROUPS(){return CESIUM_GROUPS}, set CESIUM_GROUPS(v){CESIUM_GROUPS=v},
  get LAYER_STATE(){return LAYER_STATE}, set LAYER_STATE(v){LAYER_STATE=v},
  get LAST_SIM_RESULT(){return LAST_SIM_RESULT}, set LAST_SIM_RESULT(v){LAST_SIM_RESULT=v},
  get CACHED_STRIPS(){return CACHED_STRIPS}, set CACHED_STRIPS(v){CACHED_STRIPS=v},
  get LAST_MISSION_WKT(){return LAST_MISSION_WKT}, set LAST_MISSION_WKT(v){LAST_MISSION_WKT=v},
  get SIM_HL(){return SIM_HL}, set SIM_HL(v){SIM_HL=v},
  get SIM_REQUEST(){return SIM_REQUEST}, set SIM_REQUEST(v){SIM_REQUEST=v},
  get CESIUM_LOADING(){return CESIUM_LOADING}, set CESIUM_LOADING(v){CESIUM_LOADING=v},
  get GCFG(){return GCFG},
  get IMG(){return IMG},
  get MEASURE(){return MEASURE},
  get R_MEAN(){return R_MEAN},
  get HOME_VIEW(){return HOME_VIEW},
  get SCOPE(){return SCOPE}, set SCOPE(v){SCOPE=v},
  get FC(){return FC}, set FC(v){FC=v},
  get SHP_LIB(){return SHP_LIB}, set SHP_LIB(v){SHP_LIB=v},
  get RG(){return RG}, set RG(v){RG=v},
  get SATS(){return SATS}, set SATS(v){SATS=v},
  get PL_PREVIEW(){return PL_PREVIEW}, set PL_PREVIEW(v){PL_PREVIEW=v},
  get PL_LAYERS(){return PL_LAYERS}, set PL_LAYERS(v){PL_LAYERS=v},
  get gDoms(){return gDoms}, set gDoms(v){gDoms=v},
  get gVerts(){return gVerts}, set gVerts(v){gVerts=v},
  get world(){return world}, set world(v){world=v},
  get worldBg(){return worldBg}, set worldBg(v){worldBg=v},
  get globe(){return globe}, set globe(v){globe=v},
  get globeCtl(){return globeCtl}, set globeCtl(v){globeCtl=v},
  get globePole(){return globePole}, set globePole(v){globePole=v},
  get globeHalo(){return globeHalo}, set globeHalo(v){globeHalo=v},
  get rX(){return rX}, set rX(v){rX=v},
  get rY(){return rY}, set rY(v){rY=v},
  get rZ(){return rZ}, set rZ(v){rZ=v},
  get sinRX(){return sinRX}, set sinRX(v){sinRX=v},
  get sinRY(){return sinRY}, set sinRY(v){sinRY=v},
  get sinRZ(){return sinRZ}, set sinRZ(v){sinRZ=v},
  get cosRX(){return cosRX}, set cosRX(v){cosRX=v},
  get cosRY(){return cosRY}, set cosRY(v){cosRY=v},
  get cosRZ(){return cosRZ}, set cosRZ(v){cosRZ=v},
  get pixelExpandOffset(){return pixelExpandOffset}, set pixelExpandOffset(v){pixelExpandOffset=v},
  get tick(){return tick}, set tick(v){tick=v},
  get gLast(){return gLast}, set gLast(v){gLast=v},
  get gZoomCache(){return gZoomCache}, set gZoomCache(v){gZoomCache=v},
  get gPoleShown(){return gPoleShown}, set gPoleShown(v){gPoleShown=v},
  get gHaloShown(){return gHaloShown}, set gHaloShown(v){gHaloShown=v},
  get CURRENT(){return CURRENT}, set CURRENT(v){CURRENT=v},
  get SESSION_TIMER(){return SESSION_TIMER}, set SESSION_TIMER(v){SESSION_TIMER=v},
  get GROUND_STATIONS(){return GROUND_STATIONS}, set GROUND_STATIONS(v){GROUND_STATIONS=v},
  get TRACK(){return TRACK}, set TRACK(v){TRACK=v},
  get TRACK_DS(){return TRACK_DS}, set TRACK_DS(v){TRACK_DS=v},
  get HINT_TIMER(){return HINT_TIMER}, set HINT_TIMER(v){HINT_TIMER=v},
  get curTaskId(){return curTaskId}, set curTaskId(v){curTaskId=v},
  get PL(){return PL}, set PL(v){PL=v}
};


export { API, CACHED_STRIPS, CESIUM_GROUPS, CESIUM_LOADING, CESIUM_VIEWER, CURRENT, FC, GCFG, GLOBE_RUNNING, GROUND_STATIONS, HINT_TIMER, HOME_VIEW, IMG, LAST_MISSION_WKT, LAST_SIM_RESULT, LAYER_STATE, MAP, MEASURE, PL, PL_LAYERS, PL_PREVIEW, RG, R_MEAN, SATS, SCOPE, SESSION_TIMER, SHP_LIB, SIM_HL, SIM_POLL, SIM_REQUEST, TOKEN, TOKEN_KEY, TRACK, TRACK_DS, USER, cosRX, cosRY, cosRZ, curTaskId, gDoms, gHaloShown, gLast, gPoleShown, gVerts, gZoomCache, globe, globeCtl, globeHalo, globePole, pixelExpandOffset, rX, rY, rZ, sinRX, sinRY, sinRZ, tick, world, worldBg };
