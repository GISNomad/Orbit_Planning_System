/* 由 scripts/split-modules.js 生成，请勿手工调整分组 */
import { doLogout } from './auth.js';
import { state } from './state.js';

async function api(path,opts={}){
  const headers=Object.assign({},opts.headers||{});
  if(state.TOKEN)headers['Authorization']='Bearer '+state.TOKEN;
  if(opts.body&&!headers['Content-Type'])headers['Content-Type']='application/json';
  const res=await fetch(state.API+path,Object.assign({},opts,{headers}));
  if(res.status===401){doLogout();throw new Error('登录已失效，请重新登录')}
  const txt=await res.text();let d;try{d=JSON.parse(txt)}catch(e){d=txt}
  if(d&&d.code!==undefined&&d.code!==0)throw new Error(d.message||('业务错误 '+d.code));
  if(!res.ok)throw new Error(d&&d.message?d.message:('HTTP '+res.status));
  return d&&d.data!==undefined?d.data:d;
}

export { api };
