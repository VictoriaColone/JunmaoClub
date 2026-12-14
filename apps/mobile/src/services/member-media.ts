import {apiRequestUrl} from '@stellar/core';
import {isWeixinMiniProgram} from './platform';

// Native image and audio elements cannot supply the client headers used by the mini-program API.
export function memberMediaUrl(base:string,path:string,kind:'avatar'|'voice',memberId?:string){
  const match=/^\/v1\/catalog\/escorts\/([A-Za-z0-9_-]+)\/(avatar|voice)(?:\?[^#]*)?$/.exec(path);
  if(!match||match[2]!==kind||(memberId!==undefined&&match[1]!==memberId))return '';
  try{
    const url=apiRequestUrl(base,path);
    // uni-image treats a root-relative src as an asset under the H5 build directory.
    // #ifdef H5
    if(url.startsWith('/')&&typeof location!=='undefined')return new URL(url,location.origin).href;
    // #endif
    return url;
  }catch{return '';}
}

const pending=new Map<string,Promise<ArrayBuffer>>();
export function requestMemberMedia(url:string,kind:'avatar'|'voice'){
  const current=pending.get(url);
  if(current)return current;
  const request=new Promise<ArrayBuffer>((resolve,reject)=>{
    uni.request({
      url,method:'GET',dataType:'text',responseType:'arraybuffer',timeout:10_000,
      header:{'X-Session-Audience':'user','X-Client-Type':isWeixinMiniProgram?'mini-program':'h5',Accept:kind==='avatar'?'image/jpeg':'audio/wav'},
      success(res){
        const data=res.data;
        if(res.statusCode===200 && data instanceof ArrayBuffer){
          const bytes=new Uint8Array(data);
          const valid=kind==='avatar'
            ? bytes.length<=65536 && bytes[0]===255 && bytes[1]===216 && bytes[2]===255
            : bytes.length<=480044 && bytes.length>44 && new DataView(data).getUint32(0)===0x52494646;
          if(valid){resolve(data);return;}
        }
        reject(new Error('成员资料加载失败'));
      },
      fail:reject
    });
  }).finally(()=>pending.delete(url));
  pending.set(url,request);
  return request;
}
