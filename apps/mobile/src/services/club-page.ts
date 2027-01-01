import {inject,type InjectionKey} from 'vue';
import {apiRequestUrl,type EscortProfile,type Product,type ServiceType} from '@stellar/core';
import {isWeixinMiniProgram} from './platform';
import {candidateMiniMediaUrls,currentMiniApiBase,promoteMiniApiBase} from './mini-api-hosts';

export const catalogKey=(id:unknown)=>typeof id==='string'&&/^[A-Za-z0-9_-]{1,48}$/.test(id)?id:'';

export function bannerSrc(base:string,club:string,id:string,part:'cover'|'activity'){
  if(!catalogKey(club)||!catalogKey(id))return '';
  return catalogImageSrc(base,'/v1/catalog/clubs/'+club+'/banners/'+id+'/'+part);
}

export function catalogImageSrc(base:string,path:string){
  const url=apiRequestUrl(currentMiniApiBase(base),path);
  // #ifdef H5
  if(url.startsWith('/')&&typeof location!=='undefined')return new URL(url,location.origin).href;
  // #endif
  return url;
}

// Native <image> requests cannot send the mini-program headers required for
// cross-site media. Use a temporary file so six covers never enter setData as base64.
export async function loadBannerImage(base:string,club:string,id:string,part:'cover'|'activity'):Promise<string>{
  const url=bannerSrc(base,club,id,part);
  if(!url)throw new Error('俱乐部图片地址无效');
  return loadCatalogImage(url);
}

export function loadCatalogImage(url:string):Promise<string>{
  if(!isWeixinMiniProgram)return Promise.resolve(url);
  const candidates=candidateMiniMediaUrls(url,true);
  return new Promise((resolve,reject)=>{
    const attempt=(index:number)=>{
      const candidate=candidates[index];
      uni.downloadFile({
        url:candidate.url,timeout:12000,
        header:{'X-Client-Type':'mini-program','X-Session-Audience':'user',Accept:'image/jpeg'},
        success(res){
          if(res.statusCode===200&&res.tempFilePath){
            if(candidate.base)promoteMiniApiBase(candidate.base);
            resolve(res.tempFilePath);
          }else if(index+1<candidates.length){
            attempt(index+1);
          }else{
            reject(new Error('图片加载失败'));
          }
        },
        fail(err){
          if(index+1<candidates.length)attempt(index+1);
          else reject(err);
        }
      });
    };
    attempt(0);
  });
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
