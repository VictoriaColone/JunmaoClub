<script setup lang="ts">
import {computed,ref,watch} from 'vue';
import {onHide,onLoad,onResize,onShow,onUnload} from '@dcloudio/uni-app';
import {type ClubBanner,type Game,type Product,type ServiceType} from '@stellar/core';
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
const directory=provideCatalogClubs();
const {clubs,followed,saving,directoryFailed,status,follow}=directory;
const club=computed(()=>clubs.value?.find(c=>c.id===id.value));
const lockedIds=computed(()=>[id.value]);
const saved=computed(()=>followed.value.includes(id.value));
const initials=computed(()=>Array.from(club.value?.name||'').slice(0,2).join(''));
const views=[{id:'members',name:'达人'},{id:'services',name:'服务'}] as const;
const genders=[{id:'all',name:'全部性别'},{id:'male',name:'男'},{id:'female',name:'女'}] as const;
const tab=ref<'members'|'services'>('members');
const gender=ref<'all'|'male'|'female'>('all');
const game=ref('all'),games=ref<Game[]>([]),type=ref<ServiceType>('hourly');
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
function chooseService(){
  const options=club.value?.offers?.filter(item=>game.value==='all'||item.gameId===game.value);
  if(options?.length&&!options.some(o=>o.serviceType===type.value))type.value=options[0].serviceType;
}
watch([club,game],chooseService);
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
  <view class="account-subpage club-profile" :style="accountPageStyle(layout)">
    <view class="account-subpage-nav" :style="accountHeaderStyle(layout)">
      <button class="account-subpage-back club-control" hover-class="club-pressed" role="button" tabindex="0" aria-label="返回上一页" @tap="backToParent()">
        <UniIcons type="arrow-left" :size="22" color="currentColor"/>
      </button>
      <view class="account-subpage-title">俱乐部主页</view>
    </view>
    <scroll-view class="account-subpage-scroll" scroll-y :show-scrollbar="false" :lower-threshold="275"
      refresher-enabled :refresher-triggered="pulling" refresher-background="#191d26" refresher-default-style="white"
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
          <text>达人 <text class="number">{{club.memberCount??0}}</text></text>
          <view class="divider"/>
          <text>收藏 <text class="number">{{club.favoriteCount??0}}</text></text>
        </view>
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
              :aria-pressed="game==='all'" @tap="game='all'">全部游戏</button>
            <button v-for="g in games" :key="g.id" class="club-control game" :class="{active:game===g.id}" hover-class="club-pressed" role="button"
              tabindex="0" :aria-pressed="game===g.id" @tap="game=g.id"><GameIcon :game-id="g.id" :icon-url="g.iconUrl" :size="17"/>{{g.name}}</button>
          </view>
        </scroll-view>
        <HomeDirectory v-if="tab==='members'" ref="members" tab="members" :club-id="club.id" :games="games" :reservation-only="hidden"
          :gender="gender==='all'?undefined:gender" :game-id="game==='all'?undefined:game"/>
        <ReservationNotice v-else-if="hidden"/>
        <ClubCatalog v-else ref="catalog" feed="club" :club-ids="lockedIds" :games="games" :game-id="game" :service-type="type"
          search="" @service="type=$event" @reset="game='all'" @book="book"/>
      </view>
    </scroll-view>
  </view>
</template>

<style scoped lang="scss">
@use "../../styles/account-layout";
@use "../../styles/favorite-mark";
.club-content {padding:14px 16px calc(36px + var(--club-safe-bottom,env(safe-area-inset-bottom,0px)));background:linear-gradient(160deg,rgba(176,150,255,.095),transparent 320px);}
.club-control {display:flex;align-items:center;justify-content:center;gap:5px;margin:0;padding:0;min-height:44px;min-width:44px;color:var(--club-text);background:transparent;border:0;font-size:14px;line-height:1.3;}
.club-control:focus-visible {outline:2px solid var(--club-primary);outline-offset:-2px;}
.club-state {padding:66px 20px;color:var(--club-secondary);text-align:center;font-size:14px;}
.club-state .club-control {margin:8px auto;color:var(--club-primary);}
.promos {position:relative;overflow:hidden;margin-bottom:18px;border-radius:14px;background:var(--club-surface);}
.carousel {width:100%;height:clamp(72px,22.8vw,112px);}
.slide,.poster {display:block;width:100%;height:100%;border-radius:0;}
.banner-retry {color:var(--club-secondary);font-size:13px;}
.slide-dots {position:absolute;left:0;right:0;bottom:7px;display:flex;align-items:center;justify-content:center;gap:5px;pointer-events:none;}
.dot {width:5px;height:5px;border-radius:50%;background:white;opacity:.5;transform:scale(.8);box-shadow:0 1px 3px rgba(0,0,0,.5);transition:opacity 180ms ease,transform 180ms ease;}
.dot.current {opacity:1;transform:scale(1);}
@media(prefers-reduced-motion:reduce){.dot{transition:none;}}
.club-header,.club-switch,.club-no,.club-facts,.gender,.game-row {display:flex;align-items:center;}
.club-header {gap:12px;padding-top:4px;}
.emblem {display:flex;align-items:center;justify-content:center;flex:0 0 58px;height:58px;border-radius:16px;border:1px solid var(--club-border);background:linear-gradient(145deg,#493c69,#242334);overflow:hidden;color:#decfff;font-size:21px;font-weight:700;}
.club-copy {min-width:0;flex:1;}
.club-name {font-size:20px;font-weight:750;line-height:1.35;overflow-wrap:anywhere;}
.club-no {margin-top:6px;gap:8px;font-size:12px;color:var(--club-secondary);letter-spacing:.3px;}
.official {padding:1px 6px;font-size:11px;color:var(--club-primary);background:var(--club-green-bg);border-radius:5px;}
.favorite {flex:none;width:44px;height:44px;margin-right:-7px;}
.favorite .favorite-mark {width:21px;height:21px;}
.club-facts {padding:15px 0 16px;gap:16px;color:var(--club-secondary);font-size:13px;}
.number {margin-left:4px;color:var(--club-text);font-size:16px;font-weight:650;}
.divider {width:1px;height:12px;background:var(--club-border);}
.club-switch {gap:16px;border-top:1px solid var(--club-border);padding-top:6px;}
.tab {position:relative;min-height:48px;font-size:17px;color:var(--club-secondary);font-weight:600;}
.tab.current {font-size:19px;color:var(--club-text);font-weight:750;}
.tab.current::before {content:'';position:absolute;bottom:1px;width:21px;height:3px;background:var(--club-primary);border-radius:3px;}
.gender {margin-left:auto;gap:1px;}
.gender-choice {position:relative;width:44px;height:44px;}
.gender-choice.chosen::before {content:'';position:absolute;width:32px;height:32px;border-radius:11px;background:var(--club-green-bg);}
.gender-icon {width:20px;height:20px;background:center / contain no-repeat;position:relative;}
@mixin filter-icon($color,$path) {
  background-image:url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' fill='none' stroke='%23#{$color}' stroke-width='1.85' stroke-linecap='round' stroke-linejoin='round'%3E#{$path}%3C/svg%3E");
}
$group:"%3Ccircle cx='9' cy='8' r='3.5'/%3E%3Cpath d='M2.5 19.5a6.5 5.3 0 0 1 13 0M15 4.8a3.5 3.5 0 0 1 0 6.5M17.6 14.8q4 1 4 4.7'/%3E";
.gender-icon.all {@include filter-icon("b4bac8",$group);}
.chosen .gender-icon.all {@include filter-icon("d9fd88",$group);}
.gender-icon.male {@include filter-icon("88caff","%3Ccircle cx='9.6' cy='14.4' r='6.4'/%3E%3Cpath d='M14.2 9.8 21 3m-6 0h6v6'/%3E");}
.gender-icon.female {@include filter-icon("ff9bb5","%3Ccircle cx='12' cy='8.6' r='6.1'/%3E%3Cpath d='M12 15v7M8.4 18.6h7.2'/%3E");}
.gender-choice.chosen.filter-male::before {background:#83bcff21;}
.gender-choice.chosen.filter-female::before {background:#ff96af21;}
.game-strip {display:block;width:100%;margin:14px 0 20px;}
.game-row {display:inline-flex;gap:8px;white-space:nowrap;}
.game {flex:none;padding:0 11px;border-radius:11px;color:var(--club-secondary);background:var(--club-surface);border:1px solid var(--club-border);font-size:13px;}
.game.active {border-color:var(--club-primary);color:var(--club-primary);background:var(--club-green-bg);}
</style>
