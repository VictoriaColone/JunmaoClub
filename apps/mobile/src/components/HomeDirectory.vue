<script setup lang="ts">
import {computed,onUnmounted,ref,watch} from 'vue';
import {qualifiedGames,serviceTypeLabels,type EscortProfile,type Game,type ServiceType} from '@stellar/core';
import UniIcons from '@club-ui/uni-icons/uni-icons.vue';
import MemberFollow from './MemberFollow.vue';
import EscortAvatar from './EscortAvatar.vue';
import VoicePlayer from './VoicePlayer.vue';
import junmaoIcon from '../static/junmao.png';
import {api,useIdentity} from '../store';
import {memberLink} from '../services/club-page';
import {copyGesture} from '../services/display';
import {escortStatus,memberOffer,scopedMember} from '../services/escort-catalog';
import {orderAmount} from '../services/mobile-amounts';
import {useCatalogClubs} from '../services/use-catalog-clubs';
import CatalogSearch from './CatalogSearch.vue';
import {useButtonKeys} from '../services/button-keys';
import {DIRECTORY_PAGE_SIZE,favoriteClubs,searchClubs} from '../services/home-catalog';

defineOptions({options:{styleIsolation:'apply-shared'}});
const props=defineProps<{tab:'clubs'|'members'|'favorites';games:Game[];reservationOnly:boolean;clubId?:string;gameId?:string;gender?:'male'|'female'}>();
function openClub(id:string){
  if(!copying.consume())uni.navigateTo({url:'/pages/catalog/club?id='+encodeURIComponent(id)});
}
useButtonKeys('.home-directory .discover-action');
const identity=useIdentity();
const {clubs,directoryFailed,followed,status,saving,follow,refreshClubs}=useCatalogClubs();
const copying=copyGesture();
const favorites=props.tab==='favorites';
const isClubs=props.tab!=='members';
const keyword=ref(''),limit=ref(DIRECTORY_PAGE_SIZE);
const profiles=ref<EscortProfile[]>([]),loadingMembers=ref(false),memberError=ref(false);
let request=0,timer:ReturnType<typeof setTimeout>|undefined;
const clubMatches=computed(()=>{
  const all=clubs.value??[];
  if(!favorites)return searchClubs(all,keyword.value);
  return searchClubs(favoriteClubs(all,followed.value),keyword.value);
});
const clubIndex=computed(()=>new Map(clubs.value?.map(club=>[club.id,club])));
function gameNames(ids:string[]){
  return props.games.filter(game=>ids.includes(game.id)).map(game=>game.name).join(' · ');
}
const visibleClubs=computed(()=>clubMatches.value.slice(0,limit.value).map(club=>{
  const offers=club.offers??[];
  const services=[];
  if(offers.some(o=>o.serviceType==='hourly'))services.push(serviceTypeLabels.hourly);
  if(offers.some(o=>o.serviceType==='escort'))services.push(serviceTypeLabels.escort);
  return {...club,letters:Array.from(club.name).slice(0,2).join(''),theme:'cover-'+(Number(club.clubNo)%3),
    services:services.join(' · ')||'营业中',
    games:gameNames(offers.map(o=>o.gameId))||(club.offers?'暂无在售服务':'查看俱乐部服务')};
}));
const visibleMembers=computed(()=>profiles.value.slice(0,limit.value).map(profile=>{
  const types=profile.qualifications.filter(type=>qualifiedGames(profile,type).length);
  const preferred=profile.memberships?.find(entry=>entry.available&&types.includes(entry.serviceType));
  const clubNames=props.clubId?[]:profile.memberships?[...new Set(profile.memberships.map(entry=>entry.clubName))]:['君茂电竞'];
  const offer=props.reservationOnly?undefined:memberOffer(profile,clubIndex.value);
  return {profile,types,preferred:offer?.serviceType||preferred?.serviceType||types[0],
    price:offer?orderAmount(offer.minPrice,true):'',unit:offer?.serviceType==='hourly'?'小时':'份',
    games:gameNames(profile.gameIds),clubs:clubNames.join('、')};
}));
const count=computed(()=>isClubs?clubMatches.value.length:profiles.value.length);
const failed=computed(()=>isClubs?directoryFailed.value||favorites&&status.value==='error':memberError.value);
const loading=computed(()=>isClubs?!clubs.value&&!directoryFailed.value||favorites&&status.value==='loading':loadingMembers.value);

async function loadMembers(){
  clearTimeout(timer);
  const token=++request;
  loadingMembers.value=true;
  memberError.value=false;
  try{
    const rows=await api.escorts(props.gameId,undefined,keyword.value.trim()||undefined,props.clubId,false,props.gender);
    if(token!==request)return;
    const scope=props.clubId?[props.clubId]:null;
    profiles.value=rows.flatMap(member=>{
      if(!scope&&member.id===identity.session?.playerId)return [];
      if(props.gender&&member.gender!==props.gender)return [];
      return scope?scopedMember(member,scope,props.gameId||'all')??[]:member;
    });
  }catch{
    if(token===request)memberError.value=true;
  }finally{
    if(token===request)loadingMembers.value=false;
  }
}
watch(keyword,()=>{limit.value=DIRECTORY_PAGE_SIZE;});
if(!isClubs)watch([keyword,()=>identity.session?.userId,()=>props.gender,()=>props.gameId,()=>props.clubId],()=>{
  limit.value=DIRECTORY_PAGE_SIZE;
  request++;
  clearTimeout(timer);
  profiles.value=[];
  loadingMembers.value=true;
  memberError.value=false;
  if(keyword.value.trim())timer=setTimeout(loadMembers,240);
  else void loadMembers();
},{immediate:true});
onUnmounted(()=>{request++;clearTimeout(timer);});
function refresh(){
  limit.value=DIRECTORY_PAGE_SIZE;
  return isClubs?refreshClubs():Promise.all([loadMembers(),refreshClubs()]);
}
function refreshMembers(){
  limit.value=DIRECTORY_PAGE_SIZE;
  return loadMembers();
}
function refreshFirst(){
  if(limit.value>DIRECTORY_PAGE_SIZE||loading.value||failed.value)return;
  return isClubs?refreshClubs():loadMembers();
}
function loadMore(){if(limit.value<count.value)limit.value+=DIRECTORY_PAGE_SIZE;}
function updateFollow(id:string,value:boolean){
  const person=profiles.value.find(row=>row.id===id);
  if(person)person.following=value;
}
function openMember(profile:EscortProfile,type?:ServiceType){
  if(copying.consume()||!type)return;
  uni.navigateTo({url:memberLink(profile.id,props.clubId,props.gameId,type)});
}
defineExpose({tab:props.tab,refresh,refreshMembers,refreshFirst,loadMore});
</script>

<template>
  <view class="home-directory">
    <CatalogSearch v-if="!clubId" v-model="keyword" :maxlength="60"
      :placeholder="isClubs?'搜索俱乐部名称或 ID':'搜索成员昵称'"/>
    <view v-if="!clubId" class="directory-head">
      <text>{{favorites?'收藏的俱乐部':isClubs?'推荐俱乐部':'大神列表'}}</text>
      <text v-if="count" class="directory-total">{{count}}{{isClubs?' 家':' 位'}}</text>
    </view>
    <button v-if="failed" class="discover-action list-state" role="button" tabindex="0" hover-class="club-pressed"
      @tap="refresh">加载失败，点击重试</button>
    <view v-else-if="loading&&!count" class="list-state" role="status">正在加载…</view>
    <view v-else-if="!count" class="list-state" role="status">
      {{keyword.trim()?'未找到匹配的'+(isClubs?'俱乐部':'成员'):favorites?'暂无收藏的俱乐部':isClubs?'暂无营业中的俱乐部':'暂无符合条件的成员'}}
    </view>

    <view v-if="isClubs" class="discover-list">
      <view v-for="club in visibleClubs" :key="club.id" class="discover-club discover-card">
        <view class="club-entry discover-action" role="button" tabindex="0" hover-class="club-entry-pressed" :hover-stay-time="70"
          :aria-label="'进入'+club.name+'主页'" @touchstart="copying.begin()" @tap="openClub(club.id)">
          <view class="club-cover" :class="club.id==='official'?'cover-brand':club.theme" aria-hidden="true">
            <image v-if="club.id==='official'" class="club-emblem" :src="junmaoIcon" mode="aspectFill"/>
            <text v-else class="cover-letters">{{club.letters}}</text>
          </view>
          <view class="discover-copy">
            <view class="club-name-row">
              <text class="discover-name" @longpress.stop="copying.hold(club.name)">{{club.name}}</text>
            </view>
            <view class="club-badges">
              <text v-if="club.id==='official'" class="official-mark">官方</text>
              <text class="club-services">{{club.services}}</text>
            </view>
            <text class="club-games">{{club.games}}</text>
            <view class="club-meta">
              <text v-if="club.favoriteCount!=null" class="favorite-count">{{club.favoriteCount}} 收藏</text>
              <view class="club-number" @longpress.stop="copying.hold(club.clubNo)">
                <text class="id-label">ID</text>{{club.clubNo}}
              </view>
              <view v-if="club.memberCount!=null" class="member-count" :aria-label="club.memberCount+'位成员'">
                <UniIcons type="personadd" color="currentColor" :size="15"/>{{club.memberCount}}
              </view>
            </view>
          </view>
        </view>
        <button class="discover-action save-club"
          hover-class="club-pressed" role="button" tabindex="0" :aria-pressed="followed.includes(club.id)"
          :aria-disabled="!!saving" :aria-label="(followed.includes(club.id)?'取消收藏':'收藏')+club.name" @tap="follow(club.id)">
          <view class="favorite-mark" :class="{'is-saved':followed.includes(club.id)}" aria-hidden="true"/>
        </button>
      </view>
    </view>
    <view v-else class="discover-list member-list">
      <view v-for="row in visibleMembers" :key="row.profile.id" class="discover-member discover-action discover-card"
        role="button" tabindex="0" hover-class="club-card-pressed" :hover-stay-time="70"
        :aria-label="'查看'+row.profile.name+'的资料，'+escortStatus(row.profile)+(row.clubs?'，'+row.clubs:'')"
        @touchstart="copying.begin()" @tap="openMember(row.profile,row.preferred)">
        <view class="member-heading">
          <view class="member-portrait">
            <EscortAvatar :profile="row.profile"/>
          </view>
          <view class="discover-copy">
            <view class="member-name-row">
              <text class="discover-name" @longpress.stop="copying.hold(row.profile.name)">{{row.profile.name}}</text>
              <view v-if="row.profile.id!==identity.session?.playerId" class="card-follow" @tap.stop>
                <MemberFollow compact :profile-id="row.profile.id" :name="row.profile.name" :following="row.profile.following"
                  @change="updateFollow(row.profile.id,$event)"/>
              </view>
            </view>
            <view class="member-services">
              <button v-for="type in row.types" :key="type" class="member-service discover-action" role="button" tabindex="0"
                hover-class="club-pressed" hover-stop-propagation :aria-label="'查看'+row.profile.name+(serviceTypeLabels[type])+'服务'"
                @tap.stop="openMember(row.profile,type)">
                <view class="service-badge" :class="{escort:type==='escort'}">
                  {{serviceTypeLabels[type]}}<view class="service-chevron"><UniIcons type="right" :size="11" color="currentColor"/></view>
                </view>
              </button>
              <view v-if="row.profile.voiceUrl" class="member-voice">
                <VoicePlayer compact :url="row.profile.voiceUrl" :duration="row.profile.voiceDurationMs"/>
              </view>
            </view>
            <view class="member-line">
              <text>{{row.games}}</text>
              <view class="member-state" :class="{available:row.profile.available}">
                <view v-if="row.profile.available" class="bolt" aria-hidden="true"/>{{escortStatus(row.profile)}}
              </view>
            </view>
            <view v-if="row.clubs" class="member-line" @longpress.stop="copying.hold(row.clubs)"><text>{{row.clubs}}</text></view>
          </view>
        </view>
        <view v-if="row.profile.bio||row.price" class="member-footer">
          <text class="member-intro">{{row.profile.bio}}</text>
          <view v-if="row.price" class="member-price">{{row.price}}<text class="price-unit">/{{row.unit}}起</text></view>
        </view>
      </view>
    </view>
    <button v-if="limit<count" class="discover-action list-state" role="button" tabindex="0"
      hover-class="club-pressed" @tap="loadMore">上拉加载更多</button>
    <view v-else-if="count>DIRECTORY_PAGE_SIZE" class="list-state">{{!isClubs&&count>=200?'可搜索昵称查找其他成员':'已加载全部'}}</view>
  </view>
</template>

<style scoped lang="scss">
@use "../styles/press-feedback";
@use "../styles/favorite-mark";
.home-directory {color:var(--club-text);}
.directory-head,.club-name-row,.club-badges,.member-name-row,.member-state,
.club-meta,.club-number,.member-count,.favorite-count,.member-services,.member-service,.service-badge,
.member-line,.save-club,.member-footer {display:flex;align-items:center;}
.directory-total,.list-state,.member-state,.club-games,.member-intro,.price-unit {color:var(--club-secondary);}
.directory-head {justify-content:space-between;margin:22px 0 12px;font-size:22px;font-weight:700;}
.directory-total {font-size:13px;font-weight:400;}
.discover-card {position:relative;box-sizing:border-box;border:0;border-radius:var(--club-radius);background:var(--club-surface);}
.discover-action {cursor:pointer;}
.discover-action:focus-visible {outline:2px solid var(--club-primary);outline-offset:2px;}
.discover-copy {min-width:0;flex:1;display:flex;flex-direction:column;justify-content:center;}
.club-name-row,.member-name-row,.club-meta,.member-footer {justify-content:space-between;gap:6px;}
.discover-name,.club-games {display:-webkit-box;-webkit-box-orient:vertical;-webkit-line-clamp:2;overflow:hidden;min-width:0;overflow-wrap:anywhere;}
.discover-name {font-weight:680;font-size:17px;line-height:1.32;text-wrap:balance;}
.list-state {display:block;min-height:44px;width:100%;text-align:center;padding:22px 0;font-size:13px;}

// Reserve a separate column for saving so long names never sit underneath the control.
.discover-list {display:flex;flex-direction:column;gap:0;border-radius:var(--club-radius);overflow:hidden;background:var(--club-surface);}
.discover-club {display:flex;align-items:center;border-radius:0;}
.discover-club + .discover-club {border-top:1px solid var(--club-border);}
.club-entry {display:flex;gap:13px;align-items:flex-start;flex:1;min-width:0;padding:18px 0 18px 16px;}
.club-entry-pressed .discover-name {color:var(--club-primary);}
.discover-list .discover-action:focus-visible {outline-offset:-3px;}
.club-cover {
  flex:none;display:flex;justify-content:center;align-items:center;
  width:62px;height:62px;overflow:hidden;border-radius:19px;
  background:var(--club-tint);color:var(--club-primary);
}
.cover-0 {background:var(--club-wash);color:var(--club-link);}
.cover-2 {background:var(--club-raised);color:var(--club-text);}
.cover-brand {background:var(--club-bg);}
.club-emblem {width:100%;height:100%;}
.cover-letters {font-size:21px;font-weight:700;letter-spacing:.5px;}
.save-club {align-self:flex-start;flex:none;margin:8px 6px 0 0;width:44px;height:44px;justify-content:center;}
.save-club .favorite-mark {width:21px;height:21px;}
.favorite-count,.member-count,.club-number {gap:4px;font-size:12px;font-variant-numeric:tabular-nums;}
.club-name-row {align-items:baseline;}
.club-badges {gap:7px;margin:5px 0;flex-wrap:wrap;}
.official-mark,.club-services {font-size:13px;line-height:1.5;color:var(--club-primary);font-weight:600;}
.club-services {color:var(--club-text);font-weight:450;}
.club-games {font-size:13px;line-height:1.55;margin-bottom:8px;}
.club-meta {flex-wrap:wrap;gap:6px 12px;justify-content:flex-start;color:var(--club-secondary);}
.id-label {font-size:11px;font-weight:600;}

.member-list {overflow:visible;background:transparent;gap:23px;padding:9px 0 4px;}
.discover-member {padding:12px 12px 11px;box-shadow:0 3px 12px rgba(16,39,33,.045);}
.member-heading {display:flex;align-items:stretch;gap:12px;}
.member-portrait {
  --escort-avatar-size:min(31vw,156px);--escort-avatar-height:min(33vw,166px);--escort-avatar-radius:18px;
  --escort-avatar-font:clamp(32px,10vw,52px);
  --escort-avatar-bg:var(--club-raised);
  width:var(--escort-avatar-size);flex:none;margin-top:-21px;position:relative;
}
.member-voice {margin-left:auto;flex:none;}
.member-name-row {align-items:center;min-height:32px;margin-top:-6px;}
.card-follow {flex:none;margin:-4px 0 -2px;}
.member-state {flex:none;margin-left:auto;gap:3px;font-size:12px;white-space:nowrap;}
.member-state.available {color:var(--club-success);}
.bolt {width:7px;height:7px;border-radius:50%;background:currentColor;}
.member-services {gap:0 4px;margin:-2px 0;flex-wrap:wrap;}
.member-service {min-height:44px;min-width:42px;justify-content:center;font-size:12px;font-weight:500;white-space:nowrap;flex:none;}
.service-chevron {display:flex;align-items:center;}
.service-badge {gap:1px;border-radius:var(--club-pill);padding:5px 6px 5px 9px;color:var(--club-primary);background:var(--club-tint);}
.service-badge.escort {color:var(--club-link);background:var(--club-wash);}
.member-line {gap:7px;font-size:13px;line-height:1.6;color:var(--club-text);}
.member-line > text,.member-intro {min-width:0;overflow:hidden;white-space:nowrap;text-overflow:ellipsis;}
.member-footer {margin-top:11px;gap:10px;min-height:24px;}
.member-intro {font-size:13px;line-height:1.5;}
.member-price {flex:none;max-width:100%;overflow-wrap:anywhere;color:var(--club-text);font-size:20px;font-weight:680;font-variant-numeric:tabular-nums;}
.price-unit {font-size:11px;font-weight:400;margin-left:3px;}
@media(max-width:370px){
  .service-chevron {display:none;}
  .member-service {min-width:38px;}
  .service-badge {padding:2px 6px;}
}
@media(max-width:350px){
  .club-entry {padding-left:10px;}
  .club-cover {width:48px;height:48px;border-radius:14px;}
  .cover-letters {font-size:17px;}
  .discover-member {padding:11px 9px 9px;}
  .club-entry,.member-heading,.member-footer {gap:8px;}
  .discover-name {font-size:15px;}
  .club-number,.member-count,.favorite-count,.member-state {gap:2px;font-size:11px;}
  .member-service {font-size:11px;}
  .member-line,.member-intro {font-size:12px;}
  .member-price {font-size:18px;}
}
</style>
