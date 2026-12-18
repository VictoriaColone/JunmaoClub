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
