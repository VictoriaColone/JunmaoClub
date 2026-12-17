import {CLUB_NAME} from '@stellar/core';

declare const wx:{
  openOfficialAccountProfile?(options:{username:string;fail:(reason:{errMsg?:string})=>void}):void;
};

function explainReservation(){
  uni.showModal({title:'联系客服预约',content:'请在微信搜索「'+CLUB_NAME+'」服务号，进入会话后联系客服预约。',showCancel:false,confirmText:'知道了'});
}

// WeChat requires a direct user gesture and the service account's original ID.
export function openReservation(){
  if(typeof wx==='undefined'||!wx.openOfficialAccountProfile){explainReservation();return;}
  try{
    wx.openOfficialAccountProfile({
      username:'gh_6f722840e5c5',
      fail:result=>{if(!/cancel/i.test(result?.errMsg||''))explainReservation();}
    });
  }catch{explainReservation();}
}
