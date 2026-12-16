<script setup lang="ts">
import {shallowRef} from 'vue';
import {onLoad,onShareAppMessage,onUnload} from '@dcloudio/uni-app';
import ClientPage from '../../components/ClientPage.vue';
import {useClientPage} from '../../services/client-page';
import {isRecruitmentFlow,readClubFlow,type ClubFlow} from '../../services/club-flow';
import {api} from '../../store';
import {isIosMini,orderNeedsSupport,showOrderSupport} from '../../services/order-platform';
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
        uni.showToast({title:'暂时无法读取下单设置，请重试',icon:'none'});
        backToParent();
      }
      return;
    }
    if(disposed)return;
  }
  flow.value=target;
  if(!flow.value)uni.reLaunch({url:'/pages/index/index'});
});
onShareAppMessage(sharePage);
</script>

<template>
  <ClientPage v-if="flow" ref="clientPage" :flow="flow"/>
  <view v-else class="account-subpage-feedback" role="status">正在确认下单状态…</view>
</template>
