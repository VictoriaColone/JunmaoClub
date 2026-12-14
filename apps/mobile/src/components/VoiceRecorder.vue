<script setup lang="ts">
import {onUnmounted,ref} from 'vue';
import {recordVoice,stopVoice,type Recorder} from '../services/voice';
import VoicePlayer from './VoicePlayer.vue';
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
    <view class="voice-actions">
      <VoicePlayer v-if="!active&&!asking" :url="draft===null?url:''" :duration="draft?durationMs:duration" :pcm="draft||undefined"/>
      <button class="voice-action" hover-class="club-pressed" :disabled="disabled||asking" @tap="record">{{asking?'准备中…':active?'结束录音 '+elapsed+'s':(draft??url)?'重新录制':'开始录音'}}</button>
      <button v-if="active" class="voice-remove" @tap="cancel">取消</button>
      <button v-else-if="draft??url" class="voice-remove" :disabled="disabled||asking" @tap="setClip('')">移除</button>
    </view>
    <text class="voice-note">保存后，用户可在成员列表和详情页听到这段语音。</text>
  </view>
</template>
<style scoped>
.voice-editor{padding-top:12px;border-top:1px solid var(--club-border)}
.voice-head,.voice-actions{display:flex;align-items:center;gap:10px;flex-wrap:wrap}
.voice-head{font-weight:600;justify-content:space-between}
.voice-head text,.voice-note{font-size:12px;font-weight:400;line-height:1.6;color:var(--club-secondary)}
.voice-actions{margin:10px 0}
.voice-actions button{display:inline-flex;align-items:center;justify-content:center;min-height:44px;min-width:44px;padding:0 12px;margin:0;border-radius:10px;font-size:14px;line-height:1.3}
.voice-actions .voice-action{background:var(--club-purple-bg,#262538);color:var(--club-purple,#c3b6ff);font-weight:600}
.voice-actions .voice-remove{padding:0 6px;color:var(--club-secondary,#aeb3c3)}
.voice-actions button::after{border:0}
</style>
