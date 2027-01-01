import {test} from 'node:test';
import assert from 'node:assert/strict';
import {ApiError,ClubApi,MemoryStorage,createMockTransport,type EscortProfile,type Product,type Session} from '../packages/core/src/index';
import {withUserSession} from '../apps/mobile/src/services/user-action';
import {bannerFrame} from '../apps/admin/src/banner-image';
import {bannerSrc,catalogKey,loadBannerImage,memberDefaultType,memberLink} from '../apps/mobile/src/services/club-page';

function actionFixture(userId?:string){
  const events:string[]=[];
  const account=(id:string):Session=>({role:'user',userId:id,name:'用户',token:'test'});
  const identity={
    session:userId?account(userId):null,
    async restore(){events.push('restore');return this.session;},
    clear(){events.push('clear');this.session=null;},
  };
  const run=(action=async(id:string)=>{events.push('run:'+id);})=>withUserSession(identity,()=>events.push('login'),action);
  return {events,identity,account,run};
}

test('关注、收藏和招募在游客或登录已失效时只发起登录',async()=>{
  const guest=actionFixture();
  await guest.run();
  assert.deepEqual(guest.events,['login']);
  const expired=actionFixture('old');
  expired.identity.restore=async()=>{expired.identity.clear();return null;};
  await expired.run();
  assert.deepEqual(expired.events,['clear','login']);
  const late=actionFixture('old');
  await late.run(async()=>{throw new ApiError(401,'会话失效');});
  assert.deepEqual(late.events,['restore','clear','login']);
});

test('账号变化或服务异常时不继续原操作，也不清掉新账号',async()=>{
  const current=actionFixture('owner');
  await current.run();
  assert.deepEqual(current.events,['restore','run:owner']);
  const changed=actionFixture('old');
  changed.identity.restore=async()=>changed.identity.session=changed.account('new');
  await assert.rejects(changed.run(),/账号已变化/);
  assert.deepEqual(changed.events,[]);
  const late=actionFixture('old');
  await late.run(async()=>{late.identity.session=late.account('new');throw new ApiError(401,'旧请求失效');});
  assert.equal(late.identity.session?.userId,'new');
  assert.deepEqual(late.events,['restore']);
  const failure=actionFixture('owner');
  await assert.rejects(failure.run(async()=>{throw new ApiError(503,'暂不可用');}),/暂不可用/);
  assert.deepEqual(failure.events,['restore']);
});

test('俱乐部轮播封面居中裁成横图，长图保留全幅并控制解码尺寸',()=>{
  assert.deepEqual(bannerFrame(1600,900,'product'),{x:350,y:0,width:900,height:900,outWidth:640,outHeight:640});
  assert.deepEqual(bannerFrame(200,600,'product'),{x:0,y:200,width:200,height:200,outWidth:200,outHeight:200});
  assert.deepEqual(bannerFrame(1600,900,'cover'),{x:0,y:250,width:1600,height:400,outWidth:1240,outHeight:310});
  const wide=bannerFrame(2000,300,'cover');
  assert.deepEqual([wide.x,wide.y,wide.width],[400,0,1200]);
  const long=bannerFrame(1500,12800,'activity');
  assert.deepEqual([long.x,long.y,long.width,long.height],[0,0,1500,12800]);
  assert.ok(long.outWidth<=1080&&long.outHeight<=9600&&long.outHeight*long.outWidth<=8_000_000);
  assert.ok(Math.abs(long.outWidth/long.outHeight-1500/12800)<.001);
  assert.throws(()=>bannerFrame(9000,9000,'activity'));
});

test('轮播图使用已配置的 API 地址，活动与成员跳转仅接收内部标识',()=>{
  assert.equal(catalogKey('../bad'),'');
  assert.equal(bannerSrc('/api','official','a?url=','cover'),'');
  assert.equal(bannerSrc('https://example.org/api','official','ad_4','activity'),
    'https://example.org/api/v1/catalog/clubs/official/banners/ad_4/activity');
  assert.equal(memberLink('p1','c-1'),'/pages/catalog/escort?id=p1&game=all&type=auto&clubs=c-1');
  const member={id:'p1',qualifications:['hourly','escort'],memberships:[
    {clubId:'official',serviceType:'hourly',gameId:'delta',available:true},
    {clubId:'c-1',serviceType:'escort',gameId:'lol',available:true},
  ]} as EscortProfile;
  const products=[{clubId:'official',serviceType:'hourly',gameId:'delta',active:true}] as Product[];
  assert.equal(memberDefaultType(member,products,['c-1']),'escort');
  assert.equal(memberDefaultType(member,products,null),'hourly');
});

test('小程序封面和长图使用带客户端标识的公开下载，不把错误响应当成图片',async()=>{
  const prior=Object.getOwnPropertyDescriptor(globalThis,'uni');
  const base='https://example.org/api';
  let statusCode=200;
  const urls:string[]=[];
  Object.defineProperty(globalThis,'uni',{configurable:true,value:{downloadFile(options:any){
    assert.deepEqual(options.header,{'X-Client-Type':'mini-program','X-Session-Audience':'user',Accept:'image/jpeg'});
    urls.push(options.url);
    options.success({statusCode,tempFilePath:'wxfile://tmp/image.jpg'});
  }}});
  try{
    for(const part of ['cover','activity'] as const){
      assert.equal(await loadBannerImage(base,'official','ad_4',part),'wxfile://tmp/image.jpg');
      assert.equal(urls.at(-1),base+'/v1/catalog/clubs/official/banners/ad_4/'+part);
    }
    statusCode=403;
    await assert.rejects(loadBannerImage(base,'official','ad_4','cover'),/加载失败/);
    await assert.rejects(loadBannerImage(base,'official','bad/id','cover'),/地址无效/);
    assert.equal(urls.length,3);
  }finally{
    if(prior)Object.defineProperty(globalThis,'uni',prior);
    else Reflect.deleteProperty(globalThis,'uni');
  }
});

test('关注、回关与收藏独立，达人性别可自选和清除',async()=>{
  const storage=new MemoryStorage();
  const client=()=>new ClubApi(createMockTransport(storage,0));
  const a=client(),b=client(),staff=client();
  const fan=await a.login('user'),person=await b.login('user','u-hourly');
  await staff.login('admin');
  assert.deepEqual(await a.clubBanners('official'),[]);
  await assert.rejects(client().socialCounts(),{code:401});
  await assert.rejects(staff.socialList('fans'),{code:403});
  await assert.rejects(a.followUser(person.userId,person.playerId!,true),{code:409});
  await assert.rejects(a.followUser(fan.userId,fan.playerId!,true),{code:400});
  await a.setClubFollow(fan.userId,'official',true);
  for(let i=0;i<2;i++)await a.followUser(fan.userId,person.playerId!,true);
  assert.equal((await a.escort(person.playerId!)).following,true);
  assert.deepEqual(await a.socialCounts(),{userId:fan.userId,following:1,fans:0,favorites:1});
  const [card]=(await b.socialList('fans')).items;
  assert.equal(card.id,fan.playerId);
  assert.equal(card.following,false);
  assert.equal('userId' in card,false);
  await b.followUser(person.userId,card.id,true);
  assert.equal((await b.socialList('fans')).items[0].following,true);
  await a.followUser(fan.userId,person.playerId!,false);
  assert.equal((await a.socialList('following')).items.length,0);
  assert.equal((await b.socialCounts()).fans,0);
  assert.deepEqual(await a.socialCounts(),{userId:fan.userId,following:0,fans:1,favorites:1});
  const listed=async(gender?:'male'|'female')=>(await a.escorts(undefined,undefined,undefined,'official',false,gender)).some(p=>p.id===person.playerId);
  await b.updateAccountProfile({expectedUserId:person.userId,escort:{gender:'female'}});
  assert.equal((await b.escort(person.playerId!)).gender,'female');
  assert.ok((await b.escorts(undefined,undefined,undefined,'official',false,'female')).some(p=>p.id===person.playerId));
  assert.ok(!(await b.escorts(undefined,'hourly',undefined,'official')).some(p=>p.id===person.playerId));
  assert.ok(!(await b.escorts()).some(p=>p.id===person.playerId));
  assert.equal(await listed('female'),true);
  assert.equal(await listed('male'),false);
  await b.updateAccountProfile({expectedUserId:person.userId,escort:{gender:'unknown'}});
  assert.equal(await listed('female'),false);
  assert.equal(await listed(),true);
});
