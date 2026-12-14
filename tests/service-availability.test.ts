import test from 'node:test';
import assert from 'node:assert/strict';
import {ClubApi,createMockTransport,createMockServer,MemoryStorage,STORAGE_KEY} from '../packages/core/src';
import {retainLegacyInvitation} from './catalog-fixtures';
import {receivingOrders,serviceAvailability,receivingBlockReason} from '../apps/mobile/src/services/service-availability';

test('已有订单时，平台开启接单即可继续接单',()=>{
  for(const busy of [true,false]){
    const player={available:true,busy};
    assert.equal(receivingOrders(player),true);
    assert.equal(receivingBlockReason(player),'');
    assert.equal(serviceAvailability(player).label,'接单中');
  }
  assert.equal(receivingOrders(undefined),false);
});

test('平台暂停与实际服务中分别展示，未加载状态不会误报为平台禁用',()=>{
  const paused={available:false,busy:false};
  assert.equal(receivingOrders(paused),false);
  assert.equal(serviceAvailability(paused).state,'paused');
  assert.equal(serviceAvailability(paused).label,'暂停接单 · 可预约');
  assert.equal(serviceAvailability(paused).profileLabel,'暂停接单');
  assert.match(receivingBlockReason(paused),/平台已暂停/);
  assert.equal(serviceAvailability({available:false,busy:true}).profileLabel,'暂停接单');
  assert.match(receivingBlockReason({available:false,busy:true}),/平台已暂停/);
  assert.match(receivingBlockReason(undefined),/尚未加载/);
  assert.equal(receivingBlockReason({available:true,busy:false}),'');
});

for(const privateOrder of [false,true])test(`${privateOrder?'接受指定邀请':'抢公共单'}后可并行抢单，逐单完成，仍受平台接单开关限制`,async()=>{
  const storage=new MemoryStorage(),server=createMockServer(storage),db=server.read();db.orders=[];storage.setItem(STORAGE_KEY,JSON.stringify(db));
  const buyer=new ClubApi(createMockTransport(storage,0)),member=new ClubApi(createMockTransport(storage,0)),platform=new ClubApi(createMockTransport(storage,0));
  await buyer.login('user','u-boss');await member.login('user','u-escort');await platform.login('admin');await platform.updatePlayer(member.session!.playerId!,{available:true});
  const profile=async()=>(await buyer.players()).find(p=>p.userId==='u-escort')!;
  const order=await buyer.createOrder({contactPhone:'13800000000',productId:'club-escort-delta',gameId:'delta',serviceType:'escort',region:'国服',quantity:1});await buyer.act(order.id,'pay');
  if(privateOrder){
    retainLegacyInvitation(storage,order.id,member.session!.playerId!);
    await member.act(order.id,'accept');
  }else await member.grab({serviceType:'escort',gameId:'delta'});
  assert.equal(receivingOrders(await profile()),true);await assert.rejects(member.availability(true),/平台管理/);
  await platform.updatePlayer(member.session!.playerId!,{available:true});assert.equal(receivingOrders(await profile()),true);
  const other=await buyer.createOrder({contactPhone:'13800000000',productId:'club-escort-delta',gameId:'delta',serviceType:'escort',region:'国服',quantity:1});
  await buyer.act(other.id,'pay');
  const taken=await member.grab({serviceType:'escort',gameId:'delta'});
  assert.equal(taken.id,other.id);
  assert.equal((await profile()).busy,true);
  assert.ok((await buyer.products()).some(p=>p.id==='club-escort-delta'),'成员忙碌不影响平台在售目录');
  await member.act(order.id,'start');await member.act(order.id,'finish',{taskCompleted:true,note:'指定任务已完成'});await buyer.act(order.id,'confirm');
  assert.equal((await profile()).busy,true);
  await member.act(other.id,'release',{version:taken.version});
  assert.equal((await profile()).busy,false);
  assert.equal(receivingOrders(await profile()),true);
  for(const value of [false,true]){await assert.rejects(member.availability(value),/平台管理/);assert.equal(receivingOrders(await profile()),true,'成员不能修改空闲状态');}
  await platform.updatePlayer(member.session!.playerId!,{available:false});assert.equal(receivingOrders(await profile()),false);
  await assert.rejects(member.availability(true),/平台管理/);assert.equal(receivingOrders(await profile()),false,'成员不能自行重新开启接单');
  await platform.updatePlayer(member.session!.playerId!,{available:true});assert.equal(receivingOrders(await profile()),true);
  await assert.rejects(buyer.availability(true),/平台管理/);
});
