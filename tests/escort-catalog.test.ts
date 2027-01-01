import assert from 'node:assert/strict';
import test from 'node:test';
import type { EscortProfile, Product } from '../packages/core/src/types';
import { canReferMember, canRecruitMember, escortProducts, escortStatus, memberClubs } from '../apps/mobile/src/services/escort-catalog';
import { readClubFlow, recruitmentUrl, sharedProductPath } from '../apps/mobile/src/services/club-flow';
import { rememberWechatCheckout, takeWechatCheckout } from '../apps/mobile/src/services/wechat-login';

const member: EscortProfile = {id:'member-1',name:'成员',avatarUrl:'',qualifications:['hourly','escort'],
  gameIds:['delta','lol'],qualificationGames:{hourly:['delta','lol'],escort:['delta']},available:true,busy:false,bio:''};
const product:Product={id:'club-escort-delta',sellerType:'club',sellerName:'俱乐部',userId:null,playerId:null,
  gameId:'delta',serviceType:'escort',title:'护航',description:'',price:3000,task:'约定任务',active:true,createdAt:0};

test('详情只提供游戏资格匹配的在售官方商品，保留多个可选招募',()=>{
  const other={...product,id:'second'};
  const list:Product[]=[product,other,{...product,id:'legacy',sellerType:'member'},
    {...product,id:'inactive',active:false},{...product,id:'wrong-type',serviceType:'hourly'},{...product,id:'wrong-game',gameId:'lol'}];
  assert.deepEqual(escortProducts(member,list,'all','escort'),[product,other]);
  assert.deepEqual(escortProducts(member,list,'lol','escort'),[]);
  assert.deepEqual(escortProducts({...member,qualifications:['hourly']},list,'all','escort'),[]);
});

test('暂停优先于忙碌状态，忙碌成员可以预约',()=>{
  assert.equal(escortStatus({...member,busy:true}),'接单中');
  assert.equal(escortStatus({...member,busy:true,available:false}),'暂停接单');
});

test('确认招募仅允许勾选该官方商品的可用成员，忙碌可约、本人和其他游戏不可选',()=>{
  assert.ok(canRecruitMember({...member,busy:true},product,'other'));
  assert.equal(canRecruitMember(member,product,member.id),false);
  assert.equal(canRecruitMember({...member,available:false},product),false);
  assert.equal(canRecruitMember(member,{...product,gameId:'lol'}),false);
  assert.equal(canRecruitMember({...member,qualifications:['hourly']},product),false);
  assert.equal(canRecruitMember(member,{...product,active:false}),false);
  assert.equal(canRecruitMember(member,{...product,sellerType:'member'}),false);
});

test('指定与公开招募为不同路由，损坏的指定成员链接不降级成公开单',()=>{
  const url=recruitmentUrl(product.id,member.id);
  const options=Object.fromEntries(new URLSearchParams(url.split('?')[1]));
  assert.deepEqual(readClubFlow(options),{kind:'checkout',id:product.id,playerId:member.id});
  assert.deepEqual(readClubFlow({kind:'checkout',id:product.id}),{kind:'checkout',id:product.id});
  assert.equal(readClubFlow({...options,playerId:''}),null);
  assert.equal(readClubFlow({...options,playerId:'../other'}),null);
});

test('网页微信登录回跳仅一次恢复原商品和成员，未绑定状态可继续手机号登录',()=>{
  const values=new Map<string,string>();
  const storage={
    getItem:(key:string)=>values.get(key)??null,
    setItem:(key:string,value:string)=>{values.set(key,value);},
    removeItem:(key:string)=>{values.delete(key);},
  };
  const flow=readClubFlow({kind:'checkout',id:product.id,playerId:member.id,referrerId:'p-22'})!;
  for(const result of ['success','unbound','error'] as const){
    rememberWechatCheckout(storage,flow,1000);
    const url=takeWechatCheckout(storage,result,2000)!;
    const params=Object.fromEntries(new URLSearchParams(url.split('?')[1]));
    assert.deepEqual(readClubFlow(params),{...flow,kind:'recruit-entry',wechatLogin:result});
    assert.equal(takeWechatCheckout(storage,result,2000),null);
  }
  rememberWechatCheckout(storage,flow,1000);
  assert.equal(takeWechatCheckout(storage,'success',601001),null);
  rememberWechatCheckout(storage,flow,1000);
  rememberWechatCheckout(storage,null,1100);
  assert.equal(takeWechatCheckout(storage,'success',1200),null);
  rememberWechatCheckout(storage,{...flow,playerId:'../bad-id'},1000);
  assert.equal(takeWechatCheckout(storage,'success',1200),null);
});

test('同一游戏按俱乐部审核资格，可在一家接单、在另一家暂停',()=>{
  const profile:EscortProfile={...member,memberships:[
    {clubId:'a',clubName:'甲',gameId:'delta',serviceType:'escort',available:false},
    {clubId:'b',clubName:'乙',gameId:'delta',serviceType:'escort',available:true},
    {clubId:'c',clubName:'丙',gameId:'delta',serviceType:'hourly',available:true}
  ]};
  const items=['a','b','c','d'].map(clubId=>({...product,id:clubId,clubId}));
  assert.deepEqual(escortProducts(profile,items,'delta','escort').map(p=>p.id),['a','b']);
  assert.deepEqual(items.map(item=>canRecruitMember(profile,item)),[false,true,false,false]);
  assert.equal(canRecruitMember(member,items[1]),false);
});

test('用户端不再解析俱乐部申请旧链接，个人申请入驻入口保留',()=>{
  assert.equal(readClubFlow({kind:'club'}),null);
  assert.deepEqual(readClubFlow({kind:'onboarding'}),{kind:'onboarding'});
});

test('横滑卡按游戏和类型展示俱乐部，跨店资格互不通用',()=>{
  const profile:EscortProfile={...member,memberships:[
    {clubId:'a',clubName:'甲',gameId:'delta',serviceType:'hourly',available:true},
    {clubId:'a',clubName:'甲',gameId:'lol',serviceType:'hourly',available:true},
    {clubId:'b',clubName:'乙',gameId:'lol',serviceType:'hourly',available:true},
    {clubId:'c',clubName:'丙',gameId:'delta',serviceType:'escort',available:true},
  ]};
  assert.deepEqual(memberClubs(profile,'all','hourly'),['甲','乙']);
  assert.deepEqual(memberClubs(profile,'delta','hourly'),['甲']);
  assert.deepEqual(memberClubs(profile,'delta','escort'),['丙']);
  assert.equal(canRecruitMember(profile,{...product,clubId:'a'}),false);
  assert.equal(canRecruitMember(profile,{...product,clubId:'c'}),true);
});

test('介绍人只看该商品的俱乐部入驻资格，不受本人、游戏、服务类型或接单状态影响',()=>{
  const profile:EscortProfile={...member,available:false,memberships:[
    {clubId:'club-a',clubName:'甲',gameId:'lol',serviceType:'hourly',available:false}
  ]};
  const listing={...product,clubId:'club-a'};
  assert.equal(canReferMember(profile,listing),true);
  assert.equal(canRecruitMember(profile,listing,profile.id),false);
  assert.equal(canReferMember(profile,{...listing,clubId:'club-b'}),false);
  assert.equal(canReferMember({...profile,memberships:[]},product),false);
  assert.equal(canReferMember({...profile,memberships:undefined},product),false);
  assert.equal(canReferMember(profile,{...listing,active:false}),false);
});

test('分享只带商品和介绍人，保留登录回跳且不改变指定服务成员',()=>{
  const path=sharedProductPath(product.id,member.id)!;
  assert.equal(path,'/pages/flow/index?kind=recruit-entry&id=club-escort-delta&referrerId=member-1');
  const params=Object.fromEntries(new URLSearchParams(path.split('?')[1]));
  assert.deepEqual(readClubFlow(params),{kind:'recruit-entry',id:product.id,referrerId:member.id});
  assert.equal(readClubFlow({...params,referrerId:'../a'}),null);
  assert.equal(sharedProductPath(product.id,'p1&playerId=p2'),null);
  assert.equal(sharedProductPath(undefined,member.id),null);
  assert.equal(sharedProductPath(product.id),'/pages/flow/index?kind=recruit-entry&id=club-escort-delta');
  assert.deepEqual(readClubFlow({...params,kind:'order'}),{kind:'order',id:product.id});
});
