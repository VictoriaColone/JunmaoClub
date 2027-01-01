import type {Transport} from '@stellar/core';

export type AdKind='products'|'clubs';
export type AdState='unpaid'|'pending'|'approved'|'closed'|'refunding'|'refunded'|'refund_issue';
export type AdSlot={slotNo:number;dailyPrice:number;revision:number;enabled:boolean};
export type AdRange={startDate:string;firstEnd:string;lastEnd:string};
export type AdOffer={slotNo:number;dailyPrice:number;revision:number;ranges:AdRange[]};
export type AdCard={id:string;title:string;detail:string;version:string};
export type AdInventory={today:string;offers:AdOffer[];choices:AdCard[];unavailable?:string};
export type AdRequest={requestKey:string;quoteDay:string;startDate:string;endDate:string;targetId:string;version:string;revision:number;slotNo:number};
export type AdBooking={
  id:string;kind:AdKind;slotNo:number;targetId:string;title:string;detail:string;hasCover:boolean;
  clubName:string;clubNo:string;dailyPrice:number;periodDays:number;amount:number;startsAt:number;billFrom:number;endsAt:number;
  status:AdState;createdAt:number;paidAt?:number;expiresAt:number;reviewedAt?:number;refundedAt?:number;
  unavailable?:boolean;reason?:string;codeUrl?:string;syncError:boolean;
};
export type AdHistory={items:AdBooking[];total:number;pending:number};

const root=(kind:AdKind)=>'/v1/admin/home-ads/'+kind;
export function homeAdsApi(request:Transport){
  return {
    slots:(kind:AdKind)=>request<AdSlot[]>('GET',root(kind)+'/slots'),
    configure:(kind:AdKind,{slotNo,...input}:AdSlot)=>request<AdSlot[]>('PATCH',root(kind)+'/slots/'+slotNo,input),
    available:(kind:AdKind,target?:string)=>request<AdInventory>('GET',root(kind)+'/available'+(target?'?targetId='+encodeURIComponent(target):'')),
    checkout:(kind:AdKind,body:AdRequest)=>request<AdBooking>('POST',root(kind)+'/checkout',body),
    payment:(kind:AdKind,id:string)=>request<AdBooking>('GET',root(kind)+'/mine/'+encodeURIComponent(id)),
    history:(kind:AdKind,official:boolean,page:number,status:AdState|'')=>request<AdHistory>('GET',
      root(kind)+(official?'/reviews':'/mine')+'?page='+page+(status?'&status='+status:'')),
    cover:(kind:AdKind,id:string)=>request<string>('GET',root(kind)+'/reviews/'+encodeURIComponent(id)+'/cover'),
    review:(kind:AdKind,id:string,approve:boolean,reason:string)=>request<AdBooking>('POST',
      root(kind)+'/reviews/'+encodeURIComponent(id),{approve,reason}),
  };
}

export function dailyCents(text:string){
  if(!/^(?:0|[1-9][0-9]{0,7})(?:\.[0-9]{1,2})?$/.test(text.trim()))return 0;
  const [yuan,cents='']=text.trim().split('.');
  return Number(yuan+cents.padEnd(2,'0'));
}
// Business dates use Beijing time, independent of the browser's locale.
export const adDay=(time:number)=>new Date(time+8*3600_000).toISOString().slice(0,10);
export const adTime=(time:number)=>new Date(time+8*3600_000).toISOString().slice(0,16).replace('T',' ');
export const lastDay=(start:string,days:number)=>adDay(Date.parse(start+'T00:00:00+08:00')+(days-1)*86400_000);
export function endOptions(range?:AdRange){
  if(!range)return [];
  const days=(Date.parse(range.lastEnd)-Date.parse(range.firstEnd))/86400_000+1;
  return Array.from({length:days},(_,n)=>lastDay(range.firstEnd,n+1));
}
export function adStatus(row:AdBooking,now=Date.now()){
  if(row.status==='approved')return now>=row.endsAt?'已结束':row.unavailable?'暂停展示':now>=row.startsAt?'投放中':'已排期';
  if(row.status==='unpaid'&&row.expiresAt<=now)return '关单中';
  return {unpaid:'待扫码',pending:'待审核',closed:'已关闭',refunding:'退款中',refunded:'已退款',refund_issue:'退款异常'}[row.status];
}
