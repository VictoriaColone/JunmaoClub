<script setup lang="ts">
import MemberFollow from '../../components/MemberFollow.vue';
import VoicePlayer from '../../components/VoicePlayer.vue';
import ReservationNotice from '../../components/ReservationNotice.vue';
import MiniSharePreview from '../../components/MiniSharePreview.vue';
import {enableSharing,isTimelinePreview,shareHome,shareMember,shareTimeline} from '../../services/mini-share';
import {isIosMini,reservationOnly,visibleProducts} from '../../services/order-platform';
import {copyText} from '../../services/display';
import {memberDefaultType} from '../../services/club-page';
import {stopVoice} from '../../services/voice';
import {backToParent} from '../../services/navigation';
import { computed, ref, watch } from 'vue';
import { onHide, onLoad, onResize, onShareAppMessage, onShareTimeline, onShow, onUnload } from '@dcloudio/uni-app';
import { qualifiedGames, type EscortProfile, type Game, type Product, type ServiceType } from '@stellar/core';
import UniIcons from '@club-ui/uni-icons/uni-icons.vue';
import EscortAvatar from '../../components/EscortAvatar.vue';
import { accountServiceAvailable, api, useIdentity } from '../../store';
import { accountHeaderStyle, accountPageStyle, getPlatformLayout } from '../../services/platform';
import { canRecruitMember, escortProducts, escortStatus, scopedMember } from '../../services/escort-catalog';
import { orderAmount } from '../../services/mobile-amounts';
import { useRecruitmentEntry } from '../../services/recruitment-entry';
import { useButtonKeys } from '../../services/button-keys';

useButtonKeys('.escort-detail uni-button[role="button"]');
const identity=useIdentity();
const recruitment=useRecruitmentEntry();
const layout=ref(getPlatformLayout());
const id=ref(''), gameId=ref('all'), type=ref<ServiceType>('hourly');
const clubIds=ref<string[]|null>(null);
const member=ref<EscortProfile|null>(null), products=ref<Product[]>([]), games=ref<Game[]>([]);
const ownProfile=computed(()=>!!member.value&&member.value.id===identity.session?.playerId);
const selected=ref(''), loading=ref(true), error=ref(''), navigating=ref(false);
const preview=isTimelinePreview();
const autoType=ref(false);
function updateFollow(value:boolean){
  if(member.value)member.value.following=value;
}
const hideProducts=ref(false);
const share=computed(()=>member.value?shareMember(member.value.id,gameId.value,type.value):null);
onShareAppMessage(()=>share.value?.friend??shareHome());
onShareTimeline(()=>share.value?.timeline??shareTimeline());
let revision=0, visible=false;
const options=computed(()=>member.value ? escortProducts(member.value,products.value,gameId.value,type.value) : []);
const bookable=computed(()=>member.value&&choice.value&&choice.value.checkoutEnabled!==false&&canRecruitMember(member.value,choice.value,identity.session?.playerId));
const choice=computed(()=>options.value.length===1 ? options.value[0] : options.value.find(p=>p.id===selected.value));
const gameName=(id:string)=>games.value.find(game=>game.id===id)?.name || id;
const qualifiedGameNames=computed(()=>{
  if(!member.value) return '';
  const supported=qualifiedGames(member.value,type.value);
  return games.value.filter(game=>supported.includes(game.id)).map(game=>game.name).join(' · ');
});
onLoad(query=>{
  enableSharing();
  if(query?.from==='timeline'&&!preview){uni.reLaunch({url:'/pages/index/index'});return;}
  const key=String(query?.id||''), game=String(query?.game||'all');
  if(query?.clubs)clubIds.value=String(query.clubs).split(',').filter(value=>/^[A-Za-z0-9_-]{1,48}$/.test(value));
  if(/^[A-Za-z0-9_-]{1,48}$/.test(key) && /^[A-Za-z0-9_-]{1,24}$/.test(game) && ['hourly','escort','auto'].includes(String(query?.type))){
    id.value=key; gameId.value=game; autoType.value=query?.type==='auto'; if(!autoType.value)type.value=query!.type as ServiceType;
  }
});
async function load() {
  const request=++revision;
  loading.value=true; error.value='';member.value=null;
  try{
    if(!id.value) throw new Error('护航者资料链接无效');
    if(accountServiceAvailable && !identity.session) await identity.restore();
    if(request!==revision) return;
    const ios=isIosMini();
    const current=ios?api.settings():null;
    const [publicProfile,catalog,allGames,settings]=await Promise.all([api.escort(id.value),
      visibleProducts(current,()=>api.products()),api.games(),current]);
    if(request!==revision) return;
    hideProducts.value=reservationOnly(settings,ios);
    if(autoType.value)type.value=memberDefaultType(publicProfile,catalog,clubIds.value);
    const profile=scopedMember(publicProfile,clubIds.value,gameId.value,type.value);
    if(!profile)throw new Error('该成员当前没有符合条件的服务');
    const qualified=qualifiedGames(profile,type.value);
    const matchesGame=allGames.some(game=>qualified.includes(game.id)&&(gameId.value==='all'||game.id===gameId.value));
    if(profile.id!==id.value || !matchesGame) throw new Error('该护航者当前无可查看的公开资料');
    member.value=profile; products.value=catalog; games.value=allGames;
    if(!options.value.some(p=>p.id===selected.value)) selected.value='';
  }catch(cause){if(request===revision) error.value=cause instanceof Error?cause.message:'资料暂时无法加载';}
  finally{if(request===revision) loading.value=false;}
}
watch(()=>identity.session?.userId,()=>{selected.value='';if(visible) void load();});
onShow(()=>{if(!preview){visible=true;navigating.value=false;void load();}});
function hide(){visible=false;revision++;}
onHide(()=>{stopVoice();hide();});onUnload(hide);
onResize(()=>{layout.value=getPlatformLayout();});
function back(){backToParent();}
async function book() {
  if(!bookable.value||!member.value || !choice.value || navigating.value) return;
  navigating.value=true;
  try{await recruitment.enter(choice.value.id,member.value.id);}
  catch(cause){uni.showToast({title:cause instanceof Error?cause.message:'暂时无法确认招募资格，请重试',icon:'none'});}
  finally{navigating.value=false;}
}
</script>

<template>
  <MiniSharePreview v-if="preview" :member-id="id"/>
  <view v-else class="account-subpage escort-detail" :style="accountPageStyle(layout)">
    <view class="account-subpage-nav" :style="accountHeaderStyle(layout)">
      <button class="account-subpage-back" hover-class="club-pressed" role="button" tabindex="0" aria-label="返回上一页" @tap="back"><UniIcons type="arrow-left" :size="22" color="currentColor"/></button>
      <view class="account-subpage-title">护航者详情</view>
    </view>
    <scroll-view class="account-subpage-scroll" scroll-y>
      <view class="account-subpage-body escort-body">
        <view v-if="loading" class="escort-card state" role="status">正在加载护航者资料…</view>
        <view v-else-if="error" class="escort-card state" role="alert">{{error}}<button class="retry" hover-class="club-pressed" role="button" tabindex="0" @tap="load">重新加载</button></view>
        <template v-else-if="member">
          <view class="escort-card">
            <view class="profile-head">
              <EscortAvatar :profile="member"/>
              <view class="profile-heading">
                <view class="profile-name" @longpress.stop="copyText(member.name)">{{member.name}}</view>
                <text class="profile-status" :class="{ready:member.available}">{{escortStatus(member)}}</text>
              </view>
              <MemberFollow v-if="!ownProfile" :profile-id="member.id" :name="member.name" :following="member.following"
                @change="updateFollow"/>
            </view>
            <view v-if="qualifiedGameNames" class="profile-qualification">{{type==='hourly'?'组队服务':'护航服务'}} · {{qualifiedGameNames}}</view>
            <view v-if="member.voiceUrl" class="profile-voice">
              <VoicePlayer :url="member.voiceUrl" :duration="member.voiceDurationMs"/>
            </view>
            <view class="bio">{{member.bio || '暂未填写公开简介'}}</view>
          </view>
          <ReservationNotice v-if="hideProducts&&!ownProfile"/>
          <view v-else-if="!ownProfile" class="escort-card">
            <view class="section-title">{{options.length>1?'选择招募服务':'招募服务'}}</view>
            <view v-if="options.length" role="group" aria-label="招募服务">
              <button v-for="item in options" :key="item.id" role="button" tabindex="0" hover-class="club-pressed"
                class="product-row" :aria-pressed="choice?.id===item.id" :class="{chosen:choice?.id===item.id}" @tap="selected=item.id">
                <view class="product-text"><text class="product-title">{{item.title}}</text><text>{{item.sellerName}} · {{gameName(item.gameId)}}</text></view>
                <text class="product-price">{{orderAmount(item.price)}}<text>/{{type==='hourly'?'小时':'份'}}</text></text>
                <view v-if="options.length>1" class="radio" :class="{selected:choice?.id===item.id}" aria-hidden="true"/>
              </button>
            </view>
            <text v-else class="state">暂无匹配的在售服务</text>
          </view>
        </template>
      </view>
    </scroll-view>
    <view v-if="member&&!ownProfile&&!error&&!loading&&!hideProducts" class="escort-footer">
      <text v-if="member.available && options.length" class="footer-note">付款后由该成员确认接单</text>
      <button class="invite" hover-class="club-pressed" role="button" tabindex="0" :disabled="!bookable||navigating" @tap="book">
        {{!member.available?'该成员已暂停接单':!options.length?'暂无可招募服务':!choice?'请先选择服务':choice.checkoutEnabled===false?'暂未开放':!bookable?'该成员暂不可选':'发起招募'}}
      </button>
    </view>
  </view>
</template>

<style scoped lang="scss">
@use "../../styles/account-layout";
.escort-body { display:grid; gap:14px; }
.escort-card { padding:18px; border:1px solid var(--club-border); border-radius:var(--club-radius); background:var(--club-surface); }
.profile-head { display:flex; gap:14px; align-items:center; --escort-avatar-size:62px; --escort-avatar-font:27px; }
.profile-heading,.product-text { flex:1; min-width:0; }
.profile-name { overflow-wrap:anywhere; font-size:22px; font-weight:720; }
.profile-status,.profile-qualification,.state,.footer-note,.product-text>text:last-child { color:var(--club-secondary); }
.profile-status,.profile-qualification,.footer-note { font-size:13px; line-height:1.6; }
.profile-status.ready,.product-price { color:var(--club-primary); }
.profile-qualification { margin-top:15px; }
.profile-voice { margin-top:14px; }
.bio { margin-top:12px; padding-top:12px; border-top:1px solid var(--club-border); line-height:1.65; overflow-wrap:anywhere; white-space:pre-wrap; }
.section-title { margin-bottom:10px; font-size:16px; font-weight:700; }
.product-row { display:flex; align-items:center; gap:8px; width:100%; min-height:56px; padding:10px; border:1px solid var(--club-border); border-radius:var(--club-radius-sm); text-align:left; }
.product-row + .product-row { margin-top:8px; }
.product-row.chosen { border-color:var(--club-primary); background:var(--club-green-bg); }
.product-text>text { display:block; overflow-wrap:anywhere; }
.product-title,.product-price { font-size:15px; font-weight:650; }
.product-price { white-space:nowrap; }
.product-price text,.product-text>text:last-child { font-size:12px; font-weight:400; }
.radio { width:16px; height:16px; border:1px solid var(--club-secondary); border-radius:50%; flex:none; }
.radio.selected { border:5px solid var(--club-primary); }
.escort-footer { padding:10px 18px calc(12px + var(--club-safe-bottom,env(safe-area-inset-bottom,0px))); border-top:1px solid var(--club-border); background:var(--club-surface); }
.footer-note { display:block; margin-bottom:6px; }
.invite { display:flex; align-items:center; justify-content:center; width:100%; min-height:46px; background:var(--club-primary); color:var(--club-bg); font-weight:700; border-radius:var(--club-radius-sm); }
.retry { display:block; min-height:44px; padding:0 8px; color:var(--club-primary); }
.escort-detail button:focus-visible { outline:2px solid var(--club-primary); outline-offset:2px; }
</style>
