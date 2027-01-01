<script setup lang="ts">
import {computed,onUnmounted,ref,watch} from 'vue';
import type {EscortProfile} from '@stellar/core';
import {previewPicture} from '../services/display';
import {memberMediaUrl,requestMemberMedia} from '../services/member-media';
import {useButtonKeys} from '../services/button-keys';

defineOptions({options:{styleIsolation:'apply-shared'}});
const props=defineProps<{profile:EscortProfile}>();
const initial=computed(()=>Array.from(props.profile.name.trim())[0]||'护');
const source=computed(()=>{
  const {avatarUrl,id}=props.profile;
  if(!avatarUrl)return '';
  if(/^data:image\/jpeg;base64,/i.test(avatarUrl))return avatarUrl;
  return memberMediaUrl(import.meta.env.VITE_API_BASE_URL||'/api',avatarUrl,'avatar',id);
});
const image=ref(''),failed=ref(false),loading=ref(false);
let revision=0;
onUnmounted(()=>{revision++;});
watch(source,url=>{
  revision++;
  image.value=url;
  failed.value=loading.value=false;
},{immediate:true});
async function recover(){
  const url=source.value;
  if(!url||loading.value)return;
  if(image.value.startsWith('data:')){failed.value=true;return;}
  const request=++revision;
  loading.value=true;
  try{
    const bytes=await requestMemberMedia(url,'avatar');
    if(request!==revision)return;
    image.value='data:image/jpeg;base64,'+uni.arrayBufferToBase64(bytes);
    failed.value=false;
  }catch{if(request===revision)failed.value=true;}
  finally{if(request===revision)loading.value=false;}
}
function open(){
  if(loading.value)return;
  if(failed.value){image.value=source.value;void recover();}
  else previewPicture(image.value);
}
useButtonKeys('.escort-avatar[role="button"]');
</script>

<template>
  <view v-if="image" class="escort-avatar" role="button" tabindex="0"
    hover-class="club-pressed" hover-stop-propagation :hover-stay-time="70"
    :aria-label="failed?'重新加载护航头像':'预览护航头像'" @tap.stop="open">
    <image v-if="!failed" :src="image" mode="aspectFill" lazy-load @error="recover"/>
    <text v-else>{{initial}}</text>
  </view>
  <view v-else class="escort-avatar"><text>{{initial}}</text></view>
</template>

<style scoped>
.escort-avatar { display:flex; flex:none; align-items:center; justify-content:center; width:var(--escort-avatar-size,48px); height:var(--escort-avatar-height,var(--escort-avatar-size,48px)); overflow:hidden; border-radius:var(--escort-avatar-radius,50%); background:var(--escort-avatar-bg,var(--club-wash)); color:var(--club-link); font-size:var(--escort-avatar-font,21px); font-weight:700; }
.escort-avatar image { display:block; width:100%; height:100%; }
.escort-avatar[role=button]{cursor:zoom-in}
.escort-avatar:focus-visible {outline:2px solid var(--club-primary);outline-offset:2px}
</style>
