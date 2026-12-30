<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue';
import { ArrowDown, ArrowUp, Refresh } from '@element-plus/icons-vue';
import { ApiError, money, type AdminWalletOverview, type ReportDates } from '@stellar/core';
import { api, useStaff } from '../store';
import ReportDateFilter from './ReportDateFilter.vue';
import WithdrawalDesk from './WithdrawalDesk.vue';
import ClubReports from './ClubReports.vue';

const props = defineProps<{ pendingWithdrawals?: number; readonly?: boolean }>();
const emit = defineEmits<{ expired: []; pendingCount: [count: number] }>();
const staff = useStaff();
const sections = computed(() => [
  { id: 'platform', label: '俱乐部收益' },
  { id: 'members', label: '陪玩收益' },
] as const);
const statuses = [
  { key: 'balance', label: '余额' },
  { key: 'withdrawing', label: '提现中' },
  { key: 'withdrawn', label: '已提现' },
] as const;
const active = ref<(typeof sections.value)[number]['id']>('platform');
const dates = ref<ReportDates>({});
const overview = ref<AdminWalletOverview | null>(null);
const loading = ref(false);
const loadError = ref('');
const revenueOpen = ref(false);
const sources=computed(()=>{
  const summary=overview.value;
  const labels={h5:'H5',mini:'小程序',unknown:'未识别'};
  return (['h5','mini','unknown'] as const).flatMap(source=>{
    const profit=summary?.platform.sources?.find(row=>row.source===source);
    const funds=summary?.members.sources?.find(row=>row.source===source);
    if(source==='unknown'&&!funds)return [];
    const orderNet=profit?.orderNet??0,memberCost=profit?.memberCost??0;
    const clubProfit=profit?.profit??(profit?.clubReceivable!=null?profit.clubReceivable-memberCost:profit?null:0);
    return [{source,label:labels[source],amount:profit?.amount??0,orderNet,memberCost,profit:clubProfit,
      balance:funds?.balance??0,withdrawing:funds?.withdrawing??0,withdrawn:funds?.withdrawn??0}];
  });
});
const withdrawalsOpen = ref(false);
const sectionLabel = computed(() => sections.value.find(s=>s.id===active.value)?.label);
const showNet = computed(() => overview.value?.platform.amount==null && !!overview.value?.platform.orderNet);
const deskPendingCount = ref<number | null>(null);
const pendingCount = computed(() => deskPendingCount.value ?? props.pendingWithdrawals ?? 0);
function onPendingCount(count: number) {
  deskPendingCount.value = count;
  emit('pendingCount', count);
}
const amount = (fen: number) => `¥${money(fen)}`;
let version = 0;
let refreshTimer: ReturnType<typeof setInterval> | undefined;

async function load(page = overview.value?.members.page ?? 1) {
  const owner = staff.session;
  if (!['admin', 'finance', 'viewer'].includes(owner?.role || '')) return;
  const request = ++version;
  const current = () => request === version && staff.session === owner;
  loading.value = true;
  loadError.value = '';
  try {
    const result = await api.adminWalletOverview(page,dates.value);
    if (current()) overview.value = result;
  } catch (error) {
    if (!current()) return;
    if (error instanceof ApiError && error.code === 401) emit('expired');
    else loadError.value = error instanceof Error ? error.message : '收益暂时无法加载';
  } finally {
    if (current()) loading.value = false;
  }
}

function refreshWhenVisible() {
  if (!document.hidden && !loading.value) void load();
}

watch(dates, () => {
  overview.value = null;
  void load(1);
});

watch(() => staff.session, () => {
  version++;
  overview.value = null;
  active.value = 'platform';
  loadError.value = '';
  loading.value = false;
  revenueOpen.value = false;
  withdrawalsOpen.value = false;
  dates.value = {};
});

onMounted(() => {
  void load(1);
  document.addEventListener('visibilitychange', refreshWhenVisible);
  refreshTimer = setInterval(refreshWhenVisible, 30_000);
});

onUnmounted(() => {
  version++;
  document.removeEventListener('visibilitychange', refreshWhenVisible);
  clearInterval(refreshTimer);
});
</script>

<template>
  <div class="wallet-overview">
    <div class="panel wallet-toolbar">
      <nav class="table-tabs wallet-sections" aria-label="钱包分类">
        <button v-for="section in sections" :key="section.id" type="button"
          :class="{active:active===section.id}" :aria-pressed="active===section.id"
          aria-controls="wallet-overview-pane" @click="active=section.id">
          {{section.label}}
          <span v-if="section.id==='members'&&pendingCount" class="todo-badge">{{pendingCount}}</span>
        </button>
      </nav>
      <ReportDateFilter v-model="dates" label="完成日期" />
      <el-button :icon="Refresh" :loading="loading" @click="load()">刷新收益</el-button>
    </div>

    <el-alert v-if="loadError" :title="loadError" type="error" :closable="false" show-icon />
    <p v-if="loading&&!overview" class="panel wallet-loading" role="status">正在查询钱包收益…</p>

    <section id="wallet-overview-pane" class="wallet-overview-pane" :aria-label="sectionLabel" :aria-busy="loading">
      <template v-if="active==='platform'">
        <div v-if="overview" class="panel wallet-platform">
          <dl class="wallet-metrics">
            <div>
              <dt>{{showNet?'订单净额':'订单总金额'}}</dt>
              <dd>{{amount(showNet?overview.platform.orderNet:overview.platform.amount??0)}}</dd>
            </div>
            <div class="wallet-primary"><dt>俱乐部收益</dt><dd>{{amount(overview.platform.profit)}}</dd></div>
            <div><dt>陪玩报酬</dt><dd>{{amount(overview.platform.memberCost)}}</dd></div>
          </dl>
          <dl v-if="overview.platform.clubReceivable!=null" class="wallet-metrics receipt-metrics">
            <div><dt>应收</dt><dd>{{amount(overview.platform.clubReceivable)}}</dd></div>
            <div><dt>待收</dt><dd>{{amount(overview.platform.clubUnsettled??0)}}</dd></div>
            <div><dt>已收</dt><dd>{{amount(overview.platform.clubSettled??0)}}</dd></div>
          </dl>
          <table v-if="overview.platform.sources" class="source-table" aria-label="俱乐部收益来源">
            <thead><tr>
              <th scope="col">收益来源</th>
              <th scope="col">俱乐部收益</th>
              <th scope="col">{{showNet?'订单净额':'订单金额'}}</th>
              <th scope="col">陪玩报酬</th>
            </tr></thead>
            <tbody><tr v-for="row in sources.filter(item=>item.source!=='unknown')" :key="row.source">
              <th scope="row">{{row.label}}</th>
              <td>{{row.profit==null?'—':amount(row.profit)}}</td>
              <td>{{amount(showNet?row.orderNet:row.amount)}}</td>
              <td>{{amount(row.memberCost)}}</td>
            </tr></tbody>
          </table>
          <p class="wallet-note">俱乐部和平台分别按扣除退款后的订单金额抽佣。俱乐部应收包含俱乐部收益和陪玩报酬。自营订单满足结算条件后自动记为已收，合作订单按实际付款记录确认。俱乐部与陪玩的结算独立办理。</p>
        </div>

        <div class="panel wallet-disclosure">
          <button type="button" :aria-expanded="revenueOpen" aria-controls="wallet-revenue-details" @click="revenueOpen=!revenueOpen">
            订单收益明细 <el-icon><component :is="revenueOpen?ArrowUp:ArrowDown"/></el-icon>
          </button>
          <div v-show="revenueOpen" id="wallet-revenue-details" class="wallet-disclosure-body">
            <ClubReports v-if="revenueOpen" section="revenue" own :dates="dates" @expired="emit('expired')"/>
          </div>
        </div>
      </template>

      <template v-else>
        <template v-if="overview">
          <div class="panel wallet-platform">
            <dl class="wallet-metrics">
              <div v-for="{key,label} in statuses" :key="key" :class="{'wallet-primary':key==='balance'}">
                <dt>{{label}}</dt><dd>{{amount(overview.members[key])}}</dd>
              </div>
            </dl>
            <table v-if="overview.members.sources" class="source-table" aria-label="打手收益来源">
              <thead><tr><th scope="col">收益来源</th><th v-for="{key,label} in statuses" :key="key" scope="col">{{label}}</th></tr></thead>
              <tbody><tr v-for="row in sources" :key="row.source">
                <th scope="row">{{row.label}}</th><td v-for="{key} in statuses" :key="key">{{amount(row[key])}}</td>
              </tr></tbody>
            </table>
            <p class="wallet-note"><template v-if="dates.startDate">仅统计所选期间完成的订单，提现审批仍显示全部申请。</template>余额包含待解冻报酬。订单确认完成后开始计算冻结期，金币订单还需核实渠道到账。打手可在本店开放日申请提现已解冻的报酬。俱乐部可用自有资金向陪玩付款，独立办理提现。</p>
          </div>

          <section class="panel wallet-member-table" aria-labelledby="wallet-member-heading">
            <div class="panel-heading"><h2 id="wallet-member-heading">陪玩资金明细</h2></div>
            <table v-if="overview.members.items.length">
              <thead><tr><th scope="col">陪玩</th><th scope="col">收益来源</th><th v-for="{key,label} in statuses" :key="key" scope="col">{{label}}</th></tr></thead>
              <tbody>
                <tr v-for="member in overview.members.items" :key="member.playerId">
                  <th scope="row">{{member.name}}</th>
                  <td>{{[member.hasH5&&'H5',member.hasMini&&'小程序',member.hasUnknown&&'未识别'].filter(Boolean).join('、')||'—'}}</td>
                  <td v-for="{key} in statuses" :key="key">{{amount(member[key])}}</td>
                </tr>
              </tbody>
            </table>
            <p v-else class="wallet-empty">暂无陪玩资金记录。</p>
            <div v-if="overview.members.totalCount>overview.members.pageSize" class="table-pagination">
              <el-pagination aria-label="陪玩资金明细分页" :current-page="overview.members.page" :disabled="loading"
                :page-size="overview.members.pageSize" :total="overview.members.totalCount" :pager-count="5"
                layout="prev, pager, next" background @current-change="load" />
            </div>
          </section>
        </template>

        <div class="panel wallet-disclosure">
          <button type="button" :aria-expanded="withdrawalsOpen" aria-controls="wallet-withdrawal-desk"
            @click="withdrawalsOpen=!withdrawalsOpen">
            <span class="wallet-disclosure-title">提现审批 <span v-if="pendingCount" class="todo-badge">{{pendingCount}}</span></span>
            <el-icon><component :is="withdrawalsOpen?ArrowUp:ArrowDown"/></el-icon>
          </button>
          <div v-show="withdrawalsOpen" id="wallet-withdrawal-desk" class="wallet-disclosure-body">
            <WithdrawalDesk v-if="withdrawalsOpen" :readonly="props.readonly" @updated="load()" @pending-count="onPendingCount" />
          </div>
        </div>
      </template>
    </section>
  </div>
</template>

<style scoped>
.wallet-overview,.wallet-overview-pane{display:grid;min-width:0;gap:16px}
.wallet-toolbar{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:8px 16px;padding:0 16px}
.wallet-toolbar>.el-button,.wallet-sections>button{min-height:44px}
.wallet-sections{flex:1 1 auto;border-bottom:0;padding-inline:0}
.wallet-sections>button{margin:0}
.wallet-loading,.wallet-empty{margin:0;padding:20px;color:var(--el-text-color-regular)}
.wallet-platform{padding:20px}
.wallet-metrics{display:grid;grid-auto-flow:column;grid-auto-columns:minmax(0,1fr);gap:12px;margin:0}
.receipt-metrics{margin-top:12px}
.wallet-metrics>div{display:grid;align-content:center;gap:7px;padding:14px;border:1px solid var(--el-border-color-lighter);border-radius:10px}
.wallet-metrics dt{color:var(--el-text-color-regular);font-size:13px;line-height:1.5}
.wallet-metrics dd{margin:0;color:var(--el-text-color-primary);font-size:clamp(17px,2vw,26px);font-variant-numeric:tabular-nums;font-weight:700;overflow-wrap:anywhere}
.wallet-metrics>.wallet-primary{background:var(--el-color-primary-light-9);border-color:var(--el-color-primary-light-7)}
.wallet-note{margin:12px 0 0;color:var(--el-text-color-regular);font-size:13px;line-height:1.6}
.source-table{border-collapse:collapse;width:100%;table-layout:fixed;margin-top:14px;font-variant-numeric:tabular-nums;font-size:13px}
.source-table th,.source-table td{text-align:right;padding:12px 14px;border-bottom:1px solid var(--club-border);overflow-wrap:anywhere}
.source-table thead th{font-weight:500;color:var(--club-secondary);background:var(--club-raised)}
.source-table th:first-child{text-align:left}
@media(max-width:560px){.source-table th,.source-table td{padding:10px 4px;font-size:12px}.wallet-member-table{overflow-x:auto}.wallet-member-table table{min-width:460px}}
.wallet-member-table table{width:100%;table-layout:fixed;border-collapse:collapse;font-size:13px}
.wallet-member-table th,.wallet-member-table td{padding:12px 16px;border-top:1px solid var(--el-border-color-lighter);line-height:1.5;text-align:right;overflow-wrap:anywhere}
.wallet-member-table th:first-child{width:28%;text-align:left}
.wallet-member-table thead th{color:var(--el-text-color-regular);font-weight:600;background:var(--el-fill-color-lighter)}
.wallet-member-table td{font-variant-numeric:tabular-nums}
.wallet-member-table .table-pagination{justify-content:flex-end}
.wallet-disclosure>button{display:flex;align-items:center;justify-content:space-between;gap:12px;width:100%;min-height:52px;padding:12px 20px;text-align:left;font-size:14px;font-weight:600;color:var(--el-text-color-primary)}
.wallet-disclosure-title{display:inline-flex;align-items:center;gap:8px}
@media (hover:hover){.wallet-disclosure>button:hover{background:var(--el-fill-color-lighter)}}
.wallet-disclosure>button:focus-visible,.wallet-sections>button:focus-visible{outline:2px solid var(--el-color-primary);outline-offset:-3px}
.wallet-disclosure-body{min-width:0;padding:0 16px 16px}
@media(max-width:720px){
  .wallet-toolbar{padding:0 12px 12px;gap:8px}
  .wallet-toolbar .report-date{order:1;flex-basis:100%}
  .wallet-sections{gap:14px}
}
@media(max-width:560px){
  .wallet-platform{padding:12px}
  .wallet-metrics{gap:6px}
  .wallet-metrics>div{padding:8px}
  .wallet-member-table th,.wallet-member-table td{padding-inline:6px;font-size:12px}
  .wallet-disclosure-body{padding-inline:8px}
}
</style>
