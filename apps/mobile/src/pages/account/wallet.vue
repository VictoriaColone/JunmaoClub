<script setup lang="ts">
import {backToParent} from '../../services/navigation';
import {computed,ref,onUnmounted,watch} from 'vue';
import {onShow,onHide,onResize} from '@dcloudio/uni-app';
import UniIcons from '@club-ui/uni-icons/uni-icons.vue';
import PayeeQrField from '../../components/PayeeQrField.vue';
import BankSelector from '../../components/BankSelector.vue';
import {accountServiceAvailable,api,useIdentity} from '../../store';
import {accountHeaderStyle,accountPageStyle,getPlatformLayout,isWeixinMiniProgram} from '../../services/platform';
import {cashAmount} from '../../services/mobile-amounts';
import {clubWithdrawalInfo,memberWalletClubs} from '../../services/wallet-clubs';
// #ifdef MP-WEIXIN
import {httpMode} from '../../store';
import {requestWechatLoginCode} from '../../services/wechat-login';
// #endif
import {ApiError,money,requestKey,type MemberWallet} from '@stellar/core';
const identity=useIdentity(),layout=ref(getPlatformLayout()),wallet=ref<MemberWallet|null>(null),error=ref(''),busy=ref(false),loading=ref(true),sheet=ref<'bank'|'withdraw'|'withdraw-wechat'|'details'|null>(null);
const sheetTitle=computed(()=>sheet.value==='bank'?'收款银行卡':sheet.value==='withdraw-wechat'?'提现到微信':sheet.value==='details'?'余额':'申请提现');
const pageStyle=computed(()=>accountPageStyle(layout.value)),headerStyle=computed(()=>accountHeaderStyle(layout.value));
const sheetStyle=computed(()=>layout.value?{height:layout.value.sheetHeight+'px'}:{});
const demoMode=!accountServiceAvailable;
const holder=ref(''),bankName=ref(''),bankNumber=ref(''),password=ref(''),amount=ref(''),bankConsent=ref(false);
const withdrawClubId=ref('');
const walletClubs=computed(()=>memberWalletClubs(wallet.value).map(club=>({...club,...clubWithdrawalInfo(club)})));
const withdrawClubs=computed(()=>walletClubs.value.filter(club=>club.canWithdraw));
const withdrawClub=computed(()=>withdrawClubs.value.find(club=>club.clubId===withdrawClubId.value));
const hasClosedFunds=computed(()=>walletClubs.value.some(club=>!club.openToday&&club.available>0));
const availableLabel=computed(()=>hasClosedFunds.value?'已解冻':'可提现');
const memberUnavailable=ref(false);
const qrProcessing=ref(false),savingQr=ref(false);
const editingQr=computed(()=>qrProcessing.value||savingQr.value);
// The native picker may finish before the wallet receives its next onShow.
let selectedQr:{owner:string;image:string}|null=null;
async function updateQr(image:string){
  const owner=identity.session?.userId;
  if(!owner||!wallet.value||savingQr.value||busy.value||sheet.value)return;
  if(!alive){selectedQr={owner,image};return;}
  const revision=++walletRevision;
  const current=()=>revision===walletRevision&&owner===identity.session?.userId;
  savingQr.value=true;
  error.value='';
  try{
    const saved=await api.saveEnrollmentQr(owner,image);
    if(!current()||!wallet.value||saved.userId!==owner)return;
    wallet.value.wechatQrConfigured=!!saved.qrConfigured;
    uni.showToast({title:image?'收款码已保存':'收款码已移除',icon:'success'});
  }catch(cause){
    if(current())error.value=cause instanceof Error?cause.message:'更新收款码失败，请重试';
  }finally{
    if(current())savingQr.value=false;
  }
}
const pendingUnlock=computed(()=>(wallet.value?.pending??0)+(wallet.value?.virtualPending??0));
const cashBalance=computed(()=>(wallet.value?.available??0)+pendingUnlock.value);
const holdTip=ref(false);
const bankHint=computed(()=>{
  const bank=wallet.value?.bank;
  if(!bank)return '绑定本人的收款银行卡';
  return bank.bankName+' · 尾号'+bank.lastFour+' · '+(bank.verification==='verified'?'已核验':'待实名核验');
});
const bankCheck=ref<'loading'|'ready'|'disabled'|'error'>('loading');
const bankFormAvailable=computed(()=>bankCheck.value==='ready');
const canSubmit=computed(()=>{
  if(busy.value || !password.value || !sheet.value || sheet.value==='details')return false;
  if(sheet.value==='withdraw')return !!withdrawClub.value&&wallet.value?.bank?.verification==='verified';
  if(sheet.value==='withdraw-wechat')return !!withdrawClub.value&&!!wallet.value?.wechatQrConfigured;
  return bankFormAvailable.value && bankConsent.value && !!holder.value.trim()
    && !!bankName.value && /^\d{16,19}$/.test(bankNumber.value.replace(/\s/g,''));
});
let bankRevision=0, walletRevision=0, submitRevision=0;
// #ifdef MP-WEIXIN
const coinBalance=ref<number|null>(null),coinHint=ref('正在查询');
let coinRevision=0;
async function loadCoins(userId:string){
  const revision=++coinRevision;
  const current=()=>alive && revision===coinRevision && identity.session?.userId===userId;
  coinBalance.value=null;
  coinHint.value='正在查询';
  if(!httpMode){coinHint.value='金币钱包未开放';return;}
  try{
    const capability=await api.wechatCoinWalletCapability();
    if(!current())return;
    if(!capability.enabled){coinHint.value='金币钱包未开放';return;}
    const binding=await api.wechatBindings();
    if(!current())return;
    if(!binding.miniProgram){coinHint.value='绑定微信后可查看';return;}
    const loginCode=await requestWechatLoginCode();
    if(!current())return;
    const result=await api.wechatCoinWalletBalance(loginCode);
    if(!current())return;
    if(!Number.isSafeInteger(result.balanceCoins)||result.balanceCoins<0)throw new Error();
    coinBalance.value=result.balanceCoins;
    coinHint.value='';
  }catch(cause){
    if(current())coinHint.value=cause instanceof ApiError&&cause.code===404?'金币钱包未开放':'暂时无法查询';
  }
}
function openRecharge(){uni.navigateTo({url:'/pages/account/coin-recharge'});}
// #endif
function canAccessWallet(){
  if(editingQr.value)return false;
  if(wallet.value)return true;
  uni.showToast({title:memberUnavailable.value?'此功能仅供俱乐部成员使用':(!identity.session&&!loading.value?'请先登录':error.value||'钱包加载中，请稍候'),icon:'none'});
  return false;
}
function openHistory(kind:'withdrawals'|'entries'){
  if(canAccessWallet())uni.navigateTo({url:'/pages/account/wallet-'+kind});
}
async function checkBankService(){
  const revision=++bankRevision, owner=identity.session?.userId;
  bankCheck.value='loading';
  try{
    const value=await api.walletBankVerification();
    if(revision===bankRevision && owner===identity.session?.userId)bankCheck.value=value.enabled?'ready':'disabled';
  }catch(cause){
    if(revision===bankRevision && owner===identity.session?.userId){
      bankCheck.value=cause instanceof ApiError && cause.code===404?'disabled':'error';
    }
  }
}
function openDetails(){
  if(busy.value || !canAccessWallet())return;
  holdTip.value=false;
  error.value='';
  sheet.value='details';
}
function openBank(){
  if(busy.value || !canAccessWallet())return;
  if(demoMode){uni.showToast({title:'演示钱包无法绑定银行卡',icon:'none'});return;}
  clear();
  error.value='';
  sheet.value='bank';
  void checkBankService();
}
function canStartWithdrawal(){
  if(busy.value || !canAccessWallet())return false;
  if(demoMode){uni.showToast({title:'演示钱包无法提现',icon:'none'});return false;}
  if(withdrawClubs.value.length)return true;
  openDetails();
  const closed=walletClubs.value.some(club=>!club.openToday&&club.available>=100);
  uni.showToast({title:closed?'请在俱乐部开放日提现':'可提现金额不足 1 元',icon:'none'});
  return false;
}
function openWithdraw(){
  if(!canStartWithdrawal())return;
  if(wallet.value?.bank?.verification!=='verified'){openBank();return;}
  openWithdrawalSheet('withdraw');
}
function openWechatWithdraw(){
  if(!canStartWithdrawal())return;
  if(!wallet.value?.wechatQrConfigured)return;
  openWithdrawalSheet('withdraw-wechat');
}
function openWithdrawalSheet(action:'withdraw'|'withdraw-wechat'){
  clear();
  error.value='';
  withdrawClubId.value=withdrawClubs.value.length===1?withdrawClubs.value[0].clubId:'';
  sheet.value=action;
}
function selectWithdrawClub(id:string){
  if(busy.value||withdrawClubId.value===id)return;
  if(!withdrawClubs.value.some(club=>club.clubId===id))return;
  withdrawClubId.value=id;
  amount.value='';
  password.value='';
  error.value='';
}
let timer:ReturnType<typeof setTimeout>|undefined,alive=false;
const pendingWithdrawalKeys=new Map<string,string>();
function clear(){holder.value='';bankName.value='';bankNumber.value='';password.value='';amount.value='';bankConsent.value=false;withdrawClubId.value='';}
function close(){
  bankRevision++;submitRevision++;
  holdTip.value=false;sheet.value=null;busy.value=false;clear();
}
function back(){backToParent();}
async function load(silent=false){
  const revision=++walletRevision;
  if(!silent){loading.value=true;wallet.value=null;memberUnavailable.value=false;}
  let owner:string|undefined;
  try{
    if(!identity.session)await identity.restore();
    if(!alive||revision!==walletRevision)return;
    owner=identity.session?.userId;
    // #ifdef MP-WEIXIN
    if(owner&&!silent)void loadCoins(owner);
    if(!owner){coinBalance.value=null;coinHint.value='登录后可查看';}
    // #endif
    if(!owner)throw new Error('请先返回首页登录');
    const profile=await identity.refreshProfile();
    if(!alive || revision!==walletRevision || owner!==identity.session?.userId)return;
    if(!profile || profile.userId!==owner || (demoMode&&!profile.escort)){
      wallet.value=null;memberUnavailable.value=true;error.value='';close();return;
    }
    const value=await api.memberWallet();
    if(alive && revision===walletRevision && identity.session?.userId===owner){
      wallet.value=value;memberUnavailable.value=false;error.value='';
    }
  }catch(e){
    if(!alive || revision!==walletRevision || owner!==identity.session?.userId)return;
    if(e instanceof ApiError && e.code===403){
      wallet.value=null;memberUnavailable.value=true;error.value='';close();
    }else{
      memberUnavailable.value=false;
      if(e instanceof ApiError && (e.code===401||e.code===403))wallet.value=null;
      error.value=e instanceof Error?e.message:'钱包加载失败';
    }
  }finally{
    if(alive && revision===walletRevision)loading.value=false;
  }
}
function schedule(){clearTimeout(timer);if(alive)timer=setTimeout(async()=>{if(!sheet.value&&!busy.value&&!editingQr.value&&!memberUnavailable.value)await load(true);schedule();},30000);}
async function submit(){
  const owner=identity.session?.userId, action=sheet.value;
  if(!alive || !owner || demoMode || !action || action==='details' || !canSubmit.value)return;
  const revision=++submitRevision;
  const current=()=>alive && revision===submitRevision && owner===identity.session?.userId && sheet.value===action;
  busy.value=true;
  error.value='';
  try{
    if(action==='bank'){
      const bank=await api.saveVerifiedBank({
        holder:holder.value.trim(),bankName:bankName.value.trim(),bankNumber:bankNumber.value.replace(/\s/g,''),
        password:password.value,consent:bankConsent.value,
      });
      if(bank?.verification!=='verified')throw new Error('银行卡核验尚未通过，请核对信息后重试。');
    }else{
      const value=amount.value.trim();
      if(!/^\d+(\.\d{1,2})?$/.test(value))throw new Error('请输入最多两位小数的提现金额');
      const cents=Math.round(Number(value)*100);
      if(!Number.isSafeInteger(cents)||cents<100||cents>5000000)throw new Error('单次提现范围为1至50000元');
      const club=withdrawClub.value;
      if(!wallet.value||!club||cents>club.available)throw new Error('提现金额超过所选俱乐部可提现余额');
      const channel=action==='withdraw-wechat'?'wechat_qr':'bank';
      const sig=club.clubId+':'+channel+':'+cents;
      const key=pendingWithdrawalKeys.get(sig)||requestKey();
      pendingWithdrawalKeys.set(sig,key);
      await api.withdraw(cents,password.value,key,channel,wallet.value.clubs?club.clubId:undefined);
      if(owner===identity.session?.userId&&pendingWithdrawalKeys.get(sig)===key)pendingWithdrawalKeys.delete(sig);
      if(!current())return;
    }
    if(!current())return;
    close();
    uni.showToast({title:action==='bank'?'银行卡已绑定':'已提交',icon:'success'});
    await load(true);
  }catch(e){
    // A rule or the Beijing business day can change while the form is open.
    if(current()&&action!=='bank'&&e instanceof ApiError&&e.code===409){
      await load(true);
      if(current()&&!withdrawClub.value){withdrawClubId.value='';amount.value='';}
    }
    if(current())error.value=e instanceof Error?e.message:'操作失败，请重试';
  }finally{
    if(revision===submitRevision){password.value='';busy.value=false;}
  }
}
watch(()=>identity.session?.userId,(owner,previous)=>{
  if(previous)walletRevision++;
  selectedQr=null;
  qrProcessing.value=savingQr.value=false;
  close();wallet.value=null;memberUnavailable.value=false;error.value='';pendingWithdrawalKeys.clear();
  // #ifdef MP-WEIXIN
  coinRevision++;coinBalance.value=null;coinHint.value=owner?'正在查询':'登录后可查看';
  // #endif
  if(alive && previous && owner)void load();
},{flush:'sync'});
onShow(()=>{
  alive=true;
  layout.value=getPlatformLayout();
  const selection=selectedQr;
  selectedQr=null;
  if(selection&&selection.owner===identity.session?.userId)void updateQr(selection.image);
  else if(!editingQr.value)void load();
  schedule();
});
onResize(()=>{layout.value=getPlatformLayout();});
onHide(()=>{alive=false;clearTimeout(timer);close();});onUnmounted(()=>{alive=false;walletRevision++;selectedQr=null;clearTimeout(timer);close();});
</script>
<template>
  <view class="account-subpage" :style="pageStyle">
    <view class="account-subpage-nav" :style="headerStyle">
      <button hover-class="club-pressed" class="account-subpage-back" aria-label="返回我的" @tap="back">
        <UniIcons type="arrow-left" :size="22" color="var(--club-text)"/>
      </button>
      <view class="account-subpage-title">我的钱包</view>
    </view>

    <scroll-view class="account-subpage-scroll" :scroll-y="!sheet" :show-scrollbar="false">
      <view class="account-subpage-body">
        <view v-if="wallet||isWeixinMiniProgram" class="wallet-balances" :class="{'wallet-balances-member':!!wallet}">
          <view v-if="wallet" class="wallet-balance">
            <view class="wallet-balance-head">
              <text>{{wallet.clubs?'合计余额':'余额'}}</text>
              <button hover-class="club-pressed" class="wallet-details-btn" role="button" tabindex="0"
                aria-label="查看余额明细" :disabled="busy||editingQr" @tap="openDetails">
                <text>查看明细</text><UniIcons type="arrow-right" :size="13" color="var(--club-muted)"/>
              </button>
            </view>
            <view class="wallet-balance-foot">
              <view class="wallet-number"><text>{{money(cashBalance)}}</text><text class="wallet-unit">元</text></view>
              <view v-if="!demoMode" class="wallet-balance-stats">
                <view class="wallet-stat"><text class="wallet-stat-label">待解冻</text><text class="wallet-stat-val">{{cashAmount(pendingUnlock)}}</text></view>
                <view class="wallet-stat"><text class="wallet-stat-label">{{availableLabel}}</text><text class="wallet-stat-val wallet-stat-available">{{cashAmount(wallet.available)}}</text></view>
              </view>
            </view>
            <view v-if="demoMode" class="wallet-balance-note">演示余额</view>
            <view v-else-if="hasClosedFunds" class="wallet-balance-note">提现开放日见余额明细</view>
          </view>
          <!-- #ifdef MP-WEIXIN -->
          <view class="wallet-balance wallet-coins">
            <view class="wallet-balance-head"><text>金币</text></view>
            <view class="wallet-number"><text>{{coinBalance===null?'—':coinBalance}}</text><text class="wallet-unit">金币</text></view>
            <view v-if="coinHint" class="wallet-balance-note" role="status">{{coinHint}}</view>
          </view>
          <!-- #endif -->
        </view>
        <view v-if="wallet||isWeixinMiniProgram" class="account-subpage-group wallet-actions">
          <button v-if="wallet" hover-class="club-pressed" class="wallet-bank" @tap="openBank">
            <view class="wallet-bank-icon"><UniIcons type="wallet" :size="21" color="var(--club-primary)"/></view>
            <view class="wallet-bank-copy"><text>银行卡</text><text class="account-subpage-note">{{bankHint}}</text></view>
            <UniIcons type="arrow-right" :size="16" color="var(--club-muted)"/>
          </button>
          <button v-if="wallet" hover-class="club-pressed" class="wallet-bank" @tap="openWithdraw">
            <view class="wallet-bank-icon wallet-income-icon"><UniIcons type="paperplane" :size="20" color="var(--club-primary)"/></view>
            <view class="wallet-bank-copy"><text>余额提现</text><text class="account-subpage-note">选择俱乐部，提现至本人银行卡</text></view>
            <UniIcons type="arrow-right" :size="16" color="var(--club-muted)"/>
          </button>
          <PayeeQrField v-if="wallet" :key="identity.session?.userId"
            :configured="!!wallet.wechatQrConfigured" :busy="savingQr||busy||loading||!!sheet"
            @processing="qrProcessing=$event" @change="updateQr"/>
          <button v-if="wallet&&wallet.wechatQrConfigured" hover-class="club-pressed" class="wallet-bank" @tap="openWechatWithdraw">
            <view class="wallet-bank-icon wallet-wechat-icon"><UniIcons type="weixin" :size="20" color="var(--club-success)"/></view>
            <view class="wallet-bank-copy"><text>提现到微信</text><text class="account-subpage-note">由所选俱乐部财务转账至已登记收款码</text></view>
            <UniIcons type="arrow-right" :size="16" color="var(--club-muted)"/>
          </button>
          <!-- #ifdef MP-WEIXIN -->
          <button hover-class="club-pressed" class="wallet-bank" @tap="openRecharge">
            <view class="wallet-bank-icon wallet-coin-icon"><UniIcons type="plusempty" :size="20" color="var(--club-warning)"/></view>
            <view class="wallet-bank-copy"><text>金币充值</text><text class="account-subpage-note">1 元兑换 1 金币</text></view>
            <UniIcons type="arrow-right" :size="16" color="var(--club-muted)"/>
          </button>
          <!-- #endif -->
        </view>
        <view v-if="wallet" class="account-subpage-group history-links">
          <button class="wallet-link" hover-class="club-pressed" @tap="openHistory('withdrawals')">提现记录<UniIcons type="arrow-right" :size="16" color="var(--club-muted)"/></button>
          <button class="wallet-link" hover-class="club-pressed" @tap="openHistory('entries')">收支明细<UniIcons type="arrow-right" :size="16" color="var(--club-muted)"/></button>
        </view>
        <!-- #ifdef H5 -->
        <view v-if="loading&&!wallet" class="account-subpage-feedback" role="status">正在查询钱包资格…</view>
        <view v-else-if="memberUnavailable" class="account-subpage-feedback" role="status">我的钱包对已取得服务资格或仍有待结算报酬的成员开放。</view>
        <!-- #endif -->
        <view v-if="error&&!sheet" class="account-subpage-feedback account-subpage-error" role="alert">
          {{error}}<button hover-class="club-pressed" v-if="!wallet" class="secondary small" @tap="load()">重新加载</button>
        </view>
      </view>
    </scroll-view>

    <view v-if="sheet&&(sheet==='details'||!demoMode)" class="wallet-mask">
      <view class="wallet-backdrop" @tap="!busy&&close()" @touchmove.stop.prevent/>
      <view class="wallet-sheet" :style="sheetStyle" role="dialog" :aria-label="sheetTitle">
        <view class="wallet-sheet-handle"/>
        <view class="wallet-sheet-head">
          <text class="account-subpage-heading">{{sheetTitle}}</text>
          <button hover-class="club-pressed" class="wallet-close" aria-label="关闭" :disabled="busy" @tap="close">×</button>
        </view>
        <scroll-view scroll-y class="wallet-form" :show-scrollbar="false">
          <view class="account-subpage-form wallet-fields">
            <template v-if="sheet==='details'&&wallet">
              <view class="wallet-details-summary">
                <view v-if="!demoMode" class="wallet-breakdown-row"><text>{{availableLabel}}</text><text class="wallet-details-available">{{cashAmount(wallet.available)}}</text></view>
                <view v-if="!demoMode" class="wallet-breakdown-row">
                  <view class="pending-label">
                    <text>待解冻</text>
                    <view
                      class="pending-help"
                      role="button"
                      tabindex="0"
                      aria-label="查看待解冻说明"
                      @touchstart="holdTip=true"
                      @touchend="holdTip=false"
                      @touchcancel="holdTip=false"
                      @mousedown="holdTip=true"
                      @mouseup="holdTip=false"
                      @mouseleave="holdTip=false"
                      @focus="holdTip=true"
                      @blur="holdTip=false"
                    >
                      <UniIcons type="help" :size="16" color="var(--club-muted)"/>
                    </view>
                    <view v-if="holdTip" class="pending-bubble" role="tooltip">
                      <view class="pending-bubble-arrow"/>
                      <text>订单确认完成后开始计时，冻结期届满并通过支付渠道核验后，报酬才可在开放日提现。</text>
                    </view>
                  </view>
                  <text>{{cashAmount(pendingUnlock)}}</text>
                </view>
                <view v-if="!demoMode" class="wallet-breakdown-row"><text>提现中</text><text>{{cashAmount(wallet.frozen)}}</text></view>
                <view v-if="!demoMode" class="wallet-breakdown-row"><text>已提现</text><text>{{cashAmount(wallet.settled)}}</text></view>
                <view v-if="wallet.simulation" class="wallet-breakdown-row">
                  <text>模拟收入</text><text>{{cashAmount(wallet.simulation)}}</text>
                </view>
                <view v-if="wallet.simulation" class="account-subpage-note">模拟收入仅供验收。</view>
                <view v-if="demoMode&&!wallet.simulation" class="account-subpage-note">演示余额仅供预览，无法提现。</view>
              </view>
              <view v-if="wallet.clubs&&!demoMode" class="wallet-details-clubs">
                <view class="account-subpage-heading wallet-details-section-title">明细</view>
                <view v-if="!walletClubs.length" class="account-subpage-note">暂无俱乐部余额</view>
                <view v-else class="account-subpage-note">提现日按北京时间计算。冻结期按订单确认完成时的规定计算，每天为 24 小时。金币收入还需完成对账。</view>
                <view v-for="club in walletClubs" :key="club.clubId" class="wallet-club">
                  <view class="wallet-club-head">
                    <text>{{club.clubName}}</text>
                    <view class="wallet-club-available"><text>{{club.openToday?'可提现':'已解冻'}}</text><text>{{cashAmount(club.available)}}</text></view>
                  </view>
                  <view class="account-subpage-note">{{club.rule}}</view>
                  <view v-if="club.reason" class="withdraw-reason">{{club.reason}}</view>
                  <view class="wallet-club-detail account-subpage-note">
                    <text>待解冻 {{cashAmount(club.pending+(club.virtualPending||0))}}</text>
                    <text>提现中 {{cashAmount(club.frozen)}}</text>
                  </view>
                  <view class="wallet-club-detail account-subpage-note">
                    <text>已提现 {{cashAmount(club.settled)}}</text>
                    <text v-if="club.simulation">模拟收入 {{cashAmount(club.simulation)}}</text>
                  </view>
                </view>
              </view>
            </template>
            <template v-else-if="sheet==='bank' && bankFormAvailable">
              <view class="form-label">收款人姓名</view>
              <input v-model="holder" class="form-input" aria-label="收款人姓名" placeholder="与实名认证填写姓名一致" placeholder-class="field-placeholder" :maxlength="60" :disabled="busy"/>
              <view class="form-label">开户银行</view>
              <BankSelector v-model="bankName" :disabled="busy"/>
              <view class="form-label">银行卡号</view>
              <input v-model="bankNumber" class="form-input" aria-label="银行卡号" type="number" placeholder="本人银行卡号码" placeholder-class="field-placeholder" :maxlength="23" :disabled="busy"/>
              <view class="account-subpage-note">绑定后只显示卡号尾号。</view>
            </template>
            <view v-else-if="sheet==='bank'" class="account-subpage-feedback" role="status">
              {{bankCheck==='loading'?'正在查询银行卡核验服务…':bankCheck==='disabled'?'银行卡实名核验尚未开通，暂时无法绑定银行卡。':'银行卡核验服务状态暂时无法读取。'}}
              <button v-if="bankCheck==='error'" class="secondary small" hover-class="club-pressed" @tap="checkBankService">重新查询</button>
            </view>
            <template v-else>
              <view class="form-label">提现俱乐部</view>
              <view class="account-subpage-note">开放日按北京时间计算，每笔提现最低 1 元。</view>
              <view class="withdraw-club-options" role="radiogroup" aria-label="选择提现俱乐部">
                <button v-for="club in walletClubs" :key="club.clubId" class="withdraw-club-option" hover-class="club-pressed"
                  :class="{'selected':withdrawClubId===club.clubId}" role="radio" :aria-checked="withdrawClubId===club.clubId"
                  :disabled="busy||!club.canWithdraw" @tap="selectWithdrawClub(club.clubId)">
                  <view class="withdraw-club-copy">
                    <text>{{club.clubName}}</text>
                    <text class="account-subpage-note">{{club.openToday?'可提现':'已解冻'}} {{cashAmount(club.available)}}</text>
                    <text class="account-subpage-note">{{club.rule}}</text>
                    <text v-if="club.reason" class="withdraw-reason">{{club.reason}}</text>
                  </view>
                  <UniIcons v-if="withdrawClubId===club.clubId" type="checkmarkempty" :size="19" color="var(--club-primary)"/>
                </button>
              </view>
              <view class="form-label">提现金额（元）</view>
              <input v-model="amount" class="form-input" aria-label="提现金额" type="digit" :maxlength="9" placeholder="最低1元，不超过可提现余额" placeholder-class="field-placeholder" :disabled="busy||!withdrawClub"/>
              <view class="account-subpage-note" v-if="withdrawClub">{{withdrawClub.clubName}} 可提现 {{cashAmount(withdrawClub.available)}}，提交后冻结相应金额并由该俱乐部财务处理。</view>
              <view class="account-subpage-note" v-else-if="withdrawClubs.length">请选择一个俱乐部后填写提现金额。</view>
              <view class="account-subpage-note" v-else>目前没有符合提现条件的俱乐部。</view>
            </template>
            <template v-if="sheet!=='details'&&(sheet==='bank'?bankFormAvailable:withdrawClubs.length>0)">
              <view class="form-label">登录密码</view>
              <input v-model="password" class="form-input" aria-label="登录密码" password :maxlength="72" :disabled="busy" placeholder="验证本人操作" placeholder-class="field-placeholder"/>
              <view class="account-subpage-note">尚未设置密码，请先前往我的 → 账号安全。</view>
            </template>
            <view v-if="sheet==='bank'&&bankFormAvailable" class="wallet-consent">
              <view id="wallet-consent-description" class="account-subpage-note">姓名、已登记的身份证号和银行卡号将提交至阿里云核验，核验通过的银行卡用于报酬结算。</view>
              <button hover-class="club-pressed" class="account-subpage-consent" tabindex="0" role="checkbox" :aria-checked="bankConsent" aria-describedby="wallet-consent-description" :disabled="busy" @tap="bankConsent=!bankConsent">
                <view aria-hidden="true" class="account-subpage-check" :class="{checked:bankConsent}">{{bankConsent?'✓':''}}</view>
                <text>我同意将本人姓名、身份证与本次填写的银行卡号进行校验</text>
              </button>
            </view>
          </view>
        </scroll-view>
        <view v-if="sheet!=='details'" class="wallet-sheet-actions">
          <view v-if="error" class="account-subpage-note account-subpage-error wallet-submit-error" role="alert">{{error}}</view>
          <button hover-class="club-pressed" class="primary full" :disabled="!canSubmit" @tap="submit">{{busy?'正在提交…':sheet==='bank'?'核验并绑定银行卡':'提交提现申请'}}</button>
        </view>
      </view>
    </view>
  </view>
</template>
<style lang="scss">@use "../../styles/mobile";</style>
<style scoped lang="scss">
@use "../../styles/account-layout";
@use "../../styles/materials";

.wallet-balances { display: grid; grid-template-columns: minmax(0, 1fr); gap: 10px; }
.wallet-balance { min-width: 0; padding: 18px 16px; border-radius: var(--club-radius); background:var(--club-surface); }
.wallet-balance-head { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px; min-height: 24px; color: var(--club-text); font-size: 14px; font-weight: 600; }
.wallet-details-btn { display: inline-flex; align-items: center; gap: 2px; min-height: 44px; padding: 0 2px; margin: -8px -2px -8px 0; color: var(--club-secondary); font-size: 12px; font-weight: 500; white-space: nowrap; }
.wallet-balance-foot { display: flex; align-items: flex-end; justify-content: space-between; flex-wrap: wrap; gap: 8px 14px; margin-top: 8px; }
.wallet-number { display: flex; align-items: baseline; flex-wrap: wrap; gap: 4px; margin: 0 0 2px; color: var(--club-primary); font-size: clamp(28px, 7vw, 36px); font-weight: 700; line-height: 1.2; font-variant-numeric: tabular-nums; overflow-wrap: anywhere; }
.wallet-number text { min-width: 0; }
.wallet-number .wallet-unit { font-size: 13px; font-weight: 500; }
.wallet-balance-stats { display: flex; flex-wrap: wrap; max-width: 100%; align-items: flex-end; gap: 14px; margin-left: auto; padding-bottom: 3px; }
.wallet-stat { min-width: 0; display: flex; flex-direction: column; align-items: flex-end; gap: 2px; line-height: 1.25; }
.wallet-stat-label { color: var(--club-secondary); font-size: 12px; font-weight: 400; }
.wallet-stat-val { color: var(--club-text); font-size: 14px; font-weight: 600; font-variant-numeric: tabular-nums; overflow-wrap: anywhere; }
.wallet-stat-val.wallet-stat-available { color: var(--club-primary); }
.wallet-balance-note { color: var(--club-secondary); font-size: 12px; line-height: 1.5; margin-top: 4px; }
.wallet-details-summary { padding: 2px 0 12px; }
.wallet-details-available { color: var(--club-primary); font-weight: 600; }
.wallet-breakdown-row { display: flex; justify-content: space-between; align-items: center; gap: 8px; padding: 6px 0; font-size: 14px; color: var(--club-text); }
.wallet-breakdown-row > text:last-child { font-variant-numeric: tabular-nums; white-space: nowrap; }
.wallet-details-clubs { padding-top: 14px; border-top: 1px solid var(--club-border); }
.wallet-details-section-title { margin-bottom: 2px; }
.wallet-club { margin-top: 10px; padding-top: 10px; border-top: 1px solid var(--club-border); }
.wallet-club-head,.wallet-club-detail { display:flex; justify-content:space-between; align-items:flex-start; gap:8px; }
.wallet-club-head { color:var(--club-text); font-size:14px; font-weight:600; overflow-wrap:anywhere; }
.wallet-club-head > text { min-width:0; }
.wallet-club-available { display:flex; flex-direction:column; flex:none; align-items:flex-end; line-height:1.3; color:var(--club-primary); font-variant-numeric:tabular-nums; }
.wallet-club-available > text:first-child { color:var(--club-secondary); font-weight:400; font-size:11px; }
.wallet-club-detail { margin-top:4px; flex-wrap:wrap; font-variant-numeric:tabular-nums; }
.pending-label { position: relative; display: inline-flex; align-items: center; gap: 4px; }
.pending-help { display: inline-flex; align-items: center; justify-content: center; padding: 6px; margin: -6px -4px; user-select: none; -webkit-user-select: none; cursor: pointer; }
.pending-bubble { position: absolute; left: -6px; top: calc(100% + 10px); z-index: 30; width: max-content; max-width: calc(100vw - 64px); padding: 8px 12px; border: 1px solid var(--club-border); border-radius: 10px; background: var(--club-surface); box-shadow: 0 8px 20px rgba(0, 0, 0, 0.12); color: var(--club-text); font-size: 12px; line-height: 1.5; pointer-events: none; }
.pending-bubble-arrow { position: absolute; left: 53px; top: -5px; width: 9px; height: 9px; border-left: 1px solid var(--club-border); border-top: 1px solid var(--club-border); background: var(--club-surface); transform: rotate(45deg); }
/* #ifdef MP-WEIXIN */
@media (min-width: 390px) {
  .wallet-balances-member { grid-template-columns: minmax(0,1.22fr) minmax(0,1fr); }
  .wallet-balances-member .wallet-balance { padding: 16px 12px; }
}
.wallet-coins { border-color: var(--club-border); background:var(--club-surface); }
.wallet-coins .wallet-number { margin-top: 8px; color: var(--club-warning); }
.wallet-coins .wallet-balance-note { color: var(--club-secondary); }
.wallet-bank-icon.wallet-coin-icon { background: var(--club-warning-bg); }
/* #endif */
.wallet-actions,.history-links { margin-top: 14px; }
.wallet-bank+.wallet-bank { border-top: 1px solid var(--club-border); }
.history-links { padding: 0 16px; }
.wallet-link { display:flex;align-items:center;justify-content:space-between;width:100%;min-height:48px;text-align:left;color:var(--club-text);font-size:14px; }
.wallet-link+.wallet-link { border-top:1px solid var(--club-border); }
.wallet-bank { display: flex; align-items: center; gap: 10px; width: 100%; padding: 14px 16px; text-align: left; }
.wallet-bank-icon { display: flex; flex: 0 0 36px; align-items: center; justify-content: center; height: 36px; border-radius: 50%; background: var(--club-wash); }
.wallet-bank-icon.wallet-income-icon { background: var(--club-tint); }
.wallet-bank-icon.wallet-wechat-icon { background: var(--club-success-bg); }
.wallet-bank-copy { display: flex; flex: 1; flex-direction: column; gap: 4px; min-width: 0; color: var(--club-text); font-size: 13px; overflow-wrap: anywhere; }
.wallet-simulation { margin-top: 14px; padding: 12px 14px; border-radius: var(--club-radius-sm); background: var(--club-wash); color: var(--club-link); }
.wallet-simulation > text { display: block; margin-top: 3px; }
.wallet-reconciliation { margin-top: 14px; }
.wallet-mask { position: fixed; top: 0; right: 0; bottom: 0; left: 0; z-index: 100; display: flex; justify-content: center; align-items: flex-end; background: rgba(9,30,26,.42); }
.wallet-backdrop { position: absolute; top: 0; right: 0; bottom: 0; left: 0; }
.wallet-sheet { position: relative; display: flex; flex-direction: column; width: 100%; max-width: var(--club-column); height: min(590px, 88vh); height: min(590px, 88dvh); max-height: 90vh; overflow: hidden; border-radius: 28px 28px 0 0; background: var(--club-surface); }
.wallet-sheet-handle { flex: 0 0 4px; width: 30px; margin: 7px auto 1px; border-radius: 999px; background: var(--club-border); }
.wallet-sheet-head { min-height: 60px; display: flex; align-items: center; justify-content: space-between; gap: 8px; padding: 4px 16px 6px; border-bottom: 1px solid var(--club-border); }
.wallet-close { @include materials.round-control; min-width: 44px; min-height: 44px; color: var(--club-secondary); font-size: 25px; line-height: 1; }
.wallet-form { flex: 1; min-height: 0; height: 0; }
.wallet-fields { padding: 16px; }
.withdraw-club-options { display:flex; flex-direction:column; gap:6px; margin-top:6px; }
.withdraw-reason { color:var(--club-warning); font-size:12px; line-height:1.5; }
.withdraw-club-option { display:flex; align-items:center; justify-content:space-between; gap:8px; min-height:52px; padding:8px 12px; text-align:left; border:1px solid var(--club-border); border-radius:var(--club-radius-sm); color:var(--club-text); }
.withdraw-club-option.selected { border-color:var(--club-primary); background:var(--club-tint); }
.withdraw-club-copy { min-width:0; display:flex; flex-direction:column; gap:3px; font-size:14px; overflow-wrap:anywhere; }
.withdraw-club-option[disabled] { color:var(--club-secondary); background:var(--club-raised); opacity:1; }
.wallet-consent { margin-top: 18px; padding-top: 14px; border-top: 1px solid var(--club-border); }
.wallet-consent .account-subpage-consent { align-items: center; min-height: 48px; margin-top: 4px; font-size: 14px; color: var(--club-text); }
.wallet-sheet-actions { @include materials.action-bar; }
.wallet-sheet-actions > .primary { margin-top: 0; }
.wallet-sheet-actions > .primary[disabled] { background: var(--club-raised); color: var(--club-secondary); opacity: 1; }
.wallet-submit-error { max-height: 3.4em; margin-bottom: 8px; overflow: auto; }
</style>
