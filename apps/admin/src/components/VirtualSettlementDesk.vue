<script setup lang="ts">
import {computed,onMounted,onUnmounted,ref,watch} from 'vue';
import {money,type VirtualSettlementOverview,type VirtualWithdrawalRecord} from '@stellar/core';
import {api,httpMode,useStaff} from '../store';
import {isOfficialAdmin} from '../official-admin';

const staff=useStaff();
const overview=ref<VirtualSettlementOverview|null>(null);
const loading=ref(false),loadError=ref('');
const amount=(fen:number)=>`¥${money(fen)}`;
const settlementTime=new Intl.DateTimeFormat('zh-CN',{
  timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',hourCycle:'h23',
});
const withdrawalTime=(timestamp?:number|null)=>timestamp==null?'—':settlementTime.format(timestamp).replaceAll('/','-');
const remaining=computed(()=>overview.value?.receipts.reduce((total,item)=>total+item.remaining,0)??0);
const withdrawalLabels:Record<VirtualWithdrawalRecord['status'],string>={
  submitted:'待确认',processing:'提现中',succeeded:'提现成功',failed:'提现失败',
};
const withdrawalPage=ref(1),pageSize=10;
const withdrawals=computed(()=>overview.value?.withdrawals??[]);
const showSource=computed(()=>withdrawals.value.some(item=>item.sourceAccount));
const showDestination=computed(()=>withdrawals.value.some(item=>item.destinationAccount));
const visibleWithdrawals=computed(()=>withdrawals.value.slice((withdrawalPage.value-1)*pageSize,withdrawalPage.value*pageSize));
watch(()=>withdrawals.value.length,count=>{
  withdrawalPage.value=Math.min(withdrawalPage.value,Math.max(1,Math.ceil(count/pageSize)));
});
let version=0,timer:ReturnType<typeof setInterval>|undefined;

async function load(){
  if(!httpMode||loading.value||!isOfficialAdmin(staff.session))return;
  const request=++version;
  loading.value=true;
  try{
    const result=await api.virtualSettlement();
    if(request===version){
      overview.value=result;
      loadError.value='';
    }
  }catch(e){
    if(request===version)loadError.value=e instanceof Error?e.message:'微信结算状态暂时无法加载。';
  }finally{
    if(request===version)loading.value=false;
  }
}
function loadWhenVisible(){
  if(!document.hidden)void load();
}
watch(()=>staff.session?.userId,()=>{
  version++;
  loading.value=false;
  overview.value=null;
  loadError.value='';
  void load();
});
onMounted(()=>{
  if(!httpMode)return;
  void load();
  document.addEventListener('visibilitychange',loadWhenVisible);
  timer=setInterval(loadWhenVisible,30_000);
});
onUnmounted(()=>{
  version++;
  clearInterval(timer);
  document.removeEventListener('visibilitychange',loadWhenVisible);
});
</script>

<template>
  <section v-if="!httpMode" class="panel settlement-unavailable" aria-label="虚拟支付对账">
    <h2>虚拟支付对账</h2>
    <p>微信结算状态只在已连接正式支付渠道的后台展示。</p>
  </section>
  <div v-else class="virtual-settlement">
    <p class="settlement-intro">微信虚拟支付到账由系统核验，用于陪玩可提现资金及合作俱乐部付款。自营俱乐部在订单完成且付款和成员报酬核实后自动记账。</p>
    <div v-if="loadError" class="settlement-error settlement-feedback" role="alert">
      <span>{{loadError}}</span>
      <el-button :loading="loading" @click="load">重新加载</el-button>
    </div>
    <div v-if="overview" class="summary-strip">
      <div><span>待对账订单</span><strong>{{overview.pendingOrders.length}} <small>笔</small></strong></div>
      <div><span>微信结算单剩余额度</span><strong>{{amount(remaining)}}</strong></div>
    </div>
    <section class="panel settlement-panel" aria-labelledby="virtual-orders-title" :aria-busy="loading">
      <div class="panel-heading"><h2 id="virtual-orders-title">待对账订单</h2></div>
      <ul v-if="overview?.pendingOrders.length" class="settlement-rows">
        <li v-for="item in overview.pendingOrders" :key="item.orderId" class="settlement-row">
          <div><strong>{{item.orderId}}</strong><span class="settlement-meta">完成于 {{settlementTime.format(item.finishedAt)}}</span></div>
          <dl class="settlement-values">
            <div><dt>订单金额</dt><dd>{{amount(item.orderAmount)}}</dd></div>
            <div v-if="item.allocatedAmount!=null"><dt>已核验金额</dt><dd>{{amount(item.allocatedAmount)}}</dd></div>
            <div v-if="item.requiredAmount!=null"><dt>需核验总额</dt><dd>{{amount(item.requiredAmount)}}</dd></div>
            <div><dt>最早可解冻时间</dt><dd>{{settlementTime.format(item.withdrawableAt)}}</dd></div>
          </dl>
        </li>
      </ul>
      <p v-else-if="loading&&!overview" class="settlement-empty" role="status">正在查询待对账订单…</p>
      <p v-else-if="overview" class="settlement-empty">暂无待对账订单。</p>
    </section>
    <section class="panel settlement-panel" aria-labelledby="virtual-receipts-title" :aria-busy="loading">
      <div class="panel-heading">
        <h2 id="virtual-receipts-title">微信结算单</h2>
        <el-button class="settlement-refresh" :loading="loading" @click="load">刷新状态</el-button>
      </div>
      <ul v-if="overview?.receipts.length" class="settlement-rows">
        <li v-for="item in overview.receipts" :key="item.id" class="settlement-row">
          <div><strong>{{item.reference}}</strong><span class="settlement-meta">微信结算于 {{settlementTime.format(item.settledAt)}}</span></div>
          <dl class="settlement-values">
            <div><dt>结算净额</dt><dd>{{amount(item.amount)}}</dd></div>
            <div><dt>已对账</dt><dd>{{amount(item.allocated)}}</dd></div>
            <div><dt>剩余额度</dt><dd>{{amount(item.remaining)}}</dd></div>
          </dl>
        </li>
      </ul>
      <p v-else-if="loading&&!overview" class="settlement-empty" role="status">正在查询微信结算单…</p>
      <p v-else-if="overview" class="settlement-empty">暂无已确认的微信结算单。</p>
    </section>
    <section class="panel settlement-panel withdrawal-panel" aria-labelledby="virtual-withdrawals-title" :aria-busy="loading">
      <div class="panel-heading">
        <h2 id="virtual-withdrawals-title">虚拟支付提现记录</h2>
        <span class="withdrawal-route">小程序虚拟支付资金 → 银行卡</span>
      </div>
      <template v-if="withdrawals.length">
        <table aria-labelledby="virtual-withdrawals-title" aria-describedby="withdrawal-time-note">
          <thead><tr>
            <th scope="col">发起时间</th><th scope="col">提现单号</th>
            <th v-if="showSource" scope="col">出款账户</th><th v-if="showDestination" scope="col">入款账户</th>
            <th scope="col" class="withdrawal-amount">金额</th><th scope="col">状态</th>
            <th scope="col">提现成功时间</th>
          </tr></thead>
          <tbody>
            <tr v-for="item in visibleWithdrawals" :key="item.withdrawNo">
              <td data-label="发起时间" class="withdrawal-time">{{withdrawalTime(item.createdAt)}}</td>
              <td data-label="提现单号" class="withdrawal-number"><span>{{item.withdrawNo}}</span></td>
              <td v-if="showSource" data-label="出款账户">{{item.sourceAccount||'—'}}</td>
              <td v-if="showDestination" data-label="入款账户">{{item.destinationAccount||'—'}}</td>
              <td data-label="金额" class="withdrawal-amount">{{amount(item.amount)}}</td>
              <td data-label="状态"><span class="withdrawal-status" :class="item.status">{{withdrawalLabels[item.status]||'待确认'}}</span></td>
              <td data-label="提现成功时间" class="withdrawal-time">{{item.status==='succeeded'?withdrawalTime(item.successConfirmedAt):'—'}}</td>
            </tr>
          </tbody>
        </table>
        <p id="withdrawal-time-note">提现成功时间为系统查单确认时间（北京时间），实际到账以银行记录为准。</p>
        <div v-if="withdrawals.length>pageSize" class="withdrawal-pages">
          <span>最近 {{withdrawals.length}} 笔</span>
          <el-pagination v-model:current-page="withdrawalPage" :page-size="pageSize" :total="withdrawals.length"
            :pager-count="5" layout="prev, pager, next" size="small" background/>
        </div>
      </template>
      <p v-else-if="loading&&!overview" class="settlement-empty" role="status">正在查询提现记录…</p>
      <p v-else-if="overview" class="settlement-empty">{{overview.withdrawals?'暂无虚拟支付提现记录。':'当前服务暂未提供提现记录。'}}</p>
    </section>
  </div>
</template>

<style scoped>
.virtual-settlement{display:grid;grid-template-columns:minmax(0,1fr);gap:16px}
.settlement-intro,.settlement-unavailable{color:var(--el-text-color-regular);font-size:13px;line-height:1.6}
.settlement-unavailable,.settlement-feedback{padding:16px}
.settlement-feedback{display:flex;align-items:center;justify-content:space-between;gap:12px;border-radius:var(--el-border-radius-base);background:var(--el-color-danger-light-9)}
.settlement-error{color:var(--el-color-danger-dark-2)}
.summary-strip{margin:0}
.settlement-panel .panel-heading{flex-wrap:wrap}
.settlement-refresh,.settlement-feedback>.el-button{min-height:44px}
.settlement-rows{padding:0;margin:0;list-style:none}
.settlement-row{display:flex;flex-wrap:wrap;align-items:center;gap:12px 24px;padding:14px 20px;border-top:1px solid var(--el-border-color-light)}
.settlement-row>div:first-child{flex:1 1 160px;min-width:0;overflow-wrap:anywhere}
.settlement-meta{display:block;color:var(--el-text-color-regular);margin-top:4px}
.settlement-values{flex:2 1 250px;display:flex;flex-wrap:wrap;gap:10px 22px;margin:0}
.settlement-values div{min-width:76px}
.settlement-values dt{color:var(--el-text-color-regular);font-size:12px}
.settlement-values dd{margin:4px 0 0;font-weight:600;overflow-wrap:anywhere;font-variant-numeric:tabular-nums}
.settlement-empty{color:var(--el-text-color-regular);padding:20px;border-top:1px solid var(--el-border-color-light)}
.withdrawal-panel{container-type:inline-size}
.withdrawal-route,.withdrawal-pages,th{color:var(--club-secondary);font-size:13px}
table{width:100%;border-collapse:collapse;text-align:left;font-size:13px;font-variant-numeric:tabular-nums}
th,td{border-top:1px solid var(--el-border-color-light);padding:14px 12px;line-height:1.6;white-space:nowrap}
th{font-weight:500;background:var(--el-fill-color-lighter)}
th:first-child,td:first-child{padding-left:20px}
th:last-child,td:last-child{padding-right:20px}
.withdrawal-number{width:27%;white-space:normal;overflow-wrap:anywhere}
.withdrawal-number span{user-select:all;font:12px/1.6 ui-monospace,Menlo,Consolas,monospace;text-wrap:balance}
#withdrawal-time-note{margin:0;padding:10px 20px;border-top:1px solid var(--el-border-color-light);color:var(--club-secondary);font-size:12px;line-height:1.6}
.withdrawal-amount{text-align:right}
td.withdrawal-amount{font-weight:700}
.withdrawal-status{display:inline-flex;align-items:center;gap:6px;color:var(--el-color-warning)}
.withdrawal-status::before{content:'';width:6px;height:6px;border-radius:50%;background:currentColor}
.withdrawal-status.succeeded{color:var(--el-color-success)}
.withdrawal-status.failed{color:var(--el-color-danger)}
.withdrawal-pages{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:12px;padding:14px 20px;border-top:1px solid var(--el-border-color-light)}
@container (max-width:980px){
  th,td{padding-inline:8px}
  .withdrawal-time{white-space:normal;word-break:keep-all}
}
@container (max-width:800px){
  table,tbody{display:block}
  thead{position:absolute;clip-path:inset(50%);width:1px;height:1px;overflow:hidden}
  tbody tr{display:grid;gap:8px;padding:16px;border-top:1px solid var(--el-border-color-light)}
  tr td[data-label]{display:flex;justify-content:space-between;gap:12px;text-align:right;padding:0;width:auto;border:0;white-space:normal;overflow-wrap:anywhere}
  td::before{content:attr(data-label);color:var(--club-secondary);font-weight:400;flex:none}
  .withdrawal-pages,#withdrawal-time-note{padding:12px 16px}
}
</style>
