<script setup lang="ts">
import {nextTick} from 'vue';
import {onLoad,onShareAppMessage,onShareTimeline} from '@dcloudio/uni-app';
import MiniSharePreview from '../../components/MiniSharePreview.vue';
import ClientPage from '../../components/ClientPage.vue';
import {useClientPage} from '../../services/client-page';
import {enableSharing,isTimelinePreview,shareTimeline} from '../../services/mini-share';
const {clientPage,sharePage}=useClientPage();
const preview=isTimelinePreview();
onLoad(query=>{
  enableSharing();
  if(query?.tab==='me')nextTick(()=>clientPage.value?.openAccount());
});
onShareAppMessage(sharePage);
onShareTimeline(shareTimeline);
</script>

<template>
  <MiniSharePreview v-if="preview"/>
  <ClientPage v-else ref="clientPage"/>
</template>
