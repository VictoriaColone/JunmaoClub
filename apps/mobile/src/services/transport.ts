import { ApiError, createMockTransport, createAcceptanceTransport, createHttpTransport, apiRequestUrl, gatewayResponseError, requestKey, type ApiResponse, type Transport } from '@stellar/core';
import {createUniStorage} from './storage';
import {isIosMini} from './order-platform';
import {isWeixinMiniProgram} from './platform';
import {candidateMiniApiBases,promoteMiniApiBase} from './mini-api-hosts';
export function createUniHttpTransport(baseUrl:string,miniProgram=isWeixinMiniProgram):Transport {
  if(!miniProgram)return createHttpTransport(baseUrl);
  return <T>(method:string,path:string,body?:unknown,token?:string,idempotencyKey?:string)=>new Promise<T>((resolve,reject)=>{
    // wx.request has no PATCH method. The HTTP backend honors this override
    // only on its allowlisted authenticated PATCH routes.
    const override=miniProgram&&method==='PATCH';
    const bases=candidateMiniApiBases(baseUrl,miniProgram);
    const header:Record<string,string>={'Content-Type':'application/json','X-Session-Audience':'user','X-Client-Type':'mini-program',...(method==='POST'&&path==='/v1/orders'&&isIosMini()?{'X-Mini-Platform':'ios'}:{}),...(token?{Authorization:`Bearer ${token}`}:{}) ,...(override?{'X-HTTP-Method-Override':'PATCH'}:{}),...(method==='POST'&&(path==='/v1/orders'||path==='/v1/wallet/withdrawals'||path==='/v1/wallet/wechat-coins/recharges'||path.endsWith('/payment-attempts'))?{'Idempotency-Key':idempotencyKey||requestKey()}:{})};
    const timeout=bases.length>1?10000:15000;
    const attempt=(index:number)=>{
      const candidateBase=bases[index];
      let url:string;
      try{url=apiRequestUrl(candidateBase,path);}catch(err){reject(err);return;}
      uni.request({url,method:(override?'POST':method) as 'GET'|'POST'|'PUT'|'DELETE',timeout,withCredentials:true,data:body as any,header,
        success(response){
          const result=response.data as ApiResponse<T>|null;
          if(typeof result?.code==='number'){
            promoteMiniApiBase(candidateBase);
            if(response.statusCode>=200&&response.statusCode<300&&result.code===0){
              resolve(result.data);
              return;
            }
            const message=path==='/v1/club'?'加载失败，请稍后重试':result.message||'服务暂时不可用';
            reject(new ApiError(result?.code||response.statusCode,message));
            return;
          }
          if(index+1<bases.length&&(method==='GET'||Boolean(header['Idempotency-Key'])||response.statusCode===502||response.statusCode===503||response.statusCode===504)){
            attempt(index+1);
            return;
          }
          reject(gatewayResponseError(response.statusCode));
        },
        fail(){
          if(index+1<bases.length){
            attempt(index+1);
            return;
          }
          reject(new ApiError(503,'网络连接失败，请稍后重试'));
        }
      });
    };
    attempt(0);
  });
}
export function getMobileTransport():Transport {
  if(import.meta.env.VITE_API_MODE==='acceptance')return createAcceptanceTransport(import.meta.env.VITE_API_BASE_URL||'/api');
  if(import.meta.env.VITE_API_MODE==='http')return createUniHttpTransport(import.meta.env.VITE_API_BASE_URL||'');
  // #ifdef MP-WEIXIN
  return createMockTransport(createUniStorage(uni));
  // #endif
  // #ifdef H5
  return createMockTransport();
  // #endif
}
