import test from 'node:test';
import assert from 'node:assert/strict';
import {ClubApi,createHttpTransport,createMockTransport,ApiError,type Transport} from '../packages/core/src/index';
import {createUniHttpTransport} from '../apps/mobile/src/services/transport';
import {clubWithdrawalInfo,memberWalletClubs,walletClubName} from '../apps/mobile/src/services/wallet-clubs';

const bankInput={holder:'测试姓名',bankName:'测试银行',bankNumber:'4111111111111111',password:'fixture-password',consent:true};

test('提现响应丢失时沿用显式请求号，客户端不缓存密码指纹',async()=>{
 const keys:string[]=[];let calls=0;const transport:Transport=async<T>(_method,_path,_body,_token,key)=>{keys.push(key!);if(calls++===0)throw new ApiError(503,'response lost');return {id:'withdrawal'} as T;};
 const api=new ClubApi(transport);await assert.rejects(api.withdraw(100,'fixture-password','wallet-stable-key'));await api.withdraw(100,'new-password','wallet-stable-key');assert.deepEqual(keys,['wallet-stable-key','wallet-stable-key']);assert.equal((api as any).pendingRequests.size,0);
});
test('H5提现带原请求号与CSRF并禁止重定向和缓存',async()=>{
 const saved=globalThis.fetch,doc=Object.getOwnPropertyDescriptor(globalThis,'document');let call:RequestInit|undefined;
 try{Object.defineProperty(globalThis,'document',{configurable:true,value:{cookie:'norman-user-csrf=fixture-csrf'}});globalThis.fetch=async(_url,options)=>{call=options;return new Response(JSON.stringify({code:0,data:{id:'w'}}),{status:200});};
 await new ClubApi(createHttpTransport('/api')).withdraw(100,'fixture-password','wallet-stable-key');assert.equal((call?.headers as Record<string,string>)['Idempotency-Key'],'wallet-stable-key');assert.equal((call?.headers as Record<string,string>)['X-CSRF-Token'],'fixture-csrf');assert.equal(call?.cache,'no-store');assert.equal(call?.redirect,'error');
 }finally{globalThis.fetch=saved;if(doc)Object.defineProperty(globalThis,'document',doc);else delete (globalThis as any).document;}
});
test('原生提现也透传显式请求号，服务端仍决定余额',async()=>{
 const old=(globalThis as any).uni;let header:any;
 try{(globalThis as any).uni={request(options:any){header=options.header;options.success({statusCode:200,data:{code:0,data:{id:'w'}}});}};await new ClubApi(createUniHttpTransport('https://api.example.com',true)).withdraw(100,'fixture-password','wallet-native-key');assert.equal(header['Idempotency-Key'],'wallet-native-key');}
 finally{(globalThis as any).uni=old;}
});

test('指定俱乐部提现透传俱乐部编号且保持既有请求格式',async()=>{
 const calls:{body:unknown;key:string|undefined}[]=[];
 const transport:Transport=async<T>(_method,_path,body,_token,key)=>{calls.push({body,key});return {id:'w'} as T;};
 const api=new ClubApi(transport);
 await api.withdraw(100,'fixture-password','wallet-old-key');
 await api.withdraw(100,'fixture-password','wallet-club-key','bank','c_fixture');
 await api.withdraw(150,'fixture-password','wallet-qr-key','wechat_qr','official');
 assert.deepEqual(calls,[
   {body:{amount:100,password:'fixture-password'},key:'wallet-old-key'},
   {body:{amount:100,password:'fixture-password',clubId:'c_fixture'},key:'wallet-club-key'},
   {body:{amount:150,password:'fixture-password',channel:'wechat_qr',clubId:'official'},key:'wallet-qr-key'},
 ]);
});

test('钱包按俱乐部显示独立余额，旧钱包兼容官方余额',()=>{
 const wallet={total:250,available:150,pending:100,frozen:0,settled:0,simulation:0,holdHours:0,entries:[],withdrawals:[]};
 const legacy=memberWalletClubs(wallet);
 assert.equal(legacy[0].clubId,'official');
 assert.equal(legacy[0].available,150);
 const clubs=[{...legacy[0],clubId:'c_a',clubName:'甲俱乐部',available:50},{...legacy[0],clubId:'c_b',clubName:'乙俱乐部',available:100}];
 const current={...wallet,clubs};
 assert.deepEqual(memberWalletClubs(current).map(club=>club.available),[50,100]);
 assert.equal(walletClubName(current,'c_b'),'乙俱乐部');
 assert.equal(walletClubName(wallet),'君茂电竞');
 assert.deepEqual(memberWalletClubs({...wallet,clubs:[]}),[]);
});

test('可申请的俱乐部须今日开放且已解冻至少一元，钱包以服务端开放状态为准',()=>{
 const club={clubId:'c_a',clubName:'甲',total:200,available:100,pending:100,frozen:0,settled:0,simulation:0};
 const rules={...club,withdrawalDays:[7,1,3],freezeDays:30};
 const closed=clubWithdrawalInfo({...rules,withdrawalOpenToday:false});
 assert.equal(closed.canWithdraw,false);
 assert.equal(closed.reason,'今日未开放提现');
 assert.equal(closed.rule,'周一、周三、周日开放提现 · 完单确认后冻结 30 天');
 assert.equal(clubWithdrawalInfo(rules).canWithdraw,false);
 const open={...rules,withdrawalOpenToday:true};
 assert.equal(clubWithdrawalInfo(open).canWithdraw,true);
 assert.equal(clubWithdrawalInfo(open).reason,'');
 const frozen=clubWithdrawalInfo({...open,available:99});
 assert.equal(frozen.canWithdraw,false);
 assert.match(frozen.reason,/待解冻/);
 assert.match(clubWithdrawalInfo({...open,available:0,virtualPending:300}).reason,/待对账/);
 assert.deepEqual(rules.withdrawalDays,[7,1,3]);
});

test('每日提现和零天冻结沿用旧客户端额度规则，其他俱乐部的关闭不限制本俱乐部',()=>{
 const club={clubId:'official',clubName:'官方',total:500,available:500,pending:0,frozen:0,settled:0,simulation:0};
 const daily={...club,withdrawalDays:[1,2,3,4,5,6,7],freezeDays:0,withdrawalOpenToday:true};
 assert.deepEqual(clubWithdrawalInfo(club),clubWithdrawalInfo(daily));
 assert.equal(clubWithdrawalInfo(daily).rule,'每天开放提现 · 无额外冻结期');
 const closed={...club,clubId:'c_b',withdrawalDays:[5],withdrawalOpenToday:false};
 const belowMin={...daily,clubId:'c_c',available:99};
 assert.deepEqual([closed,daily,belowMin].filter(row=>clubWithdrawalInfo(row).canWithdraw).map(row=>row.clubId),['official']);
});

test('H5银行卡核验复用浏览器会话，在提交时携带CSRF',async()=>{
 const saved=globalThis.fetch,doc=Object.getOwnPropertyDescriptor(globalThis,'document');
 const calls:{url:string;options:RequestInit|undefined}[]=[];
 try{
   Object.defineProperty(globalThis,'document',{configurable:true,value:{cookie:'norman-user-csrf=fixture-csrf'}});
   globalThis.fetch=async(url,options)=>{
     calls.push({url:String(url),options});
     return new Response(JSON.stringify({code:0,data:options?.method==='GET'?{enabled:true}:{verification:'verified'}}),{status:200});
   };
   const api=new ClubApi(createHttpTransport('/api'));
   assert.equal((await api.walletBankVerification()).enabled,true);
   assert.equal((await api.saveVerifiedBank(bankInput)).verification,'verified');
   assert.equal(calls[0].url,'/api/v1/wallet/bank/verification');
   assert.equal(calls[1].url,'/api/v1/wallet/bank/verified');
   assert.equal(calls[1].options?.credentials,'include');
   assert.equal((calls[1].options?.headers as Record<string,string>)['X-CSRF-Token'],'fixture-csrf');
   assert.deepEqual(JSON.parse(String(calls[1].options?.body)),bankInput);
 }finally{globalThis.fetch=saved;if(doc)Object.defineProperty(globalThis,'document',doc);else Reflect.deleteProperty(globalThis,'document');}
});

test('纯Mock钱包不可把演示收益提现或保存真实银行卡',async()=>{
 const api=new ClubApi(createMockTransport());await api.login('user');const wallet=await api.memberWallet();assert.equal(wallet.available,0);assert.equal(wallet.total,0);assert.deepEqual(wallet.withdrawals,[]);assert.deepEqual(await api.walletBankVerification(),{enabled:false});await assert.rejects(api.withdraw(100,'fixture-password','wallet-demo-key'),/演示/);await assert.rejects(api.saveVerifiedBank(bankInput),/演示/);
});
