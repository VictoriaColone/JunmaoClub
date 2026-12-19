import type {ClubReportRow} from '@stellar/core';

export function isSelfOperatedRevenue(row:ClubReportRow){
  return row.selfOperated??row.clubId==='official';
}

export function canManuallySettleRevenue(row:ClubReportRow){
  return !isSelfOperatedRevenue(row)&&row.settlementStatus!=='settled'&&row.settlementEligible===true&&
    Number.isSafeInteger(row.clubUnsettled)&&(row.clubUnsettled??0)>0;
}

export function revenueSettlementLabel(row:ClubReportRow){
  const selfOperated=isSelfOperatedRevenue(row);
  const settled=row.settlementStatus==='settled'||(row.settlementStatus==null&&
    ((row.clubSettled??0)>0&&row.clubUnsettled===0||selfOperated&&row.settlementBlockReason==='已自动结算'));
  if(settled)return selfOperated?'已结算（自动）':'已结算';
  if(selfOperated&&row.settlementStatus==null)return '待自动结算';
  return row.settlementBlockReason||(selfOperated?'待自动结算':'待结算');
}

export function revenueRateLabel(row:ClubReportRow){
  if(row.platformBps!=null)return `平台 ${row.platformBps/100}%${isSelfOperatedRevenue(row)?' · 自营':''}`;
  return isSelfOperatedRevenue(row)?'比例缺失 · 自营':'比例缺失';
}
