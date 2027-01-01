<script setup lang="ts">
import {backToParent} from '../services/navigation';
import { computed, onUnmounted, ref, watch } from 'vue';
import UniIcons from '@club-ui/uni-icons/uni-icons.vue';
import { ApiError, time, withdrawalLabels, type MemberWallet } from '@stellar/core';
import { accountServiceAvailable, api, useIdentity } from '../store';
import { accountHeaderStyle, accountPageStyle, getPlatformLayout } from '../services/platform';
import { cashAmount } from '../services/mobile-amounts';
import { memberWalletClubs, walletClubName } from '../services/wallet-clubs';

defineOptions({ options: { styleIsolation: 'apply-shared' } });
const props = defineProps<{
  kind: 'withdrawals' | 'entries';
  visible: boolean;
  layout: ReturnType<typeof getPlatformLayout>;
}>();
const identity = useIdentity();
const wallet = ref<MemberWallet | null>(null);
const loading = ref(true);
const error = ref('');
const title = computed(() => props.kind === 'withdrawals' ? '提现记录' : '收支明细');
const selectedClub=ref('');
const clubs=computed(()=>{
  const options=new Map(memberWalletClubs(wallet.value).map(club=>[club.clubId,club.clubName]));
  for(const record of [...(wallet.value?.withdrawals||[]),...(wallet.value?.entries||[])]){
    const id=record.clubId||'official';
    if(!options.has(id))options.set(id,walletClubName(wallet.value,id,record.clubName));
  }
  return [...options].map(([id,name])=>({id,name}));
});
const withdrawals=computed(()=>(wallet.value?.withdrawals||[]).filter(item=>!selectedClub.value||(item.clubId||'official')===selectedClub.value));
const entries=computed(()=>(wallet.value?.entries||[]).filter(item=>!selectedClub.value||(item.clubId||'official')===selectedClub.value));
const releasedIncomeIds=computed(()=>new Set(entries.value.filter(entry=>entry.kind==='virtual_release').map(entry=>entry.referenceId)));
const entryLabels: Record<string, string> = {
  credit: '订单收入', refund: '退款调整', freeze: '申请提现', unfreeze: '提现解冻', paid: '提现已付款',
  channel_fee: '微信渠道手续费', virtual_release: '金币收入对账', club_release: '俱乐部结算解冻',
};
let revision = 0;
let timer: ReturnType<typeof setTimeout> | undefined;

function back() {
  backToParent('/pages/account/wallet');
}
async function load() {
  clearTimeout(timer);
  const current = ++revision;
  if (!props.visible) return;
  loading.value = !wallet.value;
  try {
    if (!identity.session) await identity.restore();
    if (current !== revision) return;
    if (!identity.session) throw new Error('请先返回首页登录。');
    const profile = await identity.refreshProfile();
    if (current !== revision) return;
    if (!profile || profile.userId!==identity.session?.userId || (!accountServiceAvailable&&!profile.escort)) {
      wallet.value = null;
      error.value = '仅已取得服务资格的成员可查看钱包记录。';
      return;
    }
    const result = await api.memberWallet();
    if (current !== revision) return;
    wallet.value = result;
    if (selectedClub.value&&!clubs.value.some(club=>club.id===selectedClub.value)) selectedClub.value='';
    error.value = '';
  } catch (e) {
    if (current !== revision) return;
    if (e instanceof ApiError && (e.code === 401 || e.code === 403)) wallet.value = null;
    error.value = e instanceof Error ? e.message : '记录暂时无法读取，请重试。';
  } finally {
    if (current === revision) {
      loading.value = false;
      if (props.visible && identity.session && wallet.value) timer = setTimeout(load, 30_000);
    }
  }
}
watch(() => [props.visible, identity.session?.userId] as const, () => {
  revision++;
  clearTimeout(timer);
  wallet.value = null;
  selectedClub.value = '';
  error.value = '';
  if (props.visible) void load();
}, { immediate: true, flush: 'sync' });
onUnmounted(() => { revision++; clearTimeout(timer); });
</script>

<template>
  <view class="account-subpage" :style="accountPageStyle(layout)">
    <view class="account-subpage-nav" :style="accountHeaderStyle(layout)">
      <button class="account-subpage-back" hover-class="club-pressed" aria-label="返回我的钱包" @tap="back">
        <UniIcons type="arrow-left" :size="22" color="var(--club-text)"/>
      </button>
      <view class="account-subpage-title" role="heading" aria-level="1">{{title}}</view>
    </view>
    <scroll-view scroll-y class="account-subpage-scroll" :show-scrollbar="false">
      <view class="account-subpage-body">
        <view v-if="error" class="account-subpage-feedback account-subpage-error" role="alert">
          {{error}}<button class="secondary small" hover-class="club-pressed" @tap="load">重新加载</button>
        </view>
        <view v-if="loading" class="account-subpage-feedback" role="status">正在加载{{title}}…</view>
        <template v-else-if="wallet">
          <view v-if="clubs.length>1" class="account-subpage-group club-filter" aria-label="筛选俱乐部">
            <button hover-class="club-pressed" :class="{selected:!selectedClub}" :aria-pressed="!selectedClub" @tap="selectedClub=''">全部俱乐部</button>
            <button v-for="club in clubs" :key="club.id" hover-class="club-pressed" :class="{selected:selectedClub===club.id}"
              :aria-pressed="selectedClub===club.id" @tap="selectedClub=club.id">{{club.name}}</button>
          </view>
          <view v-if="kind==='withdrawals'" class="account-subpage-group records">
            <view v-if="!withdrawals.length" class="account-subpage-feedback" role="status">暂无提现记录</view>
            <view v-for="w in withdrawals" :key="w.id" class="record">
              <view class="record-head"><text>{{cashAmount(w.amount)}}</text><text class="badge">{{withdrawalLabels[w.status]}}</text></view>
              <view class="record-club">{{walletClubName(wallet,w.clubId,w.clubName)}}</view>
              <view class="account-subpage-note">{{w.channel==='wechat_qr'?'提现到微信':(w.bankName+' · 尾号'+w.lastFour)}} · {{time(w.createdAt)}}</view>
              <view v-if="w.reviewNote" class="account-subpage-note">审核说明：{{w.reviewNote}}</view>
              <view v-if="w.paymentNote" class="account-subpage-note">付款说明：{{w.paymentNote}}</view>
              <view v-if="w.paymentReference" class="account-subpage-note">付款流水：{{w.paymentReference}}</view>
            </view>
          </view>
          <view v-else class="account-subpage-group records">
            <view v-if="!entries.length" class="account-subpage-feedback" role="status">暂无收支明细</view>
            <view v-for="e in entries" :key="e.id" class="record">
              <view class="record-head">
                <text>{{e.referralKind==='referral'?'推荐返点':e.referralKind==='combined'?'订单收入（含推荐返点）':entryLabels[e.kind] || e.kind}}</text>
                <text>{{e.amount<0?'−':''}}{{cashAmount(Math.abs(e.amount))}}</text>
              </view>
              <view class="record-club">{{walletClubName(wallet,e.clubId,e.clubName)}}</view>
              <view class="account-subpage-note">
                {{time(e.createdAt)}}
                <text v-if="e.kind==='virtual_release'"> · 已对账</text>
                <text v-else-if="e.fundMode==='simulation'"> · 模拟</text>
                <text v-else-if="e.kind==='credit'&&e.fundMode==='virtual_pending'&&!releasedIncomeIds.has(e.referenceId)"> · 待对账</text>
              </view>
            </view>
          </view>
        </template>
      </view>
    </scroll-view>
  </view>
</template>
<style lang="scss">@use "../styles/mobile";</style>
<style scoped lang="scss">
@use "../styles/account-layout";
.account-subpage-back { flex-basis:44px;min-height:44px; }
.account-subpage-feedback > button { min-height:44px; }
.records { padding:0 16px; }
.club-filter { display:flex; flex-wrap:wrap; gap:8px; padding:10px 12px; margin-bottom:12px; }
.club-filter > button { min-height:44px; padding:6px 12px; border-radius:var(--club-pill); background:var(--club-raised); color:var(--club-secondary); font-size:12px; overflow-wrap:anywhere; }
.club-filter > button.selected { background:var(--club-text); color:#fff; }
.record-club { color:var(--club-text); font-size:12px; font-weight:550; margin-bottom:2px; overflow-wrap:anywhere; }
.record { padding:14px 0; }
.record+.record { border-top:1px solid var(--club-border); }
.record-head { font-variant-numeric:tabular-nums; flex-wrap:wrap; overflow-wrap:anywhere; display:flex;justify-content:space-between;align-items:center;gap:8px;margin-bottom:5px;font-size:15px;font-weight:600; }
.record-head .badge { padding:3px 8px;color:var(--club-link);background:var(--club-wash);border-radius:6px;font-size:12px; }
.cancel-button { min-height:44px;margin:8px 0 0 auto;padding:4px 12px;font-size:13px; }
.cancel-button[disabled] { color:var(--club-secondary);background:var(--club-raised);opacity:1; }
</style>
