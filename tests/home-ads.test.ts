import assert from 'node:assert/strict';
import test from 'node:test';
import {adDay,adTime,adStatus,endOptions,dailyCents,homeAdsApi,lastDay,type AdBooking} from '../apps/admin/src/home-ads';

test('广告预约仅提交卡片、起止日期与报价版本，金额和投放天数由后台计算',async()=>{
  const calls:unknown[][]=[];
  const api=homeAdsApi(async<T>(...args:unknown[])=>{calls.push(args);return {} as T;});
  const input={targetId:'card1',slotNo:4,revision:3,version:'a'.repeat(64),requestKey:'order-test',startDate:'2027-01-30',endDate:'2027-01-31',quoteDay:'2027-01-25'};
  await api.checkout('products',input);
  await api.history('products',false,1,'');
  await api.history('clubs',true,2,'pending');
  await api.configure('clubs',{slotNo:5,revision:3,dailyPrice:1080,enabled:true});
  assert.deepEqual(calls,[
    ['POST','/v1/admin/home-ads/products/checkout',input],
    ['GET','/v1/admin/home-ads/products/mine?page=1'],
    ['GET','/v1/admin/home-ads/clubs/reviews?page=2&status=pending'],
    ['PATCH','/v1/admin/home-ads/clubs/slots/5',{revision:3,dailyPrice:1080,enabled:true}],
  ]);
});

test('日价按十进制文本转换为分，排期跨月、跨年使用北京时间',()=>{
  assert.equal(dailyCents('0.01'),1);
  assert.equal(dailyCents('100.1'),10010);
  assert.equal(dailyCents('12.30'),1230);
  for(const bad of ['','1.006','-1','0','1e5'])assert.equal(dailyCents(bad),0);
  assert.equal(adDay(Date.parse('2026-12-31T16:00:00Z')),'2027-01-01');
  assert.equal(adTime(Date.parse('2026-12-31T15:59:59Z')),'2026-12-31 23:59');
  assert.deepEqual(endOptions({startDate:'2027-01-31',firstEnd:'2027-02-01',lastEnd:'2027-02-02'}),['2027-02-01','2027-02-02']);
  assert.deepEqual(endOptions({startDate:'2027-01-31',firstEnd:'2027-01-31',lastEnd:'2027-01-31'}),['2027-01-31']);
  assert.equal(lastDay('2028-02-28',2),'2028-02-29');
  assert.equal(lastDay('2027-12-31',3),'2028-01-02');
});

test('只有审核通过且已到起始日的广告显示投放中，退款受理与到账分开',()=>{
  const row={startsAt:100,billFrom:200,endsAt:300,status:'approved'} as AdBooking;
  assert.equal(adStatus(row,99),'已排期');
  assert.equal(adStatus(row,100),'投放中');
  assert.equal(adStatus(row,300),'已结束');
  assert.equal(adStatus({...row,status:'pending'},150),'待审核');
  assert.equal(adStatus({...row,status:'refunding'},200),'退款中');
  assert.equal(adStatus({...row,status:'refund_issue'},200),'退款异常');
  assert.equal(adStatus({...row,status:'refunded'},200),'已退款');
});
