<script setup lang="ts">
import {shallowRef} from 'vue';
import {onLoad,onShareAppMessage} from '@dcloudio/uni-app';
import ClientPage from '../../components/ClientPage.vue';
import {useClientPage} from '../../services/client-page';
import {isRecruitmentFlow,readClubFlow,type ClubFlow} from '../../services/club-flow';
import {orderNeedsSupport,showOrderSupport} from '../../services/order-platform';
import {backToParent} from '../../services/navigation';

const flow=shallowRef<ClubFlow|null>(null);
const {clientPage,sharePage}=useClientPage();
onLoad(options=>{
  const target=readClubFlow(options);
  if(isRecruitmentFlow(target)&&orderNeedsSupport()){
    void showOrderSupport().then(()=>backToParent(),()=>backToParent());
    return;
  }
  flow.value=target;
  if(!flow.value)uni.reLaunch({url:'/pages/index/index'});
});
onShareAppMessage(sharePage);
</script>

<template><ClientPage v-if="flow" ref="clientPage" :flow="flow"/></template>
