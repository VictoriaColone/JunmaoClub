<script setup lang="ts">
import {computed,ref,watch} from 'vue';
import { clubsFromProducts, money, type CatalogQuery, type Game, type Product, type ServiceType } from '@stellar/core';
import UniIcons from '@club-ui/uni-icons/uni-icons.vue';
import EscortDirectory from './EscortDirectory.vue';
import ReservationNotice from './ReservationNotice.vue';
import GameIcon from './GameIcon.vue';
import ClubSelector from './ClubSelector.vue';
import {useButtonKeys} from '../services/button-keys';
import {miniOrderAmount} from '../services/mobile-amounts';
import {catalogScope,catalogShortcuts,VISIBLE_OPTIONS,type CatalogFeed} from '../services/home-catalog';
import {useCatalogClubs} from '../services/use-catalog-clubs';
import {useProductPages} from '../services/product-pages';
import {api,useIdentity} from '../store';

defineOptions({ options: { styleIsolation: 'apply-shared' } });
useButtonKeys('.club-catalog uni-button[role="button"]:not(.rail-control):not(.directory-retry)');

const props = defineProps<{
  serviceType: ServiceType;
  gameId: string;
  search: string;
  games: Game[];
  feed: CatalogFeed;
  clubIds: string[];
  icpBeian?: string;
  guest?: boolean;
  reservationOnly?: boolean;
}>();

const emit = defineEmits<{
  service: [type: ServiceType];
  game: [id: string];
  search: [value: string];
  feed: [value:CatalogFeed];
  clubs: [ids:string[]];
  book: [product: Product];
  account: [];
  reset: [];
}>();

const directory = ref<InstanceType<typeof EscortDirectory>>();
const identity=useIdentity();
const {clubs,followed,status,saving,refreshClubs,follow}=useCatalogClubs();
const following=computed(()=>props.feed==='following');
const scope=computed(()=>catalogScope(props.feed,props.clubIds,followed.value));
const showResults=computed(()=>!following.value||(!props.guest&&status.value==='ready'&&followed.value.length>0));
const query=computed<CatalogQuery|null>(()=>!showResults.value||props.reservationOnly?null:{
  serviceType:props.serviceType,
  gameId:props.gameId==='all'?undefined:props.gameId,
  query:props.search.trim()||undefined,
  clubId:props.clubIds.join(',')||undefined,
  following:following.value,
});
const revision=computed(()=>following.value?[identity.session?.userId,...followed.value].join(','):'');
const {items:visible,cursor,loading,failed,appended,more,refresh,refreshFirst}=
  useProductPages(query,revision,(input,after)=>api.productPage(input,after));
const options=computed(()=>{
  const all=clubs.value??clubsFromProducts(visible.value);
  return following.value?all.filter(c=>followed.value.includes(c.id)):all;
});

watch(options,list=>{
  if(!clubs.value||following.value&&status.value!=='ready')return;
  const valid=props.clubIds.filter(id=>list.some(club=>club.id===id));
  if(valid.length!==props.clubIds.length)emit('clubs',valid);
});
defineExpose({
  tab:props.feed,refreshFirst,
  loadMore:()=>{if(!failed.value)return more();},
  refresh:()=>Promise.all([refreshClubs(),directory.value?.refresh(),refresh()])
});

const services = [
  { id: 'hourly', title: '招募队员', detail: '按时长组队' },
  { id: 'escort', title: '招募护航', detail: '按份招募护航' },
] as const;

const gamesExpanded=ref(false);
const moreGames=computed(()=>props.games.length>VISIBLE_OPTIONS);
const visibleGames=computed(()=>gamesExpanded.value?props.games:catalogShortcuts(props.games,[props.gameId]));
watch([moreGames,()=>props.feed],()=>gamesExpanded.value=false);
function selectGame(id:string){
  gamesExpanded.value=id==='all'&&moreGames.value&&!gamesExpanded.value;
  emit('game',id);
}
const gameName = (id: string) => props.games.find((game) => game.id === id)?.name || id;

function updateSearch(event: { detail?: { value?: string } | number; target?: EventTarget | null }) {
  const value = typeof event.detail === 'object' ? event.detail?.value : undefined;
  const input = event.target as HTMLInputElement | null | undefined;
  emit('search', value ?? input?.value ?? '');
}
</script>

<template>
  <view class="club-catalog">
    <template v-if="showResults">
      <view v-if="!reservationOnly" class="catalog-search">
        <UniIcons type="search" color="#a2aaba" :size="19"/>
        <input @touchstart.stop :value="search" maxlength="100" placeholder="搜索商品、游戏或俱乐部" placeholder-class="catalog-placeholder"
          aria-label="搜索商品、游戏或俱乐部" confirm-type="search" @input="updateSearch"/>
        <button v-if="search" class="catalog-clear" aria-label="清空搜索" role="button" tabindex="0"
          hover-class="club-pressed" @tap="emit('search','')">
          <UniIcons type="clear" color="#a2aaba" :size="17"/>
        </button>
      </view>
      <view class="recruit-switch" role="group" aria-label="招募服务类型">
        <button v-for="service in services" :key="service.id"
          class="recruit-option" :class="{ active: serviceType === service.id }"
          role="button" tabindex="0" :aria-pressed="serviceType === service.id" hover-class="club-pressed"
          @tap="emit('service', service.id)">
          <text class="recruit-option-title">{{ service.title }}</text>
          <text class="recruit-option-detail">{{ service.detail }}</text>
        </button>
      </view>

      <view class="catalog-games" role="group" aria-label="按游戏筛选">
        <button class="catalog-game" :class="{ active: gameId === 'all' }"
          role="button" tabindex="0" :aria-pressed="gameId === 'all'" hover-class="club-pressed" :aria-expanded="moreGames?gamesExpanded:undefined" @tap="selectGame('all')">
          <view class="catalog-all-icon" aria-hidden="true"><view/><view/><view/><view/></view>
          <view class="catalog-all-label">
            <text>全部游戏</text>
            <view v-if="moreGames" class="filter-chevron" :class="{'is-open':gamesExpanded}" aria-hidden="true"/>
          </view>
        </button>
        <button v-for="game in visibleGames" :key="game.id" class="catalog-game"
            role="button" tabindex="0" :class="{ active: gameId === game.id }" :aria-pressed="gameId === game.id"
          hover-class="club-pressed" @tap="selectGame(game.id)">
          <GameIcon :game-id="game.id" :size="27"/>
          <text class="catalog-game-label">{{ game.name }}</text>
        </button>
      </view>

      <ClubSelector v-if="options.length" :key="feed" :options="options" :selected="clubIds"
        :followed="followed" :saving="saving" @change="emit('clubs',$event)" @follow="follow"/>

      <ReservationNotice v-if="reservationOnly"/>
      <template v-else>
        <view class="catalog-section-heading">
          <view class="catalog-section-title">{{ serviceType === 'escort' ? '护航服务' : '组队服务' }}</view>
          <text v-if="visible.length" class="catalog-meta">{{cursor?'已加载 '+visible.length+' 件':visible.length+' 件在售'}}</text>
        </view>
        <view v-if="visible.length" class="catalog-list">
          <view v-for="product in visible" :key="product.id" class="catalog-card" :class="'game-'+product.gameId">
            <button class="catalog-book" hover-class="club-card-pressed" :hover-stay-time="70" role="button" tabindex="0"
              :aria-label="(product.checkoutEnabled===false?'查看服务':'立即招募')+'，'+product.sellerName+'，'+product.title+'，'+gameName(product.gameId)"
              @tap="emit('book',product)">
              <view class="catalog-game-band">
                <GameIcon :game-id="product.gameId" :size="21"/>
                <text class="catalog-game-name">{{gameName(product.gameId)}}</text>
                <text v-if="!product.clubId||product.clubId==='official'" class="catalog-official">官方</text>
              </view>
              <view class="catalog-body">
                <view class="catalog-card-title">{{product.title}}</view>
                <view class="catalog-seller">
                  <text class="catalog-club-name">{{product.sellerName}}</text>
                </view>
                <view v-if="product.description" class="catalog-description">{{product.description}}</view>
                <view class="catalog-price">
                  <!-- #ifdef MP-WEIXIN -->
                  <text>{{miniOrderAmount(product.price)}}</text>
                  <!-- #endif -->
                  <!-- #ifndef MP-WEIXIN -->
                  <text><text class="catalog-currency">¥</text>{{money(product.price)}}</text>
                  <!-- #endif -->
                  <text class="catalog-unit">/ {{product.serviceType==='hourly'?'小时':'份'}}</text>
                </view>
                <view class="catalog-action" :class="{secondary:product.checkoutEnabled===false}">
                  <text>{{product.checkoutEnabled===false?'查看服务':'立即招募'}}</text>
                  <UniIcons type="arrow-right" :size="14" color="currentColor"/>
                </view>
              </view>
            </button>
          </view>
        </view>
        <view v-if="loading&&!visible.length" class="catalog-empty catalog-meta" role="status">正在加载商品…</view>
        <button v-else-if="failed" class="catalog-load" role="button" tabindex="0" hover-class="club-pressed"
          @tap="cursor?more():refresh()">加载失败，点击重试</button>
        <button v-else-if="cursor" class="catalog-load" role="button" tabindex="0" hover-class="club-pressed"
          :aria-busy="loading" @tap="more">{{loading?'正在加载更多…':'上拉加载更多'}}</button>
        <view v-else-if="appended" class="catalog-end" role="status">已加载全部商品</view>
        <view v-else-if="!visible.length" class="catalog-empty" role="status">
          <text>暂无符合条件的商品</text>
          <button v-if="search||clubIds.length||gameId!=='all'" class="catalog-link" hover-class="club-pressed" role="button" tabindex="0"
            @tap="emit('reset')">清空筛选</button>
          <text v-else class="catalog-meta">试试切换招募类型</text>
        </view>
      </template>
      <EscortDirectory v-if="following" ref="directory" :games="games" :game-id="gameId" :service-type="serviceType"
        :club-ids="scope" :selected-clubs="clubIds" :following="following"/>
    </template>
    <view v-else class="catalog-empty catalog-follow-state" role="status">
      <UniIcons type="heart" :size="30" color="#c4afff"/>
      <template v-if="guest">
        <text>登录后查看收藏的俱乐部</text>
        <button class="catalog-link" hover-class="club-pressed" role="button" tabindex="0" @tap="emit('account')">去登录</button>
      </template>
      <template v-else-if="status==='error'">
        <text>收藏列表加载失败</text>
        <button class="catalog-link" hover-class="club-pressed" role="button" tabindex="0" @tap="refreshClubs">重新加载</button>
      </template>
      <text v-else-if="status==='loading'">正在加载收藏列表…</text>
      <template v-else>
        <text>暂时没有可展示的收藏</text>
        <text class="catalog-meta">在「招募」中展开俱乐部列表，收藏后即可查看{{reservationOnly?'成员':'商品和成员'}}。</text>
        <button class="catalog-link" hover-class="club-pressed" role="button" tabindex="0" @tap="emit('feed','recommended')">去招募</button>
      </template>
    </view>
    <!-- #ifdef H5 -->
    <view v-if="icpBeian" class="catalog-icp">
      <a href="https://beian.miit.gov.cn/" target="_blank" rel="noopener noreferrer">{{ icpBeian }}</a>
    </view>
    <!-- #endif -->
  </view>
</template>

<style scoped lang="scss">
@use "../styles/press-feedback";
@use "../styles/filter-chevron";

.club-catalog {color:var(--club-text);margin-top:-4px;}
.catalog-clear,.catalog-section-heading,.catalog-search,.catalog-game-band,.catalog-seller,.catalog-action {display:flex;align-items:center;}
.catalog-link {display:flex;justify-content:center;align-items:center;min-width:44px;min-height:44px;color:var(--club-primary);font-size:14px;font-weight:600;}
.catalog-clear {flex:none;justify-content:center;width:44px;height:44px;margin:0;padding:0;background:transparent;color:var(--club-text);line-height:1;}
.catalog-search {gap:8px;min-height:44px;padding:0 0 0 12px;border:1px solid var(--club-border);border-radius:12px;background:var(--club-surface);}
.catalog-search input {flex:1;min-width:0;font-size:14px;min-height:42px;color:var(--club-text);}
.catalog-placeholder {color:var(--club-secondary);}
.recruit-switch {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 9px;
  margin: 12px 0 10px;
}
.recruit-option,
.catalog-game {
  min-width: 0;
  margin: 0;
  border: 1px solid var(--club-border);
  border-radius: var(--club-radius);
  background: var(--club-surface);
}
.recruit-option {
  display:flex;
  flex-direction:column;
  align-items:center;
  justify-content:center;
  min-height: 58px;
  padding: 8px;
  color: var(--club-text);
  line-height: 1.35;
}
.recruit-option.active,
.catalog-game.active {
  border-color: var(--club-primary);
  background: var(--club-green-bg);
  color: var(--club-primary);
}
.recruit-option-title,
.recruit-option-detail {
  display: block;
}
.recruit-option-title {
  font-size: 15px;
  font-weight: 700;
}
.recruit-option-detail {
  margin-top: 3px;
  color: var(--club-secondary);
  font-size: 11px;
}
.catalog-games {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 0;
}
.catalog-game {
  display: flex;
  flex: 0 0 calc((100% - 24px) / 4);
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 6px;
  min-height: 64px;
  padding: 7px 1px;
  color: var(--club-secondary);
  font-size: 11px;
  white-space: nowrap;
}
.catalog-all-label {display:flex;align-items:center;gap:4px;}
.catalog-game-label {display:block;max-width:100%;overflow:hidden;text-overflow:ellipsis;}
@media(max-width:340px){
  .catalog-all-label {gap:2px;font-size:10px;}
}
.catalog-all-icon {
  display: grid;
  grid-template-columns: repeat(2, 6px);
  grid-template-rows: repeat(2, 6px);
  align-content: center;
  gap: 3px;
  height: 27px;
}
.catalog-all-icon > view {
  border: 1px solid currentColor;
  border-radius: 1px;
}
.catalog-section-heading {justify-content:space-between;gap:10px;margin:14px 0 11px;}
.catalog-section-title {font-size:19px;font-weight:750;}
.catalog-meta {color:var(--club-secondary);font-size:12px;}
.catalog-end,.catalog-load {display:flex;align-items:center;justify-content:center;width:100%;min-height:44px;font-size:12px;color:var(--club-secondary);margin-top:5px;}
.catalog-load {color:var(--club-primary);}
.catalog-list {display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:12px 10px;}
.catalog-card {
  position:relative;
  min-width:0;
  display:flex;
  border-radius:15px;
  border:1px solid var(--club-border);
  background:var(--club-surface);
  --game-tint:#393152;
}
.game-delta {--game-tint:#164039;}
.game-valorant {--game-tint:#4c2733;}
.game-lol {--game-tint:#463826;}
.catalog-book {
  flex:1;
  display:flex;
  flex-direction:column;
  align-items:stretch;
  margin:0;
  padding:0;
  min-width:0;
  width:100%;
  border-radius:14px;
  overflow:hidden;
  text-align:left;
  white-space:normal;
  color:var(--club-text);
}
.catalog-game-band {
  position:relative;
  gap:6px;
  padding:0 10px 0 11px;
  min-height:44px;
  font-size:13px;
  font-weight:650;
  background:linear-gradient(112deg,var(--game-tint),transparent 85%);
}
.catalog-game-band::after {
  content:'';
  position:absolute;
  right:38px;
  top:0;
  bottom:0;
  width:16%;
  transform:skewX(-32deg);
  border-left:2px solid #ffffff0d;
  box-shadow:inset 6px 0 #ffffff06,inset 10px 0 #ffffff05;
  pointer-events:none;
}
.catalog-game-name {min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;}
.catalog-body {display:flex;flex-direction:column;flex:1;padding:10px 11px 11px;}
.catalog-card-title,.catalog-description {display:-webkit-box;overflow:hidden;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow-wrap:anywhere;}
.catalog-card-title {font-size:16px;font-weight:700;line-height:1.35;}
.catalog-seller {gap:5px;margin-top:6px;font-size:12px;color:var(--club-purple);min-height:19px;}
.catalog-club-name {min-width:0;overflow:hidden;white-space:nowrap;text-overflow:ellipsis;}
.catalog-official {flex:none;margin-left:auto;position:relative;z-index:1;white-space:nowrap;border-radius:5px;font-size:10px;font-weight:600;line-height:1.55;color:var(--club-primary);background:#d9fd8814;border:1px solid #d9fd8838;padding:0 4px;}
.catalog-description {margin:6px 0 0;color:var(--club-secondary);font-size:12px;line-height:1.5;}
.catalog-price {display:flex;align-items:baseline;flex-wrap:wrap;gap:1px 4px;padding-top:12px;margin-top:auto;color:var(--club-primary);line-height:1.25;font-size:20px;font-weight:750;font-variant-numeric:tabular-nums;}
.catalog-currency {padding-right:1px;font-size:13px;}
.catalog-unit {color:var(--club-secondary);font-size:11px;font-weight:400;white-space:nowrap;}
.catalog-action {min-height:36px;margin-top:9px;border-radius:9px;justify-content:center;gap:4px;color:#192410;background:var(--club-primary);font-size:13px;font-weight:700;}
.catalog-action.secondary {background:#d9fd8812;color:var(--club-primary);box-shadow:inset 0 0 0 1px #d9fd8844;}
.catalog-empty {display:flex;flex-direction:column;align-items:center;gap:6px;padding:20px 14px;text-align:center;background:var(--club-surface);border:1px solid var(--club-border);border-radius:var(--club-radius);font-size:15px;line-height:1.5;}
.catalog-follow-state {padding:36px 20px;gap:10px;}
@media(max-width:374px){
  .catalog-list {gap:10px 8px;}
  .catalog-body {padding:9px;}
  .catalog-price {font-size:18px;gap:1px 3px;}
  .catalog-game-band {padding:0 8px;gap:4px;font-size:12px;}
}
.catalog-icp {
  margin-top: 22px;
  padding-bottom: 8px;
  text-align: center;
  font-size: 11px;
  color: var(--club-secondary);
}
.catalog-icp a {
  color: inherit;
  text-decoration: none;
}
</style>
