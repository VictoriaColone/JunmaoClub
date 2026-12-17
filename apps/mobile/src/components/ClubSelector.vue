<script setup lang="ts">
import {computed,ref,watch} from 'vue';
import type {ClubOption} from '@stellar/core';
import UniIcons from '@club-ui/uni-icons/uni-icons.vue';
import {VISIBLE_OPTIONS,catalogShortcuts,searchClubs,toggleClub} from '../services/home-catalog';

defineOptions({options:{styleIsolation:'apply-shared'}});
const props=defineProps<{options:ClubOption[];selected:string[];followed:string[];saving:string}>();
const emit=defineEmits<{change:[ids:string[]];follow:[id:string]}>();
const open=ref(false), keyword=ref(''), page=ref(0);
const shortcuts=computed(()=>catalogShortcuts(props.options,props.selected));
const moreClubs=computed(()=>props.options.length>VISIBLE_OPTIONS);
const matches=computed(()=>searchClubs(props.options,keyword.value));
const pages=computed(()=>Math.ceil(matches.value.length/VISIBLE_OPTIONS));
const rows=computed(()=>matches.value.slice(page.value*VISIBLE_OPTIONS,(page.value+1)*VISIBLE_OPTIONS));
watch(keyword,()=>page.value=0);
watch(pages,count=>page.value=Math.max(0,Math.min(page.value,count-1)));
function toggle(id:string){
  emit('change',toggleClub(props.selected,id));
}
function expand(){
  open.value=!open.value;
  keyword.value='';
  page.value=0;
}
</script>

<template>
  <view class="club-selector" role="group" aria-label="按俱乐部筛选">
    <view class="club-shortcuts" :class="{full:!open&&shortcuts.length===VISIBLE_OPTIONS}">
      <button class="club-expand" :class="{chosen:!selected.length||open}" hover-class="club-pressed" role="button"
        tabindex="0" :aria-expanded="open" aria-label="筛选俱乐部" @tap="expand">
        <text>{{selected.length?'已选 '+selected.length+' 家':'全部俱乐部'}}</text>
        <view v-if="moreClubs" class="filter-chevron" :class="{'is-open':open}" aria-hidden="true"/>
      </button>
      <template v-if="!open">
        <button v-for="club in shortcuts" :key="club.id" class="club-chip" :class="{chosen:selected.includes(club.id)}"
          hover-class="club-pressed" role="button" tabindex="0" :aria-label="club.name"
          :aria-pressed="selected.includes(club.id)" @tap="toggle(club.id)">
          <text>{{club.name}}</text>
        </button>
      </template>
      <template v-else>
        <text class="club-limit">可多选</text>
        <button class="club-reset" hover-class="club-pressed" role="button" tabindex="0" @tap="emit('change',[])">重置</button>
        <button class="club-done" hover-class="club-pressed" role="button" tabindex="0" @tap="expand">完成</button>
      </template>
    </view>
    <view v-if="open" class="club-picker">
      <view class="club-search">
        <UniIcons type="search" :size="17" color="#a2aaba"/>
        <input @touchstart.stop v-model="keyword" maxlength="60" placeholder="搜索俱乐部名称或 ID" aria-label="搜索俱乐部名称或 ID" confirm-type="search"/>
      </view>
      <view v-for="club in rows" :key="club.id" class="club-choice">
        <button class="club-toggle" :class="{chosen:selected.includes(club.id)}" hover-class="club-pressed"
          role="button" tabindex="0" :aria-pressed="selected.includes(club.id)" @tap="toggle(club.id)">
          <view class="club-check" aria-hidden="true">
            <UniIcons v-if="selected.includes(club.id)" type="checkmarkempty" :size="14" color="#101218"/>
          </view>
          <view class="club-details">
            <text>{{club.name}}</text>
            <text v-if="club.clubNo" class="club-code">ID {{club.clubNo}}</text>
          </view>
        </button>
        <button class="club-follow" :class="{subscribed:followed.includes(club.id)}"
          role="button" tabindex="0" :aria-label="(followed.includes(club.id)?'取消收藏':'收藏')+club.name"
          :aria-pressed="followed.includes(club.id)" :aria-disabled="!!saving" hover-class="club-pressed" @tap="emit('follow',club.id)">
          {{saving===club.id?'更新中':followed.includes(club.id)?'已收藏':'+ 收藏'}}
        </button>
      </view>
      <view v-if="!rows.length" class="club-none" role="status">暂无匹配的俱乐部</view>
      <view v-if="pages>1" class="club-pager">
        <button hover-class="club-pressed" role="button" tabindex="0" aria-label="上一页俱乐部" :aria-disabled="!page" @tap="page>0&&page--">
          <UniIcons type="arrow-left" :size="16" color="currentColor"/>
        </button>
        <text>{{page+1}} / {{pages}}</text>
        <button hover-class="club-pressed" role="button" tabindex="0" aria-label="下一页俱乐部" :aria-disabled="page+1>=pages" @tap="page+1<pages&&page++">
          <UniIcons type="arrow-right" :size="16" color="currentColor"/>
        </button>
      </view>
    </view>
  </view>
</template>

<style scoped lang="scss">
@use "../styles/press-feedback";
@use "../styles/filter-chevron";
.club-selector {margin:6px 0 15px;font-size:12px;color:var(--club-secondary)}
.club-shortcuts,.club-expand,.club-search,.club-choice,.club-toggle,.club-check,.club-pager {display:flex;align-items:center}
.club-shortcuts {gap:6px}
.club-selector button {display:flex;align-items:center;justify-content:center;min-height:44px;min-width:44px;margin:0;padding:0;line-height:1.4;font-size:12px;}
.club-selector .club-expand,.club-selector .club-chip {position:relative;gap:4px;padding:0 9px;color:var(--club-secondary)}
.club-selector .club-expand {flex:none;}
.club-selector .club-chip {min-width:66px;flex:0 1 auto}
.club-shortcuts.full .club-chip {flex:1 1 0;min-width:0;padding:0 5px;}
.club-chip text {display:block;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.club-expand::before,.club-chip::before {position:absolute;content:'';inset:6px 0;border-radius:18px;border:1px solid var(--club-border);pointer-events:none}
.club-selector .chosen,.club-done,.club-follow {color:var(--club-primary)}
.chosen::before {background:#d9fd8810;border-color:#d9fd884d}
.club-limit {flex:1;text-align:right;font-size:11px}
.club-reset {color:var(--club-text)}
.club-picker {padding:12px 12px 4px;border:1px solid var(--club-border);border-radius:var(--club-radius);background:var(--club-surface)}
.club-search {padding:0 10px;gap:8px;min-height:44px;margin-bottom:5px;border-radius:9px;background:var(--club-bg)}
.club-search input {flex:1;min-width:0;font-size:13px;color:var(--club-text)}
.club-choice {gap:8px}
.club-choice+.club-choice,.club-pager {border-top:1px solid var(--club-border)}
.club-selector .club-toggle {flex:1;gap:10px;min-width:0;padding:9px 0;justify-content:flex-start;text-align:left;color:var(--club-text);font-size:14px}
.club-check {justify-content:center;flex:none;width:17px;height:17px;border:1px solid var(--club-secondary);border-radius:5px}
.chosen .club-check {background:var(--club-primary);border-color:var(--club-primary)}
.club-details {min-width:0;overflow-wrap:anywhere}
.club-code {display:block;margin-top:2px;font-size:11px;color:var(--club-secondary)}
.club-follow {flex:none;width:64px}
.club-follow.subscribed {color:var(--club-secondary)}
.club-pager {justify-content:center;gap:12px}
.club-pager button {display:flex;justify-content:center;align-items:center}
.club-pager button[aria-disabled="true"] {opacity:.45}
.club-none {padding:16px 0;text-align:center}
@media(max-width:374px) {
  .club-shortcuts {gap:4px}
  .club-selector .club-expand {padding:0 6px}
  .club-selector .club-chip {padding:0 5px}
}
</style>
