import { requestKey, type Order, type PaymentAttempt } from '@stellar/core';
import { invokeWechatCoinRecharge, readWechatCoinCheckout, type NativeOutcome, type NativePayment } from './wechat-virtual-payment';

type Summary = { requiredCoins:number; balanceCoins:number; shortageCoins:number };
type Booking = Pick<Order,'id'|'amount'|'status'|'bossId'>;
type Session = {
  summary:Summary;
  start:(owner?:string)=>Promise<NativeOutcome>;
  leave:()=>void;
};
type Handoff = {key:string;owner:string;until:number;session:Session;opened:()=>void};
let next:Handoff|undefined;

// Only a live checkout can hand the page a signed payment. URLs contain no amount,
// identity or payment material. A shared, reloaded or replayed page cannot pay.
export function openOrderCoinPage(ticket:PaymentAttempt, booking:Booking, native:NativePayment, current:()=>boolean){
  const detail=readWechatCoinCheckout(ticket,booking);
  if(detail.kind!=='recharge'||detail.rechargeCoins!==detail.shortageCoins)throw new Error('本单金币差额已变化，请重新查询。');
  if(next)throw new Error('已有金币支付正在打开。');
  const key=requestKey(),until=Date.now()+180_000;
  return new Promise<NativeOutcome>((resolve,reject)=>{
    let started=false,finished=false;
    function finish(result:NativeOutcome){
      if(finished)return;
      finished=true;
      clearTimeout(openTimeout);
      if(next?.key===key)next=undefined;
      resolve(result);
    }
    function failed(){
      if(finished||started)return;
      finished=true;
      clearTimeout(openTimeout);
      if(next?.key===key)next=undefined;
      reject(new Error('金币支付页打开失败，请返回订单重试。'));
    }
    const openTimeout=setTimeout(failed,30_000);
    const {requiredCoins,balanceCoins,shortageCoins}=detail;
    const session:Session={
      summary:{requiredCoins,balanceCoins,shortageCoins},
      async start(owner){
        if(started||finished||!current()||owner!==booking.bossId||Date.now()>until){
          if(!started)finish('cancelled');
          return 'cancelled';
        }
        started=true;
        clearTimeout(openTimeout);
        try{
          const result=await invokeWechatCoinRecharge(ticket,booking,native);
          finish(result);
          return result;
        }catch{
          finish('unknown');
          return 'unknown';
        }
      },
      leave(){finish(started?'unknown':'cancelled');}
    };
    next={key,owner:booking.bossId,until,session,opened:()=>clearTimeout(openTimeout)};
    try{uni.navigateTo({url:'/pages/account/coin-payment?request='+key,fail:failed});}
    catch{failed();}
  });
}

export function consumeOrderCoinPage(key?:string,owner?:string){
  if(!next||next.key!==key)return;
  const handoff=next;
  next=undefined;
  handoff.opened();
  if(handoff.owner!==owner||Date.now()>handoff.until){
    handoff.session.leave();
    return;
  }
  return handoff.session;
}
