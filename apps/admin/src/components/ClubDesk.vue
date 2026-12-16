<script setup lang="ts">
import {computed,ref,watch} from 'vue';
import {ElMessage,ElMessageBox} from 'element-plus';
import {Search} from '@element-plus/icons-vue';
import type {OperatingClub,ClubReportSection} from '@stellar/core';
import ClubReports from './ClubReports.vue';
import {api} from '../store';

type Status=OperatingClub['status'];
const props=defineProps<{clubs:OperatingClub[]}>();
const emit=defineEmits<{reload:[];expired:[]}>();
const sections=[['clubs','俱乐部列表'],['players','打手列表'],['orders','订单列表'],['revenue','收益列表']] as const;
const section=ref<'clubs'|ClubReportSection>('clubs');
const clubId=ref('');
const pending=computed(()=>props.clubs.filter(c=>c.status==='pending').length);
function showClub(row:OperatingClub){
  clubId.value=row.id;
  section.value='players';
}
const filter=defineModel<Status|'all'>('filter',{default:'all'});
const query=ref(''),busy=ref(false);
watch(filter,()=>{query.value='';});
const labels:Record<Status,string>={pending:'待审核',active:'营业中',paused:'已暂停',removed:'已清退',rejected:'未通过'};
const tabs=['all','pending','active','paused','rejected','removed'] as const;
const visible=computed(()=>props.clubs.filter(c=>(filter.value==='all'||filter.value===c.status)
  &&[c.clubNo,c.name,c.ownerName,c.username,c.merchantId].join(' ').toLowerCase().includes(query.value.trim().toLowerCase())));
const selected=ref<OperatingClub>(),rate=ref<number>(),showReview=ref(false);
const adjusting=computed(()=>selected.value?.status!=='pending');
function review(row:OperatingClub){
  selected.value=row;
  rate.value=row.platformBps==null?undefined:row.platformBps/100;
  showReview.value=true;
}
async function saveRate(){
  const row=selected.value;
  if(!row||busy.value||rate.value==null||!Number.isFinite(rate.value))return;
  if(!adjusting.value)return change(row,'active');
  if(row.platformBps==null)return;
  busy.value=true;
  try{
    await api.updateClubRate(row.id,Math.round(rate.value*100),row.platformBps);
    showReview.value=false;ElMessage.success('平台抽佣比例已更新');
  }catch(error){
    ElMessage.error(error instanceof Error?error.message:'调整失败');
    showReview.value=false;
  }finally{busy.value=false;emit('reload');}
}
async function change(row:OperatingClub,status:Status){
  if(busy.value)return;
  const approve=status==='active'&&row.status==='pending';
  if(approve&&typeof rate.value!=='number'){ElMessage.warning('请填写约定的平台比例');return;}
  const verb={active:'恢复营业',paused:'暂停营业',removed:'清退',rejected:'拒绝入驻',pending:''}[status];
  const detail=status==='removed'?'清退后主理人账号将停用，无法恢复。订单及财务历史保留。':
    status==='paused'?'暂停期间商品停止对外展示，已有订单可继续履约。':'';
  busy.value=true;
  try{
    if(!approve)await ElMessageBox.confirm('确认对「'+row.name+'」执行'+verb+'？'+detail,verb,
      {confirmButtonText:verb,cancelButtonText:'取消',type:status==='active'?'info':'warning',closeOnClickModal:false});
    await api.changeClub(row.id,status,approve?Math.round(rate.value!*100):undefined);
    showReview.value=false;emit('reload');ElMessage.success(approve?'已通过入驻审核':'状态已更新');
  }catch(error){if(error!=='close'&&error!=='cancel')ElMessage.error(error instanceof Error?error.message:'操作失败');}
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
      <el-input v-model="query" class="search-input" :prefix-icon="Search" clearable aria-label="搜索俱乐部" placeholder="俱乐部 ID、名称、主理人或商户号"/>
      <span class="result-count">共 {{visible.length}} 家</span>
    </div>
    <el-table :data="visible" row-key="id" empty-text="没有匹配的俱乐部">
      <el-table-column label="俱乐部" min-width="185"><template #default="{row}">
        <strong>{{row.name}}</strong><div v-if="row.clubNo" class="cell-sub">ID　<span class="club-identifier">{{row.clubNo}}</span></div><div class="cell-sub">{{row.id==='official'?'官方俱乐部':new Date(row.createdAt).toLocaleDateString('zh-CN')+' 申请'}}</div>
      </template></el-table-column>
      <el-table-column label="主理人" min-width="140"><template #default="{row}">{{row.ownerName||(row.id==='official'?'平台管理':'—')}}<div class="cell-sub">{{row.username}}</div></template></el-table-column>
      <el-table-column label="状态" width="110"><template #default="{row}">
        <el-tag :type="row.status==='active'?'success':row.status==='pending'?'warning':'info'">{{labels[row.status as Status]}}</el-tag>
      </template></el-table-column>
      <el-table-column label="打手 / 商品" width="112"><template #default="{row}">
        {{row.playerCount}} / {{row.productCount}}
        <div v-if="!['pending','rejected'].includes(row.status)"><button type="button" class="club-detail" :aria-label="'查看'+row.name+'数据'" @click="showClub(row)">查看数据</button></div>
      </template></el-table-column>
      <el-table-column label="商户号 / 平台抽佣" min-width="155"><template #default="{row}">{{row.id==='official'?'官方收款':row.merchantId||'未登记'}}<div v-if="row.platformBps!=null" class="cell-sub">抽佣 {{row.platformBps/100}}%</div></template></el-table-column>
      <el-table-column label="操作" width="232" fixed="right"><template #default="{row}">
        <span v-if="row.id==='official'" class="cell-muted">官方自营</span>
        <template v-else-if="row.status==='pending'">
          <el-button type="primary" link :disabled="busy" @click="review(row)">审核入驻</el-button>
          <el-button type="danger" link :disabled="busy" @click="change(row,'rejected')">拒绝</el-button>
        </template>
        <template v-else-if="['active','paused'].includes(row.status)">
          <el-button type="primary" link :disabled="busy" @click="review(row)">调整抽佣</el-button>
          <el-button type="primary" link :disabled="busy" @click="change(row,row.status==='active'?'paused':'active')">{{row.status==='active'?'暂停营业':'恢复营业'}}</el-button>
          <el-button type="danger" link :disabled="busy" @click="change(row,'removed')">清退</el-button>
        </template>
        <span v-else>—</span>
      </template></el-table-column>
    </el-table>
    <el-dialog v-model="showReview" :title="adjusting?'调整平台抽佣':'审核俱乐部入驻'" width="min(450px,94vw)" :close-on-click-modal="false">
      <template v-if="selected">
        <h3>{{selected.name}}</h3><p>主理人　{{selected.ownerName}}（{{selected.username}}）</p><p>微信支付商户号　{{selected.merchantId||'未登记'}}</p>
        <el-form label-position="top"><el-form-item label="平台抽佣比例（%）" required>
          <el-input-number v-model="rate" :precision="2" :min="0" :max="100" :controls="false" placeholder="请输入比例"/>
        </el-form-item></el-form>
        <el-alert :title="adjusting?'保存后立即更新约定比例，历史订单不变。独立收款尚未接通。':'通过后启用主理人账号。商户号与比例仅作登记，独立收款尚未接通。'" :closable="false" show-icon type="info"/>
      </template>
      <template #footer><el-button @click="showReview=false">取消</el-button><el-button type="primary" :loading="busy" :disabled="rate==null||(adjusting&&Math.round(rate*100)===selected?.platformBps)" @click="saveRate">{{adjusting?'保存调整':'通过入驻'}}</el-button></template>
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
