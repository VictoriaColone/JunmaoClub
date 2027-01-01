<script setup lang="ts">
import {ref} from 'vue';
import ClubBannerPanel from './ClubBannerPanel.vue';
import HomeAdDesk from './HomeAdDesk.vue';
import type {AdKind} from '../home-ads';

defineEmits<{expired:[]}>();
const tabs=[['carousel','俱乐部顶部轮播'],['products','平台首页商品坑位'],['clubs','平台首页俱乐部坑位']] as const;
const tab=ref<'carousel'|AdKind>('carousel');
</script>

<template>
  <section class="club-ads" aria-label="广告位管理">
    <div class="panel ad-tabs" role="group" aria-label="广告位类型">
      <button v-for="[id,name] in tabs" :key="id" :aria-pressed="tab===id" @click="tab=id">{{name}}</button>
    </div>
    <ClubBannerPanel v-if="tab==='carousel'" @expired="$emit('expired')"/>
    <HomeAdDesk v-else :key="tab" :kind="tab" @expired="$emit('expired')"/>
  </section>
</template>

<style scoped>
.club-ads{display:grid;gap:16px;max-width:1120px;min-width:0}
.ad-tabs{display:flex;gap:24px;padding:0 24px;overflow:auto}
.ad-tabs button{min-height:54px;font-size:14px;white-space:nowrap;color:#adb7c9;font-weight:600;border-bottom:2px solid transparent}
.ad-tabs button[aria-pressed=true]{color:var(--club-primary);border-color:currentColor}
.club-ads :deep(.carousel-panel){max-width:none}
@media(max-width:640px){.ad-tabs{gap:14px;padding:0 12px}.ad-tabs button{font-size:13px}}
</style>
