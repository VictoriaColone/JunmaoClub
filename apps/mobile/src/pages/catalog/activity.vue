<script setup lang="ts">
import {computed,ref} from 'vue';
import {onLoad,onResize} from '@dcloudio/uni-app';
import UniIcons from '@club-ui/uni-icons/uni-icons.vue';
import {accountHeaderStyle,accountPageStyle,getPlatformLayout} from '../../services/platform';
import {backToParent} from '../../services/navigation';
import {bannerSrc,catalogKey} from '../../services/club-page';
import {useButtonKeys} from '../../services/button-keys';

useButtonKeys('.activity-view uni-button[role="button"]');
const layout=ref(getPlatformLayout()),club=ref(''),banner=ref('');
const attempt=ref(0),loading=ref(true),failed=ref(false);
const src=computed(()=>bannerSrc(import.meta.env.VITE_API_BASE_URL||'/api',club.value,banner.value,'activity'));
onLoad(query=>{club.value=catalogKey(query?.club);banner.value=catalogKey(query?.id);});
onResize(()=>layout.value=getPlatformLayout());
function retry(){attempt.value++;loading.value=true;failed.value=false;}
function back(){backToParent(club.value?'/pages/catalog/club?id='+club.value:undefined);}
</script>

<template>
  <view class="account-subpage activity-view" :style="accountPageStyle(layout)">
    <view class="account-subpage-nav" :style="accountHeaderStyle(layout)">
      <button class="account-subpage-back" hover-class="club-pressed" role="button" tabindex="0" aria-label="返回上一页" @tap="back">
        <UniIcons type="arrow-left" :size="22" color="currentColor"/>
      </button>
      <view class="account-subpage-title">活动详情</view>
    </view>
    <scroll-view class="account-subpage-scroll" scroll-y>
      <view v-if="!src||failed" class="state">活动已下架或图片加载失败
        <button v-if="src" role="button" tabindex="0" hover-class="club-pressed" @tap="retry">重新加载</button>
      </view>
      <template v-else>
        <view v-if="loading" class="state" role="status">正在加载活动…</view>
        <image :key="attempt" class="activity-art" :src="src" mode="widthFix" aria-label="俱乐部活动长图"
          @load="loading=false" @error="failed=true"/>
      </template>
    </scroll-view>
  </view>
</template>

<style scoped lang="scss">
@use "../../styles/account-layout";
.activity-art {display:block;width:100%;margin-bottom:var(--club-safe-bottom,env(safe-area-inset-bottom,0px));}
.state {padding:64px 20px;color:var(--club-secondary);text-align:center;font-size:14px;}
.state button {display:flex;justify-content:center;align-items:center;min-height:44px;margin-top:10px;color:var(--club-primary);}
</style>
