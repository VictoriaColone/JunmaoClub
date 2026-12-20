import {needsWechatUpdate} from './order-platform';
import type {Order, PaymentAttempt, WechatSandboxPayment, WechatWalletRecharge} from '@stellar/core';

export type NativeOutcome='submitted'|'cancelled'|'unknown';
type SignedPayment=Omit<WechatSandboxPayment,'attemptId'|'mode'>&{mode:'short_series_goods'|'short_series_coin'};
type NativePaymentOptions=SignedPayment&{
  success:()=>void;
  fail:(error:{errCode?:number;errMsg?:string})=>void;
};
export type NativePayment=(options:NativePaymentOptions)=>void;
let lastNativeErrorCode:number|null=null;
export function lastWechatPaymentErrorCode():number|null{return lastNativeErrorCode;}
declare const wx:{
  getAccountInfoSync?:()=>{miniProgram?:{envVersion?:string}};
  requestVirtualPayment?:NativePayment;
}|undefined;

export function developmentWechatPayment():NativePayment|null{
  if(typeof wx==='undefined'||!wx.getAccountInfoSync||!wx.requestVirtualPayment)return null;
  try{
    return wx.getAccountInfoSync().miniProgram?.envVersion==='develop'?wx.requestVirtualPayment.bind(wx):null;
  }catch{return null;}
}

export function productionWechatPayment():NativePayment|null{
  return !needsWechatUpdate()&&typeof wx!=='undefined'&&typeof wx.requestVirtualPayment==='function'?wx.requestVirtualPayment.bind(wx):null;
}

export function invokeWechatSandboxPayment(payment:WechatSandboxPayment,nativePayment:NativePayment):Promise<NativeOutcome>{
  const params=paymentParams(payment,'short_series_goods');
  if(!params){
    return Promise.reject(new Error('沙箱支付参数无效'));
  }
  try{
    if(JSON.parse(params.signData)?.env!==1)throw new Error();
  }catch{return Promise.reject(new Error('沙箱支付环境无效'));}
  return invokeNativePayment(params,nativePayment);
}

type Coins={requiredCoins:number;balanceCoins:number;shortageCoins:number};
export type WechatCoinCheckout = {kind:'debit_pending'}
  | ({kind:'debit'}&Coins)
  | ({kind:'recharge_pending';rechargeId:string}&Coins)
  | ({kind:'recharge';rechargeId:string;rechargeCoins:number}&Coins);
type PendingOrder=Pick<Order,'id'|'amount'|'status'>;

function validCoinCount(value:unknown):value is number {
  return typeof value==='number'&&Number.isSafeInteger(value)&&value>=0;
}

export function readWechatCoinCheckout(attempt:PaymentAttempt,order:PendingOrder):WechatCoinCheckout {
  if(attempt.channel!=='wechat_virtual'||attempt.status!=='pending'||order.status!=='unpaid'
    ||attempt.orderId!==order.id||attempt.currency!=='CNY'||attempt.amount!==order.amount){
    throw new Error('订单付款信息已变化，请重新查询。');
  }
  const {kind,requiredCoins,balanceCoins,shortageCoins,rechargeId,rechargeCoins=shortageCoins}=attempt.clientParams||{};
  if(kind==='debit_pending'||attempt.virtualAction==='debit_pending')return {kind:'debit_pending'};
  if(!validCoinCount(requiredCoins)||requiredCoins===0||requiredCoins*100!==order.amount
    ||!validCoinCount(balanceCoins)||!validCoinCount(shortageCoins))throw new Error('金币支付金额无效，请重新查询。');
  const coins={requiredCoins,balanceCoins,shortageCoins};
  if(kind==='debit'&&balanceCoins>=requiredCoins&&shortageCoins===0)return {kind,...coins};
  if (typeof rechargeId==='string'&&/^[A-Za-z0-9_-]{8,64}$/.test(rechargeId)) {
    if(kind==='recharge_pending')return {kind,rechargeId,...coins};
    if(kind==='recharge'&&shortageCoins>0&&shortageCoins===requiredCoins-balanceCoins
      &&validCoinCount(rechargeCoins)&&rechargeCoins>0)return {kind,rechargeId,rechargeCoins,...coins};
  }
  throw new Error('金币支付状态无效，请重新查询。');
}

type OrderCoinActions = {
  current:()=>boolean;
  prepare:(confirmRechargeId?:string)=>Promise<PaymentAttempt>;
  debit:(attemptId:string)=>Promise<void>;
  recharge:(ticket:PaymentAttempt)=>Promise<NativeOutcome>;
  waitForCredit:(delay:number)=>Promise<void>;
};

export const UNPAID_RECHARGE_BLOCK_MESSAGE='存在未支付订单，请先支付或者取消';

// One explicit tap authorizes this order only. A native recharge is never a payment receipt.
export async function payOrderWithCoins(order:PendingOrder,expectedId:string|undefined,actions:OrderCoinActions,
                                        confirmRechargeId?:string){
  if(confirmRechargeId&&!expectedId)throw new Error('付款记录已更新，请先查询支付结果。');
  const deadline=Date.now()+60_000;
  const delays=[0,1000,2000,3000,5000,8000,8000,9000];
  for(const delay of delays){
    if(!actions.current())return;
    if(delay)await actions.waitForCredit(delay);
    if(!actions.current())return;
    if(confirmRechargeId&&Date.now()>deadline)break;
    let attempt:PaymentAttempt;
    try{attempt=await actions.prepare(confirmRechargeId);}
    catch(error){
      // A lost read may be retried. Never retry a debit or launch another native purchase.
      if(confirmRechargeId&&error instanceof Error&&'code' in error&&[502,503,504].includes(Number(error.code)))continue;
      throw error;
    }
    if(!actions.current())return;
    if(!attempt.id||(expectedId&&attempt.id!==expectedId)||attempt.orderId!==order.id
      ||attempt.channel!=='wechat_virtual'||attempt.amount!==order.amount||attempt.currency!=='CNY'){
      throw new Error('付款记录已更新，请先查询支付结果。');
    }
    if(attempt.status!=='pending')return;
    expectedId=attempt.id;
    const checkout=readWechatCoinCheckout(attempt,order);
    if(checkout.kind==='debit_pending')return '扣款结果正在确认，请勿重复付款。';
    if(checkout.kind==='debit'){
      await actions.debit(attempt.id);
      return;
    }
    if(confirmRechargeId){
      if(checkout.rechargeId!==confirmRechargeId)throw new Error('充值记录已变化，请重新查看订单。');
      continue;
    }
    if(checkout.kind==='recharge_pending')return UNPAID_RECHARGE_BLOCK_MESSAGE;
    if(checkout.rechargeCoins!==checkout.shortageCoins){
      throw new Error('原充值金额与本单差额不一致，请先在钱包核对金币余额。');
    }
    const result=await actions.recharge(attempt);
    if(result==='cancelled')return '已取消充值，订单尚未支付。';
    if(result!=='submitted')return '充值结果暂未确认，请先在钱包核对到账情况。';
    if(!actions.current())return;
    confirmRechargeId=checkout.rechargeId;
  }
  return '金币到账尚未确认，请稍后查询结果，无需重复充值。';
}

export async function invokeWechatCoinRecharge(
  attempt:PaymentAttempt,order:PendingOrder,nativePayment:NativePayment
):Promise<NativeOutcome>{
  const checkout=readWechatCoinCheckout(attempt,order);
  if(checkout.kind!=='recharge'||checkout.rechargeCoins!==checkout.shortageCoins)throw new Error('当前充值信息已变化，请重新查询。');
  return invokeSignedCoinRecharge(attempt.clientParams,checkout.rechargeId,checkout.rechargeCoins,nativePayment);
}

export async function invokeWechatWalletRecharge(recharge:WechatWalletRecharge,nativePayment:NativePayment):Promise<NativeOutcome>{
  if(recharge.status!=='pending'||!/^W[0-9a-f]{31}$/.test(recharge.id)||!wechatWalletCoinCount(recharge.coins)){
    throw new Error('当前充值信息已变化，请重新查询。');
  }
  return invokeSignedCoinRecharge(recharge.clientParams,recharge.id,recharge.coins,nativePayment);
}

export function wechatWalletCoinCount(value:unknown):value is number {
  return validCoinCount(value)&&value>=1&&value<=1000;
}

function invokeSignedCoinRecharge(
  value:Partial<Record<keyof SignedPayment,unknown>>|undefined,id:string,coins:number,nativePayment:NativePayment
):Promise<NativeOutcome>{
  const params=paymentParams(value,'short_series_coin');
  if(!params)throw new Error('当前充值信息已变化，请重新查询。');
  try{
    const data=JSON.parse(params.signData);
    if(data?.env!==0||data.outTradeNo!==id||data.attach!==id||data.currencyType!=='CNY'
      ||typeof data.offerId!=='string'||!data.offerId||data.buyQuantity!==coins
      ||data.productId!==undefined||data.goodsPrice!==undefined||data.activitySellingPrice!==undefined)throw new Error();
  }catch{throw new Error('正式充值参数无效，请重新查询。');}
  return invokeNativePayment(params,nativePayment);
}

function paymentParams(value:Partial<Record<keyof SignedPayment,unknown>>|undefined,expectedMode:SignedPayment['mode']):SignedPayment|null{
  const {mode,signData,paySig,signature}=value||{};
  const signed=(part:unknown):part is string=>typeof part==='string'&&/^[0-9a-f]{64}$/i.test(part);
  if(mode!==expectedMode||typeof signData!=='string'||!signed(paySig)||!signed(signature))return null;
  return {mode:expectedMode,signData,paySig,signature};
}

function invokeNativePayment(params:SignedPayment,nativePayment:NativePayment):Promise<NativeOutcome>{
  lastNativeErrorCode=null;
  return new Promise(resolve=>{
    const finish=(outcome:NativeOutcome)=>{clearTimeout(timeout);resolve(outcome);};
    const timeout=setTimeout(()=>finish('unknown'),120_000);
    try{
      nativePayment({
        ...params,
        success:()=>finish('submitted'),
        fail:error=>{
          if(typeof error?.errCode==='number'&&error.errCode!==-2)lastNativeErrorCode=error.errCode;
          finish(error?.errCode===-2?'cancelled':'unknown');
        }
      });
    }catch{finish('unknown');}
  });
}
