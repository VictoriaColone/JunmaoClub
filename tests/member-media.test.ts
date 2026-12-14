import assert from 'node:assert/strict';
import test from 'node:test';
import {memberMediaUrl,requestMemberMedia} from '../apps/mobile/src/services/member-media';
import {wave} from '../apps/mobile/src/services/voice';
import {durationSeconds,playedBars} from '../shared/voice';

test('护航头像和语音限定公开资源路径，H5 在子目录下仍从 API 根路径加载',()=>{
  const prior=Object.getOwnPropertyDescriptor(globalThis,'location');
  try{
    Object.defineProperty(globalThis,'location',{configurable:true,value:{origin:'https://example.test',protocol:'https:'}});
    const base='/api',src='/v1/catalog/escorts/member-1/avatar';
    assert.equal(memberMediaUrl(base,src,'avatar','member-1'),'https://example.test/api'+src);
    assert.equal(memberMediaUrl('https://example.test/api',src+'?v=2','avatar'),'https://example.test/api'+src+'?v=2');
    assert.equal(memberMediaUrl(base,src,'avatar','member-2'),'');
    assert.equal(memberMediaUrl(base,src,'voice'),'');
    assert.equal(memberMediaUrl(base,'https://example.test'+src,'avatar'),'');
    assert.equal(memberMediaUrl(base,'/v1/account/profile','avatar'),'');
  }finally{
    if(prior)Object.defineProperty(globalThis,'location',prior);
    else Reflect.deleteProperty(globalThis,'location');
  }
});

test('小程序加载成员媒体合并同时请求，拒绝错误页后仍可重试',async()=>{
  const prior=Object.getOwnPropertyDescriptor(globalThis,'uni');
  let count=0;
  let data:ArrayBuffer=new ArrayBuffer(128);
  Object.defineProperty(globalThis,'uni',{configurable:true,value:{request(options:any){
    count++;
    assert.equal(options.responseType,'arraybuffer');
    assert.equal(options.header['X-Client-Type'],'mini-program');
    assert.equal(options.header.Authorization,undefined);
    options.success({statusCode:200,data});
  }}});
  try{
    const src='/api/v1/catalog/escorts/p1/avatar';
    const first=requestMemberMedia(src,'avatar');
    assert.equal(first,requestMemberMedia(src,'avatar'));
    await assert.rejects(first,/成员资料加载失败/);
    data=new Uint8Array([255,216,255,224]).buffer;
    assert.equal(await requestMemberMedia(src,'avatar'),data);
    data=wave(new ArrayBuffer(32000));
    assert.equal(await requestMemberMedia(src.replace('avatar','voice'),'voice'),data);
    assert.equal(count,3);
  }finally{
    if(prior)Object.defineProperty(globalThis,'uni',prior);
    else Reflect.deleteProperty(globalThis,'uni');
  }
});

test('语音时长向上取整，进度显示限制在录音时长以内',()=>{
  assert.equal(durationSeconds(4020),5);
  assert.equal(playedBars(0,4000,10),0);
  assert.equal(playedBars(2,4000,10),5);
  assert.equal(playedBars(17,4000,10),10);
});
