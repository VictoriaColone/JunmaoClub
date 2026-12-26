import { reactive } from 'vue';
import type { Game } from '@stellar/core';
import { isWeixinMiniProgram } from './platform';
import { candidateMiniMediaUrls, currentMiniApiBase, promoteMiniApiBase } from './mini-api-hosts';

const iconMap = reactive<Record<string, string>>({});
const dataUrlCache = reactive<Record<string, string>>({});
const inflight = new Map<string, Promise<string>>();

export function resolveGameIconUrl(url?: string): string {
  if (!url) return '';
  if (url.startsWith('data:') || /^https?:\/\//i.test(url)) return url;
  const base = currentMiniApiBase(import.meta.env.VITE_API_BASE_URL || '/api').replace(/\/$/, '');
  const resolved = base + (url.startsWith('/') ? url : '/' + url);
  // uni-image treats a root-relative src as an asset under the H5 build directory.
  // #ifdef H5
  if (resolved.startsWith('/') && typeof location !== 'undefined') {
    try { return new URL(resolved, location.origin).href; } catch { /* fall through */ }
  }
  // #endif
  return resolved;
}

export function registerGames(games: readonly Game[]) {
  for (const game of games) {
    if (game.iconUrl) iconMap[game.id] = resolveGameIconUrl(game.iconUrl);
    else delete iconMap[game.id];
  }
}

export function gameIconUrl(gameId: string): string {
  return iconMap[gameId] || '';
}

export function cachedGameIconDataUrl(url: string): string {
  return dataUrlCache[url] || '';
}

// Native <image> in WeChat Mini Program cannot send custom API headers; recover via uni.request.
export function requestGameIconDataUrl(url: string): Promise<string> {
  if (dataUrlCache[url]) return Promise.resolve(dataUrlCache[url]);
  const existing = inflight.get(url);
  if (existing) return existing;
  const candidates = candidateMiniMediaUrls(url);
  const task = new Promise<string>((resolve, reject) => {
    const attempt = (index: number) => {
      const candidate = candidates[index];
      uni.request({
        url: candidate.url,
        method: 'GET',
        dataType: 'text',
        responseType: 'arraybuffer',
        timeout: 10_000,
        header: {
          'X-Session-Audience': 'user',
          'X-Client-Type': isWeixinMiniProgram ? 'mini-program' : 'h5',
          Accept: 'image/png',
        },
        success(res) {
          const data = res.data;
          if (res.statusCode === 200 && data instanceof ArrayBuffer) {
            const bytes = new Uint8Array(data);
            const isPng = bytes.length > 8 && bytes.length <= 65536
              && bytes[0] === 0x89 && bytes[1] === 0x50 && bytes[2] === 0x4e && bytes[3] === 0x47;
            if (isPng) {
              if (candidate.base) promoteMiniApiBase(candidate.base);
              const dataUrl = 'data:image/png;base64,' + uni.arrayBufferToBase64(data);
              for (const item of candidates) dataUrlCache[item.url] = dataUrl;
              dataUrlCache[url] = dataUrl;
              resolve(dataUrl);
              return;
            }
          }
          if (index + 1 < candidates.length) {
            attempt(index + 1);
            return;
          }
          reject(new Error('游戏图标加载失败'));
        },
        fail(err) {
          if (index + 1 < candidates.length) {
            attempt(index + 1);
            return;
          }
          reject(err);
        },
      });
    };
    attempt(0);
  }).finally(() => inflight.delete(url));
  inflight.set(url, task);
  return task;
}
