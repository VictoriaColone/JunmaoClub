import {shallowRef} from 'vue';
import {apiRequestUrl,DEFAULT_SHARE_TITLE,isUploadedShareCover,isShareImageLink,type ShareCard} from '@stellar/core';
import {loadCatalogImage} from './club-page';
import {currentMiniApiBase,isProductionMiniApiBase} from './mini-api-hosts';
import {isWeixinMiniProgram} from './platform';

declare const wx: {
  getEnterOptionsSync?(): {scene?:number};
  getLaunchOptionsSync?(): {scene?:number};
  showShareMenu?(options:{menus:string[];fail:()=>void}):void;
};

// Never default to a screenshot of the current tab (orders, contacts or account).
const defaultCover='/static/junmao.png';
const card=shallowRef<ShareCard>({title:DEFAULT_SHARE_TITLE,imageUrl:defaultCover});
let loadedCover='',requestId=0;

// WeChat calls the share handlers synchronously. Prepare the public card on foreground.
export async function refreshShareCard(read:()=>Promise<ShareCard>,base:string){
  const request=++requestId;
  try{
    const settings=await read();
    if(request!==requestId)return;
    const title=settings.title.trim()||DEFAULT_SHARE_TITLE;
    const source=settings.imageUrl;
    let imageUrl=defaultCover,downloaded='';
    if(isUploadedShareCover(source)){
      const url=apiRequestUrl(currentMiniApiBase(base),source);
      const cacheKey=isProductionMiniApiBase(base)?source:url;
      if(cacheKey===loadedCover){
        imageUrl=card.value.imageUrl;
        downloaded=cacheKey;
      }else{
        try{
          imageUrl=await loadCatalogImage(url);
          downloaded=cacheKey;
        }catch{ /* Keep the bundled image and retry on next foreground. */ }
      }
    }else if(isShareImageLink(source)){
      imageUrl=source;
    }
    if(request!==requestId)return;
    loadedCover=downloaded;
    card.value={title,imageUrl};
  }catch{ /* A network failure or older API keeps the last usable card. */ }
}

export function shareHome(){return {...card.value,path:'/pages/index/index'};}
export function shareTimeline(){return {...card.value,query:'from=timeline'};}
export function shareMember(id:string,game:string,type:string){
  // Only public directory fields can be forwarded. Never copy the incoming URL.
  if(!/^[A-Za-z0-9_-]{1,48}$/.test(id)||!/^[A-Za-z0-9_-]{1,24}$/.test(game)||!['hourly','escort'].includes(type))return null;
  const query='id='+id+'&game='+game+'&type='+type;
  return {
    friend:{...card.value,path:'/pages/catalog/escort?'+query},
    timeline:{...card.value,query}
  };
}

export function isTimelinePreview(){
  if(!isWeixinMiniProgram||typeof wx==='undefined')return false;
  return (wx.getEnterOptionsSync?.()??wx.getLaunchOptionsSync?.())?.scene===1154;
}
export function enableSharing(){
  if(!isWeixinMiniProgram||typeof wx==='undefined'||!wx.showShareMenu||isTimelinePreview())return;
  wx.showShareMenu({menus:['shareAppMessage','shareTimeline'],fail(){
    wx.showShareMenu?.({menus:['shareAppMessage'],fail(){}});
  }});
}
