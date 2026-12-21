<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue';
import delta from '../static/games/delta.png';
import valorant from '../static/games/valorant.png';
import lol from '../static/games/lol.png';
import { cachedGameIconDataUrl, gameIconUrl, requestGameIconDataUrl, resolveGameIconUrl } from '../services/game-icons';

const props = withDefaults(defineProps<{ gameId: string; iconUrl?: string; size?: number }>(), { size: 24 });
const icons: Record<string, string> = { delta, valorant, lol };
const source = computed(() => resolveGameIconUrl(props.iconUrl) || gameIconUrl(props.gameId) || icons[props.gameId] || '');
const image = ref('');
const failed = ref(false);
const recovering = ref(false);
let revision = 0;

onUnmounted(() => { revision++; });

watch(source, url => {
  revision++;
  failed.value = false;
  recovering.value = false;
  image.value = (url && cachedGameIconDataUrl(url)) || url;
}, { immediate: true });

async function recover() {
  const url = source.value;
  if (!url || recovering.value) return;
  if (!/^https?:\/\//i.test(url) || image.value.startsWith('data:')) {
    failed.value = true;
    return;
  }
  const current = ++revision;
  recovering.value = true;
  try {
    const dataUrl = await requestGameIconDataUrl(url);
    if (current !== revision) return;
    image.value = dataUrl;
    failed.value = false;
  } catch {
    if (current === revision) failed.value = true;
  } finally {
    if (current === revision) recovering.value = false;
  }
}
</script>

<template>
  <view class="game-icon" :style="{ width: size + 'px', height: size + 'px' }" aria-hidden="true">
    <image v-if="image && !failed" class="game-icon-image" :src="image" mode="aspectFit" @error="recover" />
    <text v-else class="game-icon-fallback">✦</text>
  </view>
</template>

<style scoped>
.game-icon{display:flex;align-items:center;justify-content:center;flex-shrink:0}
.game-icon-image{display:block;width:100%;height:100%}
.game-icon-fallback{color:#a4a8b7;font-size:16px}
</style>
