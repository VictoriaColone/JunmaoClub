import assert from 'node:assert/strict';
import test from 'node:test';
import {matchClub,progressFor,progressItems,searchChoices} from '../apps/mobile/src/services/member-onboarding';
import type {Application,ClubOption,Game,Player} from '../packages/core/src/types';

const clubs:ClubOption[]=[
  {id:'official',name:'君茂电竞',clubNo:'000001'},
  {id:'c_partner',name:'星河电竞',clubNo:'000023'},
  {id:'c_second',name:'Star 电竞',clubNo:'100023'},
];
const games:Game[]=[{id:'lol',name:'英雄联盟',short:'L',color:'',tagline:'',regions:[]}];

test('俱乐部六位编号和名称精确匹配才联动，清空或部分搜索会清除另一栏',()=>{
  assert.deepEqual(matchClub(clubs,'clubId','000001'),{clubId:'000001',clubName:'君茂电竞'});
  assert.deepEqual(matchClub(clubs,'clubName','星河电竞'),{clubId:'000023',clubName:'星河电竞'});
  assert.deepEqual(matchClub(clubs,'clubName','  ＳＴＡＲ   电竞 '),{clubId:'100023',clubName:'Star 电竞'});
  assert.deepEqual(matchClub(clubs,'clubId','23'),{clubId:'23',clubName:''});
  assert.deepEqual(matchClub(clubs,'clubName','星河'),{clubId:'',clubName:'星河'});
  assert.deepEqual(matchClub(clubs,'clubId',''),{clubId:'',clubName:''});
  assert.deepEqual(searchChoices('clubId','0023',clubs,games),clubs.slice(1));
  assert.deepEqual(searchChoices('clubName','星',clubs,games),[clubs[1]]);
  assert.deepEqual(searchChoices('game','英雄',clubs,games),games);
  assert.deepEqual(searchChoices('game','LOL',clubs,games),games);
  assert.deepEqual(searchChoices('service','护',clubs,games),[{id:'escort',name:'护航'}]);
  assert.deepEqual(searchChoices('service','组',clubs,games),[{id:'hourly',name:'组队'}]);
});

test('申请状态只锁定目标俱乐部、游戏、类型，拒绝可重新申请',()=>{
  const item:Application={clubId:'c_partner',id:'ap',playerId:'p',userId:'u',name:'星',serviceType:'hourly',
    gameIds:['lol'],introduction:'',status:'pending',createdAt:1};
  assert.equal(progressFor('c_partner','lol','hourly',[item]).locked,true);
  assert.equal(progressFor('official','lol','hourly',[item]).locked,false);
  assert.equal(progressFor('c_partner','lol','escort',[item]).locked,false);
  assert.equal(progressFor('c_partner','delta','hourly',[item]).locked,false);
  assert.equal(progressFor('c_partner','lol','hourly',[{...item,status:'rejected'}]).locked,false);
});

test('未选择俱乐部时展示全部已入驻与申请中的接单资格，选中后仅展示该俱乐部',()=>{
  const profile:Player={
    id:'p',userId:'u',name:'星',subtitle:'',gameIds:['lol'],tags:[],rating:5,completed:0,price:6800,
    color:'',avatar:'',available:true,approved:true,qualifications:['escort'],bio:'',
    memberships:[
      {clubId:'official',clubName:'君茂电竞',gameId:'lol',serviceType:'escort',available:true},
      {clubId:'c_paused',clubName:'暂停店',gameId:'lol',serviceType:'hourly',available:false},
    ],
  };
  const pending:Application={clubId:'c_partner',clubName:'星河电竞',id:'ap',playerId:'p',userId:'u',name:'星',
    serviceType:'hourly',gameIds:['lol'],introduction:'',status:'pending',createdAt:1};

  const all=progressItems(clubs,games,[pending],profile);
  assert.deepEqual(all.map(item=>[item.label,item.state]),[
    ['君茂电竞 · 英雄联盟 · 护航','已入驻 · 可接单'],
    ['星河电竞 · 英雄联盟 · 组队','资料审核中'],
    ['暂停店 · 英雄联盟 · 组队','已入驻 · 禁止接单'],
  ]);

  const filtered=progressItems(clubs,games,[pending],profile,'official');
  assert.deepEqual(filtered.map(item=>[item.label,item.state]),[
    ['英雄联盟 · 护航','已入驻 · 可接单'],
  ]);
});
