import assert from 'node:assert/strict';
import test from 'node:test';
import {enableSharing,isTimelinePreview,shareHome,shareMember,shareTimeline} from '../apps/mobile/src/services/mini-share';
import {openReservation} from '../apps/mobile/src/services/club-reservation';

function usingWechat(wx:object, run:(modals:string[])=>void){
  const modals:string[]=[];
  const originals=['wx','uni'].map(key=>[key,Object.getOwnPropertyDescriptor(globalThis,key)] as const);
  Object.defineProperty(globalThis,'wx',{value:wx,configurable:true});
  Object.defineProperty(globalThis,'uni',{value:{showModal:({content}:{content:string})=>modals.push(content)},configurable:true});
  try{run(modals);}
  finally{
    for(const [key,value] of originals){
      if(value)Object.defineProperty(globalThis,key,value);
      else Reflect.deleteProperty(globalThis,key);
    }
  }
}

test('分享卡片使用固定封面，成员分享只携带公开目录参数',()=>{
  assert.equal(shareHome().path,'/pages/index/index');
  assert.equal(shareHome().imageUrl,'/static/junmao.png');
  assert.equal(shareTimeline().query,'from=timeline');
  const card=shareMember('public-27','delta','hourly')!;
  assert.equal(card.friend.path,'/pages/catalog/escort?id=public-27&game=delta&type=hourly');
  assert.equal(card.timeline.query,'id=public-27&game=delta&type=hourly');
  assert.equal(card.timeline.imageUrl,shareHome().imageUrl);
  assert.equal(shareMember('p&token=s','all','escort'),null);
  assert.equal(shareMember('p','all?phone=1','escort'),null);
  assert.equal(shareMember('p','all','order'),null);
});

test('微信菜单开启好友与朋友圈，旧版回落到好友，单页模式不启用菜单',()=>{
  const menus:string[][]=[];
  let scene=1001;
  usingWechat({
    getEnterOptionsSync:()=>({scene}),getLaunchOptionsSync:()=>({scene:1154}),
    showShareMenu(options:{menus:string[];fail:()=>void}){menus.push(options.menus);options.fail();}
  },()=>{
    assert.equal(isTimelinePreview(),false);
    enableSharing();
    scene=1154;
    assert.equal(isTimelinePreview(),true);
    enableSharing();
    assert.deepEqual(menus,[['shareAppMessage','shareTimeline'],['shareAppMessage']]);
  });
  usingWechat({getLaunchOptionsSync:()=>({scene:1154})},()=>assert.equal(isTimelinePreview(),true));
});

test('预约打开服务号主页，用户主动取消不打扰，不支持或调用失败时给出搜索提示',()=>{
  let response:{username:string;fail:(result:{errMsg:string})=>void}|undefined;
  usingWechat({openOfficialAccountProfile:(options:typeof response)=>{response=options;}},modals=>{
    openReservation();
    assert.equal(response?.username,'gh_6f722840e5c5');
    response!.fail({errMsg:'fail cancel'});
    assert.equal(modals.length,0);
    response!.fail({errMsg:'fail unavailable'});
    assert.match(modals[0],/君茂竞技/);
  });
  usingWechat({},modals=>{openReservation();assert.match(modals[0],/服务号/);});
});
