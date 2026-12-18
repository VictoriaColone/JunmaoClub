import test from 'node:test';
import assert from 'node:assert/strict';
import {ClubApi,MemoryStorage,createMockServer,STORAGE_KEY,type Transport} from '../packages/core/src';
import {wave} from '../apps/mobile/src/services/voice';
import {orderConfirmation} from '../apps/mobile/src/services/order-confirmation';

async function fixture(){
  const storage=new MemoryStorage();
  const server=createMockServer(storage);
  const db=server.read();
  db.orders=[];
  storage.setItem(STORAGE_KEY,JSON.stringify(db));
  const transport:Transport=async<T>(method:string,path:string,body?:unknown,token?:string)=>server.dispatch(method,path,body,token).data as T;
  const user=new ClubApi(transport),worker=new ClubApi(transport),admin=new ClubApi(transport);
  await user.login('user','u-boss');await worker.login('user','u-player');await admin.login('admin');
  return {user,worker,admin};
}

test('首次入驻可以选性别，旧客户端默认男，后续申请沿用公开性别',async()=>{
  for(const gender of [undefined,'female'] as const){
    const {user,admin}=await fixture();
    const input={clubId:'000001',clubName:'君茂电竞',serviceType:'hourly' as const,gameIds:['delta'],expectedUserId:'u-boss'};
    const fresh={...input,memberNickname:'新的队员',memberPhone:'13800000000'};
    await assert.rejects(user.apply({...fresh,gender:'invalid'} as typeof fresh),/性别/);
    const application=await user.apply({...fresh,gender});
    await admin.reviewApplication(application.id,{status:'assessment'});
    await admin.reviewApplication(application.id,{status:'approved',score:88});
    const next={...input,serviceType:'escort' as const};
    await assert.rejects(user.apply({...next,gender:gender?'male':'female'}),/沿用/);
    await user.apply(next);
    assert.equal((await user.escort(application.playerId)).gender,gender??'male');
  }
});

test('入驻无需经验说明，昵称独立，收款码仅通过考核后在钱包维护',async()=>{
  const {user,worker,admin}=await fixture();
  const existing=(await worker.enrollment()).memberNickname!;
  const qrCode='data:image/jpeg;base64,'+'A'.repeat(64);
  const input={clubId:'000001',clubName:'君茂电竞',serviceType:'hourly' as const,gameIds:['delta'],expectedUserId:'u-boss'};
  await assert.rejects(user.apply(input),/入驻昵称/);
  await assert.rejects(user.apply({...input,memberNickname:'新名字'}),/入驻手机号/);
  const valid={...input,memberPhone:'13800000000'};
  await assert.rejects(user.apply({...valid,memberNickname:existing}),/入驻昵称已被占用/);
  assert.equal((await user.enrollment()).qrConfigured,false);
  const created=await user.apply({...valid,memberNickname:'新的队员'});
  assert.equal(created.introduction,'');
  assert.equal(created.name,'新的队员');
  const updated=await user.updateAccountProfile({expectedUserId:'u-boss',nickname:'新的用户'});
  assert.equal(updated.nickname,'新的用户');
  const enrollment=await user.enrollment();
  assert.equal(enrollment.memberNickname,'新的队员');
  assert.equal(enrollment.qrConfigured,false);
  assert.ok(!('qrCode' in enrollment));
  const pending=await admin.memberDetails('u-boss');
  assert.equal(pending.isPlayer,false);
  assert.equal(pending.wechatPayeeQr,null);
  await assert.rejects(user.saveEnrollmentQr('u-boss',qrCode),/通过考核/);
  await assert.rejects(admin.saveMemberWechatPayeeQr('u-boss',qrCode),/已入驻/);
  await assert.rejects(user.apply({...valid,serviceType:'escort',qrCode} as typeof valid),/钱包/);
  const result=await worker.saveEnrollmentQr('u-player',qrCode);
  assert.equal(result.qrConfigured,true);
  assert.ok(!('qrCode' in result));
  assert.equal((await worker.memberWallet()).wechatQrConfigured,true);
  assert.equal((await admin.memberDetails('u-player')).wechatPayeeQr,qrCode);
  const next={...input,serviceType:'escort' as const};
  await assert.rejects(user.apply({...next,memberNickname:'尝试改名'}),/不可修改/);
  assert.equal((await user.apply(next)).name,'新的队员');
  await assert.rejects(user.saveEnrollmentQr('u-player',''),/账号已变化/);
  assert.equal((await worker.saveEnrollmentQr('u-player','')).qrConfigured,false);
  assert.equal((await admin.memberDetails('u-player')).wechatPayeeQr,null);
});

test('定向单取消接单与后台空改派都退回大厅，保留游戏ID的查看权限边界',async()=>{
  const {user,worker,admin}=await fixture();
  const order=await user.createOrder({productId:'club-hourly-valorant',gameId:'valorant',serviceType:'hourly',
    playerId:'p1',region:'国服 · 华东',quantity:2,contactPhone:'13800000000',gameAccount:'test-id'});
  await user.act(order.id,'pay');
  const accepted=await worker.act(order.id,'accept');
  assert.equal(accepted.gameAccount,'test-id');
  await assert.rejects(user.act(order.id,'release'));
  const returned=await worker.act(order.id,'release',{version:accepted.version});
  assert.equal(returned.status,'waiting');
  assert.ok(!returned.playerId&&!returned.preferredPlayerId&&!returned.team.length);
  assert.ok(!returned.gameAccount&&!returned.contactPhone);
  assert.ok((await worker.orders({scope:'hall'})).some(o=>o.id===order.id&&!o.gameAccount));
  assert.equal((await user.order(order.id)).gameAccount,'test-id');
  const reassigned=await worker.act(order.id,'accept');
  await assert.rejects(admin.act(order.id,'assign',{version:accepted.version}),/已更新/);
  const open=await admin.act(order.id,'assign',{playerId:'',version:reassigned.version});
  assert.equal(open.status,'waiting');
  assert.equal(open.paymentId,accepted.paymentId);
  await worker.act(order.id,'accept');await worker.act(order.id,'start');
  await assert.rejects(worker.act(order.id,'release'));
  await assert.rejects(admin.act(order.id,'assign',{}));
  assert.equal((await worker.act(order.id,'finish')).status,'confirming');
  assert.equal((await user.act(order.id,'confirm')).status,'completed');
});

test('接单人待确认使用天时分秒，售后中暂停，服务中没有倒计时',()=>{
  const order={status:'confirming',refundStatus:'none',autoConfirmAt:90061000} as const;
  assert.equal(orderConfirmation(order,0,true)?.label,'用户未确认，如无售后问题，1天1小时1分1秒后自动结单');
  assert.equal(orderConfirmation({...order,status:'serving'},0,true),null);
  assert.equal(orderConfirmation({...order,refundStatus:'pending'},0,true)?.dueAt,null);
});

test('本地语音预览为与服务端一致的 16 kHz 单声道 PCM WAV',()=>{
  const data=new Int16Array(16000*15);
  data[0]=-3;
  const buffer=wave(data.buffer),header=new DataView(buffer);
  assert.equal(buffer.byteLength,480044);
  assert.equal(header.getUint32(24,true),16000);
  assert.equal(header.getUint16(22,true),1);
  assert.equal(header.getUint16(34,true),16);
  assert.equal(header.getInt16(44,true),-3);
});
