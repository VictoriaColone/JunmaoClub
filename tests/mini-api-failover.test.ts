import assert from 'node:assert/strict';
import test from 'node:test';
import { ClubApi } from '../packages/core/src/index';
import { createUniHttpTransport } from '../apps/mobile/src/services/transport';
import {
  MINI_ACTIVE_API_STORAGE_KEY,
  candidateMiniApiBases,
  candidateMiniMediaUrls,
  currentMiniApiBase,
  resetMiniApiBaseForTest,
} from '../apps/mobile/src/services/mini-api-hosts';
import { loadBannerImage } from '../apps/mobile/src/services/club-page';
import { memberMediaUrl, requestMemberMedia } from '../apps/mobile/src/services/member-media';
import { requestGameIconDataUrl } from '../apps/mobile/src/services/game-icons';

test('小程序主域名停用或断连时自动切换备用域名，记住可用域名并保持幂等请求号一致', async () => {
  const priorUni = Object.getOwnPropertyDescriptor(globalThis, 'uni');
  const storage = new Map<string, string>();
  const seen: { url: string; idempotencyKey?: string }[] = [];
  let disabledHosts = new Set<string>(['https://api.veteranclub.icu']);

  resetMiniApiBaseForTest();
  Object.defineProperty(globalThis, 'uni', {
    configurable: true,
    value: {
      getStorageSync: (key: string) => storage.get(key) || '',
      setStorageSync: (key: string, value: string) => { storage.set(key, value); },
      request(options: any) {
        seen.push({ url: options.url, idempotencyKey: options.header?.['Idempotency-Key'] });
        for (const host of disabledHosts) {
          if (options.url.startsWith(host + '/')) {
            options.fail({ errMsg: 'request:fail net::ERR_NAME_NOT_RESOLVED' });
            return;
          }
        }
        options.success({ statusCode: 200, data: { code: 0, data: { id: 'NC_OK' } } });
      },
    },
  });

  try {
    const transport = createUniHttpTransport('https://api.veteranclub.icu/api', true);
    const api = new ClubApi(transport, { userId: 'u-1', name: '测试', role: 'user', token: 'tok' });

    // 1. Primary .icu is paused -> fails over to .com with the EXACT SAME Idempotency-Key
    await api.createOrder({ contactPhone: '13800000000', gameId: 'valorant', serviceType: 'hourly', region: '国服', quantity: 1 });
    assert.equal(seen.length, 2);
    assert.equal(seen[0].url, 'https://api.veteranclub.icu/api/v1/orders');
    assert.equal(seen[1].url, 'https://api.junmaoclub.com/api/v1/orders');
    assert.ok(seen[0].idempotencyKey);
    assert.equal(seen[0].idempotencyKey, seen[1].idempotencyKey);
    assert.equal(storage.get(MINI_ACTIVE_API_STORAGE_KEY), 'https://api.junmaoclub.com/api');
    assert.equal(currentMiniApiBase('https://api.veteranclub.icu/api', true), 'https://api.junmaoclub.com/api');

    // 2. Subsequent requests go directly to .com without hitting disabled .icu
    seen.length = 0;
    await transport('GET', '/v1/club');
    assert.deepEqual(seen.map(s => s.url), ['https://api.junmaoclub.com/api/v1/club']);

    // 3. Pause .com as well (both .icu and .com disabled, only .cn enabled) -> fails over to .cn
    disabledHosts = new Set(['https://api.veteranclub.icu', 'https://api.junmaoclub.com']);
    seen.length = 0;
    await transport('GET', '/v1/club');
    assert.deepEqual(seen.map(s => s.url), [
      'https://api.junmaoclub.com/api/v1/club',
      'https://api.veteranclub.icu/api/v1/club',
      'https://api.junmaoclub.cn/api/v1/club',
    ]);
    assert.equal(storage.get(MINI_ACTIVE_API_STORAGE_KEY), 'https://api.junmaoclub.cn/api');

    // 4. Re-enable .icu and pause .cn -> fails over back to .icu
    disabledHosts = new Set(['https://api.junmaoclub.com', 'https://api.junmaoclub.cn']);
    seen.length = 0;
    await transport('GET', '/v1/club');
    assert.deepEqual(seen.map(s => s.url), [
      'https://api.junmaoclub.cn/api/v1/club',
      'https://api.veteranclub.icu/api/v1/club',
    ]);
    assert.equal(storage.get(MINI_ACTIVE_API_STORAGE_KEY), 'https://api.veteranclub.icu/api');
  } finally {
    resetMiniApiBaseForTest();
    if (priorUni) Object.defineProperty(globalThis, 'uni', priorUni);
    else Reflect.deleteProperty(globalThis, 'uni');
  }
});

test('小程序游戏图标、成员媒体和俱乐部横幅支持三域名自动容灾下载', async () => {
  const priorUni = Object.getOwnPropertyDescriptor(globalThis, 'uni');
  const storage = new Map<string, string>();
  const requested: string[] = [];
  const pngBytes = new Uint8Array([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1, 2, 3, 4]).buffer;
  const jpgBytes = new Uint8Array([255, 216, 255, 224, 0, 16]).buffer;

  resetMiniApiBaseForTest();
  Object.defineProperty(globalThis, 'uni', {
    configurable: true,
    value: {
      getStorageSync: (key: string) => storage.get(key) || '',
      setStorageSync: (key: string, value: string) => { storage.set(key, value); },
      arrayBufferToBase64: () => 'cG5n',
      request(options: any) {
        requested.push(options.url);
        if (!options.url.startsWith('https://api.junmaoclub.cn/')) {
          options.fail({ errMsg: 'request:fail' });
          return;
        }
        const data = options.header?.Accept === 'image/png' ? pngBytes : jpgBytes;
        options.success({ statusCode: 200, data });
      },
      downloadFile(options: any) {
        requested.push(options.url);
        if (!options.url.startsWith('https://api.junmaoclub.cn/')) {
          options.fail({ errMsg: 'downloadFile:fail' });
          return;
        }
        options.success({ statusCode: 200, tempFilePath: 'wxfile://tmp/banner.jpg' });
      },
    },
  });

  try {
    // Icon recovery fails over .icu -> .com -> .cn and promotes .cn
    const dataUrl = await requestGameIconDataUrl('https://api.veteranclub.icu/api/v1/catalog/games/pubg/icon?v=9');
    assert.equal(dataUrl, 'data:image/png;base64,cG5n');
    assert.deepEqual(requested, [
      'https://api.veteranclub.icu/api/v1/catalog/games/pubg/icon?v=9',
      'https://api.junmaoclub.com/api/v1/catalog/games/pubg/icon?v=9',
      'https://api.junmaoclub.cn/api/v1/catalog/games/pubg/icon?v=9',
    ]);
    assert.equal(storage.get(MINI_ACTIVE_API_STORAGE_KEY), 'https://api.junmaoclub.cn/api');

    // Once .cn is promoted, memberMediaUrl & loadBannerImage go straight to .cn!
    requested.length = 0;
    const avatarUrl = memberMediaUrl('https://api.veteranclub.icu/api', '/v1/catalog/escorts/p1/avatar', 'avatar', 'p1');
    assert.equal(avatarUrl, 'https://api.junmaoclub.cn/api/v1/catalog/escorts/p1/avatar');
    assert.equal(await requestMemberMedia(avatarUrl, 'avatar'), jpgBytes);
    assert.equal(await loadBannerImage('https://api.veteranclub.icu/api', 'official', 'b1', 'cover'), 'wxfile://tmp/banner.jpg');
    assert.deepEqual(requested, [
      'https://api.junmaoclub.cn/api/v1/catalog/escorts/p1/avatar',
      'https://api.junmaoclub.cn/api/v1/catalog/clubs/official/banners/b1/cover',
    ]);

    // Non-production URLs remain isolated to single host
    assert.deepEqual(candidateMiniApiBases('https://example.com/api', true), ['https://example.com/api']);
    assert.deepEqual(candidateMiniMediaUrls('https://example.com/api/v1/icon.png', true), [
      { url: 'https://example.com/api/v1/icon.png', base: '' },
    ]);
  } finally {
    resetMiniApiBaseForTest();
    if (priorUni) Object.defineProperty(globalThis, 'uni', priorUni);
    else Reflect.deleteProperty(globalThis, 'uni');
  }
});
