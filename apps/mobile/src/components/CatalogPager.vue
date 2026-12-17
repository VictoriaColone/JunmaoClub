<script setup lang="ts">
import {computed,nextTick,reactive,ref,watch} from 'vue';
import type {Game,Product} from '@stellar/core';
import ClubCatalog from './ClubCatalog.vue';
import HomeDirectory from './HomeDirectory.vue';
import {emptyFilters,homeIndex,homeTabs,isProductFeed,type CatalogFeed,type CatalogFilters,type HomeTab} from '../services/home-catalog';
import {provideCatalogClubs} from '../services/use-catalog-clubs';

defineOptions({options:{styleIsolation:'apply-shared'}});
const props=defineProps<{
  feed:HomeTab;
  filters:Record<CatalogFeed,CatalogFilters>;
  games:Game[];
  guest:boolean;
  reservationOnly:boolean;
  refreshable:boolean;
  refreshing:boolean;
  error:string;
  icpBeian?:string;
}>();
const emit=defineEmits<{
  feed:[value:HomeTab];
  filters:[value:Record<CatalogFeed,CatalogFilters>];
  book:[value:Product];
  account:[];
  refresh:[];
  retry:[];
}>();
const {clubs,refreshClubs}=provideCatalogClubs(()=>emit('account'));
const index=computed(()=>homeIndex(props.feed));
const catalogs=ref<InstanceType<typeof ClubCatalog>[]>([]);
const directories=ref<InstanceType<typeof HomeDirectory>[]>([]);

// H5's scroll-view measures vertical jitter even during a horizontal swipe.
// Let it reset on touchend, but do not show or trigger the refresher during a slide.
const sliding=ref(false);
const pullThreshold=computed(()=>{
  // #ifdef H5
  if(sliding.value)return window.innerHeight+1;
  // #endif
  return 45;
});

// Keep visited panels mounted, and prepare the neighboring pages before a drag.
const ready=reactive<Partial<Record<HomeTab,boolean>>>({});
watch(index,(current,previous)=>{
  const from=Math.min(previous??current,current)-1,to=Math.max(previous??current,current)+1;
  homeTabs.forEach(({id},i)=>{if(i>=from&&i<=to)ready[id]=true;});
},{immediate:true});

function changed(event:{detail:{current:number;source?:string}}){
  const page=homeTabs[event.detail.current];
  // Ignore echoes of programmatic jumps, including a late event from a previous tap.
  if(page&&page.id!==props.feed&&event.detail.source==='touch')emit('feed',page.id);
}
function patch(tab:HomeTab,value:Partial<CatalogFilters>){
  if(isProductFeed(tab))emit('filters',{...props.filters,[tab]:{...props.filters[tab],...value}});
}
const positions:Partial<Record<HomeTab,number>>={};
const scrollTops=reactive<Partial<Record<HomeTab,number>>>({});
function track(tab:HomeTab,event:{detail:{scrollTop:number}}){positions[tab]=event.detail.scrollTop;}
async function scrollToTop(tab=props.feed){
  scrollTops[tab]=positions[tab]||0;
  await nextTick();
  scrollTops[tab]=0;
}
function browseClub(clubId:string){
  const offers=clubs.value?.find(club=>club.id===clubId)?.offers;
  const serviceType=offers?.length&&offers.every(item=>item.serviceType==='escort')?'escort':'hourly';
  patch('recommended',{...emptyFilters(),serviceType,clubIds:[clubId]});
  void scrollToTop('recommended');
  emit('feed','recommended');
}
function activePanel(){
  const panels=isProductFeed(props.feed)?catalogs.value:directories.value;
  return panels.find(panel=>panel.tab===props.feed);
}
function more(tab:HomeTab){
  if(props.feed===tab&&!props.refreshing)void activePanel()?.loadMore();
}
defineExpose({
  refreshClubs,scrollToTop,
  refresh:()=>activePanel()?.refresh(),
  refreshFirst:()=>activePanel()?.refreshFirst(),
});
</script>

<template>
  <swiper class="catalog-pager" :current="index" :duration="245" :circular="false" :indicator-dots="false"
    <!-- #ifdef H5 -->
    :class="{'is-sliding':sliding}" @transition="sliding=true" @animationfinish="sliding=false"
    <!-- #endif -->
    :disable-touch="refreshing" @change="changed">
    <swiper-item v-for="item in homeTabs" :key="item.id" :item-id="item.id" :aria-hidden="item.id!==feed">
      <scroll-view class="page-scroll club-scroll catalog-scroll" :class="{'is-current':feed===item.id}"
        scroll-y :scroll-top="scrollTops[item.id]||0" :show-scrollbar="false" :lower-threshold="310"
        :refresher-enabled="refreshable" :refresher-threshold="pullThreshold" :refresher-triggered="refreshing&&feed===item.id"
        refresher-background="#191d26" refresher-default-style="white"
        @scroll="track(item.id,$event)" @scrolltolower="more(item.id)"
        @refresherrefresh="feed===item.id&&emit('refresh')">
        <view v-if="error" class="error-box">{{error}}<button hover-class="club-pressed" @tap="emit('retry')">重新加载</button></view>
        <view v-if="ready[item.id]" class="club-page-content catalog-content" :inert="item.id!==feed?true:undefined">
          <ClubCatalog v-if="isProductFeed(item.id)" ref="catalogs" :feed="item.id" :guest="guest"
            :games="games" :reservation-only="reservationOnly" :icp-beian="icpBeian"
            :service-type="filters[item.id].serviceType" :game-id="filters[item.id].gameId"
            :search="filters[item.id].search" :club-ids="filters[item.id].clubIds"
            @clubs="patch(item.id,{clubIds:$event})" @game="patch(item.id,{gameId:$event})"
            @service="patch(item.id,{serviceType:$event})" @search="patch(item.id,{search:$event})"
            @reset="patch(item.id,{...emptyFilters(),serviceType:filters[item.id].serviceType})"
            @feed="emit('feed',$event)" @book="emit('book',$event)" @account="emit('account')"/>
          <HomeDirectory v-else ref="directories" :tab="item.id" :games="games" :reservation-only="reservationOnly" @club="browseClub"/>
        </view>
      </scroll-view>
    </swiper-item>
  </swiper>
</template>

<style scoped lang="scss">
/* #ifdef H5 */
.is-sliding :deep(.uni-scroll-view-refresher) {display:none;}
/* #endif */
.catalog-pager,.catalog-scroll.page-scroll {display:block;width:100%;height:100%;min-height:0;}
.catalog-scroll.page-scroll {flex:none;}
.catalog-content {padding:18px 18px 22px;}
</style>

<!-- #ifdef MP-WEIXIN -->
<style>
:host {display:block;height:100%;}
</style>
<!-- #endif -->
