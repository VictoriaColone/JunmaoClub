import test from 'node:test';
import assert from 'node:assert/strict';
import {ClubApi} from '../packages/core/src/api';

const range = {startDate:'2026-12-31', endDate:'2027-01-01'};
function capture(){
  const calls:URL[] = [];
  const api = new ClubApi(async <T>(method:string,path:string) => {
    assert.equal(method,'GET');
    calls.push(new URL(path,'https://local.invalid'));
    return {} as T;
  });
  return {api,calls};
}

test('订单和收益筛选传自然日，翻页、导出和本店明细保持范围', async () => {
  const {api,calls}=capture();
  const filters={...range,page:2,clubId:'other',source:'mini' as const,q:'  组队  '};
  const orders={...range,query:'订单 1',gameId:'delta',serviceType:'hourly',status:'completed'};
  await api.clubReport('orders',filters);
  await api.clubReport('revenue',filters);
  await api.adminOrders(orders,2);
  await api.adminOrders(orders,1,200);
  await api.adminWalletOverview(2,range);
  await api.clubReport('revenue',filters,true);
  assert.deepEqual(calls.map(c=>c.pathname),[
    '/v1/admin/clubs/reports/orders','/v1/admin/clubs/reports/revenue',
    '/v1/admin/orders','/v1/admin/orders','/v1/admin/wallet/overview','/v1/admin/wallet/revenue',
  ]);
  for(const {searchParams:params} of calls){
    assert.equal(params.get('startDate'),range.startDate);
    assert.equal(params.get('endDate'),range.endDate);
    assert.equal(params.has('cutoffDate'),false);
  }
  assert.equal(calls[0].searchParams.get('source'),'mini');
  assert.equal(calls[1].searchParams.get('q'),'组队');
  assert.equal(calls[1].searchParams.get('clubId'),'other');
  assert.equal(calls[2].searchParams.get('page'),'2');
  assert.equal(calls[3].searchParams.get('pageSize'),'200');
  assert.equal(calls[3].searchParams.get('status'),'completed');
  assert.equal(calls[4].searchParams.get('page'),'2');
  assert.equal(calls[5].searchParams.has('clubId'),false);
});

test('清除筛选后不带日期，打手列表也不继承订单日期', async () => {
  const {api,calls}=capture();
  const filters={page:1,source:'all' as const,q:''};
  await api.clubReport('players',{...filters,...range});
  await api.clubReport('revenue',filters);
  await api.adminWalletOverview();
  await api.adminOrders({status:'all',gameId:'all',serviceType:'all',query:''});
  for(const call of calls){
    assert.equal(call.searchParams.has('startDate'),false);
    assert.equal(call.searchParams.has('endDate'),false);
  }
  assert.equal(calls[3].search,'?page=1&pageSize=8');
});
