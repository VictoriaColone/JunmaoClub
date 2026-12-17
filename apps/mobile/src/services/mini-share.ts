import {CLUB_NAME} from '@stellar/core';
import {isWeixinMiniProgram} from './platform';

declare const wx: {
  getEnterOptionsSync?(): {scene?:number};
  getLaunchOptionsSync?(): {scene?:number};
  showShareMenu?(options:{menus:string[];fail:()=>void}):void;
};

// Never default to a screenshot of the current tab (orders, contacts or account).
const card={title:CLUB_NAME+' · 好游戏，一起出发',imageUrl:'/static/junmao.png'};
export function shareHome(){return {...card,path:'/pages/index/index'};}
export function shareTimeline(){return {...card,query:'from=timeline'};}
export function shareMember(id:string,game:string,type:string){
  // Only public directory fields can be forwarded. Never copy the incoming URL.
  if(!/^[A-Za-z0-9_-]{1,48}$/.test(id)||!/^[A-Za-z0-9_-]{1,24}$/.test(game)||!['hourly','escort'].includes(type))return null;
  const query='id='+id+'&game='+game+'&type='+type;
  return {
    friend:{...card,path:'/pages/catalog/escort?'+query},
    timeline:{...card,query}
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
