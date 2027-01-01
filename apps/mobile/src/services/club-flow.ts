export type ClubFlowKind='checkout'|'recruit-entry'|'order'|'pay'|'onboarding'|'help';
export type CheckoutLoginResult='success'|'unbound'|'error';

export interface ClubFlow {
  kind:ClubFlowKind;
  id?:string;
  assistants?:boolean;
  playerId?:string;
  referrerId?:string;
  wechatLogin?:CheckoutLoginResult;
}

export function isRecruitmentFlow(flow:ClubFlow|null|undefined) {
  return flow?.kind==='checkout'||flow?.kind==='recruit-entry';
}

export function recruitmentUrl(productId:string,memberId?:string,requiresLogin=false,referrerId?:string) {
  const query='?kind='+(requiresLogin?'recruit-entry':'checkout')+'&id='+encodeURIComponent(productId);
  return '/pages/flow/index'+query+(memberId?'&playerId='+encodeURIComponent(memberId):'')
    +(referrerId?'&referrerId='+encodeURIComponent(referrerId):'');
}

// Rebuild a public product path from an allowlist. Never forward the order or contact details.
export function sharedProductPath(productId?:string,referrerId?:string) {
  if(!productId||!/^[A-Za-z0-9_-]{1,48}$/.test(productId))return null;
  if(referrerId!==undefined&&!/^[A-Za-z0-9_-]{1,48}$/.test(referrerId))return null;
  return recruitmentUrl(productId,undefined,true,referrerId);
}

export function readClubFlow(options:Record<string,string|undefined>|undefined):ClubFlow|null {
  const kind=options?.kind;
  if(kind==='onboarding'||kind==='help')return {kind};
  if(!kind&&options?.scene==='help')return {kind:'help'};
  const id=options?.id;
  if((kind==='checkout'||kind==='recruit-entry'||kind==='order'||kind==='pay')&&id&&/^[A-Za-z0-9_-]{1,80}$/.test(id)){
    if(kind==='checkout'||kind==='recruit-entry'){
      const flow:ClubFlow={kind,id};
      if(options && 'playerId' in options){
        const playerId=options.playerId;
        if(!playerId || !/^[A-Za-z0-9_-]{1,48}$/.test(playerId))return null;
        flow.playerId=playerId;
      }
      if(options && 'referrerId' in options){
        const referrerId=options.referrerId;
        if(!referrerId || !/^[A-Za-z0-9_-]{1,48}$/.test(referrerId))return null;
        flow.referrerId=referrerId;
      }
      const result=options?.wechatLogin;
      if(result==='success'||result==='unbound'||result==='error')flow.wechatLogin=result;
      return flow;
    }
    return {kind,id,...(kind==='order'&&options?.part==='assistants'?{assistants:true}:{})};
  }
  return null;
}
