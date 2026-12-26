import assert from 'node:assert/strict';
import test from 'node:test';
import {computed} from 'vue';
import {ClubApi,DEFAULT_SHARE_TITLE,type ShareCard} from '../packages/core/src/index';
import {bannerFrame} from '../apps/admin/src/banner-image';
import {enableSharing,isTimelinePreview,refreshShareCard,shareHome,shareMember,shareTimeline} from '../apps/mobile/src/services/mini-share';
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

test('分享配置加载前使用原标题和封面，成员分享只携带公开目录参数',()=>{
  assert.equal(shareHome().title,'君茂竞技 · 好游戏，一起出发');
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

test('官方管理接口读写带版本，公开分享配置不附带用户令牌',async()=>{
  const calls:unknown[][]=[];
  const api=new ClubApi(async <T>(method:string,path:string,body?:unknown,token?:string)=>{
    calls.push([method,path,body,token]);
    return {} as T;
  },{name:'测试',userId:'a',role:'admin',token:'fixture'});
  const input={title:'约一局',imageUrl:'https://cdn.example.org/share.png',expectedRevision:3};
  await api.adminShareCard();
  await api.updateShareCard(input);
  await api.shareCard();
  assert.deepEqual(calls,[
    ['GET','/v1/admin/share',undefined,'fixture'],
    ['PATCH','/v1/admin/share',input,'fixture'],
    ['GET','/v1/catalog/share',undefined,undefined],
  ]);
});

test('首页、成员、朋友圈共用最新卡片，保留跳转路径，过期请求与断网不覆盖新设置',async()=>{
  const base='https://api.example.org/api';
  const member=computed(()=>shareMember('player_2','lol','hourly')!);
  const original=member.value;
  const latest={title:'君茂一起玩',imageUrl:'https://cdn.example.org/share.png?x=1'};
  let resolve!:(old:ShareCard)=>void;
  const slow=refreshShareCard(()=>new Promise<ShareCard>(done=>{resolve=done;}),base);
  try{
    await refreshShareCard(async()=>({...latest,path:'/pages/account/orders',query:'token=private'}),base);
    resolve({title:'旧标题',imageUrl:''});
    await slow;
    await refreshShareCard(async()=>{throw new Error('offline');},base);
    assert.deepEqual(shareHome(),{...latest,path:'/pages/index/index'});
    assert.deepEqual(shareTimeline(),{...latest,query:'from=timeline'});
    assert.deepEqual(member.value.friend,{...latest,path:original.friend.path});
    assert.deepEqual(member.value.timeline,{...latest,query:original.timeline.query});
    for(const imageUrl of ['https://user:secret@example.com/1.jpg','http://cdn.example.org/1.jpg','/v1/admin/share','//cdn.example.org/1.jpg','data:image/png;base64,x']){
      await refreshShareCard(async()=>({title:'新的标题',imageUrl}),base);
      assert.equal(shareHome().imageUrl,'/static/junmao.png');
    }
  }finally{
    await refreshShareCard(async()=>({title:DEFAULT_SHARE_TITLE,imageUrl:''}),base);
  }
});

test('上传封面按版本下载，标题单独修改复用临时图，下载失败用默认图并可重试',async()=>{
  const base='https://api.example.org/api',calls:string[]=[];
  const previous=Object.getOwnPropertyDescriptor(globalThis,'uni');
  const set=(version:number,title:string)=>refreshShareCard(async()=>({title,imageUrl:'/v1/catalog/share/cover?v='+version}),base);
  Object.defineProperty(globalThis,'uni',{configurable:true,value:{downloadFile(options:any){
    calls.push(options.url);
    assert.deepEqual(options.header,{'X-Client-Type':'mini-program','X-Session-Audience':'user',Accept:'image/jpeg'});
    options.success({statusCode:calls.length===2?404:200,tempFilePath:'wxfile://tmp/'+calls.length+'.jpg'});
  }}});
  try{
    await set(2,'组局');
    await set(2,'一起玩');
    assert.deepEqual(calls,[base+'/v1/catalog/share/cover?v=2']);
    assert.deepEqual(shareHome(),{title:'一起玩',imageUrl:'wxfile://tmp/1.jpg',path:'/pages/index/index'});
    await set(3,'新的封面');
    assert.equal(shareTimeline().imageUrl,'/static/junmao.png');
    assert.equal(shareHome().title,'新的封面');
    await set(3,'新的封面');
    assert.equal(shareHome().imageUrl,'wxfile://tmp/3.jpg');
    assert.equal(calls.at(-1),base+'/v1/catalog/share/cover?v=3');
  }finally{
    if(previous)Object.defineProperty(globalThis,'uni',previous);
    else Reflect.deleteProperty(globalThis,'uni');
    await refreshShareCard(async()=>({title:DEFAULT_SHARE_TITLE,imageUrl:''}),base);
  }
});

test('分享横图与竖图都按 5:4 居中裁剪，不放大小图',()=>{
  assert.deepEqual(bannerFrame(2000,1200,'share'),{x:250,y:0,width:1500,height:1200,outWidth:1000,outHeight:800});
  assert.deepEqual(bannerFrame(500,600,'share'),{x:0,y:100,width:500,height:400,outWidth:500,outHeight:400});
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
