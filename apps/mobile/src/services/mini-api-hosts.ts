import { isWeixinMiniProgram } from './platform';

export const PRODUCTION_MINI_API_BASES = [
  'https://api.veteranclub.icu/api',
  'https://api.junmaoclub.com/api',
  'https://api.junmaoclub.cn/api',
] as const;

export type ProductionMiniApiBase = (typeof PRODUCTION_MINI_API_BASES)[number];

export const MINI_ACTIVE_API_STORAGE_KEY = 'junmao.mini.activeApiBase';

let memoryActiveBase: ProductionMiniApiBase | null = null;

function normalizeBase(base?: string): string {
  return (base || '').trim().replace(/\/+$/, '');
}

export function isProductionMiniApiBase(base?: string): base is ProductionMiniApiBase {
  const normalized = normalizeBase(base);
  return (PRODUCTION_MINI_API_BASES as readonly string[]).includes(normalized);
}

function readStoredActiveBase(): ProductionMiniApiBase | null {
  if (memoryActiveBase) return memoryActiveBase;
  try {
    if (typeof uni !== 'undefined' && typeof uni.getStorageSync === 'function') {
      const stored = normalizeBase(String(uni.getStorageSync(MINI_ACTIVE_API_STORAGE_KEY) || ''));
      if (isProductionMiniApiBase(stored)) {
        memoryActiveBase = stored;
        return stored;
      }
    }
  } catch {
    // Ignore storage read failures in restricted environments.
  }
  return null;
}

export function promoteMiniApiBase(base: string): void {
  const normalized = normalizeBase(base);
  if (!isProductionMiniApiBase(normalized)) return;
  if (memoryActiveBase === normalized) return;
  memoryActiveBase = normalized;
  try {
    if (typeof uni !== 'undefined' && typeof uni.setStorageSync === 'function') {
      uni.setStorageSync(MINI_ACTIVE_API_STORAGE_KEY, normalized);
    }
  } catch {
    // Keep in-memory promotion even if storage write fails.
  }
}

export function currentMiniApiBase(configuredBase?: string, miniProgram = isWeixinMiniProgram): string {
  const raw = configuredBase ?? '';
  if (!miniProgram) return raw;
  const normalized = normalizeBase(raw);
  if (!isProductionMiniApiBase(normalized)) return raw;
  return readStoredActiveBase() || normalized;
}

export function candidateMiniApiBases(configuredBase: string, miniProgram = isWeixinMiniProgram): string[] {
  if (!miniProgram) return [configuredBase];
  const normalized = normalizeBase(configuredBase);
  if (!isProductionMiniApiBase(normalized)) return [configuredBase];
  const preferred = readStoredActiveBase() || normalized;
  const ordered: string[] = [preferred];
  if (normalized !== preferred) ordered.push(normalized);
  for (const candidate of PRODUCTION_MINI_API_BASES) {
    if (!ordered.includes(candidate)) ordered.push(candidate);
  }
  return ordered;
}

export function candidateMiniMediaUrls(
  url: string,
  miniProgram = isWeixinMiniProgram,
): { url: string; base: string }[] {
  if (!miniProgram || !url) return [{ url, base: '' }];
  for (const matchedBase of PRODUCTION_MINI_API_BASES) {
    if (url.startsWith(matchedBase + '/') || url === matchedBase) {
      const suffix = url.slice(matchedBase.length);
      return candidateMiniApiBases(matchedBase, true).map(base => ({
        url: base + suffix,
        base,
      }));
    }
  }
  return [{ url, base: '' }];
}

export function resetMiniApiBaseForTest(): void {
  memoryActiveBase = null;
}
