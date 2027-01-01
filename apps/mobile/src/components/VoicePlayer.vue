<script setup lang="ts">
import {computed,onUnmounted,watch} from 'vue';
import {playing,stopVoice,toggleVoice,voiceLoading,voiceSeconds} from '../services/voice';
import {durationSeconds,playedBars,voiceBars} from '../../../../shared/voice';
import {useButtonKeys} from '../services/button-keys';

defineOptions({options:{styleIsolation:'apply-shared'}});
const props=defineProps<{compact?:boolean;url?:string;duration?:number;pcm?:string}>();
const key='voice-'+Math.random().toString(36).slice(2);
const active=computed(()=>playing.value===key);
const bars=computed(()=>props.compact?voiceBars.slice(0,9):voiceBars);
const length=computed(()=>durationSeconds(props.duration));
const played=computed(()=>active.value?playedBars(voiceSeconds.value,props.duration,bars.value.length):0);
function stop(){if(active.value)stopVoice();}
watch([()=>props.url,()=>props.pcm],stop);
onUnmounted(stop);
useButtonKeys('.intro-voice');
</script>
<template>
  <button v-if="url||pcm" class="intro-voice" role="button" tabindex="0" hover-class="club-pressed"
    hover-stop-propagation :hover-stay-time="70"
    :class="{compact,'is-playing':active,'is-loading':active&&voiceLoading}"
    :aria-label="active?'停止播放':'播放语音简介，'+length+'秒'" :aria-pressed="active"
    @tap.stop="toggleVoice(key,url||'',pcm)">
    <view class="voice-icon" aria-hidden="true"/>
    <view class="voice-track" aria-hidden="true">
      <view v-for="(h,i) in bars" :key="i" class="voice-bar" :class="{lit:i<played}" :style="{height:h+'px'}"/>
    </view>
    <text>{{compact?length+'″':'0:'+String(length).padStart(2,'0')}}</text>
  </button>
</template>
<style lang="scss" scoped>
@use "../../../../shared/voice";

button.intro-voice {
  min-height: 44px;
  color: var(--club-primary);
  background: var(--club-tint);
  border: 0;
  border-radius: 22px;
  font-variant-numeric: tabular-nums;
}
button.intro-voice.is-playing {
  color: #fff;
  background: var(--club-primary);
}
.intro-voice .voice-bar { background: currentColor; opacity: .48; }
.intro-voice .voice-bar.lit { opacity: 1; }
</style>
