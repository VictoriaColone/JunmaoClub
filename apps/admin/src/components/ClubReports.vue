<script setup lang="ts">
import {computed, onMounted, onUnmounted, ref, watch} from 'vue';
import {Refresh, Search} from '@element-plus/icons-vue';
import {ElMessage,ElMessageBox} from 'element-plus';
import {ApiError, money, requestKey, statusLabels, time, type ClubReport, type ClubReportFilters,
  type ClubReportSection, type ClubReportRow, type ClubPayout, type OperatingClub, type OrderStatus,
  type ClubBatchSettlementInput, type ClubBatchSettlementOrder} from '@stellar/core';
import {api,useStaff} from '../store';
import VirtualSettlementDesk from './VirtualSettlementDesk.vue';

const props=defineProps<{section:ClubReportSection; clubs?:OperatingClub[]; own?:boolean; showPlatformProfit?:boolean}>();
const emit=defineEmits<{expired:[]}>();
const staff=useStaff();
const clubId=defineModel<string>('clubId',{default:''});
const source=ref<ClubReportFilters['source']>('all');
const search=ref('');
const cutoffDate=ref('');
const data=ref<ClubReport>();
const totals=computed(()=>data.value?.totals);
const loading=ref(false),error=ref('');
const page=ref(1);
const isRevenue=computed(()=>props.section==='revenue');
const isPlayers=computed(()=>props.section==='players');
const scopedClubs=computed(()=>props.clubs?.filter(c=>!['pending','rejected'].includes(c.status))??[]);
const prices=computed(()=>{
  if(props.showPlatformProfit){
    return [['amount','订单金额'],['platformProfit','平台收益'],['clubReceivable','俱乐部收益'],['clubUnsettled','未结算'],['clubSettled','已结算']] as const;
  }
  const order=totals.value?.amount==null&&data.value?.totalCount
    ? ['orderNet','订单净额'] as const : ['amount','订单金额'] as const;
  return [order,['memberCost','陪玩报酬'],['clubProfit','俱乐部余额']] as const;
});
const primaryMetric=computed(()=>props.showPlatformProfit?'platformProfit':'clubProfit');
const empty=computed(()=>isPlayers.value?'暂无符合条件的打手':isRevenue.value?'暂无已完成且核实付款的订单':'暂无符合条件的订单');
const amount=(value:number|null|undefined)=>value==null?'—':'¥'+money(value);
function valueFor(row:ClubReportRow|NonNullable<ClubReport['totals']>,key:(typeof prices.value)[number][0]){
  // Own official-club reports show the club's retained earnings. Historical rows may only contain net and member costs.
  if(key==='clubProfit'&&props.own&&staff.session?.official&&row.orderNet!=null&&row.memberCost!=null)return row.orderNet-row.memberCost;
  return row[key];
}
const rowKey=(row:ClubReport['items'][number])=>row.orderId||row.clubId+'/'+row.playerId;
const settlementRow=ref<ClubReportRow>(),settlementOpen=ref(false),settlementPayout=ref<ClubPayout>();
const settlementLoading=ref(false),settling=ref(false),settlementError=ref(''),settlementReference=ref('');
let settlementRevision=0;
const canSettle=computed(()=>isRevenue.value&&props.showPlatformProfit&&!props.own&&staff.session?.official&&staff.session.role==='admin');
const maxBatchOrders=100;
const selectedOrders=ref(new Map<string,number>());
const batchScopeReady=computed(()=>canSettle.value&&!!clubId.value&&/^\d{4}-\d{2}-\d{2}$/.test(cutoffDate.value));
const cutoffEnd=computed(()=>Date.parse(cutoffDate.value+'T00:00:00+08:00')+86_400_000);
const selectedTotal=computed(()=>Array.from(selectedOrders.value.values()).reduce((sum,value)=>sum+value,0));
function eligibleForBatch(row:ClubReportRow){
  return batchScopeReady.value&&row.clubId===clubId.value&&!!row.orderId&&!pendingOrder(row.orderId)&&row.settlementEligible===true&&
    (row.finishedAt??Infinity)<cutoffEnd.value&&Number.isSafeInteger(row.clubUnsettled)&&(row.clubUnsettled??0)>0;
}
const selectablePage=computed(()=>(data.value?.items??[]).filter(eligibleForBatch));
const selectedOnPage=computed(()=>selectablePage.value.filter(row=>selectedOrders.value.has(row.orderId!)).length);
const wholePageSelected=computed(()=>selectablePage.value.length>0&&selectedOnPage.value===selectablePage.value.length);
function selectOrder(row:ClubReportRow,selected:boolean){
  if(!eligibleForBatch(row)||loading.value||!row.orderId||settling.value)return;
  if(!selected){selectedOrders.value.delete(row.orderId);return;}
  if(selectedOrders.value.size>=maxBatchOrders&&!selectedOrders.value.has(row.orderId)){
    ElMessage.warning('每批最多选择 100 笔订单');return;
  }
  selectedOrders.value.set(row.orderId,row.clubUnsettled!);
}
function selectPage(selected:boolean){
  if(loading.value||settling.value)return;
  if(!selected){selectablePage.value.forEach(row=>selectedOrders.value.delete(row.orderId!));return;}
  const added=selectablePage.value.filter(row=>!selectedOrders.value.has(row.orderId!));
  if(selectedOrders.value.size+added.length>maxBatchOrders){ElMessage.warning('每批最多选择 100 笔订单，请调整选择。');return;}
  added.forEach(row=>selectedOrders.value.set(row.orderId!,row.clubUnsettled!));
}
function reconcileSelection(rows:ClubReportRow[]){
  let changed=false;
  for(const row of rows){
    if(row.orderId&&selectedOrders.value.has(row.orderId)&&
      (!eligibleForBatch(row)||selectedOrders.value.get(row.orderId)!==row.clubUnsettled)){
      selectedOrders.value.delete(row.orderId);changed=true;
    }
  }
  if(changed)ElMessage.warning('部分订单的待结金额或状态已变化，已取消选择。');
}
type BatchDraft={clubName:string;total:number;input:ClubBatchSettlementInput};
const batchDraft=ref<BatchDraft>();
// Preserve the exact payload after an uncertain response so a retry can only register the original transfer.
const pendingBatch=ref<BatchDraft>();
const retryingBatch=computed(()=>!!batchDraft.value&&batchDraft.value.input.requestId===pendingBatch.value?.input.requestId);
const settlementContext=computed(()=>batchDraft.value?{
  clubName:batchDraft.value.clubName,label:`截止 ${batchDraft.value.input.cutoffDate}（上海时间，含当日） · ${batchDraft.value.input.orders.length} 笔订单`,amount:batchDraft.value.total
}:settlementRow.value?{clubName:settlementRow.value.clubName,label:settlementRow.value.orderId,amount:settlementRow.value.clubUnsettled}:null);
const channelOpen=ref(false);
const hasPayee=computed(()=>{
  const details=settlementPayout.value;
  return !!(details?.wechatQr||details?.alipayQr||(details?.bankName&&details?.bankHolder&&details?.bankCard));
});
function clearSettlement(){
  settlementRevision++;settlementPayout.value=undefined;settlementRow.value=undefined;batchDraft.value=undefined;
  settlementReference.value='';settlementError.value='';settlementLoading.value=false;
}
function pendingOrder(orderId?:string){return !!pendingBatch.value?.input.orders.some(item=>item.orderId===orderId);}
async function openSettlement(row:ClubReportRow){
  if(!canSettle.value||!row.orderId||!row.settlementEligible||!row.clubUnsettled||pendingOrder(row.orderId)||settling.value||settlementLoading.value)return;
  clearSettlement();settlementRow.value={...row};await openPayout(row.clubId);
}
async function openBatch(){
  if(!batchScopeReady.value||!selectedOrders.value.size||pendingBatch.value||settling.value||loading.value)return;
  const club=scopedClubs.value.find(row=>row.id===clubId.value);
  if(!club){ElMessage.warning('请先选择待结算俱乐部');return;}
  const orders:ClubBatchSettlementOrder[]=Array.from(selectedOrders.value,([orderId,amount])=>({orderId,amount}));
  clearSettlement();
  batchDraft.value={clubName:club.name,total:selectedTotal.value,input:{clubId:club.id,cutoffDate:cutoffDate.value,
    orders,requestId:globalThis.crypto?.randomUUID?.()??requestKey()}};
  await openPayout(club.id);
}
function reopenPendingBatch(){
  if(!pendingBatch.value||settling.value||settlementOpen.value)return;
  clearSettlement();batchDraft.value=pendingBatch.value;settlementReference.value=pendingBatch.value.input.reference??'';
  settlementOpen.value=true;
}
async function openPayout(club:string){
  settlementOpen.value=true;settlementLoading.value=true;
  const session=staff.session,request=settlementRevision;
  try{
    const details=await api.clubPayout(club);
    if(request===settlementRevision&&session===staff.session)settlementPayout.value=details;
  }catch(cause){
    if(request!==settlementRevision||session!==staff.session)return;
    if(cause instanceof ApiError&&cause.code===401)emit('expired');
    else settlementError.value=cause instanceof Error?cause.message:'收款资料读取失败';
  }finally{if(request===settlementRevision)settlementLoading.value=false;}
}
async function confirmSettlement(){
  const row=settlementRow.value,batch=batchDraft.value,session=staff.session,request=settlementRevision;
  if(!canSettle.value||(!batch&&!row?.orderId)||(!retryingBatch.value&&!hasPayee.value)||settling.value)return;
  const context=settlementContext.value;
  if(!context?.amount)return;
  settling.value=true;
  let submittedBatch=false;
  try{
    if(!retryingBatch.value){
      await ElMessageBox.confirm(`确认已经向「${context.clubName}」实际支付 ${amount(context.amount)} 的服务报酬？${batch?`本批共 ${batch.input.orders.length} 笔订单。`:''}`,
        '确认已结算',{confirmButtonText:'确认已付款',cancelButtonText:'取消',type:'warning',closeOnClickModal:false});
    }
    if(request!==settlementRevision||session!==staff.session)return;
    if(batch){
      const draft=retryingBatch.value?pendingBatch.value!:{...batch,input:{...batch.input,reference:settlementReference.value.trim()||undefined}};
      pendingBatch.value=draft;batchDraft.value=draft;submittedBatch=true;
      const result=await api.settleClubRevenueBatch(draft.input);
      if(request!==settlementRevision||session!==staff.session)return;
      if(result?.clubId!==draft.input.clubId||result.amount!==draft.total||result.orderCount!==draft.input.orders.length){
        throw new Error('批次回执与原登记内容不符，请核对后重试原批次。');
      }
      draft.input.orders.forEach(item=>selectedOrders.value.delete(item.orderId));pendingBatch.value=undefined;
    }else if(row?.orderId&&row.clubUnsettled){
      await api.settleClubRevenue(row.orderId,row.clubUnsettled,settlementReference.value.trim()||undefined);
      if(request===settlementRevision&&session===staff.session)selectedOrders.value.delete(row.orderId);
    }
    if(request!==settlementRevision||session!==staff.session)return;
    settlementOpen.value=false;clearSettlement();ElMessage.success(batch?'已登记批量俱乐部结算':'已登记俱乐部结算');await load();
  }catch(cause){
    if(request!==settlementRevision||session!==staff.session)return;
    if(cause instanceof ApiError&&cause.code===401)emit('expired');
    else if(cause!=='cancel'&&cause!=='close'){
      // A definite rejection can be corrected. For ambiguous failures, keep the immutable request for retry.
      if(submittedBatch&&cause instanceof ApiError&&cause.code>=400&&cause.code<500)pendingBatch.value=undefined;
      settlementError.value=cause instanceof Error?cause.message:'结算登记失败，请核对付款记录后处理。';
      if(submittedBatch)settlementError.value+=' 请核对实际付款记录，避免重复转账。';
    }
  }finally{settling.value=false;}
}
let revision=0;
let typing:ReturnType<typeof setTimeout>|undefined;
let polling:ReturnType<typeof setInterval>|undefined;
async function load(){
  clearTimeout(typing);
  const owner=staff.session;
  if(!owner)return;
  const request=++revision;
  const current=()=>revision===request&&staff.session===owner;
  loading.value=true;
  error.value='';
  try{
    const next=await api.clubReport(props.section,{clubId:clubId.value,page:page.value,
      source:isPlayers.value?'all':source.value,q:search.value,cutoffDate:canSettle.value?cutoffDate.value||undefined:undefined},props.own);
    if(!current())return;
    if(!next.items.length&&page.value>1){paginate(Math.max(1,Math.ceil(next.totalCount/next.pageSize)));return;}
    data.value=next;
    reconcileSelection(next.items);
  }catch(e){
    if(!current())return;
    if(e instanceof ApiError&&e.code===401)emit('expired');
    else error.value=e instanceof Error?e.message:'数据加载失败';
  }finally{if(current())loading.value=false;}
}
function paginate(next:number){
  if(page.value===next)return;
  page.value=next;
  void load();
}
function reset(debounce=false){
  clearTimeout(typing);
  ++revision;
  data.value=undefined;
  error.value='';
  page.value=1;
  loading.value=true;
  if(debounce)typing=setTimeout(load,300);
  else void load();
}
function refreshVisible(){
  if(!document.hidden&&!loading.value)void load();
}
watch(()=>props.section,()=>{search.value='';source.value='all';});
watch([()=>props.section,clubId,source,search,()=>staff.session,cutoffDate],(next,last)=>{
  if(next[0]!==last[0]||next[1]!==last[1]||next[4]!==last[4]||next[5]!==last[5])selectedOrders.value.clear();
  if(next[4]!==last[4]){settlementOpen.value=false;clearSettlement();pendingBatch.value=undefined;}
  reset(next[3]!==last[3]&&!!next[3]&&next[0]===last[0]);
});
watch(()=>props.clubs,refreshVisible);
onMounted(()=>{
  void load();
  if(props.own){
    polling=setInterval(refreshVisible,30000);
    document.addEventListener('visibilitychange',refreshVisible);
  }
});
onUnmounted(()=>{
  clearSettlement();
  ++revision;
  clearTimeout(typing);
  clearInterval(polling);
  document.removeEventListener('visibilitychange',refreshVisible);
});
</script>
<template>
  <section class="club-report" :aria-busy="loading">
    <div class="panel report-toolbar">
      <el-select v-if="!own" v-model="clubId" class="club-scope" aria-label="筛选俱乐部" placeholder="全部俱乐部" filterable clearable :value-on-clear="''">
        <el-option label="全部俱乐部" value=""/>
        <el-option v-for="c in scopedClubs" :key="c.id" :label="c.name+' · '+c.clubNo" :value="c.id"/>
      </el-select>
      <el-input v-model="search" class="report-keywords" :prefix-icon="Search" :maxlength="100" clearable aria-label="搜索列表"
        :placeholder="isPlayers?'打手昵称、俱乐部名称或 ID':'订单号、商品、用户或打手昵称'" @keyup.enter="load"/>
      <el-select v-if="!isPlayers" v-model="source" class="report-source" aria-label="筛选来源">
        <el-option label="全部来源" value="all"/><el-option label="H5" value="h5"/><el-option label="小程序" value="mini"/>
      </el-select>
      <label v-if="canSettle" class="cutoff-date">
        <span>截止日期（上海，含当日）</span>
        <input v-model="cutoffDate" type="date" aria-label="结算截止日期（上海时间，含当日）"/>
      </label>
      <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
    </div>
    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon/>
    <div v-if="totals" class="panel report-summary">
      <dl :class="{'with-platform':props.showPlatformProfit}">
        <div v-for="[id,label] in prices" :key="id">
          <dt>{{label}}</dt><dd :class="{accent:id===primaryMetric}">{{amount(data?.totalCount===0?0:valueFor(totals,id))}}</dd>
        </div>
      </dl>
      <p v-if="props.showPlatformProfit">订单退款从实付金额扣除后，按订单约定比例核算平台收益与合作俱乐部应收服务报酬。俱乐部收益包含其陪玩报酬。平台与俱乐部的结算独立于陪玩报酬付款，完成实际付款后登记已结算。</p>
      <p v-if="totals.unpricedCount" class="notice">{{totals.unpricedCount}} 笔历史订单缺少约定比例，未计入{{props.showPlatformProfit?'俱乐部及平台收益':'俱乐部收益'}}。</p>
    </div>
    <div class="panel report-table">
      <div v-if="canSettle" class="batch-toolbar">
        <div class="batch-summary">
          <strong>已选 {{selectedOrders.size}} 笔 · 合计 <b>{{amount(selectedTotal)}}</b></strong>
          <span class="cell-sub">{{batchScopeReady?'支持跨页勾选，每批最多 100 笔。':'选择一个俱乐部和截止日期后，可勾选符合结算条件的订单。'}}</span>
        </div>
        <div class="batch-tools">
          <el-button :disabled="!selectedOrders.size||settling" @click="selectedOrders.clear()">清空选择</el-button>
          <el-button type="primary" :disabled="!batchScopeReady||!selectedOrders.size||!!pendingBatch||loading||settling" @click="openBatch">批量办理结算</el-button>
        </div>
        <div v-if="pendingBatch" class="batch-pending" role="status">
          <span>「{{pendingBatch.clubName}}」{{pendingBatch.input.orders.length}} 笔、{{amount(pendingBatch.total)}} 的登记结果待核对，请勿重复转账。</span>
          <el-button link type="primary" :disabled="settling" @click="reopenPendingBatch">重试原批次登记</el-button>
        </div>
      </div>
      <el-table :key="section" :data="data?.items??[]" :row-key="rowKey" :empty-text="loading?'正在加载…':error?'数据不可用':empty">
        <el-table-column v-if="canSettle" width="48" align="center">
          <template #header><el-checkbox :model-value="wholePageSelected" :indeterminate="selectedOnPage>0&&!wholePageSelected"
            :disabled="!selectablePage.length||loading||settling" aria-label="全选当前页可结算订单" @change="selectPage($event===true)"/></template>
          <template #default="{row}"><el-checkbox :model-value="selectedOrders.has(row.orderId)"
            :disabled="!eligibleForBatch(row)||loading||settling||pendingOrder(row.orderId)" :aria-label="'选择订单 '+row.orderId" @change="selectOrder(row,$event===true)"/></template>
        </el-table-column>
        <el-table-column v-if="!own" label="所属俱乐部" min-width="132">
          <template #default="{row}"><strong>{{row.clubName}}</strong><div class="cell-sub">ID {{row.clubNo}}</div></template>
        </el-table-column>
        <template v-if="isPlayers">
          <el-table-column prop="name" label="打手昵称" min-width="132"/>
          <el-table-column label="服务类型" min-width="126"><template #default="{row}">{{[row.hourly&&'组队',row.escort&&'护航'].filter(Boolean).join(' · ')}}</template></el-table-column>
          <el-table-column label="接单状态" width="112"><template #default="{row}">
            <el-tag :type="row.available?'success':'info'">{{row.available?'可接单':'暂停接单'}}</el-tag>
          </template></el-table-column>
          <el-table-column label="首次通过考核" width="145"><template #default="{row}">{{time(row.joinedAt)}}</template></el-table-column>
        </template>
        <template v-else>
          <el-table-column label="订单" :min-width="isRevenue?190:226"><template #default="{row}">
            <strong>{{row.productTitle||row.gameName||'历史订单'}}</strong>
            <div class="cell-sub order-number">{{row.orderId}}</div>
            <div class="cell-sub">{{isRevenue?'完成':'下单'}} {{time(isRevenue?row.finishedAt:row.createdAt)}}</div>
          </template></el-table-column>
          <el-table-column :label="isRevenue?'收益来源':'支付来源'" width="88"><template #default="{row}">
            <el-tag v-if="row.source!=='unknown'" :type="row.source==='mini'?'success':'info'">{{row.source==='mini'?'小程序':'H5'}}</el-tag>
            <span v-else class="cell-sub">{{row.paidAt?'未识别':'未付款'}}</span>
          </template></el-table-column>
          <template v-if="isRevenue">
            <el-table-column v-for="[key,label] in prices" :key="key" :label="label" align="right" min-width="102">
              <template #default="{row}">
                <span class="amount">{{amount(valueFor(row,key))}}</span>
                <div v-if="key==='amount'&&row.amount!=null&&row.orderNet!=null&&row.amount>row.orderNet" class="cell-sub">已退款 {{amount(row.amount-row.orderNet)}}</div>
                <div v-if="key==='platformProfit'" class="cell-sub">{{(row.selfOperated??row.clubId==='official')?'自营':row.platformBps==null?'比例缺失':'抽佣 '+row.platformBps/100+'%'}}</div>
              </template>
            </el-table-column>
            <el-table-column v-if="canSettle" label="结算操作" min-width="126" fixed="right">
              <template #default="{row}">
                <el-button v-if="row.settlementEligible&&row.clubUnsettled>0" link type="primary" :disabled="settling||settlementLoading||pendingOrder(row.orderId)" @click="openSettlement(row)">办理结算</el-button>
                <span v-else-if="row.clubSettled>0&&row.clubUnsettled===0" class="cell-sub">已结算</span>
                <span v-else class="cell-sub">{{row.settlementBlockReason||'—'}}</span>
              </template>
            </el-table-column>
          </template>
          <template v-else>
            <el-table-column label="用户 / 打手" min-width="136"><template #default="{row}">{{row.bossName}}<div class="cell-sub">打手 · {{row.playerName||'未接单'}}</div></template></el-table-column>
            <el-table-column label="订单金额" min-width="112" align="right"><template #default="{row}">{{amount(row.amount)}}</template></el-table-column>
            <el-table-column label="订单状态" width="112"><template #default="{row}">
              {{statusLabels[row.status as OrderStatus]}}
              <div v-if="row.refundStatus==='refunded'" class="cell-sub">已退款</div>
              <div v-else-if="['pending','processing'].includes(row.refundStatus)" class="cell-sub">售后中</div>
            </template></el-table-column>
          </template>
        </template>
      </el-table>
      <div v-if="data" class="table-pagination">
        <span>共 {{data.totalCount}} {{isPlayers?'条':'笔'}}</span>
        <el-pagination v-if="data.totalCount>data.pageSize" :current-page="data.page" :page-size="data.pageSize"
          :disabled="loading" :total="data.totalCount" :pager-count="5" layout="prev, pager, next" background @current-change="paginate"/>
      </div>
    </div>
    <section v-if="canSettle" class="panel channel-disclosure">
      <button type="button" :aria-expanded="channelOpen" @click="channelOpen=!channelOpen">虚拟支付渠道对账 {{channelOpen?'−':'+'}}</button>
      <div v-if="channelOpen" class="channel-body"><VirtualSettlementDesk/></div>
    </section>
    <el-dialog v-model="settlementOpen" :title="batchDraft?'批量俱乐部报酬结算':'俱乐部报酬结算'" width="min(520px,94vw)" :close-on-click-modal="false"
      :show-close="!settling" :close-on-press-escape="!settling" destroy-on-close @closed="clearSettlement">
      <div v-if="settlementContext" class="settlement-detail">
        <strong>{{settlementContext.clubName}}</strong><span class="cell-sub">{{settlementContext.label}}</span><span class="cell-sub">实际付款金额</span><strong class="settlement-amount">{{amount(settlementContext.amount)}}</strong>
        <details v-if="batchDraft" class="batch-orders"><summary>查看本批订单（{{batchDraft.input.orders.length}} 笔）</summary>
          <ul><li v-for="item in batchDraft.input.orders" :key="item.orderId"><span>{{item.orderId}}</span><strong>{{amount(item.amount)}}</strong></li></ul>
        </details>
        <template v-if="retryingBatch">
          <el-alert title="原批次登记结果待核对，请勿再次转账。重试将使用完全相同的批次编号和金额。" type="warning" :closable="false"/>
          <p v-if="settlementReference">转账流水号　{{settlementReference}}</p>
        </template>
        <p v-else-if="settlementLoading" role="status">正在加载收款资料…</p>
        <template v-else-if="settlementPayout">
          <div v-if="settlementPayout.bankCard" class="settlement-bank">
            <p>开户人 / 账户名称　{{settlementPayout.bankHolder}}</p><p>开户银行　{{settlementPayout.bankName}}</p><p>银行账号　{{settlementPayout.bankCard}}</p>
          </div>
          <div class="settlement-qrs">
            <div v-if="settlementPayout.wechatQr"><span>微信收款码</span><el-image :src="settlementPayout.wechatQr" :preview-src-list="[settlementPayout.wechatQr]" preview-teleported fit="contain"/></div>
            <div v-if="settlementPayout.alipayQr"><span>支付宝收款码</span><el-image :src="settlementPayout.alipayQr" :preview-src-list="[settlementPayout.alipayQr]" preview-teleported fit="contain"/></div>
          </div>
          <el-alert v-if="!hasPayee" title="该俱乐部尚未登记有效收款资料，请在俱乐部管理中补齐。" type="warning" :closable="false"/>
          <p v-else>请先通过已登记的收款方式完成实际转账，再确认已结算。</p>
          <el-input v-model="settlementReference" :maxlength="100" placeholder="转账流水号（选填）" aria-label="转账流水号" :disabled="settling"/>
        </template>
        <el-alert v-if="settlementError" :title="settlementError" type="error" :closable="false" show-icon/>
      </div>
      <template #footer><el-button :disabled="settling" @click="settlementOpen=false">关闭</el-button><el-button type="primary" :loading="settling" :disabled="(!retryingBatch&&!hasPayee)||settlementLoading" @click="confirmSettlement">{{retryingBatch?'重试原批次登记':'确认已结算'}}</el-button></template>
    </el-dialog>
  </section>
</template>
<style scoped>
.club-report{display:grid;gap:14px;min-width:0;font-variant-numeric:tabular-nums}
.report-toolbar{display:flex;align-items:center;gap:10px;flex-wrap:wrap;padding:14px 16px}
.club-scope{flex:0 1 230px}
.report-keywords{flex:1 1 232px;min-width:0}
.report-source{flex:0 1 132px}
.report-toolbar :deep(.el-select__wrapper),.report-toolbar :deep(.el-input__wrapper),.report-toolbar .el-button{min-height:44px;font-size:13px}
.cutoff-date{display:flex;align-items:center;gap:8px;flex-wrap:wrap;font-size:12px;color:var(--club-secondary)}
.cutoff-date input{min-height:44px;padding:8px 10px;border:1px solid var(--club-border);border-radius:7px;color:var(--club-text);background:var(--club-raised);color-scheme:dark;font:inherit}
.cutoff-date input:focus-visible{outline:2px solid var(--club-primary);outline-offset:2px}
.report-summary{padding:18px}
.report-summary dl{display:grid;grid-template-columns:repeat(auto-fit,minmax(128px,1fr));margin:0;gap:18px 12px}
.report-summary dt,.report-summary p{font-size:13px;line-height:1.6;color:var(--club-secondary)}
.report-summary dd{margin:5px 0 0;font-size:clamp(18px,1.8vw,26px);font-weight:650;overflow-wrap:anywhere}
.report-summary .accent{color:var(--club-primary)}
.report-summary p{margin:14px 0 0}
.report-summary .notice{color:var(--club-warning)}
.report-table{min-width:0}
.batch-toolbar,.batch-tools,.batch-pending{display:flex;align-items:center;flex-wrap:wrap;gap:10px}
.batch-toolbar{justify-content:space-between;padding:14px 18px;border-bottom:1px solid var(--club-border)}
.batch-summary{display:grid;gap:5px;min-width:0}
.batch-summary b{color:var(--club-primary)}
.batch-tools>.el-button{margin:0;min-height:40px}
.batch-pending{flex-basis:100%;color:var(--club-warning);font-size:13px}
.batch-orders{padding:8px 12px;border:1px solid var(--club-border);border-radius:8px}
.batch-orders summary{cursor:pointer;font-weight:500}
.batch-orders ul{list-style:none;max-height:210px;overflow:auto;padding:0;margin:8px 0 0}
.batch-orders li{display:flex;justify-content:space-between;gap:10px;overflow-wrap:anywhere;padding:5px 0}
.report-table :deep(.cell){overflow-wrap:anywhere;font-size:13px}
.report-table .cell-sub{font-size:12px;line-height:1.6;color:var(--club-secondary)}
.order-number{user-select:all;word-break:break-all}
.amount{white-space:nowrap}
.table-pagination{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:10px;font-size:13px}
.settlement-detail,.settlement-qrs>div{display:grid;gap:8px}
.settlement-amount{font-size:26px;color:var(--club-primary)}
.settlement-detail p{line-height:1.6;overflow-wrap:anywhere;margin:6px 0}
.settlement-bank{border:1px solid var(--club-border);border-radius:8px;padding:8px 12px}
.settlement-qrs{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:12px}
.settlement-qrs .el-image{width:100%;height:160px;background:white;border-radius:6px;cursor:zoom-in}
.channel-disclosure>button{width:100%;padding:16px 20px;text-align:left;font-weight:600;color:var(--club-text);min-height:48px}
.channel-body{padding:0 16px 16px}
@media(max-width:720px){
  .club-scope,.report-keywords{flex-basis:100%}
  .report-source{flex:1 1 126px}
  .report-summary dl.with-platform{grid-auto-flow:row;grid-template-columns:repeat(2,minmax(0,1fr))}
}
</style>
