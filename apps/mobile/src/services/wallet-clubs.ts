import type {MemberWallet,MemberWalletClub} from '@stellar/core';

const officialClubName='君茂电竞';

export function memberWalletClubs(wallet:MemberWallet|null):MemberWalletClub[]{
  if(!wallet)return [];
  if(wallet.clubs)return wallet.clubs;
  // Older APIs expose a single official wallet with the aggregate fields only.
  const {total,balance,pending,available,frozen,settled,simulation,virtualPending,virtualHolding}=wallet;
  return [{clubId:'official',clubName:officialClubName,total,balance,pending,available,frozen,settled,simulation,virtualPending,virtualHolding}];
}

export function walletClubName(wallet:MemberWallet|null,clubId='official',clubName?:string):string{
  return clubName||memberWalletClubs(wallet).find(club=>club.clubId===clubId)?.clubName
    ||(clubId==='official'?officialClubName:'历史俱乐部');
}

const weekdays=['周一','周二','周三','周四','周五','周六','周日'];

export function clubWithdrawalInfo(club:MemberWalletClub){
  const days=club.withdrawalDays;
  const labels=weekdays.filter((_,i)=>!days||days.includes(i+1));
  const schedule=labels.length===7?'每天':labels.join('、');
  // Only the server decides the Beijing business day. Legacy wallets had no schedule.
  const openToday=club.withdrawalOpenToday??(days===undefined);
  const freeze=club.freezeDays?`完单确认后冻结 ${club.freezeDays} 天`:'无额外冻结期';
  const reason=!openToday?'今日未开放提现'
    :club.available>=100?''
    :club.virtualPending?'金币收入待对账，已解冻不足 1 元'
    :club.pending?'收入待解冻，已解冻不足 1 元':'已解冻金额不足 1 元';
  return {openToday,canWithdraw:openToday&&club.available>=100,reason,rule:`${schedule}开放提现 · ${freeze}`};
}
