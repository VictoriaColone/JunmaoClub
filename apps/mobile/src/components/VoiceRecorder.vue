<script setup lang="ts">
import {onUnmounted,ref} from 'vue';
import {recordVoice,stopVoice,type Recorder} from '../services/voice';
import VoicePlayer from './VoicePlayer.vue';
import UniIcons from '@club-ui/uni-icons/uni-icons.vue';
import {useButtonKeys} from '../services/button-keys';
useButtonKeys('.voice-actions uni-button[role="button"]');
defineOptions({options:{styleIsolation:'apply-shared'}});
const props=defineProps<{url?:string;duration?:number;disabled:boolean}>();
const emit=defineEmits<{change:[pcm:string];recording:[busy:boolean]}>();
const draft=ref<string|null>(null),durationMs=ref(0),elapsed=ref(0);
const active=ref(false),asking=ref(false);
let recording:Recorder|undefined,tick:ReturnType<typeof setInterval>|undefined,revision=0;
function reset(){
  clearInterval(tick);
  recording=undefined;
  asking.value=active.value=false;
  emit('recording',false);
}
function cancel(){
  revision++;
  recording?.cancel();
  reset();
  stopVoice();
}
function setClip(value:string){draft.value=value;emit('change',value);}
async function record(){
  if(asking.value||props.disabled)return;
  if(active.value){recording?.stop();return;}
  const current=++revision;
  asking.value=true;
  emit('recording',true);
  function failed(message:string){
    if(revision!==current)return;
    reset();
    uni.showToast({title:message,icon:'none'});
  }
  try{
    const session=await recordVoice(pcm=>{
      if(revision!==current)return;
      if(pcm.byteLength<3200){failed('录音太短，请重试');return;}
      durationMs.value=Math.ceil(pcm.byteLength/32);
      setClip(uni.arrayBufferToBase64(pcm));
      reset();
    },failed);
    if(revision!==current||!asking.value){session.cancel();return;}
    recording=session;
    active.value=true;
    asking.value=false;
    elapsed.value=0;
    tick=setInterval(()=>{elapsed.value=Math.min(15,elapsed.value+1);},1000);
  }catch(e){failed(e instanceof Error?e.message:'无法录音，请检查麦克风权限');}
}
defineExpose({cancel});
onUnmounted(cancel);
</script>
<template>
  <view class="voice-editor">
    <view class="voice-head">语音简介<text>最多 15 秒</text></view>
    <view v-if="active" class="voice-meter">
      <view class="voice-time">录音中 · {{elapsed}} 秒</view>
      <view class="voice-rail"><view :style="{width:(elapsed/15*100)+'%'}"/></view>
    </view>
    <VoicePlayer v-else-if="!asking&&(draft??url)" :url="draft===null?url:''" :duration="draft?durationMs:duration" :pcm="draft||undefined"/>
    <view class="voice-actions">
      <button class="voice-action" :class="{recording:active}" role="button" tabindex="0" hover-class="club-pressed" :disabled="disabled||asking" @tap="record">
        <view v-if="active" class="voice-stop"/>
        <uni-icons v-else type="mic-filled" :size="18" color="currentColor"/>
        {{asking?'准备中…':active?'结束录音':(draft??url)?'重新录制':'开始录音'}}
      </button>
      <button v-if="active" role="button" tabindex="0" class="voice-remove" hover-class="club-pressed" @tap="cancel">取消</button>
      <button v-else-if="draft??url" role="button" tabindex="0" class="voice-remove" hover-class="club-pressed" :disabled="disabled||asking" @tap="setClip('')">移除</button>
    </view>
    <text class="voice-note">保存后，用户可在成员列表和详情页听到这段语音。</text>
  </view>
</template>
<style scoped>
.voice-editor{padding-top:16px;border-top:1px solid var(--club-border)}
.voice-head,.voice-actions,.voice-meter{display:flex;align-items:center;gap:10px}
.voice-head{font-weight:600;justify-content:space-between;margin-bottom:12px}
.voice-head text,.voice-note{font-size:12px;font-weight:400;line-height:1.6;color:var(--club-secondary)}
.voice-actions{margin:10px 0}
.voice-actions button{display:flex;align-items:center;justify-content:center;gap:6px;min-height:44px;min-width:54px;padding:0 12px;margin:0;border-radius:var(--club-pill);font-size:14px;line-height:1.3}
.voice-actions .voice-action{flex:1;background:var(--club-tint);color:var(--club-primary);font-weight:600}
.voice-actions .voice-remove{color:var(--club-secondary);background:transparent;border:1px solid var(--club-border)}
.voice-actions button::after{border:0}
.voice-meter{min-height:52px;font-size:13px;color:var(--club-danger);font-variant-numeric:tabular-nums}
.voice-rail{height:5px;border-radius:5px;overflow:hidden;flex:1;background:var(--club-border)}
.voice-rail view{height:100%;background:var(--club-danger)}
.voice-actions .recording{background:var(--club-danger-bg);color:var(--club-danger)}
.voice-stop{width:10px;height:10px;background:currentColor;border-radius:2px}
</style>
