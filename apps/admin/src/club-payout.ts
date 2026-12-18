import type { ClubPayout } from '@stellar/core';

export function emptyClubPayout():ClubPayout {
  return {bankName:null,bankHolder:null,bankCard:null,wechatQr:null,alipayQr:null};
}

export function clubPayoutInput(payout:ClubPayout):ClubPayout {
  const bankName=payout.bankName?.trim()||null;
  const bankHolder=payout.bankHolder?.trim()||null;
  const bankCard=payout.bankCard?.trim()||null;
  if(bankName||bankHolder||bankCard){
    if(!bankName||bankName.length<2||bankName.length>80||!bankHolder||bankHolder.length<2||bankHolder.length>80
        ||!bankCard||!/^\d{6,32}$/.test(bankCard)){
      throw new Error('请完整填写开户银行、开户人及 6～32 位数字银行账号。');
    }
  }
  if(!bankCard&&!payout.wechatQr&&!payout.alipayQr)throw new Error('请至少登记一种收款方式。');
  return {bankName,bankHolder,bankCard,wechatQr:payout.wechatQr||null,alipayQr:payout.alipayQr||null};
}
