<script setup lang="ts">
import {computed,onUnmounted,watch} from 'vue';
import {playing,stopVoice,toggleVoice} from '../services/voice';
import UniIcons from '@club-ui/uni-icons/uni-icons.vue';
import {useButtonKeys} from '../services/button-keys';

const props=defineProps<{url?:string;duration?:number;pcm?:string}>();
const key='voice-'+Math.random().toString(36).slice(2);
const active=computed(()=>playing.value===key);
const length=computed(()=>Math.max(1,Math.ceil((props.duration||0)/1000)));
function stop(){if(active.value)stopVoice();}
watch(()=>[props.url,props.pcm],stop);
onUnmounted(stop);
useButtonKeys('.intro-voice');
</script>
<template>
  <button v-if="url||pcm" class="intro-voice" role="button" tabindex="0" hover-class="club-pressed"
    :aria-label="active?'停止播放':'播放语音简介，'+length+'秒'" :aria-pressed="active"
    @tap.stop="toggleVoice(key,url||'',pcm)">
    <uni-icons :type="active?'pause-filled':'sound-filled'" :size="18" color="currentColor"/>
    <text>{{active?'停止':length+' 秒'}}</text>
  </button>
</template>
<style scoped>
.intro-voice{display:inline-flex;align-items:center;justify-content:center;gap:7px;border-radius:22px;min-height:44px;min-width:84px;padding:0 12px;margin:0;background:var(--club-purple-bg,#262538);color:var(--club-purple,#c3b6ff);font-size:14px;font-weight:600;line-height:1.3;white-space:nowrap}
.intro-voice::after{border:0}
.intro-voice[aria-pressed=true]{background:#343e28;color:#dcfc93}
</style>
