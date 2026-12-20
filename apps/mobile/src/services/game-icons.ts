import { reactive } from 'vue';
import type { Game } from '@stellar/core';

const iconMap = reactive<Record<string, string>>({});

export function resolveGameIconUrl(url?: string): string {
  if (!url) return '';
  if (url.startsWith('data:') || /^https?:\/\//i.test(url)) return url;
  const base = (import.meta.env.VITE_API_BASE_URL || '/api').replace(/\/$/, '');
  return base + (url.startsWith('/') ? url : '/' + url);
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
