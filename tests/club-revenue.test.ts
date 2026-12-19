import test from 'node:test';
import assert from 'node:assert/strict';
import type {ClubReportRow} from '../packages/core/src/types';
import {canManuallySettleRevenue,revenueRateLabel,revenueSettlementLabel} from '../apps/admin/src/club-revenue';

const reportRow:ClubReportRow={clubId:'official',clubName:'自营俱乐部',clubNo:'000001',orderId:'order-1',selfOperated:true};

test('自营订单自动结算状态涵盖零应收，不能办理人工付款',()=>{
  for(const clubSettled of [0,8000]){
    const settled:ClubReportRow={...reportRow,clubSettled,clubUnsettled:0,settlementStatus:'settled',settlementEligible:false};
    assert.equal(revenueSettlementLabel(settled),'已结算（自动）');
    assert.equal(canManuallySettleRevenue(settled),false);
  }
  const pending:ClubReportRow={...reportRow,clubSettled:0,clubUnsettled:8000,settlementStatus:'pending',settlementEligible:true,
    settlementBlockReason:'退款处理中'};
  assert.equal(revenueSettlementLabel(pending),'退款处理中');
  assert.equal(canManuallySettleRevenue(pending),false);
});

test('合作订单维持人工结算，按订单快照而非固定俱乐部身份判断',()=>{
  const pending:ClubReportRow={...reportRow,selfOperated:false,clubSettled:0,clubUnsettled:8000,settlementStatus:'pending',settlementEligible:true};
  assert.equal(canManuallySettleRevenue(pending),true);
  assert.equal(revenueSettlementLabel(pending),'待结算');
  assert.equal(canManuallySettleRevenue({...pending,settlementEligible:false}),false);
  assert.equal(canManuallySettleRevenue({...pending,clubUnsettled:0}),false);
  assert.equal(canManuallySettleRevenue({...pending,settlementStatus:'settled'}),false);
  assert.equal(revenueSettlementLabel({...pending,settlementStatus:'settled',clubUnsettled:0,clubSettled:8000}),'已结算');
});

test('自营订单显示约定分佣比例，补记为零的历史订单也显示零费率',()=>{
  assert.equal(revenueRateLabel({...reportRow,platformBps:1250}),'平台 12.5% · 自营');
  assert.equal(revenueRateLabel({...reportRow,platformBps:0}),'平台 0% · 自营');
  assert.equal(revenueRateLabel(reportRow),'比例缺失 · 自营');
  assert.equal(revenueRateLabel({...reportRow,selfOperated:false,platformBps:2000}),'平台 20%');
  assert.equal(revenueRateLabel({...reportRow,selfOperated:false}),'比例缺失');
});
