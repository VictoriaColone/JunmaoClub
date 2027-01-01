<script setup lang="ts">
import {copyText, previewPicture} from '../services/display';
import {computed} from 'vue';
import {CLUB_NAME,type SocialCounts} from '@stellar/core';
import {useButtonKeys} from '../services/button-keys';
import UniIcons from '@club-ui/uni-icons/uni-icons.vue';

defineOptions({options:{styleIsolation:'apply-shared'}});
useButtonKeys('.club-account-role[role="button"], .club-account-edit[role="button"], .social-metric[role="button"]');
type WorkRole='buyer'|'worker';

const props=withDefaults(defineProps<{
  name:string;
  avatar?:string;
  bio?:string;
  role:WorkRole;
  canWork:boolean;
  counts?:SocialCounts;
  shortcuts:{status:string;label:string;count:number;icon:string}[];
  walletVisible:boolean;
  identityStatus:string;
  buyerTest?:boolean;
  busy:boolean;
  logoutVisible?:boolean;
  securityVisible?:boolean;
}>(),{logoutVisible:true,securityVisible:true});

const emit=defineEmits<{
  'select-role':[role:WorkRole];
  'open-orders':[status?:string];
  'edit-profile':[];
  onboarding:[];
  wallet:[];
  identity:[];
  security:[];
  help:[];
  logout:[];
}>();

const metrics=[
  {id:'following',label:'关注',page:'connections'},
  {id:'fans',label:'粉丝',page:'fans'},
  {id:'favorites',label:'收藏',page:'favorites'}
] as const;
function openList(page:string){uni.navigateTo({url:'/pages/account/'+page});}
const roles=[{id:'buyer',label:'用户'},{id:'worker',label:'大神'}] as const;
const isWorker=computed(()=>props.role==='worker');
const initial=computed(()=>Array.from(props.name.trim())[0]||'君');
const iconColor=computed(()=>isWorker.value?'var(--club-primary)':'var(--club-link)');
</script>

<template>
  <view class="club-account" :class="{'club-account-worker':isWorker}">
    <view class="club-account-profile">
      <view class="club-account-profile-head">
        <view class="club-account-avatar">
          <image v-if="avatar" class="club-account-picture" aria-label="查看头像大图" @tap.stop="previewPicture(avatar)" :src="avatar" mode="aspectFill"/>
          <text v-else>{{initial}}</text>
        </view>
        <view class="club-account-profile-copy">
          <view class="club-account-name" @longpress.stop="copyText(name)">{{name}}</view>
          <view v-if="isWorker && bio" class="club-account-welcome club-account-bio">{{bio}}</view>
          <view v-else class="club-account-welcome">欢迎加入{{CLUB_NAME}}</view>
        </view>
        <button v-if="!buyerTest" class="club-account-edit" role="button" :tabindex="busy?-1:0" :aria-disabled="busy" :disabled="busy"
          hover-class="club-pressed" @tap="emit('edit-profile')">编辑资料</button>
      </view>
      <view class="profile-metrics">
        <button v-for="item in metrics" :key="item.id" class="social-metric" role="button" tabindex="0" :disabled="busy"
          hover-class="club-pressed" @tap="openList(item.page)">
          <text class="metric-value">{{counts?.[item.id]??'—'}}</text>
          <text>{{item.label}}</text>
        </button>
      </view>
      <view v-if="canWork" class="club-account-role-row">
        <text class="club-account-role-label">当前身份</text>
        <view class="club-account-roles" role="group" aria-label="身份切换">
          <button
            v-for="item in roles"
            :key="item.id"
            class="club-account-role"
            :class="{'club-account-role-selected':role===item.id}"
            role="button"
            :tabindex="busy?-1:0"
            :aria-pressed="role===item.id"
            :aria-disabled="busy"
            :disabled="busy"
            hover-class="club-pressed"
            @tap="emit('select-role',item.id)"
          >{{item.label}}</button>
        </view>
      </view>
    </view>

    <view class="club-account-section">
      <view class="club-account-section-head">
        <text class="club-account-section-title">{{isWorker?'我的接单':'我的订单'}}</text>
        <button class="club-account-all" hover-class="club-pressed" :disabled="busy" @tap="emit('open-orders')">
          <text>{{isWorker?'全部接单':'全部订单'}}</text>
          <UniIcons type="arrow-right" color="var(--club-muted)" :size="13"/>
        </button>
      </view>
      <view class="club-account-shortcuts">
        <button
          v-for="shortcut in shortcuts"
          :key="shortcut.status"
          class="club-account-shortcut"
          hover-class="club-pressed"
          :aria-label="shortcut.label+' '+shortcut.count+' 笔'"
          :disabled="busy"
          @tap="emit('open-orders',shortcut.status)"
        >
          <UniIcons :type="shortcut.icon" :color="iconColor" :size="21"/>
          <text class="club-account-shortcut-count">{{shortcut.count}}</text>
          <text class="club-account-shortcut-label">{{shortcut.label}}</text>
        </button>
      </view>
    </view>

    <view class="club-account-section">
      <view class="club-account-section-head"><text class="club-account-section-title">设置</text></view>
      <view class="club-account-menu">
        <button v-if="walletVisible" class="club-account-menu-row" hover-class="club-pressed" :disabled="busy" @tap="emit('wallet')">
          <UniIcons type="wallet" :color="iconColor" :size="20"/>
          <text class="club-account-menu-label">我的钱包</text>
          <UniIcons type="arrow-right" color="var(--club-muted)" :size="13"/>
        </button>
        <button class="club-account-menu-row" hover-class="club-pressed" :disabled="busy" @tap="emit('identity')">
          <UniIcons type="auth" :color="iconColor" :size="20"/>
          <text class="club-account-menu-label">实名认证</text>
          <text v-if="identityStatus" class="club-account-menu-value">{{identityStatus}}</text>
          <UniIcons type="arrow-right" color="var(--club-muted)" :size="13"/>
        </button>
        <button v-if="securityVisible&&!buyerTest" class="club-account-menu-row" hover-class="club-pressed" :disabled="busy" @tap="emit('security')">
          <UniIcons type="locked" :color="iconColor" :size="20"/>
          <text class="club-account-menu-label">账号安全</text>
          <text class="club-account-menu-value">密码与注销</text>
          <UniIcons type="arrow-right" color="var(--club-muted)" :size="13"/>
        </button>
      </view>
      <view class="club-account-menu">
        <button v-if="!buyerTest" class="club-account-menu-row" hover-class="club-pressed" :disabled="busy" @tap="emit('onboarding')">
          <UniIcons type="personadd" :color="iconColor" :size="20"/>
          <text class="club-account-menu-label">{{canWork?'入驻与接单资格':'申请入驻'}}</text>
          <UniIcons type="arrow-right" color="var(--club-muted)" :size="13"/>
        </button>
        <!-- #ifdef MP-WEIXIN -->
        <button class="club-account-menu-row" open-type="contact" hover-class="club-pressed" :disabled="busy">
          <UniIcons type="headphones" :color="iconColor" :size="20"/>
          <text class="club-account-menu-label">联系客服</text>
          <UniIcons type="arrow-right" color="var(--club-muted)" :size="13"/>
        </button>
        <!-- #endif -->
        <!-- #ifndef MP-WEIXIN -->
        <button class="club-account-menu-row" hover-class="club-pressed" :disabled="busy" @tap="emit('help')">
          <UniIcons type="headphones" :color="iconColor" :size="20"/>
          <text class="club-account-menu-label">联系客服</text>
          <UniIcons type="arrow-right" color="var(--club-muted)" :size="13"/>
        </button>
        <!-- #endif -->
      </view>
    </view>

    <button
      v-if="logoutVisible"
      class="club-account-logout"
      hover-class="club-pressed"
      :disabled="busy"
      @tap="emit('logout')"
    >
      <text>退出登录</text>
    </button>
  </view>
</template>

<style scoped lang="scss">
@use "../styles/materials";
.club-account{
  --account-accent:var(--club-link);
  --account-tint:var(--club-wash);
  width:100%;
  min-width:0;
  color:var(--club-text);
}
.club-account-worker{
  --account-accent:var(--club-primary);
  --account-tint:var(--club-tint);
}
.club-account button{
  box-sizing:border-box;
  margin:0;
  padding:0;
  border:0;
  background:transparent;
  color:inherit;
  font:inherit;
}
.club-account button::after{border:0}
.club-account button[disabled]{opacity:.45}
.club-account-shortcuts,.club-account-menu{
  border:0;
  border-radius:var(--club-radius);
  background:var(--club-surface);
}

.club-account-profile-head{display:flex;align-items:center;gap:12px;padding:16px 2px 22px}
.club-account .club-account-edit{display:flex;flex:none;align-items:center;justify-content:center;min-height:44px;margin-left:auto;padding:0 13px;border-radius:var(--club-pill);background:var(--club-surface);box-shadow:var(--club-elevation);color:var(--account-accent);font-size:13px;font-weight:600}
.club-account-picture{display:block;width:100%;height:100%;border-radius:inherit}
.club-account-bio{display:-webkit-box;overflow:hidden;-webkit-box-orient:vertical;-webkit-line-clamp:2;overflow-wrap:anywhere}
.club-account-avatar{
  display:flex;
  flex:0 0 68px;
  align-items:center;
  justify-content:center;
  height:68px;
  border-radius:50%;
  box-shadow:0 0 0 3px var(--club-surface), var(--club-elevation);
  background:var(--account-tint);
  color:var(--account-accent);
  font-size:25px;
  font-weight:700;
  line-height:1;
}
.club-account-profile-copy{min-width:0}
.club-account-name{font-size:23px;font-weight:700;line-height:1.4;overflow-wrap:anywhere}
.club-account-welcome{margin-top:5px;color:var(--club-secondary);font-size:13px;line-height:1.5}
.profile-metrics{display:flex;padding:0 0 12px;gap:8px}
.club-account .social-metric{display:flex;position:relative;flex:1;flex-direction:column;align-items:center;justify-content:center;gap:4px;min-height:54px;color:var(--club-secondary);font-size:13px;line-height:1.25}
.social-metric+.social-metric::before{content:'';position:absolute;left:-4px;top:14px;height:24px;width:1px;background:var(--club-border)}
.metric-value{font-size:20px;line-height:1.2;font-weight:680;font-variant-numeric:tabular-nums;color:var(--club-text)}
.club-account-role-row{display:flex;align-items:center;gap:14px;padding:6px 0 0}
.club-account-role-label{flex:none;color:var(--club-secondary);font-size:12px}
.club-account-roles{@include materials.track;display:flex;flex:1;min-width:0;gap:4px}
.club-account .club-account-role{
  display:flex;
  align-items:center;
  justify-content:center;
  flex:1;
  min-width:0;
  min-height:44px;
  padding:7px 8px;
  border-radius:var(--club-pill);
  color:var(--club-secondary);
  font-size:13px;
  font-weight:650;
  line-height:1.4;
}
.club-account-role:focus-visible{outline:2px solid var(--account-accent);outline-offset:-2px}
.club-account .club-account-role-selected{@include materials.selected;color:var(--account-accent)}
.club-account-section{margin-top:16px}
.club-account-section-head{display:flex;align-items:center;justify-content:space-between;gap:10px;min-height:44px;padding:0 2px}
.club-account-section-title{font-size:19px;font-weight:700;line-height:1.4}
.club-account .club-account-all{display:flex;align-items:center;gap:5px;min-height:44px;padding:5px 0 5px 9px;color:var(--club-secondary);font-size:12px}
.club-account-shortcuts{display:flex;align-items:stretch;padding:8px 4px}
.club-account .club-account-shortcut{
  display:flex;
  flex:1;
  flex-direction:column;
  align-items:center;
  justify-content:center;
  gap:4px;
  min-width:0;
  min-height:78px;
  padding:8px 3px;
  border-radius:8px;
}
.club-account-shortcut-count{font-variant-numeric:tabular-nums;overflow-wrap:anywhere;font-size:19px;line-height:1.2;font-weight:700}
.club-account-shortcut-label{color:var(--club-secondary);font-size:12px;line-height:1.4;white-space:normal}
.club-account-menu+.club-account-menu{margin-top:18px}
.club-account-menu{overflow:hidden}
.club-account .club-account-menu-row{display:flex;align-items:center;gap:10px;width:100%;min-height:54px;padding:6px 16px;text-align:left}
.club-account .club-account-menu-row+.club-account-menu-row{position:relative}
.club-account-menu-row+.club-account-menu-row::before{content:'';position:absolute;top:0;left:46px;right:0;height:1px;background:var(--club-border)}
.club-account-menu-label{flex:1;min-width:0;font-size:15px;line-height:1.45;white-space:normal}
.club-account-menu-value{max-width:40%;color:var(--club-secondary);font-size:12px;line-height:1.4;text-align:right;white-space:normal}
.club-account .club-account-logout{
  display:flex;
  align-items:center;
  justify-content:center;
  width:100%;
  min-height:48px;
  margin-top:20px;
  padding:0 14px;
  border:0;
  border-radius:var(--club-pill);
  background:var(--club-surface);color:var(--club-danger);
  font-size:15px;
  font-weight:400;
  line-height:1.4;
}
@media(max-width:359px){
  .club-account-avatar{flex-basis:54px;height:54px}
  .club-account-name{font-size:19px}
  .club-account .club-account-edit{padding:0 9px}
}
</style>
