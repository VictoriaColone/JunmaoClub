<script setup lang="ts">
import {computed,ref,watch} from 'vue';
import {api,useIdentity} from '../store';
import {useSocialLogin} from '../services/club-page';
import {withUserSession} from '../services/user-action';

defineOptions({options:{styleIsolation:'apply-shared'}});
const props=defineProps<{profileId:string;name:string;following?:boolean;compact?:boolean;fan?:boolean;disabled?:boolean}>();
const emit=defineEmits<{change:[value:boolean];saving:[value:boolean]}>();
const identity=useIdentity(),busy=ref(false),login=useSocialLogin();
const label=computed(()=>props.following?(props.fan?'互相关注':'已关注'):(props.fan?'回关':'关注'));
// Update any already-mounted card for the same person when returning from their profile.
watch(()=>identity.followChange,change=>{
  if(change?.id===props.profileId)emit('change',change.following);
});
async function toggle(){
  if(busy.value||props.disabled)return;
  const id=props.profileId,next=!props.following;
  busy.value=true;emit('saving',true);
  try{
    await withUserSession(identity,login,async user=>{
      if(id!==props.profileId)return;
      const result=await api.followUser(user,id,next);
      if(result.userId===user&&identity.session?.userId===user)identity.followChange={id,following:next};
    });
  }catch(error){
    uni.showToast({title:error instanceof Error?error.message:'关注状态更新失败',icon:'none'});
  }finally{busy.value=false;emit('saving',false);}
}
</script>

<template>
  <button class="follow-person discover-action network-action" :class="{following,compact,busy}" role="button" tabindex="0"
    :aria-label="(following?'取消关注':label)+name" :aria-pressed="!!following" :aria-disabled="busy||disabled"
    hover-class="club-pressed" hover-stop-propagation @tap.stop="toggle">
    <view class="person-icon" aria-hidden="true"/><text>{{label}}</text>
  </button>
</template>

<style scoped lang="scss">
@use "../styles/press-feedback";
.follow-person {
  display:flex;align-items:center;justify-content:center;gap:5px;min-width:44px;min-height:44px;
  flex:none;margin:0;padding:0 2px;border:0;background:transparent;color:var(--club-primary);
  font-size:14px;line-height:1.2;font-weight:550;white-space:nowrap;cursor:pointer;
  transition:color .18s ease,opacity .18s ease;
}
.follow-person:focus-visible {outline:2px solid var(--club-primary);outline-offset:-2px;border-radius:9px;}
.follow-person.compact {font-size:12px;gap:3px;padding:0;}
.follow-person.following {color:var(--club-secondary);}
.person-icon {
  display:block;width:19px;height:19px;flex:none;pointer-events:none;
  background:center / contain no-repeat;
  background-image:url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' fill='none' stroke='%23d9fd88' stroke-width='1.75' stroke-linejoin='round' stroke-linecap='round'%3E%3Ccircle cx='9' cy='7.5' r='3.8'/%3E%3Cpath d='M2.5 20a6.5 5.5 0 0 1 13 0M19 8.5v7M15.5 12h7'/%3E%3C/svg%3E");
}
.compact .person-icon {width:16px;height:16px;}
.following .person-icon {
  background-image:url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' fill='none' stroke='%23aab1c1' stroke-width='1.75' stroke-linejoin='round' stroke-linecap='round'%3E%3Ccircle cx='9' cy='7.5' r='3.8'/%3E%3Cpath d='M2.5 20a6.5 5.5 0 0 1 13 0M15.5 11.5l2.5 2.5 4.5-5'/%3E%3C/svg%3E");
}
.busy {opacity:.65;}
@media(prefers-reduced-motion:reduce){.follow-person{transition:none;}}
</style>
