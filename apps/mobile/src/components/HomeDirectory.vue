<script setup lang="ts">
import {computed,onUnmounted,ref,watch} from 'vue';
import {qualifiedGames,type EscortProfile,type Game,type ServiceType} from '@stellar/core';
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
  if(offers.some(o=>o.serviceType==='hourly'))services.push('组队');
  if(offers.some(o=>o.serviceType==='escort'))services.push('护航');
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
    <view v-if="!clubId" class="directory-search">
      <UniIcons type="search" color="#a2aaba" :size="19"/>
      <input @touchstart.stop v-model="keyword" maxlength="60" confirm-type="search"
        :aria-label="isClubs?'搜索俱乐部名称或 ID':'搜索成员昵称'" :placeholder="isClubs?'搜索俱乐部名称或 ID':'搜索成员昵称'"
        placeholder-class="discover-placeholder"/>
      <button v-if="keyword" class="discover-action clear-query" role="button" tabindex="0" aria-label="清空搜索"
        hover-class="club-pressed" @tap="keyword=''"><UniIcons type="clear" color="#a2aaba" :size="17"/></button>
    </view>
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
        <view class="club-entry discover-action" role="button" tabindex="0" hover-class="club-card-pressed"
          :aria-label="'进入'+club.name+'主页'" @touchstart="copying.begin()" @tap="openClub(club.id)">
          <view class="club-cover" :class="club.id==='official'?'cover-brand':club.theme" aria-hidden="true">
            <view class="cover-stripes"/>
            <image v-if="club.id==='official'" class="club-emblem" :src="junmaoIcon" mode="aspectFill"/>
            <text v-else class="cover-letters">{{club.letters}}</text>
          </view>
          <view class="discover-copy">
            <view class="club-name-row">
              <text class="discover-name" @longpress.stop="copying.hold(club.name)">{{club.name}}</text>
              <text v-if="club.favoriteCount!=null" class="favorite-count">{{club.favoriteCount}} 收藏</text>
            </view>
            <view class="club-badges">
              <text v-if="club.id==='official'" class="official-mark">官方</text>
              <text class="club-services">{{club.services}}</text>
            </view>
            <text class="club-games">{{club.games}}</text>
            <view class="club-meta">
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
                hover-class="club-pressed" hover-stop-propagation :aria-label="'查看'+row.profile.name+(type==='hourly'?'组队':'护航')+'服务'"
                @tap.stop="openMember(row.profile,type)">
                <view class="service-badge" :class="{escort:type==='escort'}">
                  {{type==='hourly'?'组队':'护航'}}<view class="service-chevron"><UniIcons type="right" :size="11" color="currentColor"/></view>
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
.home-directory {margin-top:-4px;color:var(--club-text);}
.directory-head,.directory-search,.clear-query,.club-name-row,.club-badges,.member-name-row,.member-state,
.club-meta,.club-number,.member-count,.favorite-count,.member-services,.member-service,.service-badge,
.member-line,.save-club,.member-footer {display:flex;align-items:center;}
.directory-search {gap:8px;min-height:44px;padding-left:12px;background:var(--club-surface);border:1px solid var(--club-border);border-radius:12px;}
.directory-search input {flex:1;min-width:0;min-height:42px;font-size:14px;color:var(--club-text);}
.discover-placeholder,.directory-total,.list-state,.member-state,.club-games,.member-intro,.price-unit {color:var(--club-secondary);}
.clear-query {width:44px;height:44px;justify-content:center;}
.directory-head {justify-content:space-between;margin:22px 0 12px;font-size:19px;font-weight:750;}
.directory-total {font-size:13px;font-weight:400;}
.discover-list {display:flex;flex-direction:column;gap:12px;}
.discover-card {position:relative;box-sizing:border-box;border:1px solid var(--club-border);border-radius:var(--club-radius);background:var(--club-surface);}
.discover-action {cursor:pointer;}
.discover-action:focus-visible {outline:2px solid var(--club-primary);outline-offset:2px;}
.discover-copy {min-width:0;flex:1;display:flex;flex-direction:column;justify-content:center;}
.club-name-row,.member-name-row,.club-meta,.member-footer {justify-content:space-between;gap:6px;}
.discover-name,.club-games {display:-webkit-box;-webkit-box-orient:vertical;-webkit-line-clamp:2;overflow:hidden;min-width:0;overflow-wrap:anywhere;}
.discover-name {font-weight:700;font-size:16px;line-height:1.32;text-wrap:balance;}
.list-state {display:block;width:100%;text-align:center;padding:22px 0;font-size:13px;}

/* The heart and cover share the same edge, but have separate tap targets. */
.discover-club {--cover-width:min(39vw,206px);--inset:11px;}
.club-entry {display:flex;gap:12px;align-items:stretch;padding:var(--inset);border-radius:inherit;}
.club-cover {
  --ink:#d4ccff;--tint:#7d63d3;--base:#322865;
  flex:none;display:flex;justify-content:center;align-items:center;position:relative;
  width:var(--cover-width);min-height:min(26vw,138px);overflow:hidden;border-radius:10px;
  background:radial-gradient(ellipse at 14% 110%,var(--tint),transparent 70%),linear-gradient(120deg,var(--base),#10151f);
  color:var(--ink);
}
.cover-0 {--ink:#b8f7ed;--tint:#148c87;--base:#124344;}
.cover-2 {--ink:#d1e6ff;--tint:#366ecf;--base:#1e3261;}
.cover-brand {--ink:#ffe1a1;--tint:#876039;--base:#45321e;}
.cover-stripes {position:absolute;inset:0;overflow:hidden;background:linear-gradient(124deg,transparent 23%,#ffffff10 23% 33%,transparent 33% 66%,#ffffff0d 66% 83%,transparent 83%);}
.cover-stripes::before,.cover-stripes::after {position:absolute;content:'';width:64%;height:150%;top:-26%;left:15%;transform:skew(-34deg);border:1px solid currentColor;opacity:.28;}
.cover-stripes::after {width:47%;left:27%;opacity:.14;}
.club-emblem {width:min(17vw,80px);height:min(17vw,80px);border-radius:50%;border:1px solid #ffe3b860;}
.cover-letters {position:relative;font-size:clamp(26px,8vw,44px);font-weight:900;transform:skew(-8deg);letter-spacing:1px;text-shadow:0 3px 0 var(--base);}
.save-club {position:absolute;top:var(--inset);left:calc(var(--inset) + var(--cover-width) - 44px);width:44px;height:44px;justify-content:center;color:white;}
.save-club .favorite-mark {width:17px;height:17px;transform:translate(4px,-4px);filter:drop-shadow(0 1px 2px #0a0d16b3);}
.favorite-count {color:var(--club-secondary);}
.favorite-count,.member-count,.club-number {flex:none;gap:4px;white-space:nowrap;font-size:12px;font-variant-numeric:tabular-nums;}
.club-name-row {align-items:baseline;}
.club-badges {gap:5px;margin:6px 0;}
.official-mark,.club-services {font-size:11px;line-height:19px;color:var(--club-primary);background:var(--club-green-bg);border-radius:6px;padding:0 6px;}
.club-services {color:var(--club-purple);background:var(--club-purple-bg);}
.club-games {font-size:12px;line-height:1.5;margin-bottom:8px;text-wrap:balance;}
.club-meta {margin-top:auto;color:#d7dce6;}
.id-label {width:19px;line-height:19px;border-radius:50%;text-align:center;font-size:10px;font-weight:600;color:#d3daec;background:#343b4d;}

.member-list {padding-top:7px;gap:21px;}
.discover-member {padding:12px 12px 10px;background:linear-gradient(122deg,transparent 73%,#b69afa06 73% 81%,transparent 81%),var(--club-surface);}
.member-heading {display:flex;align-items:stretch;gap:12px;}
.member-portrait {
  --escort-avatar-size:min(31vw,156px);--escort-avatar-height:min(33vw,166px);
  --escort-avatar-font:clamp(32px,10vw,52px);
  --escort-avatar-bg:#242735;
  width:var(--escort-avatar-size);flex:none;margin-top:-19px;
}
.member-voice {margin-left:auto;flex:none;}
.member-name-row {align-items:center;min-height:32px;margin-top:-10px;}
.card-follow {flex:none;margin:-4px 0 -2px;}
.member-state {flex:none;margin-left:auto;gap:3px;font-size:12px;white-space:nowrap;}
.member-state.available {color:var(--club-primary);}
.bolt {width:9px;height:13px;background:currentColor;clip-path:polygon(45% 0,100% 0,65% 41%,100% 41%,20% 100%,35% 55%,0 55%);}
.member-services {gap:0 4px;margin:-2px 0;flex-wrap:wrap;}
.member-service {min-height:44px;min-width:42px;justify-content:center;font-size:12px;font-weight:500;white-space:nowrap;flex:none;}
.service-chevron {display:flex;align-items:center;}
.service-badge {gap:1px;border-radius:6px;padding:2px 3px 2px 6px;color:var(--club-purple);background:var(--club-purple-bg);border:1px solid #c4afff26;}
.service-badge.escort {color:#ffcf8a;background:#ffbf7010;border-color:#ffc67738;}
.member-line {gap:7px;font-size:13px;line-height:1.6;color:#d3d8e3;}
.member-line::before {content:'';width:4px;height:4px;border-radius:2px;background:var(--club-purple);flex:none;}
.member-line text,.member-intro {min-width:0;overflow:hidden;white-space:nowrap;text-overflow:ellipsis;}
.member-footer {margin-top:11px;gap:10px;min-height:24px;}
.member-intro {font-size:13px;line-height:1.5;}
.member-price {flex:none;white-space:nowrap;color:var(--club-primary);font-size:20px;font-weight:750;font-variant-numeric:tabular-nums;}
.price-unit {font-size:11px;font-weight:400;margin-left:3px;}
@media(max-width:370px){
  .service-chevron {display:none;}
  .member-service {min-width:38px;}
  .service-badge {padding:2px 6px;}
}
@media(max-width:350px){
  .discover-club {--inset:9px;--cover-width:36vw;}
  .discover-member {padding:11px 9px 9px;}
  .club-entry,.member-heading,.member-footer {gap:8px;}
  .discover-name {font-size:15px;}
  .club-number,.member-count,.favorite-count,.member-state {gap:2px;font-size:11px;}
  .member-service {font-size:11px;}
  .member-line,.member-intro {font-size:12px;}
  .member-price {font-size:18px;}
}
</style>
