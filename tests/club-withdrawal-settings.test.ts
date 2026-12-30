import test from 'node:test';
import assert from 'node:assert/strict';
import {ClubApi} from '../packages/core/src/api';
import {withdrawalSettingsDraft} from '../apps/admin/src/club-withdrawal-settings';

test('提现开放日支持多选，按周一至周日排序，至少保留一天',()=>{
  const selection=[7,1,3];
  assert.deepEqual(withdrawalSettingsDraft(selection,'0'),{withdrawalDays:[1,3,7],freezeDays:0});
  assert.deepEqual(selection,[7,1,3]);
  for(const invalid of [[],[0],[8],[2.5],[1,1]])assert.equal(withdrawalSettingsDraft(invalid,'7'),undefined);
});

test('资金冻结期拒绝空值、负数、小数和超出 30 天的输入',()=>{
  assert.deepEqual(withdrawalSettingsDraft([1],'30'),{withdrawalDays:[1],freezeDays:30});
  for(const invalid of ['',' ','-1','1.1','2e1','31','两天'])assert.equal(withdrawalSettingsDraft([1],invalid),undefined);
});

test('俱乐部提现设置只提交星期与冻结天数，不携带可指定其他俱乐部的标识',async()=>{
  const calls:unknown[]=[];
  const initial={withdrawalDays:[2,4],freezeDays:7};
  const api=new ClubApi(async<T>(method:string,path:string,body?:unknown)=>{
    calls.push({method,path,body});
    return (body??initial) as T;
  });
  const input={withdrawalDays:[1,2,3,4,5,6,7],freezeDays:0};
  const withClub={...input,clubId:'other'};
  assert.deepEqual(await api.clubWithdrawalSettings(),initial);
  assert.deepEqual(await api.updateClubWithdrawalSettings(withClub),input);
  const path='/v1/admin/club-withdrawal-settings';
  assert.deepEqual(calls,[{method:'GET',path,body:undefined},{method:'PATCH',path,body:input}]);
});
