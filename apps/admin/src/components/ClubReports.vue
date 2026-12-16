<script setup lang="ts">
import {computed, onMounted, onUnmounted, ref, watch} from 'vue';
import {Refresh, Search} from '@element-plus/icons-vue';
import {ApiError, money, statusLabels, time, type ClubReport, type ClubReportFilters,
  type ClubReportSection, type OperatingClub, type OrderStatus} from '@stellar/core';
import {api,useStaff} from '../store';

const props=defineProps<{section:ClubReportSection; clubs?:OperatingClub[]; own?:boolean; showPlatformProfit?:boolean}>();
const emit=defineEmits<{expired:[]}>();
const staff=useStaff();
const clubId=defineModel<string>('clubId',{default:''});
const source=ref<ClubReportFilters['source']>('all');
const search=ref('');
const data=ref<ClubReport>();
const totals=computed(()=>data.value?.totals);
const loading=ref(false),error=ref('');
const page=ref(1);
const isRevenue=computed(()=>props.section==='revenue');
const isPlayers=computed(()=>props.section==='players');
const scopedClubs=computed(()=>props.clubs?.filter(c=>!['pending','rejected'].includes(c.status))??[]);
const prices=computed(()=>{
  if(props.showPlatformProfit){
    return [['orderNet','订单净额'],['memberCost','打手报酬'],['clubProfit','俱乐部收益'],['platformProfit','平台收益']] as const;
  }
  const order=totals.value?.amount==null&&data.value?.totalCount
    ? ['orderNet','订单净额'] as const : ['amount','订单金额'] as const;
  const base=[order,['memberCost','打手报酬']] as const;
  return staff.session?.official?base:[...base,['clubProfit','俱乐部收益']] as const;
});
const primaryMetric=computed(()=>props.showPlatformProfit?'platformProfit':staff.session?.official?prices.value[0][0]:'clubProfit');
const empty=computed(()=>isPlayers.value?'暂无符合条件的打手':isRevenue.value?'暂无已完成且核实付款的订单':'暂无符合条件的订单');
const amount=(value:number|null|undefined)=>value==null?'—':'¥'+money(value);
const rowKey=(row:ClubReport['items'][number])=>row.orderId||row.clubId+'/'+row.playerId;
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
      source:isPlayers.value?'all':source.value,q:search.value},props.own);
    if(!current())return;
    if(!next.items.length&&page.value>1){paginate(Math.max(1,Math.ceil(next.totalCount/next.pageSize)));return;}
    data.value=next;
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
watch([()=>props.section,clubId,source,search,()=>staff.session],(next,last)=>{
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
      <el-button v-if="own" :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
    </div>
    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon/>
    <div v-if="totals" class="panel report-summary">
      <dl :class="{'with-platform':props.showPlatformProfit}">
        <div v-for="[id,label] in prices" :key="id">
          <dt>{{label}}</dt><dd :class="{accent:id===primaryMetric}">{{amount(data?.totalCount===0?0:totals[id])}}</dd>
        </div>
      </dl>
      <template v-if="props.showPlatformProfit">
        <p v-if="own&&staff.session?.official">自营订单净额扣除打手报酬后，全部计入平台收益。</p>
        <p v-else>订单净额已扣除确认退款。平台收益按下单时约定的比例计算，扣除平台收益与打手报酬后为俱乐部收益。<span v-if="!own">君茂电竞自营收益计入平台。</span></p>
      </template>
      <p v-if="totals.unpricedCount" class="notice">{{totals.unpricedCount}} 笔历史订单缺少约定比例，未计入{{props.showPlatformProfit?'俱乐部及平台收益':'俱乐部收益'}}。</p>
    </div>
    <div class="panel report-table">
      <el-table :key="section" :data="data?.items??[]" :row-key="rowKey" :empty-text="loading?'正在加载…':error?'数据不可用':empty">
        <el-table-column v-if="!own" label="所属俱乐部" min-width="154">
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
          <el-table-column label="订单" min-width="226"><template #default="{row}">
            <strong>{{row.productTitle||row.gameName||'历史订单'}}</strong>
            <div class="cell-sub order-number">{{row.orderId}}</div>
            <div class="cell-sub">{{isRevenue?'完成':'下单'}} {{time(isRevenue?row.finishedAt:row.createdAt)}}</div>
          </template></el-table-column>
          <el-table-column :label="isRevenue?'收益来源':'支付来源'" width="98"><template #default="{row}">
            <el-tag v-if="row.source!=='unknown'" :type="row.source==='mini'?'success':'info'">{{row.source==='mini'?'小程序':'H5'}}</el-tag>
            <span v-else class="cell-sub">{{row.paidAt?'未识别':'未付款'}}</span>
          </template></el-table-column>
          <template v-if="isRevenue">
            <el-table-column v-for="[key,label] in prices" :key="key" :label="label" align="right" min-width="114">
              <template #default="{row}">
                <span class="amount">{{amount(row[key])}}</span>
                <div v-if="key==='amount'&&row.amount>row.orderNet" class="cell-sub">已退款 {{amount(row.amount-row.orderNet)}}</div>
                <div v-if="key==='platformProfit'" class="cell-sub">{{row.clubId==='official'?'自营':row.platformBps==null?'比例缺失':'抽佣 '+row.platformBps/100+'%'}}</div>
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
  </section>
</template>
<style scoped>
.club-report{display:grid;gap:14px;min-width:0;font-variant-numeric:tabular-nums}
.report-toolbar{display:flex;align-items:center;gap:10px;flex-wrap:wrap;padding:14px 16px}
.club-scope{flex:0 1 230px}
.report-keywords{flex:1 1 232px;min-width:0}
.report-source{flex:0 1 132px}
.report-toolbar :deep(.el-select__wrapper),.report-toolbar :deep(.el-input__wrapper),.report-toolbar .el-button{min-height:44px;font-size:13px}
.report-summary{padding:18px}
.report-summary dl{display:grid;grid-auto-flow:column;grid-auto-columns:minmax(0,1fr);margin:0;gap:18px 12px}
.report-summary dt,.report-summary p{font-size:13px;line-height:1.6;color:var(--club-secondary)}
.report-summary dd{margin:5px 0 0;font-size:clamp(18px,1.8vw,26px);font-weight:650;overflow-wrap:anywhere}
.report-summary .accent{color:var(--club-primary)}
.report-summary p{margin:14px 0 0}
.report-summary .notice{color:var(--club-warning)}
.report-table{min-width:0}
.report-table :deep(.cell){overflow-wrap:anywhere;font-size:13px}
.report-table .cell-sub{font-size:12px;line-height:1.6;color:var(--club-secondary)}
.order-number{user-select:all;word-break:break-all}
.amount{white-space:nowrap}
.table-pagination{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:10px;font-size:13px}
@media(max-width:720px){
  .club-scope,.report-keywords{flex-basis:100%}
  .report-source{flex:1 1 126px}
  .report-summary dl.with-platform{grid-auto-flow:row;grid-template-columns:repeat(2,minmax(0,1fr))}
}
</style>
