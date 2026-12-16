import {isWeixinMiniProgram} from './platform';

type Device = {platform?:string; system?:string; osName?:string};

export function needsOrderSupport(mini:boolean,device:Device){
  if(!mini)return false;
  return [device.platform,device.osName,device.system].some(value=>/^(ios|ipados|iphone os)(?:\s|$)/i.test(value?.trim()||''));
}

export function orderNeedsSupport(){
  if(!isWeixinMiniProgram)return false;
  try{
    if(typeof uni.getDeviceInfo==='function'){
      const info:Device=uni.getDeviceInfo();
      if(info.platform||info.system||info.osName)return needsOrderSupport(true,info);
    }
  }catch{/* Older WeChat clients may only provide system information. */}
  try{return needsOrderSupport(true,uni.getSystemInfoSync());}catch{return false;}
}

export function showOrderSupport(){
  return uni.showModal({title:'下单提示',content:'请联系客服下单',showCancel:false,confirmText:'知道了'});
}
