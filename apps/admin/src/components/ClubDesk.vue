<script setup lang="ts">
import {computed,onBeforeUnmount,ref,watch} from 'vue';
import {ElMessage,ElMessageBox} from 'element-plus';
import {Search} from '@element-plus/icons-vue';
import {ApiError,type OperatingClub,type ClubReportSection} from '@stellar/core';
import ClubReports from './ClubReports.vue';
import ClubPayoutFields from './ClubPayoutFields.vue';
import {clubPayoutInput,emptyClubPayout} from '../club-payout';
import {api,useStaff} from '../store';

type Status=OperatingClub['status'];
const props=defineProps<{clubs:OperatingClub[];readonly?:boolean}>();
const emit=defineEmits<{reload:[];expired:[]}>();
const staff=useStaff();
const sections=[['clubs','俱乐部列表'],['players','打手列表'],['orders','订单列表']] as const;
const section=ref<'clubs'|Exclude<ClubReportSection,'revenue'>>('clubs');
const clubId=ref('');
const pending=computed(()=>props.clubs.filter(c=>c.status==='pending').length);
function showClub(row:OperatingClub){
  clubId.value=row.id;
  section.value='players';
}
const filter=defineModel<Status|'all'>('filter',{default:'all'});
const query=ref(''),busy=ref(false);
watch(filter,()=>{query.value='';});
const labels:Record<Status,string>={pending:'待审核',active:'运营中',paused:'已停止',removed:'已清退',rejected:'未通过'};
const tabs=['all','pending','active','paused','rejected','removed'] as const;
const visible=computed(()=>props.clubs.filter(c=>(filter.value==='all'||filter.value===c.status)
  &&[c.clubNo,c.name,c.ownerName,c.username].join(' ').toLowerCase().includes(query.value.trim().toLowerCase())));
const selected=ref<OperatingClub>(),rate=ref<number>(),showReview=ref(false);
const adjusting=computed(()=>selected.value?.status!=='pending');
const selfOperated=(club:OperatingClub)=>club.selfOperated??club.id==='official';
const payoutOpen=ref(false),payoutClub=ref<OperatingClub>(),payout=ref(emptyClubPayout());
const payoutLoading=ref(false),payoutReady=ref(false),payoutEncoding=ref(false),payoutError=ref('');
let payoutRevision=0;
function clearPayout(){
  payoutRevision++;payoutClub.value=undefined;payout.value=emptyClubPayout();payoutReady.value=false;
  payoutLoading.value=false;payoutEncoding.value=false;payoutError.value='';
}
function onError(error:unknown,fallback:string){
  if(error instanceof ApiError&&error.code===401){emit('expired');return;}
  if(error!=='close'&&error!=='cancel')ElMessage.error(error instanceof Error?error.message:fallback);
}
async function openPayout(row:OperatingClub){
  if(props.readonly)return;
  if(busy.value||payoutLoading.value)return;
  clearPayout();payoutClub.value=row;payoutOpen.value=true;payoutLoading.value=true;
  const revision=payoutRevision,session=staff.session;
  try{
    const result=await api.clubPayout(row.id);
    if(revision!==payoutRevision||staff.session!==session)return;
    payout.value={...emptyClubPayout(),...result};payoutReady.value=true;
  }catch(error){
    if(revision!==payoutRevision||staff.session!==session)return;
    if(error instanceof ApiError&&error.code===401)emit('expired');
    else payoutError.value=error instanceof Error?error.message:'收款资料读取失败';
  }finally{if(revision===payoutRevision)payoutLoading.value=false;}
}
async function savePayout(){
  if(props.readonly)return;
  const row=payoutClub.value;
  if(!row||!payoutReady.value||payoutLoading.value||payoutEncoding.value||busy.value)return;
  busy.value=true;
  try{
    await api.updateClubPayout(row.id,clubPayoutInput(payout.value));
    payoutOpen.value=false;emit('reload');ElMessage.success('俱乐部收款资料已更新');
  }catch(error){onError(error,'更新失败');}
  finally{busy.value=false;}
}
async function toggleSelfOperated(row:OperatingClub){
  if(props.readonly)return;
  if(busy.value)return;
  const enabled=!selfOperated(row),label=enabled?'设为自营':'不再自营';
  const missingPayout=!enabled&&!row.bankConfigured&&!row.wechatQrConfigured&&!row.alipayQrConfigured;
  busy.value=true;
  try{
    await ElMessageBox.confirm(`确认将「${row.name}」${label}？变更仅对之后创建的订单生效。${missingPayout?'请登记至少一种收款方式后继续接收新订单。':''}`,label,
      {confirmButtonText:label,cancelButtonText:'取消',type:'warning',closeOnClickModal:false});
    await api.setClubSelfOperated(row.id,enabled);
    emit('reload');ElMessage.success('经营方式已更新');
  }catch(error){onError(error,'经营方式更新失败');}
  finally{busy.value=false;}
}
watch(()=>staff.session,()=>{payoutOpen.value=false;clearPayout();});
onBeforeUnmount(clearPayout);
function review(row:OperatingClub){
  if(props.readonly)return;
  selected.value=row;
  rate.value=row.platformBps==null?undefined:row.platformBps/100;
  showReview.value=true;
}
async function saveRate(){
  if(props.readonly)return;
  const row=selected.value;
  if(!row||busy.value||rate.value==null||!Number.isFinite(rate.value))return;
  const bps=Math.round(rate.value*100);
  if(bps+(row.defaultCommissionBps??0)>10000){
    ElMessage.warning('平台抽佣与俱乐部默认抽佣合计不能超过 100%');
    return;
  }
  if(!adjusting.value)return change(row,'active');
  if(row.platformBps==null)return;
  busy.value=true;
  try{
    await api.updateClubRate(row.id,bps,row.platformBps);
    showReview.value=false;ElMessage.success('平台抽佣比例已更新');
  }catch(error){
    onError(error,'调整失败');
  }finally{busy.value=false;emit('reload');}
}
async function change(row:OperatingClub,status:Status){
  if(props.readonly)return;
  if(busy.value)return;
  const approve=status==='active'&&row.status==='pending';
  if(approve&&typeof rate.value!=='number'){ElMessage.warning('请填写约定的平台比例');return;}
  const verb={active:'恢复运营',paused:'停止运营',removed:'清退',rejected:'拒绝入驻',pending:''}[status];
  const detail=status==='removed'?'清退后主理人账号将停用，无法恢复。订单及财务历史保留。':
    status==='paused'?'暂停期间商品停止对外展示，已有订单可继续履约。':'';
  busy.value=true;
  try{
    if(!approve)await ElMessageBox.confirm('确认对「'+row.name+'」执行'+verb+'？'+detail,verb,
      {confirmButtonText:verb,cancelButtonText:'取消',type:status==='active'?'info':'warning',closeOnClickModal:false});
    await api.changeClub(row.id,status,approve?Math.round(rate.value!*100):undefined);
    showReview.value=false;emit('reload');ElMessage.success(approve?'已通过入驻审核':'状态已更新');
  }catch(error){onError(error,'操作失败');}
  finally{busy.value=false;}
}
</script>
<template>
  <nav class="panel table-tabs club-sections" aria-label="俱乐部管理分类">
    <button v-for="[id,label] in sections" :key="id" type="button" :aria-pressed="section===id"
      :class="{active:section===id}" @click="section=id">
      {{label}}<span v-if="id==='clubs'&&pending&&section!=='clubs'" class="todo-badge">{{pending}}</span>
    </button>
  </nav>
  <ClubReports v-if="section!=='clubs'" show-platform-profit v-model:club-id="clubId" :section="section" :clubs="clubs" @expired="emit('expired')"/>
  <section v-else class="panel club-desk">
    <div class="table-tabs">
      <button v-for="s in tabs" :key="s" :aria-pressed="filter===s" :class="{active:filter===s}" @click="filter=s">
        {{s==='all'?'全部俱乐部':labels[s]}}<span v-if="s==='pending'&&clubs.some(c=>c.status===s)" class="todo-badge">{{clubs.filter(c=>c.status===s).length}}</span>
      </button>
    </div>
    <div class="table-toolbar">
      <el-input v-model="query" class="search-input" :prefix-icon="Search" clearable aria-label="搜索俱乐部" placeholder="俱乐部 ID、名称、主理人或账号"/>
      <span class="result-count">共 {{visible.length}} 家</span>
    </div>
    <el-table :data="visible" row-key="id" empty-text="没有匹配的俱乐部">
      <el-table-column label="俱乐部" min-width="185"><template #default="{row}">
        <strong>{{row.name}}</strong><div v-if="row.clubNo" class="cell-sub">ID　<span class="club-identifier">{{row.clubNo}}</span></div><div class="cell-sub">{{selfOperated(row)?'自营俱乐部':'合作俱乐部'}}</div>
      </template></el-table-column>
      <el-table-column label="主理人" min-width="140"><template #default="{row}">{{row.ownerName||(row.id==='official'?'平台管理':'—')}}<div class="cell-sub">{{row.username}}</div></template></el-table-column>
      <el-table-column label="状态" width="110"><template #default="{row}">
        <el-tag :type="row.status==='active'?'success':row.status==='pending'?'warning':'info'">{{labels[row.status as Status]}}</el-tag>
      </template></el-table-column>
      <el-table-column label="打手 / 商品" width="112"><template #default="{row}">
        {{row.playerCount}} / {{row.productCount}}
        <div v-if="!['pending','rejected'].includes(row.status)"><button type="button" class="club-detail" :aria-label="'查看'+row.name+'数据'" @click="showClub(row)">查看数据</button></div>
      </template></el-table-column>
      <el-table-column label="分佣" min-width="150"><template #default="{row}">
        <div>{{row.platformBps==null?'平台比例待定':'平台 '+row.platformBps/100+'%'}}</div>
        <div v-if="row.defaultCommissionBps!=null" class="cell-sub">俱乐部默认 {{row.defaultCommissionBps/100}}%</div>
      </template></el-table-column>
      <el-table-column label="收款资料" min-width="150"><template #default="{row}">
        <span>{{[row.bankConfigured&&'银行卡',row.wechatQrConfigured&&'微信',row.alipayQrConfigured&&'支付宝'].filter(Boolean).join(' / ')||'未登记'}}</span>
        <div v-if="!readonly"><el-button type="primary" link :disabled="busy" @click="openPayout(row)">查看 / 修改</el-button></div>
      </template></el-table-column>
      <el-table-column v-if="!readonly" label="操作" width="250" fixed="right"><template #default="{row}">
        <template v-if="row.status==='pending'">
          <el-button type="primary" link :disabled="busy" @click="review(row)">审核入驻</el-button>
          <el-button type="danger" link :disabled="busy" @click="change(row,'rejected')">拒绝</el-button>
        </template>
        <template v-else-if="['active','paused'].includes(row.status)">
          <el-button type="primary" link :disabled="busy" @click="review(row)">调整分佣</el-button>
          <el-button type="primary" link :disabled="busy" @click="change(row,row.status==='active'?'paused':'active')">{{row.status==='active'?'停止运营':'恢复运营'}}</el-button>
          <el-button type="primary" link :disabled="busy" @click="toggleSelfOperated(row)">{{selfOperated(row)?'不再自营':'设为自营'}}</el-button>
          <el-button v-if="row.id!=='official'" type="danger" link :disabled="busy" @click="change(row,'removed')">清退</el-button>
        </template>
        <span v-else>—</span>
      </template></el-table-column>
    </el-table>
    <el-dialog v-if="!readonly" v-model="showReview" :title="adjusting?'调整平台抽佣':'审核俱乐部入驻'" width="min(450px,94vw)" :close-on-click-modal="false">
      <template v-if="selected">
        <h3>{{selected.name}}</h3><p>主理人　{{selected.ownerName||(selected.id==='official'?'平台管理':'—')}}<span v-if="selected.username">（{{selected.username}}）</span></p><p>俱乐部默认抽佣 {{selected.defaultCommissionBps!=null?selected.defaultCommissionBps/100+'%':'未设置'}}</p>
        <el-form label-position="top"><el-form-item label="平台抽佣比例（%）" required>
          <el-input-number v-model="rate" :precision="2" :min="0" :max="100" :controls="false" placeholder="请输入比例"/>
        </el-form-item></el-form>
        <el-alert :title="adjusting?'仅对新订单生效。平台和俱乐部分别按订单金额抽佣，合计不超过 100%。':'通过后启用主理人账号。平台和俱乐部分别按订单金额抽佣，合计不超过 100%。'" :closable="false" show-icon type="info"/>
      </template>
      <template #footer><el-button @click="showReview=false">取消</el-button><el-button type="primary" :loading="busy" :disabled="rate==null||(adjusting&&Math.round(rate*100)===selected?.platformBps)" @click="saveRate">{{adjusting?'保存调整':'通过入驻'}}</el-button></template>
    </el-dialog>
    <el-dialog v-if="!readonly" v-model="payoutOpen" :title="(payoutClub?.name||'俱乐部')+' · 收款资料'" width="min(540px,94vw)"
      :close-on-click-modal="false" :show-close="!busy&&!payoutEncoding" :close-on-press-escape="!busy&&!payoutEncoding" destroy-on-close @closed="clearPayout">
      <p v-if="payoutLoading" role="status">正在读取收款资料…</p>
      <el-alert v-if="payoutError" :title="payoutError" type="error" show-icon :closable="false"/>
      <ClubPayoutFields v-if="payoutReady" v-model="payout" id-prefix="club-payout" :disabled="busy" @processing="payoutEncoding=$event"/>
      <template #footer>
        <el-button :disabled="busy||payoutEncoding" @click="payoutOpen=false">关闭</el-button>
        <el-button type="primary" :loading="busy" :disabled="!payoutReady||payoutLoading||payoutEncoding" @click="savePayout">保存收款资料</el-button>
      </template>
    </el-dialog>
  </section>
</template>
<style scoped>
.club-sections{margin-bottom:16px;display:flex;flex-wrap:wrap;gap:0 22px}
.club-sections>button{position:relative;margin:0;min-height:48px;font-size:14px;white-space:nowrap}
.club-detail{color:var(--club-primary);min-height:44px;font-size:13px}
.club-detail:focus-visible,.club-sections>button:focus-visible{outline:2px solid var(--club-primary);outline-offset:-3px}
@media(max-width:600px){.club-sections{display:grid;grid-template-columns:repeat(2,1fr);gap:0 10px}.club-sections>button{font-size:13px}}
.club-desk .table-tabs{overflow-x:auto;white-space:nowrap}
.club-desk .table-tabs button,.club-desk .el-button.is-link{min-height:44px}
.club-desk p{line-height:1.65;overflow-wrap:anywhere}
.club-desk :deep(.cell){overflow-wrap:anywhere}
</style>
