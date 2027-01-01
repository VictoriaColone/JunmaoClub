<script setup lang="ts">
import {ref,watch} from 'vue';
import {ClubApi, type EscortProfile, type Game} from '@stellar/core';
import {getMobileTransport} from '../services/transport';
import GameIcon from './GameIcon.vue';

// Single-page mode only needs the public catalog. Never restore the visitor's session here.
defineOptions({ options: { styleIsolation: 'apply-shared' } });
const props=defineProps<{memberId?:string}>();
const catalog=new ClubApi(getMobileTransport());
const games=ref<Game[]>([]);
const profile=ref<EscortProfile|null>(null);
const message=ref('');
watch(()=>props.memberId,async(id,_,onCleanup)=>{
  let stale=false;
  onCleanup(()=>{stale=true;});
  message.value='正在加载…';
  try{
    const [list,member]=await Promise.all([catalog.games(),id?catalog.escort(id):null]);
    if(stale)return;
    profile.value=member;
    games.value=member?list.filter(game=>member.gameIds.includes(game.id)):list;
    message.value='';
  }catch{
    if(!stale)message.value='公开资料暂时无法加载';
  }
},{immediate:true});
</script>

<template>
  <view class="timeline-preview">
    <image class="timeline-mark" src="/static/junmao.png" mode="aspectFit"/>
    <view class="timeline-name">君茂竞技</view>
    <view class="timeline-title">{{profile?.name||'好游戏，一起出发'}}</view>
    <text>{{profile ? (profile.bio||'暂未填写公开简介') : '组队按时长相约，护航按次组队。和队友一起游戏，全程由本人操作。'}}</text>
    <view v-if="message" class="timeline-game">{{message}}</view>
    <view v-for="game in games" :key="game.id" class="timeline-game">
      <GameIcon :game-id="game.id"/><text>{{game.name}}</text>
    </view>
  </view>
</template>

<style scoped>
.timeline-preview { margin:10vh 16px 0; padding:40px 16px; text-align:center; border-radius:var(--club-radius); background:var(--club-surface); color:var(--club-secondary); font-size:14px; line-height:1.7; }
.timeline-mark { width:64px; height:64px; border-radius:22px; }
.timeline-name { margin-top:12px; font-size:26px; font-weight:700; color:var(--club-text); }
.timeline-title { margin:4px 0 16px; font-size:18px; font-weight:650; color:var(--club-primary); }
.timeline-game { display:flex; align-items:center; justify-content:center; gap:10px; margin-top:18px; color:var(--club-text); }
</style>
