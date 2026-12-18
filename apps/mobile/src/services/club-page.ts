import {inject,type InjectionKey} from 'vue';
import {apiRequestUrl,type EscortProfile,type Product,type ServiceType} from '@stellar/core';

export const catalogKey=(id:unknown)=>typeof id==='string'&&/^[A-Za-z0-9_-]{1,48}$/.test(id)?id:'';

export function bannerSrc(base:string,club:string,id:string,part:'cover'|'activity'){
  if(!catalogKey(club)||!catalogKey(id))return '';
  const url=apiRequestUrl(base,'/v1/catalog/clubs/'+club+'/banners/'+id+'/'+part);
  // #ifdef H5
  if(url.startsWith('/')&&typeof location!=='undefined')return new URL(url,location.origin).href;
  // #endif
  return url;
}

export function memberLink(id:string,clubId?:string,game='all',type:ServiceType|'auto'='auto'){
  return '/pages/catalog/escort?id='+encodeURIComponent(id)+'&game='+encodeURIComponent(game)+'&type='+type+
    (clubId?'&clubs='+encodeURIComponent(clubId):'');
}

// A banner or a user card does not specify the type of service.
export function memberDefaultType(profile:EscortProfile,products:Product[],clubs:string[]|null):ServiceType{
  const options=profile.memberships?.filter(m=>!clubs||clubs.includes(m.clubId))||[];
  const priced=options.filter(m=>products.some(p=>p.active&&(p.clubId||'official')===m.clubId&&p.gameId===m.gameId&&p.serviceType===m.serviceType));
  return (priced.find(m=>m.available)||options.find(m=>m.available)||priced[0]||options[0])?.serviceType||profile.qualifications[0]||'hourly';
}

// Keep the login callback alive if clearing an expired session unmounts the card.
export const socialLoginKey:InjectionKey<()=>void>=Symbol('social-login');
export const useSocialLogin=()=>inject(socialLoginKey,loginForSocial);

export function loginForSocial(){
  uni.showModal({title:'登录后继续',content:'登录后可以关注用户、收藏俱乐部。',confirmText:'去登录',
    success:res=>{if(res.confirm)uni.navigateTo({url:'/pages/index/index?tab=me'});}});
}
