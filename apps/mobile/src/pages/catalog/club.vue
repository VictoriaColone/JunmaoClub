<script setup lang="ts">
import {computed,ref,watch} from 'vue';
import {onHide,onLoad,onResize,onShow,onUnload} from '@dcloudio/uni-app';
import {type ClubBanner,type Game,type Product} from '@stellar/core';
import UniIcons from '@club-ui/uni-icons/uni-icons.vue';
import HomeDirectory from '../../components/HomeDirectory.vue';
import ClubCatalog from '../../components/ClubCatalog.vue';
import GameIcon from '../../components/GameIcon.vue';
import { registerGames } from '../../services/game-icons';
import ReservationNotice from '../../components/ReservationNotice.vue';
import junmaoIcon from '../../static/junmao.png';
import {accountHeaderStyle,accountPageStyle,getPlatformLayout} from '../../services/platform';
import {catalogKey,loadBannerImage,memberLink} from '../../services/club-page';
import {isIosMini,reservationOnly} from '../../services/order-platform';
import {backToParent} from '../../services/navigation';
import {useButtonKeys} from '../../services/button-keys';
import {useRecruitmentEntry} from '../../services/recruitment-entry';
import {stopVoice} from '../../services/voice';
import {copyText} from '../../services/display';
import {provideCatalogClubs} from '../../services/use-catalog-clubs';
import {accountServiceAvailable,api,useIdentity} from '../../store';

useButtonKeys('.club-profile .club-control');
const identity=useIdentity(),recruitment=useRecruitmentEntry();
const layout=ref(getPlatformLayout()),id=ref('');
const pageStyle=computed(()=>{
  const metrics=layout.value;
  if(!metrics)return {};
  const navHeight=parseFloat(accountHeaderStyle(metrics).height!);
  return {...accountPageStyle(metrics),'--catalog-usable-height':(metrics.windowHeight-navHeight-metrics.safeBottom-26)+'px'};
});
const directory=provideCatalogClubs();
const {clubs,followed,saving,directoryFailed,status,follow}=directory;
const club=computed(()=>clubs.value?.find(c=>c.id===id.value));
const lockedIds=computed(()=>[id.value]);
const saved=computed(()=>followed.value.includes(id.value));
const initials=computed(()=>Array.from(club.value?.name||'').slice(0,2).join(''));
const views=[{id:'services',name:'服务'},{id:'members',name:'大神'}] as const;
const genders=[{id:'all',name:'全部性别'},{id:'male',name:'男'},{id:'female',name:'女'}] as const;
const tab=ref<'members'|'services'>('services');
const gender=ref<'all'|'male'|'female'>('all');
const game=ref('all'),games=ref<Game[]>([]);
const members=ref<InstanceType<typeof HomeDirectory>>(),catalog=ref<InstanceType<typeof ClubCatalog>>();
const loading=ref(true),error=ref(''),pulling=ref(false),hidden=ref(isIosMini()),visible=ref(false);
type Slide=ClubBanner & {src:string;failed:boolean};
const slides=ref<Slide[]>([]),position=ref(0),paused=ref(false),bannerError=ref(false);
const invalid=computed(()=>!id.value||!club.value&&!!clubs.value);
let revision=0,first=true;
onLoad(query=>{
  id.value=catalogKey(query?.id);
  // #ifdef H5
  paused.value=window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  // #endif
});
watch([tab,game,gender],()=>stopVoice());
async function loadCover(item:Slide){
  item.failed=false;
  item.src='';
  try{item.src=await loadBannerImage(import.meta.env.VITE_API_BASE_URL||'/api',id.value,item.id,'cover');}
  catch{item.failed=true;}
}
function showBanners(rows:ClubBanner[]|null){
  bannerError.value=rows===null;
  if(!rows)return;
  // Published IDs change on replacement. Reuse ready images when returning from a detail page.
  const previous=new Map(slides.value.map(item=>[item.id,item]));
  slides.value=rows.map(row=>previous.get(row.id)??{...row,src:'',failed:false});
  if(position.value>=slides.value.length)position.value=0;
  for(const item of slides.value)if(!item.src||item.failed)void loadCover(item);
}
async function load(refresh=false){
  if(!id.value){loading.value=false;return;}
  const ticket=++revision;
  error.value='';
  try{
    if(accountServiceAvailable&&!identity.session)await identity.restore();
    if(ticket!==revision)return;
    const [list,settings,promos]=await Promise.all([
      api.games(),isIosMini()?api.settings():null,
      api.clubBanners(id.value).catch(()=>null),
      refresh?directory.refreshClubs():null
    ]);
    if(ticket!==revision)return;
    games.value=list;
    if(game.value!=='all'&&!list.some(g=>g.id===game.value))game.value='all';
    registerGames(list);
    hidden.value=reservationOnly(settings);
    showBanners(promos);
    if(refresh&&club.value){
      if(tab.value==='members')await (pulling.value?members.value?.refreshMembers():members.value?.refreshFirst());
      else await catalog.value?.refresh();
    }
  }catch(cause){
    if(ticket===revision)error.value=cause instanceof Error?cause.message:'无法加载俱乐部';
  }finally{
    if(ticket===revision){loading.value=false;pulling.value=false;}
  }
}
onShow(()=>{visible.value=true;void load(!first);first=false;});
function hide(){visible.value=false;revision++;pulling.value=false;stopVoice();}
onHide(hide);onUnload(hide);
onResize(()=>layout.value=getPlatformLayout());
function refresh(){if(pulling.value)return;pulling.value=true;void load(true);}
function more(){if(tab.value==='members')members.value?.loadMore();else void catalog.value?.loadMore();}
function openSlide(b:Slide){
  if(b.failed){void loadCover(b);return;}
  if(!b.src)return;
  if(b.kind==='activity')uni.navigateTo({url:'/pages/catalog/activity?club='+id.value+'&id='+b.id});
  else if(b.playerId)uni.navigateTo({url:memberLink(b.playerId,id.value)});
}
function step(event:KeyboardEvent){
  if(slides.value.length<=1||!['ArrowLeft','ArrowRight'].includes(event.key))return;
  event.preventDefault();
  const delta=event.key==='ArrowLeft'?-1:1;
  paused.value=true;
  position.value=(position.value+delta+slides.value.length)%slides.value.length;
}
async function book(product:Product){
  if(hidden.value||!product.active||(product.clubId||'official')!==id.value)return;
  try{await recruitment.enter(product.id);}
  catch(cause){uni.showToast({title:cause instanceof Error?cause.message:'暂时无法招募',icon:'none'});}
}
</script>

<template>
  <view class="account-subpage club-profile" :style="pageStyle">
    <view class="account-subpage-nav" :style="accountHeaderStyle(layout)">
      <button class="account-subpage-back club-control" hover-class="club-pressed" role="button" tabindex="0" aria-label="返回上一页" @tap="backToParent()">
        <UniIcons type="arrow-left" :size="22" color="currentColor"/>
      </button>
      <view class="account-subpage-title">俱乐部主页</view>
    </view>
    <scroll-view class="account-subpage-scroll" scroll-y :show-scrollbar="false" :lower-threshold="275"
      refresher-enabled :refresher-triggered="pulling" refresher-background="#f1f5f4" refresher-default-style="black"
      @refresherrefresh="refresh" @scrolltolower="more">
      <view v-if="error||directoryFailed||invalid" class="club-state" role="alert">
        {{error||(directoryFailed?'加载俱乐部失败':'俱乐部不存在或暂停营业')}}
        <button v-if="id" class="club-control" role="button" tabindex="0" hover-class="club-pressed" @tap="load(true)">重新加载</button>
      </view>
      <view v-else-if="loading||!club" class="club-state" role="status">正在加载俱乐部…</view>
      <view v-else class="account-subpage-body club-content">
        <view v-if="slides.length" class="promos" @keydown="step">
          <swiper class="carousel" :current="position" :autoplay="visible&&slides.length>1&&!paused"
            :interval="5200" :duration="300" :circular="slides.length>1" @change="position=$event.detail.current">
            <swiper-item v-for="(item,i) in slides" :key="item.id">
              <button class="club-control slide" hover-class="club-card-pressed" role="button" :tabindex="position===i?0:-1"
                :aria-label="item.failed?'重试加载图片':item.kind==='activity'?'查看活动详情':'查看成员资料'" @tap="openSlide(item)">
                <text v-if="item.failed" class="banner-retry">图片加载失败，点击重试</text>
                <image v-else-if="item.src" class="poster" :src="item.src" mode="aspectFill" @error="item.failed=true"/>
              </button>
            </swiper-item>
          </swiper>
          <view v-if="slides.length>1" class="slide-dots" aria-hidden="true">
            <view v-for="(item,i) in slides" :key="item.id" class="dot" :class="{current:position===i}"/>
          </view>
        </view>
        <button v-else-if="bannerError" class="club-control banner-retry" hover-class="club-pressed"
          role="button" tabindex="0" @tap="refresh">轮播加载失败，点击重试</button>
        <view class="club-header">
          <view class="emblem" aria-hidden="true">
            <image v-if="club.id==='official'" class="poster" :src="junmaoIcon" mode="aspectFill"/>
            <text v-else>{{initials}}</text>
          </view>
          <view class="club-copy">
            <view class="club-name" @longpress.stop="copyText(club.name)">{{club.name}}</view>
            <view class="club-no" @longpress.stop="copyText(club.clubNo)"><text v-if="club.id==='official'" class="official">官方</text>ID {{club.clubNo}}</view>
          </view>
          <button class="club-control favorite" :aria-label="saved?'取消收藏俱乐部':'收藏俱乐部'" :aria-disabled="!!saving||status==='loading'" role="button" tabindex="0"
            :aria-pressed="saved" hover-class="club-pressed" @tap="!saving&&status!=='loading'&&follow(club.id)">
            <view class="favorite-mark" :class="{'is-saved':saved}" aria-hidden="true"/>
          </button>
        </view>
        <view class="club-facts">
          <text>大神 <text class="number">{{club.memberCount??0}}</text></text>
          <view class="divider"/>
          <text>收藏 <text class="number">{{club.favoriteCount??0}}</text></text>
        </view>
        <view :class="{'member-browser':tab==='members'}">
          <view class="club-filters" :class="{'member-filters':tab==='members'}">
            <view class="club-switch" role="group" aria-label="俱乐部内容">
              <button v-for="view in views" :key="view.id" class="club-control tab" :class="{current:tab===view.id}"
                role="button" tabindex="0" :aria-pressed="tab===view.id" hover-class="club-pressed" @tap="tab=view.id">{{view.name}}</button>
              <view v-if="tab==='members'" class="gender" role="group" aria-label="按性别筛选">
                <button v-for="option in genders" :key="option.id" class="club-control gender-choice" role="button" tabindex="0"
                  :class="[{chosen:gender===option.id},'filter-'+option.id]" :aria-label="option.name" :aria-pressed="gender===option.id"
                  hover-class="club-pressed" @tap="gender=option.id">
                  <view class="gender-icon" :class="option.id" aria-hidden="true"/>
                </button>
              </view>
            </view>
            <scroll-view v-if="tab==='members'||!hidden" class="game-strip" scroll-x :show-scrollbar="false">
              <view class="game-row" role="group" aria-label="选择游戏">
                <button class="club-control game" :class="{active:game==='all'}" hover-class="club-pressed" role="button" tabindex="0"
                  :aria-pressed="game==='all'" @tap="game='all'">
                  <view class="game-art"><view class="game-all" aria-hidden="true"><view/><view/><view/><view/></view></view>
                  <text>全部游戏</text>
                </button>
                <button v-for="g in games" :key="g.id" class="club-control game" :class="{active:game===g.id}" hover-class="club-pressed" role="button"
                  tabindex="0" :aria-pressed="game===g.id" @tap="game=g.id">
                  <view class="game-art"><GameIcon :game-id="g.id" :icon-url="g.iconUrl" :size="32"/></view>
                  <text>{{g.name}}</text>
                </button>
              </view>
            </scroll-view>
          </view>
          <HomeDirectory v-if="tab==='members'" ref="members" tab="members" :club-id="club.id" :games="games" :reservation-only="hidden"
            :gender="gender==='all'?undefined:gender" :game-id="game==='all'?undefined:game"/>
          <ReservationNotice v-else-if="hidden"/>
          <ClubCatalog v-else ref="catalog" feed="club" :club-ids="lockedIds" :games="games" :game-id="game"
            search="" @reset="game='all'" @book="book"/>
        </view>
      </view>
    </scroll-view>
  </view>
</template>

<style scoped lang="scss">
@use "../../styles/account-layout";
@use "../../styles/materials";
@use "../../styles/favorite-mark";
.club-profile {
  --catalog-usable-height:calc(100vh - 86px - env(safe-area-inset-top,0px) - env(safe-area-inset-bottom,0px));
  --catalog-usable-height:calc(100dvh - 86px - env(safe-area-inset-top,0px) - env(safe-area-inset-bottom,0px));
}
.club-content {padding-top:14px;}
.member-browser {min-height:var(--catalog-usable-height);}
.club-control {display:flex;align-items:center;justify-content:center;gap:5px;margin:0;padding:0;min-height:44px;min-width:44px;color:var(--club-text);background:transparent;border:0;font-size:14px;line-height:1.3;}
.club-control.account-subpage-back {@include materials.round-control;}
.club-control:focus-visible {outline:2px solid var(--club-primary);outline-offset:-2px;}
.club-state {padding:66px 20px;color:var(--club-secondary);text-align:center;font-size:14px;}
.club-state .club-control {margin:8px auto;color:var(--club-primary);}
.promos {position:relative;overflow:hidden;margin-bottom:18px;border-radius:var(--club-radius);background:var(--club-surface);}
.carousel {width:100%;height:clamp(72px,22.8vw,112px);}
.slide,.poster {display:block;width:100%;height:100%;border-radius:0;}
.banner-retry {color:var(--club-secondary);font-size:13px;}
.slide-dots {position:absolute;left:0;right:0;bottom:7px;display:flex;align-items:center;justify-content:center;gap:5px;pointer-events:none;}
.dot {width:5px;height:5px;border-radius:50%;background:white;opacity:.5;transform:scale(.8);box-shadow:0 1px 3px rgba(0,0,0,.5);transition:opacity 180ms ease,transform 180ms ease;}
.dot.current {opacity:1;transform:scale(1);}
@media(prefers-reduced-motion:reduce){.dot{transition:none;}}
.club-header,.club-switch,.club-no,.club-facts,.gender,.game-row {display:flex;align-items:center;}
.club-header {gap:12px;padding-top:4px;}
.emblem {display:flex;align-items:center;justify-content:center;flex:0 0 62px;height:62px;border-radius:19px;background:var(--club-tint);overflow:hidden;color:var(--club-primary);font-size:21px;font-weight:700;}
.club-copy {min-width:0;flex:1;}
.club-name {font-size:22px;font-weight:700;line-height:1.35;overflow-wrap:anywhere;}
.club-no {margin-top:6px;gap:8px;font-size:12px;color:var(--club-secondary);letter-spacing:.3px;}
.official {padding:1px 6px;font-size:11px;color:var(--club-primary);background:var(--club-tint);border-radius:5px;}
.favorite {flex:none;width:44px;height:44px;border-radius:50%;background:var(--club-surface);box-shadow:var(--club-elevation);}
.favorite .favorite-mark {width:21px;height:21px;}
.club-facts {padding:15px 0 16px;gap:16px;color:var(--club-secondary);font-size:13px;}
.number {margin-left:4px;color:var(--club-text);font-size:16px;font-weight:650;}
.divider {width:1px;height:12px;background:var(--club-border);}
.club-filters {padding-bottom:15px;}
.member-filters {
  position:sticky;top:0;z-index:5;background:var(--club-bg);
  margin-inline:calc(-1 * var(--club-gutter));padding-inline:var(--club-gutter);
}
.club-switch {gap:4px;border-top:1px solid var(--club-border);padding:14px 0 4px;flex-wrap:wrap;}
.tab {padding:0 12px;font-size:15px;color:var(--club-secondary);font-weight:600;border-radius:var(--club-pill);}
.tab.current {@include materials.selected;}
.gender {margin-left:auto;gap:1px;}
.gender-choice {position:relative;width:44px;height:44px;}
.gender-choice.chosen::before {content:'';position:absolute;width:32px;height:32px;border-radius:var(--club-pill);background:var(--club-tint);}
.gender-icon {width:20px;height:20px;background:center / contain no-repeat;position:relative;}
@mixin filter-icon($color,$path) {
  background-image:url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' fill='none' stroke='%23#{$color}' stroke-width='1.85' stroke-linecap='round' stroke-linejoin='round'%3E#{$path}%3C/svg%3E");
}
$group:"%3Ccircle cx='9' cy='8' r='3.5'/%3E%3Cpath d='M2.5 19.5a6.5 5.3 0 0 1 13 0M15 4.8a3.5 3.5 0 0 1 0 6.5M17.6 14.8q4 1 4 4.7'/%3E";
.gender-icon.all {@include filter-icon("465c56",$group);}
.chosen .gender-icon.all {@include filter-icon("00675d",$group);}
.gender-icon.male {@include filter-icon("245664","%3Ccircle cx='9.6' cy='14.4' r='6.4'/%3E%3Cpath d='M14.2 9.8 21 3m-6 0h6v6'/%3E");}
.gender-icon.female {@include filter-icon("a32149","%3Ccircle cx='12' cy='8.6' r='6.1'/%3E%3Cpath d='M12 15v7M8.4 18.6h7.2'/%3E");}
.gender-choice.chosen.filter-male::before {background:#83bcff21;}
.gender-choice.chosen.filter-female::before {background:#ff96af21;}
.game-strip {display:block;width:100%;margin-top:12px;}
.game-row {display:inline-flex;min-width:100%;gap:8px;white-space:nowrap;}
.game {flex:1 0 auto;flex-direction:column;min-width:clamp(65px,19vw,90px);padding:3px;gap:6px;font-size:13px;color:var(--club-secondary);}
.game.active {color:var(--club-primary);font-weight:650;}
.game-art {display:flex;align-items:center;justify-content:center;width:46px;height:46px;border-radius:15px;background:var(--club-surface);}
.active .game-art {box-shadow:inset 0 0 0 2px currentColor;}
.game-all {display:grid;grid-template-columns:9px 9px;gap:3px;}
.game-all > view {height:9px;border:1.5px solid currentColor;border-radius:3px;}
.game-all > view:last-child {background:currentColor;}
</style>
