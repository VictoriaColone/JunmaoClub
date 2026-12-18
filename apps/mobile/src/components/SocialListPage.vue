<script setup lang="ts">
import {computed,onUnmounted,ref,watch} from 'vue';
import {type Game,type SocialCard,type SocialList} from '@stellar/core';
import UniIcons from '@club-ui/uni-icons/uni-icons.vue';
import MemberFollow from './MemberFollow.vue';
import HomeDirectory from './HomeDirectory.vue';
import {accountServiceAvailable,api,useIdentity} from '../store';
import {backToParent} from '../services/navigation';
import {loginForSocial,memberLink} from '../services/club-page';
import {provideCatalogClubs} from '../services/use-catalog-clubs';
import {previewPicture,copyGesture} from '../services/display';
import {accountHeaderStyle,accountPageStyle,getPlatformLayout} from '../services/platform';
import {useButtonKeys} from '../services/button-keys';

defineOptions({options:{styleIsolation:'apply-shared'}});
const props=defineProps<{kind:SocialList|'favorites';visit:number}>();
const title={following:'我的关注',fans:'我的粉丝',favorites:'我的收藏'}[props.kind];
const identity=useIdentity(),copying=copyGesture();
const layout=ref(getPlatformLayout()),owner=computed(()=>identity.session?.userId);
const favorites=props.kind==='favorites'?provideCatalogClubs():null;
const directory=ref<InstanceType<typeof HomeDirectory>>();
const items=ref<SocialCard[]>([]),games=ref<Game[]>([]),cursor=ref('');
const busy=ref(false),pulling=ref(false),error=ref(''),saving=ref('');
let revision=0;
useButtonKeys('.my-network .network-action');
watch(owner,()=>{
  items.value=[];cursor.value='';saving.value='';
});
async function load(next=false){
  if(saving.value||next&&(!cursor.value||busy.value))return;
  const token=++revision;
  busy.value=true;error.value='';
  try{
    if(accountServiceAvailable&&!owner.value)await identity.restore();
    const user=owner.value;
    if(token!==revision||!user)return;
    if(props.kind==='favorites'){
      const [allGames]=await Promise.all([api.games(),directory.value?.refresh()??favorites?.refreshClubs()]);
      if(token===revision&&owner.value===user)games.value=allGames;
      return;
    }
    const result=await api.socialList(props.kind,next?cursor.value:undefined);
    if(token!==revision||owner.value!==user)return;
    if(result.userId!==user)throw new Error('账号已变化，请重新登录');
    const merged=new Map((next?items.value:[]).map(row=>[row.id,row]));
    for(const card of result.items)merged.set(card.id,card);
    items.value=Array.from(merged.values());
    cursor.value=result.nextCursor||'';
  }catch(cause){
    if(token===revision)error.value=cause instanceof Error?cause.message:'加载失败，请重试';
  }finally{
    if(token===revision){busy.value=false;pulling.value=false;}
  }
}
watch(()=>props.visit,visit=>{layout.value=getPlatformLayout();if(visit)void load();},{immediate:true});
onUnmounted(()=>{revision++;});
function refresh(){if(!busy.value&&!saving.value){pulling.value=true;void load();}}
function more(){if(favorites)directory.value?.loadMore();else if(!error.value)void load(true);}
function open(card:SocialCard){
  if(card.member&&!copying.consume())uni.navigateTo({url:memberLink(card.id)});
}
function changed(card:SocialCard,following:boolean){
  if(!following&&props.kind==='following'){
    items.value=items.value.filter(v=>v.id!==card.id);
    if(!items.value.length&&cursor.value)void load(true);
  }else card.following=following;
}
</script>

<template>
  <view class="account-subpage my-network" :style="accountPageStyle(layout)">
    <view class="account-subpage-nav" :style="accountHeaderStyle(layout)">
      <button class="account-subpage-back network-action" hover-class="club-pressed" role="button" tabindex="0"
        aria-label="返回上一页" @tap="backToParent('/pages/index/index?tab=me')"><UniIcons type="arrow-left" :size="22" color="currentColor"/></button>
      <view class="account-subpage-title">{{title}}</view>
    </view>
    <scroll-view class="account-subpage-scroll" scroll-y refresher-enabled :refresher-triggered="pulling"
      refresher-default-style="white" refresher-background="#191d26" @refresherrefresh="refresh" @scrolltolower="more">
      <view class="account-subpage-body">
        <view v-if="error" class="network-state" role="alert">{{error}}
          <button class="network-action" role="button" tabindex="0" hover-class="club-pressed" @tap="load()">重新加载</button>
        </view>
        <view v-else-if="!owner&&!busy" class="network-state">
          请登录后查看
          <button class="network-action" role="button" tabindex="0" hover-class="club-pressed" @tap="loginForSocial">去登录</button>
        </view>
        <HomeDirectory v-else-if="kind==='favorites'&&owner" ref="directory" :games="games" tab="favorites" reservation-only/>
        <template v-else>
          <view v-for="person in items" :key="person.id" class="person">
            <button v-if="person.avatar" role="button" tabindex="0" aria-label="查看头像" class="network-action portrait"
              hover-class="club-pressed" @tap.stop="previewPicture(person.avatar)">
              <image class="photo" :src="person.avatar" mode="aspectFill" lazy-load/>
            </button>
            <view v-else class="portrait">{{person.name.slice(0,1)}}</view>
            <view class="network-action name" :role="person.member?'button':undefined" :tabindex="person.member?0:-1"
              hover-class="club-pressed" @touchstart="copying.begin()" @longpress.stop="copying.hold(person.name)" @tap="open(person)">
              <text>{{person.name}}</text>
              <text v-if="person.member" class="detail">查看达人资料 <UniIcons type="right" :size="12" color="currentColor"/></text>
            </view>
            <MemberFollow :profile-id="person.id" :name="person.name" :fan="kind==='fans'" :following="person.following"
              :disabled="busy||!!saving" @saving="saving=$event?person.id:''" @change="changed(person,$event)"/>
          </view>
          <view v-if="busy" class="network-state" role="status">正在加载…</view>
          <button v-else-if="cursor" class="network-state network-action" role="button" tabindex="0" hover-class="club-pressed" @tap="more">加载更多</button>
          <view v-else-if="!items.length" class="network-state">{{kind==='fans'?'暂时还没有粉丝':'还没有关注的用户'}}</view>
        </template>
      </view>
    </scroll-view>
  </view>
</template>

<style scoped lang="scss">
@use "../styles/account-layout";
.person {display:flex;align-items:center;gap:12px;padding:14px;margin-bottom:12px;border:1px solid var(--club-border);border-radius:var(--club-radius);background:var(--club-surface);}
.portrait,.network-state button {display:flex;align-items:center;justify-content:center;min-height:44px;margin:0;padding:0;}
.portrait {width:54px;height:54px;flex:none;overflow:hidden;border-radius:16px;color:var(--club-violet,#c4afff);background:var(--club-bg);font-size:22px;font-weight:650;}
.photo {width:100%;height:100%;}
.name {flex:1;display:flex;flex-direction:column;align-items:flex-start;justify-content:center;gap:4px;min-height:44px;min-width:0;overflow-wrap:anywhere;font-size:16px;font-weight:650;}
.detail {font-size:12px;color:var(--club-secondary);font-weight:400;}
.network-state {text-align:center;padding:40px 12px;color:var(--club-secondary);font-size:14px;}
.network-state button {margin:10px auto;color:var(--club-primary);}
</style>
