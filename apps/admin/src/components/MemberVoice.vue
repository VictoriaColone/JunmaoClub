<script setup lang="ts">
import {computed,onBeforeUnmount,ref,watch} from 'vue';
import {ElMessage} from 'element-plus';
import {apiRequestUrl} from '@stellar/core';
import {durationSeconds,playedBars,playWebVoice,voiceBars} from '../../../../shared/voice';

const props=defineProps<{url:string;duration?:number|null}>();
const playing=ref(false),loading=ref(false),elapsed=ref(0);
const played=computed(()=>playedBars(elapsed.value,props.duration,voiceBars.length));
const length=computed(()=>durationSeconds(props.duration));
let close:(()=>void)|undefined;
function stop(){
  close?.();
  close=undefined;
  playing.value=loading.value=false;
  elapsed.value=0;
}
function fail(){
  stop();
  ElMessage.error('语音播放失败，请重试');
}
function toggle(){
  if(playing.value)return stop();
  if(!/^\/v1\/catalog\/escorts\/[A-Za-z0-9_-]+\/voice$/.test(props.url))return fail();
  playing.value=loading.value=true;
  try{
    const src=apiRequestUrl(import.meta.env.VITE_API_BASE_URL||'/api',props.url);
    close=playWebVoice(src,time=>{
      elapsed.value=time;
      loading.value=false;
    },stop,fail);
  }catch{fail();}
}
watch(()=>props.url,stop);
onBeforeUnmount(stop);
</script>
<template>
  <button type="button" class="intro-voice" :class="{'is-playing':playing,'is-loading':loading}"
    :aria-label="playing?'停止播放':'播放语音简介，'+length+'秒'" :aria-pressed="playing" @click="toggle">
    <span class="voice-icon" aria-hidden="true"/>
    <span class="voice-track" aria-hidden="true">
      <span v-for="(h,i) in voiceBars" :key="i" class="voice-bar" :class="{lit:i<played}" :style="{height:h+'px'}"/>
    </span>
    <span>0:{{String(length).padStart(2,'0')}}</span>
  </button>
</template>
<style scoped lang="scss">
@use "../../../../shared/voice";
.intro-voice { --voice-accent:var(--el-color-primary-dark-2); --voice-muted:#837a9b; }
</style>
