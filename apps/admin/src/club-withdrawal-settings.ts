import type {ClubWithdrawalSettings} from '@stellar/core';

export function withdrawalSettingsDraft(days:readonly number[],freezeText:string):ClubWithdrawalSettings|undefined{
  if(!days.length||new Set(days).size!==days.length||days.some(day=>!Number.isInteger(day)||day<1||day>7))return;
  if(!/^\d+$/.test(freezeText)||Number(freezeText)>30)return;
  return {withdrawalDays:[...days].sort((a,b)=>a-b),freezeDays:Number(freezeText)};
}
