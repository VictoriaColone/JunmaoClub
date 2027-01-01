<script setup lang="ts">
import { computed, ref } from 'vue';
import { onLoad, onShow, onHide, onResize, onUnload } from '@dcloudio/uni-app';
import UniIcons from '@club-ui/uni-icons/uni-icons.vue';
import {useIdentity} from '../../store';
import {backToParent} from '../../services/navigation';
import {accountHeaderStyle, accountPageStyle, getPlatformLayout} from '../../services/platform';
import {consumeOrderCoinPage} from '../../services/order-coin-page';

const identity=useIdentity();
const layout=ref(getPlatformLayout());
const pageStyle=computed(()=>accountPageStyle(layout.value));
const headerStyle=computed(()=>accountHeaderStyle(layout.value));
let session:ReturnType<typeof consumeOrderCoinPage>;
const summary=ref<NonNullable<typeof session>['summary']>();
const starting=ref(false);
const status=ref('');
let visible=false,started=false,done=false,leaving=false;

function back(){
  if(leaving)return;
  leaving=true;
  session?.leave();
  backToParent();
}
async function pay(){
  if(!visible||leaving||!session||started||done)return;
  started=true;
  starting.value=true;
  status.value='正在打开微信收银台…';
  const result=await session.start(identity.session?.userId);
  done=true;
  starting.value=false;
  status.value=result==='cancelled'?'已取消充值':'正在返回订单核对支付结果…';
  if(visible)back();
}

onLoad(options=>{
  session=consumeOrderCoinPage(options?.request,identity.session?.userId);
  summary.value=session?.summary;
});
onShow(()=>{
  visible=true;
  if(done)back();
});
onHide(()=>{visible=false;});
onResize(()=>{layout.value=getPlatformLayout();});
onUnload(()=>{visible=false;leaving=true;session?.leave();session=undefined;});
</script>

<template>
  <view class="account-subpage" :style="pageStyle">
    <view class="account-subpage-nav" :style="headerStyle">
      <button class="account-subpage-back" hover-class="club-pressed" aria-label="返回订单" @tap="back">
        <UniIcons type="arrow-left" size="22" color="var(--club-text)"/>
      </button>
      <view class="account-subpage-title" role="heading" aria-level="1">金币支付</view>
    </view>
    <scroll-view scroll-y class="account-subpage-scroll" :show-scrollbar="false">
      <view class="account-subpage-body">
        <template v-if="summary">
          <view class="account-subpage-summary coin-summary">
            <view class="account-subpage-note">本次需补充</view>
            <view class="coin-amount">{{summary.shortageCoins}}<text>金币</text></view>
            <view class="coin-breakdown"><text>订单金额</text><text>{{summary.requiredCoins}} 金币</text></view>
            <view class="coin-breakdown"><text>本单可用金币</text><text>{{summary.balanceCoins}} 金币</text></view>
          </view>
          <view v-if="status" class="coin-progress" role="status" aria-live="polite">{{status}}</view>
          <button class="primary full coin-confirm" hover-class="club-pressed" :disabled="starting" :loading="starting" @tap="pay">
            {{starting?'正在打开微信收银台…':`确认补充 ${summary.shortageCoins} 金币`}}
          </button>
          <view class="account-subpage-note coin-explain">充值到账后将自动支付本单，无需再次下单。</view>
        </template>
        <template v-else>
          <view class="account-subpage-feedback">支付请求已失效，请从订单重新进入。</view>
          <button class="secondary full" hover-class="club-pressed" @tap="back">返回</button>
        </template>
      </view>
    </scroll-view>
  </view>
</template>

<style lang="scss">
@use "../../styles/mobile";
</style>
<style scoped lang="scss">
@use "../../styles/account-layout";
.coin-summary{display:block;padding:22px 18px;font-variant-numeric:tabular-nums}
.coin-amount{overflow-wrap:anywhere;font-size:38px;line-height:1.3;font-weight:700;color:var(--club-warning);padding:6px 0 18px;margin-bottom:8px;border-bottom:1px solid var(--club-border)}
.coin-amount text{font-size:16px;font-weight:500;margin-left:6px}
.coin-breakdown{font-variant-numeric:tabular-nums;display:flex;justify-content:space-between;flex-wrap:wrap;gap:6px 12px;padding-top:12px;font-size:14px;line-height:1.5}
.coin-breakdown text:first-child{color:var(--club-secondary)}
.coin-progress,.coin-explain{text-align:center}
.coin-progress{font-size:15px;color:var(--club-primary);margin:20px 0 0}
.coin-confirm{margin:24px 0 12px}
</style>
