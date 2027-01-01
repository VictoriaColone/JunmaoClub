<script setup lang="ts">
import {shallowRef} from 'vue';
import {onLoad,onShareAppMessage,onUnload} from '@dcloudio/uni-app';
import ClientPage from '../../components/ClientPage.vue';
import {useClientPage} from '../../services/client-page';
import {isRecruitmentFlow,readClubFlow,type ClubFlow} from '../../services/club-flow';
import {api} from '../../store';
import {isIosMini,orderCheckFailed,orderNeedsSupport,showOrderSupport} from '../../services/order-platform';
import {backToParent} from '../../services/navigation';

const flow=shallowRef<ClubFlow|null>(null);
const {clientPage,sharePage}=useClientPage();
let disposed=false;
onUnload(()=>{disposed=true;});
onLoad(async options=>{
  const target=readClubFlow(options);
  if(isRecruitmentFlow(target)&&isIosMini()){
    try{
      if(await orderNeedsSupport(()=>api.settings())){
        if(!disposed)await showOrderSupport();
        if(!disposed)backToParent();
        return;
      }
    }catch{
      if(!disposed){
        uni.showToast({title:orderCheckFailed,icon:'none'});
        backToParent();
      }
      return;
    }
    if(disposed)return;
  }
  flow.value=target;
  if(!flow.value)uni.reLaunch({url:'/pages/index/index'});
});
onShareAppMessage(()=>{
  const card=sharePage();
  const path=clientPage.value?.sharePath;
  return path?{...card,path}:card;
});
</script>

<template>
  <ClientPage v-if="flow" ref="clientPage" :flow="flow"/>
  <view v-else class="account-subpage-feedback" role="status">正在加载…</view>
</template>
