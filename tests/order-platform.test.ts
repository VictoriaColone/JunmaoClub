import assert from 'node:assert/strict';
import test from 'node:test';
import {isAppleDevice,orderNeedsSupport,reservationOnly,showOrderSupport,supportsApplePayment,visibleProducts} from '../apps/mobile/src/services/order-platform';
import {createUniHttpTransport} from '../apps/mobile/src/services/transport';
import {ClubApi, type Transport} from '../packages/core/src';

test('iOS 商品隐藏或尚未读到配置时不请求商品，恢复展示和其他终端正常加载',async()=>{
  let calls=0;
  const list=async()=>{calls++;return ['product'];};
  assert.equal(reservationOnly(null,true),true);
  assert.equal(reservationOnly({miniIosOrderingEnabled:false},false),false);
  assert.deepEqual(await visibleProducts(Promise.resolve({miniIosOrderingEnabled:false}),list),[]);
  assert.deepEqual(await visibleProducts(Promise.resolve({}),list),[]);
  await assert.rejects(visibleProducts(Promise.reject(new Error('offline')),list),/offline/);
  assert.equal(calls,0);
  assert.deepEqual(await visibleProducts(Promise.resolve({miniIosOrderingEnabled:true}),list),['product']);
  assert.deepEqual(await visibleProducts(null,list),['product']);
  assert.equal(calls,2);
});

test('iOS、iPadOS 新招募跟随实时开关，旧服务保持原有拦截，其他设备不查询',async()=>{
  for(const info of [{platform:'ios'},{system:'iOS 18.0'},{osName:'iPadOS'},{system:'iPhone OS 16'},{platform:'ipad'}]){
    assert.ok(isAppleDevice(info));
  }
  for(const platform of ['android','devtools','harmonyos','windows','mac',''])assert.equal(isAppleDevice({platform}),false);
  assert.equal(await orderNeedsSupport(async()=>assert.fail('H5 和非苹果设备不应发起请求'),false),false);
  let enabled=true;
  const load=async()=>({miniIosOrderingEnabled:enabled});
  assert.equal(await orderNeedsSupport(load,true),false);
  enabled=false;
  assert.equal(await orderNeedsSupport(load,true),true);
  assert.equal(await orderNeedsSupport(async()=>({}),true),true);
});

test('下单读取失败和需要客服协助时只提供用户可操作的提示',async()=>{
  await assert.rejects(orderNeedsSupport(async()=>{throw new Error('iOS 下单开关读取失败');},true),
    {message:'暂时无法下单，请稍后重试'});
  const previous=Object.getOwnPropertyDescriptor(globalThis,'uni');
  let modal:unknown;
  Object.defineProperty(globalThis,'uni',{value:{showModal(options:unknown){modal=options;}},configurable:true});
  try{
    await showOrderSupport();
    assert.deepEqual(modal,{title:'下单提示',content:'请联系客服下单',showCancel:false,confirmText:'知道了'});
  }finally{
    if(previous)Object.defineProperty(globalThis,'uni',previous);
    else Reflect.deleteProperty(globalThis,'uni');
  }
});

test('苹果支付校验客户端版本使用数字比较',()=>{
  for(const version of ['8.0.67','8.0.9','7.9.99',''])assert.equal(supportsApplePayment(version),false);
  for(const version of ['8.0.68','8.0.101','8.1.0','9.0.0'])assert.equal(supportsApplePayment(version),true);
});

test('小程序目录加载失败不显示配置细节，保留业务错误码和其他接口提示',async()=>{
  const previous=Object.getOwnPropertyDescriptor(globalThis,'uni');
  const uni={request(options:any){
    const message=options.url.endsWith('/club')?'平台开关暂不可用':'商品已下架';
    options.success({statusCode:503,data:{code:503,message}});
  }};
  Object.defineProperty(globalThis,'uni',{value:uni,configurable:true});
  try{
    const request=createUniHttpTransport('https://example.com/api',true);
    await assert.rejects(request('GET','/v1/club'),{code:503,message:'加载失败，请稍后重试'});
    await assert.rejects(request('GET','/v1/products'),{code:503,message:'商品已下架'});
  }finally{
    if(previous)Object.defineProperty(globalThis,'uni',previous);
    else Reflect.deleteProperty(globalThis,'uni');
  }
});

test('官方开关读取与修改携带预期版本，冲突不盲目覆盖',async()=>{
  const calls:unknown[][]=[];
  const transport:Transport=async <T>(...args:Parameters<Transport>)=>{calls.push(args);return {} as T;};
  const api=new ClubApi(transport);
  await api.platformSwitches();
  await api.setMiniIosOrdering(false,2);
  assert.deepEqual(calls.map(c=>c.slice(0,3)),[
    ['GET','/v1/admin/switches',undefined],
    ['PATCH','/v1/admin/switches',{miniIosOrderingEnabled:false,expectedRevision:2}]
  ]);
});

test('小程序只在新 iOS 订单上声明系统，兼容旧版系统信息接口',async()=>{
  const previous=Object.getOwnPropertyDescriptor(globalThis,'uni');
  const calls:Record<string,string>[]=[];
  let platform='ios';
  const uni={getDeviceInfo:()=>{throw Error();},getSystemInfoSync:()=>({platform}),
    request(options:any){calls.push(options.header);options.success({statusCode:200,data:{code:0,data:{}}});}};
  Object.defineProperty(globalThis,'uni',{value:uni,configurable:true});
  try{
    const request=createUniHttpTransport('https://example.com/api',true);
    await request('POST','/v1/orders',{});
    await request('GET','/v1/orders');
    await request('POST','/v1/orders/abc/payment-attempts',{});
    platform='android';
    await request('POST','/v1/orders',{});
    assert.deepEqual(calls.map(h=>h['X-Mini-Platform']),['ios',undefined,undefined,undefined]);
  }finally{
    if(previous)Object.defineProperty(globalThis,'uni',previous);
    else Reflect.deleteProperty(globalThis,'uni');
  }
});
