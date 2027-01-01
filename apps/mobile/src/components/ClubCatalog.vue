<script setup lang="ts">
import {computed,ref,watch} from 'vue';
import { clubsFromProducts, type CatalogQuery, type CatalogSort, type Game, type Product } from '@stellar/core';
import CatalogSearch from './CatalogSearch.vue';
import ProductCover from './ProductCover.vue';
import ReservationNotice from './ReservationNotice.vue';
import GameIcon from './GameIcon.vue';
import { registerGames } from '../services/game-icons';
import ClubSelector from './ClubSelector.vue';
import {useButtonKeys} from '../services/button-keys';
import {orderAmount} from '../services/mobile-amounts';
import {catalogShortcuts,VISIBLE_OPTIONS} from '../services/home-catalog';
import {useCatalogClubs} from '../services/use-catalog-clubs';
import {useProductPages} from '../services/product-pages';
import {api} from '../store';

defineOptions({ options: { styleIsolation: 'apply-shared' } });
useButtonKeys('.club-catalog uni-button[role="button"]:not(.rail-control):not(.directory-retry)');

const props = defineProps<{
  gameId: string;
  search: string;
  games: Game[];
  feed: 'recommended'|'club';
  clubIds: string[];
  icpBeian?: string;
  reservationOnly?: boolean;
}>();

const emit = defineEmits<{
  game: [id: string];
  search: [value: string];
  clubs: [ids:string[]];
  book: [product: Product];
  reset: [];
}>();

const {clubs,followed,saving,refreshClubs,follow}=useCatalogClubs();
const scoped=computed(()=>props.feed==='club');
const sort=ref<CatalogSort>('recommended'),category=ref('');
const sorts=computed(()=>scoped.value
  ? [{id:'recommended',label:'默认'},{id:'heat',label:'热度'},{id:'price',label:'价格'}]
  : [{id:'recommended',label:'推荐'},{id:'price',label:'价格'}]);
function chooseSort(id:string){
  if(id==='price')sort.value=sort.value==='priceAsc'?'priceDesc':'priceAsc';
  else if(id==='heat')sort.value=sort.value==='heatDesc'?'heatAsc':'heatDesc';
  else sort.value='recommended';
}
function heatLabel(heat=0){
  return heat<10000?String(heat):Number((heat/10000).toFixed(1))+'万';
}
watch(()=>props.gameId,()=>{category.value='';});
const query=computed<CatalogQuery|null>(()=>props.reservationOnly||scoped.value&&!props.clubIds.length?null:{
  sort:sort.value==='recommended'?undefined:sort.value,
  playCategory:scoped.value&&category.value?category.value:undefined,
  gameId:props.gameId==='all'?undefined:props.gameId,
  query:props.search.trim()||undefined,
  clubId:props.clubIds.join(',')||undefined,
});
const {items:visible,cursor,loading,failed,appended,more,refresh,refreshFirst,playCategories}=
  useProductPages(query,ref(''),(input,after)=>api.productPage(input,after));
watch(playCategories,list=>{
  if(category.value&&!list.includes(category.value))category.value='';
});
const categoryOptions=computed(()=>['',...playCategories.value]);
const options=computed(()=>clubs.value??clubsFromProducts(visible.value));
watch(options,list=>{
  if(scoped.value||!clubs.value)return;
  const valid=props.clubIds.filter(id=>list.some(club=>club.id===id));
  if(valid.length!==props.clubIds.length)emit('clubs',valid);
});
defineExpose({
  tab:props.feed,refreshFirst,
  loadMore:()=>{if(!failed.value)return more();},
  refresh:()=>Promise.all([!scoped.value&&refreshClubs(),refresh()])
});

watch(() => props.games, (list) => { registerGames(list); }, { immediate: true });

const gamesExpanded=ref(false);
const moreGames=computed(()=>props.games.length>VISIBLE_OPTIONS);
const visibleGames=computed(()=>gamesExpanded.value?props.games:catalogShortcuts(props.games,[props.gameId]));
watch([moreGames,()=>props.feed],()=>gamesExpanded.value=false);
function selectGame(id:string){
  gamesExpanded.value=id==='all'&&moreGames.value&&!gamesExpanded.value;
  emit('game',id);
}
const gameName = (id: string) => props.games.find((game) => game.id === id)?.name || id;

</script>

<template>
  <view class="club-catalog" :class="{scoped}">
    <template v-if="!scoped">
      <CatalogSearch v-if="!reservationOnly" :model-value="search" :maxlength="100" placeholder="搜索商品、游戏或俱乐部"
        @update:model-value="emit('search',$event)"/>
      <view class="catalog-games" role="group" aria-label="按游戏筛选">
        <button class="catalog-game" :class="{ active: gameId === 'all' }"
          role="button" tabindex="0" :aria-pressed="gameId === 'all'" hover-class="club-pressed" :aria-expanded="moreGames?gamesExpanded:undefined" @tap="selectGame('all')">
          <view class="game-tile"><view class="catalog-all-icon" aria-hidden="true"><view/><view/><view/><view/></view></view>
          <view class="catalog-all-label">
            <text>全部游戏</text>
            <view v-if="moreGames" class="filter-chevron" :class="{'is-open':gamesExpanded}" aria-hidden="true"/>
          </view>
        </button>
        <button v-for="game in visibleGames" :key="game.id" class="catalog-game"
            role="button" tabindex="0" :class="{ active: gameId === game.id }" :aria-pressed="gameId === game.id"
          hover-class="club-pressed" @tap="selectGame(game.id)">
          <view class="game-tile"><GameIcon :game-id="game.id" :icon-url="game.iconUrl" :size="32"/></view>
          <text class="catalog-game-label">{{ game.name }}</text>
        </button>
      </view>

      <ClubSelector v-if="options.length" :options="options" :selected="clubIds"
        :followed="followed" :saving="saving" @change="emit('clubs',$event)" @follow="follow"/>
    </template>

    <ReservationNotice v-if="reservationOnly"/>
    <view v-else class="catalog-results" :class="{reloading:loading&&!visible.length}">
      <view v-if="scoped" class="play-rail" role="group" aria-label="玩法类目">
        <button v-for="name in categoryOptions" :key="name" role="button" tabindex="0"
          class="play-option" :class="{chosen:category===name}" :aria-pressed="category===name"
          hover-class="club-pressed" @tap="category=name">{{name||'全部'}}</button>
      </view>
      <view class="catalog-main">
        <view class="catalog-heading">
          <view v-if="!scoped" class="catalog-section-title">精选商品</view>
          <view class="sorts" role="group" aria-label="商品排序">
            <button v-for="option in sorts" :key="option.id" class="sort" role="button" tabindex="0"
              hover-class="club-pressed" :aria-pressed="sort.startsWith(option.id)"
              :aria-label="option.label+(sort.startsWith(option.id)&&option.id!=='recommended'?(sort.endsWith('Asc')?'升序':'降序'):'')"
              :class="{chosen:sort.startsWith(option.id)}" @tap="chooseSort(option.id)">
              {{option.label}}
              <view v-if="option.id!=='recommended'" class="arrows" aria-hidden="true">
                <view class="ascending" :class="{lit:sort===option.id+'Asc'}"/>
                <view class="descending" :class="{lit:sort===option.id+'Desc'}"/>
              </view>
            </button>
          </view>
        </view>
        <view v-if="visible.length" class="catalog-list">
          <button v-for="product in visible" :key="product.id" class="catalog-book" role="button" tabindex="0"
            hover-class="club-card-pressed" :hover-stay-time="70" @tap="emit('book',product)"
            :aria-label="(product.checkoutEnabled===false?'查看服务':'立即招募')+'，'+product.sellerName+'，'+product.title+'，'+gameName(product.gameId)+'，'+orderAmount(product.price)+(product.serviceType==='hourly'?'每小时':'每份')">
            <view class="catalog-art"><ProductCover :product="product" :compact="scoped"/></view>
            <view class="catalog-body">
              <view class="catalog-card-title">{{product.title}}</view>
              <view v-if="!scoped" class="catalog-game-name">{{gameName(product.gameId)}} · {{product.sellerName}}</view>
              <view class="catalog-offer">
                <text class="catalog-price">{{orderAmount(product.price,true)}}</text>
                <text v-if="(product.heat??0)>=100" class="catalog-heat">热度{{heatLabel(product.heat)}}</text>
              </view>
            </view>
          </button>
        </view>
        <view v-if="loading&&!visible.length" class="catalog-empty catalog-meta" role="status">正在加载商品…</view>
        <button v-else-if="failed" class="catalog-load" role="button" tabindex="0" hover-class="club-pressed"
          @tap="cursor?more():refresh()">加载失败，点击重试</button>
        <button v-else-if="cursor" class="catalog-load" role="button" tabindex="0" hover-class="club-pressed"
          :aria-busy="loading" @tap="more">{{loading?'正在加载更多…':'上拉加载更多'}}</button>
        <view v-else-if="appended" class="catalog-end" role="status">已加载全部商品</view>
        <view v-else-if="!visible.length" class="catalog-empty" role="status">
          <text>暂无符合条件的商品</text>
          <button v-if="search||!scoped&&clubIds.length||gameId!=='all'" class="catalog-link" hover-class="club-pressed" role="button" tabindex="0"
            @tap="emit('reset')">清空筛选</button>
        </view>
      </view>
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


.club-catalog { color: var(--club-text); }
.catalog-link, .catalog-load, .catalog-end {
  display: flex;
  align-items: center;
  justify-content: center;
  min-width: 44px;
  min-height: 44px;
  color: var(--club-primary);
  font-size: 14px;
}
.catalog-load, .catalog-end { width: 100%; margin-top: 6px; }
.catalog-meta, .catalog-end { color: var(--club-secondary); }
.catalog-meta, .catalog-end { font-size: 13px; }
.catalog-games { margin-top:14px; display: grid; grid-template-columns: repeat(4,minmax(0,1fr)); gap: 6px 2px; }
.catalog-game {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  min-width: 0;
  min-height: 70px;
  gap: 6px;
  font-size: 12px;
  color: var(--club-secondary);
  white-space: nowrap;
}
.catalog-game.active { color: var(--club-primary); font-weight: 700; }
.game-tile {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 44px;
  height: 44px;
  background: var(--club-surface);
  border-radius: 15px;
}
.active .game-tile { box-shadow: inset 0 0 0 2px var(--club-primary); }
.catalog-all-icon { display: grid; grid-template-columns: 9px 9px; gap: 3px; }
.catalog-all-icon > view { height: 9px; border: 1.5px solid currentColor; border-radius: 3px; }
.catalog-all-icon > view:last-child { background: currentColor; }
.catalog-all-label { display: flex; align-items: center; gap: 3px; }
.catalog-game-label { display: block; max-width: 100%; overflow: hidden; text-overflow: ellipsis; }

.catalog-heading,.sorts,.sort,.catalog-offer {display:flex;align-items:center;}
.catalog-heading,.play-rail {position:sticky;top:0;z-index:4;}
.catalog-heading {justify-content:space-between;gap:6px;margin:10px 0 8px;background:var(--club-bg);}
.catalog-section-title {font-size:22px;line-height:1.25;font-weight:700;}
.sorts {gap:8px;}
.sort {gap:5px;min-width:44px;min-height:44px;justify-content:center;font-size:14px;color:var(--club-secondary);}
.sort.chosen {font-weight:650;color:var(--club-primary);}
.arrows {display:flex;flex-direction:column;gap:3px;}
.arrows > view {border:4px solid transparent;opacity:.42;}
.arrows .ascending {border-top:0;border-bottom-color:currentColor;}
.arrows .descending {border-bottom:0;border-top-color:currentColor;}
.arrows .lit {opacity:1;}
.catalog-list {display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:13px 11px;}
// Keep one viewport below the sticky controls while replacing a result set.
// A shorter loading placeholder would force the scroll-view back to the page top.
.catalog-results.reloading {
  min-height:var(--catalog-usable-height,calc(var(--club-viewport-height,100vh) - var(--catalog-nav-height,calc(60px + env(safe-area-inset-top,0px))) - var(--club-dock-inset)));
}
.catalog-main,.catalog-body {min-width:0;}
.catalog-book {
  display:block;min-width:0;width:100%;overflow:hidden;border-radius:17px;cursor:pointer;
  color:var(--club-text);background:var(--club-surface);text-align:left;white-space:normal;
}
.catalog-book:focus-visible {outline-offset:-3px;}
.catalog-art {overflow:hidden;}
.catalog-body {padding:11px 11px 12px;}
.catalog-card-title,.catalog-game-name {white-space:nowrap;overflow:hidden;text-overflow:ellipsis;}
.catalog-card-title {font-size:16px;line-height:1.45;font-weight:650;}
.catalog-game-name {margin-top:5px;font-size:12px;line-height:1.5;color:var(--club-secondary);}
.catalog-offer {justify-content:space-between;gap:2px 4px;margin-top:9px;flex-wrap:wrap;align-items:baseline;font-variant-numeric:tabular-nums;}
.catalog-price {color:var(--club-price);font-size:19px;font-weight:700;line-height:1.25;}
.catalog-heat {margin-left:auto;white-space:nowrap;color:var(--club-muted);font-size:12px;}
.scoped .catalog-results {display:grid;grid-template-columns:minmax(0,26%) minmax(0,1fr);gap:10px;align-items:start;}
.play-rail,.scoped .catalog-main {background:var(--club-surface);border-radius:16px;}
.play-rail {max-height:var(--catalog-usable-height,calc(100vh - 128px));overflow-y:auto;scrollbar-width:none;}
.play-rail::-webkit-scrollbar {display:none;}
.play-option {
  min-height:48px;display:flex;align-items:center;justify-content:center;position:relative;
  text-wrap:balance;padding:11px 8px;width:100%;font-size:14px;color:var(--club-secondary);white-space:normal;overflow-wrap:anywhere;
}
.play-option:first-child {position:sticky;top:0;z-index:1;background:var(--club-surface);}
.play-option.chosen {color:var(--club-primary);font-weight:650;background:var(--club-tint);}
.play-option.chosen::before {content:'';position:absolute;left:0;width:3px;height:18px;border-radius:4px;background:currentColor;}
.scoped .catalog-main {padding:0 12px;}
.scoped .catalog-heading {margin:0;min-height:48px;background:var(--club-surface);box-shadow:0 1px var(--club-border);}
.scoped .sorts {width:100%;justify-content:space-around;}
.scoped .catalog-list {display:block;}
.scoped .catalog-book {
  display:flex;gap:10px;align-items:center;padding:14px 0;border-top:1px solid var(--club-border);border-radius:0;
}
.scoped .catalog-book:first-child {border-top:0;}
.scoped .catalog-art {flex:none;width:32%;max-width:96px;border-radius:12px;}
.scoped .catalog-body {flex:1;padding:0;}
.scoped .catalog-card-title {
  text-wrap:balance;white-space:normal;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow-wrap:anywhere;font-size:15px;
}
.scoped .catalog-price {font-size:17px;}
.scoped .catalog-heat {font-size:11px;}
.catalog-empty {display:grid;gap:6px;padding:38px 6px;text-align:center;line-height:1.6;font-size:14px;color:var(--club-secondary);}
.catalog-icp {margin-top:24px;text-align:center;font-size:12px;color:var(--club-secondary);}
.catalog-icp a {color:inherit;text-decoration:none;}
@media(max-width:374px){
  .catalog-body {padding:9px;}
  .catalog-card-title {font-size:15px;}
  .catalog-price {font-size:17px;}
  .catalog-heat {font-size:11px;}
  .scoped .catalog-results {gap:7px;}
  .scoped .catalog-book {gap:7px;}
  .scoped .catalog-main {padding:0 8px;}
  .scoped .catalog-price {font-size:16px;}
  .play-option {font-size:12px;padding:10px 4px;}
  .scoped .catalog-card-title {font-size:14px;}
}
</style>
