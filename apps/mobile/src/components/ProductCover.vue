<script setup lang="ts">
import {onUnmounted,ref,watch} from 'vue';
import type {Product} from '@stellar/core';
import {catalogImageSrc,loadCatalogImage} from '../services/club-page';
import GameIcon from './GameIcon.vue';

defineOptions({options:{styleIsolation:'apply-shared'}});
const props=defineProps<{product:Product;compact:boolean}>();
const image=ref('');
let revision=0;
watch(()=>props.product.coverUrl,async url=>{
  const ticket=++revision;
  image.value='';
  if(!url)return;
  if(url.startsWith('data:image/jpeg;base64,')){image.value=url;return;}
  if(!/^\/v1\/catalog\/products\/[\w-]+\/cover\?v=[a-f0-9]+$/.test(url))return;
  try{
    const source=await loadCatalogImage(catalogImageSrc(import.meta.env.VITE_API_BASE_URL||'/api',url));
    if(ticket===revision)image.value=source;
  }catch{ /* Offline, missing and retired covers use the platform game artwork. */ }
},{immediate:true});
onUnmounted(()=>{revision++;});
</script>

<template>
  <view class="art" :class="['art-'+product.gameId,{compact}]" aria-hidden="true">
    <image v-if="image" class="art-image" :src="image" mode="aspectFill" lazy-load @error="image=''"/>
    <view v-else class="art-fallback">
      <view class="art-symbol"><GameIcon :game-id="product.gameId" :size="compact?35:64"/></view>
      <text v-if="!compact&&product.playCategory" class="art-label">{{product.playCategory}}</text>
    </view>
  </view>
</template>

<style scoped>
.art {position:relative;overflow:hidden;width:100%;padding-top:100%;background:linear-gradient(145deg,#1f5867,#101e38);}
.art-delta {background:linear-gradient(145deg,#276a60,#092e32 75%);}
.art-valorant {background:linear-gradient(145deg,#683343,#241d36 73%);}
.art-lol {background:linear-gradient(145deg,#3f4958,#192338 65%);}
.art-image,.art-fallback {position:absolute;inset:0;display:flex;width:100%;height:100%;align-items:center;justify-content:center;}
.art-fallback {flex-direction:column;gap:10px;background:linear-gradient(122deg,transparent 22%,#ffffff0b 22% 27%,transparent 27% 72%,#ffffff0c 72% 75%,transparent 75%);}
.art-fallback::before,.art-fallback::after {content:"";position:absolute;inset:12%;border-radius:50%;border:1px solid #ffffff1f;}
.art-fallback::after {inset:-6%;border-color:#ffffff12;}
.art-symbol {display:flex;position:relative;}
.art-label {max-width:88%;font-size:13px;letter-spacing:1px;font-weight:600;line-height:1.5;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;color:#fff;}
</style>
