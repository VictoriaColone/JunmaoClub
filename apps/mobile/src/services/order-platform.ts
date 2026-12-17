import { isWeixinMiniProgram } from './platform';

type Device = {platform?:string; system?:string; osName?:string};
type OrderSettings = {miniIosOrderingEnabled?:boolean};

export function isAppleDevice(device:Device){
  return [device.platform,device.osName,device.system].some(value=>/^(ios|ipados|iphone(?: os)?|ipad|ipod)(?:\s|$)/i.test(value?.trim()||''));
}

export function isIosMini(){
  if(!isWeixinMiniProgram)return false;
  try{
    if(typeof uni.getDeviceInfo==='function'){
      const info:Device=uni.getDeviceInfo();
      if(info.platform||info.system||info.osName)return isAppleDevice(info);
    }
  }catch{/* Older clients expose only getSystemInfoSync. */}
  try{return isAppleDevice(uni.getSystemInfoSync());}catch{return false;}
}

export const orderCheckFailed='暂时无法下单，请稍后重试';

export function reservationOnly(settings:OrderSettings|null,iosMini=isIosMini()){
  return iosMini&&settings?.miniIosOrderingEnabled!==true;
}

export async function visibleProducts<T>(visibility:Promise<OrderSettings>|null,list:()=>Promise<T[]>){
  if(visibility&&reservationOnly(await visibility,true))return [];
  return list();
}

// Only iOS needs a live policy read. Older servers retain the former support-only behavior.
export async function orderNeedsSupport(read:()=>Promise<OrderSettings>,iosMini=isIosMini()){
  if(!iosMini)return false;
  try{return reservationOnly(await read(),true);}
  catch{throw new Error(orderCheckFailed);}
}

export function showOrderSupport(){
  return uni.showModal({title:'下单提示',content:'请联系客服下单',showCancel:false,confirmText:'知道了'});
}

export function supportsApplePayment(version:string){
  const match=/^(\d+)\.(\d+)\.(\d+)/.exec(version);
  if(!match)return false;
  const [major,minor,patch]=match.slice(1).map(Number);
  return major>8||(major===8&&(minor>0||patch>=68));
}

export function needsWechatUpdate(){
  if(!isIosMini())return false;
  let version='';
  try{version=uni.getAppBaseInfo?.().version||'';}catch{/* Use the previous API. */}
  if(!version)try{version=uni.getSystemInfoSync().version||'';}catch{/* Native capability is checked separately. */}
  return !!version&&!supportsApplePayment(version);
}
