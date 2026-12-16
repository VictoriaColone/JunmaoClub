import assert from 'node:assert/strict';
import test from 'node:test';
import {needsOrderSupport} from '../apps/mobile/src/services/order-platform';

test('微信小程序仅 iOS、iPadOS 新招募提示联系客服，H5 同设备仍可下单',()=>{
  for(const info of [{platform:'ios'},{system:'iOS 18.0'},{osName:'iPadOS'},{system:'iPhone OS 16'}]){
    assert.ok(needsOrderSupport(true,info));
    assert.equal(needsOrderSupport(false,info),false);
  }
  for(const platform of ['android','devtools','harmonyos','windows','mac','']){
    assert.equal(needsOrderSupport(true,{platform}),false);
  }
});
