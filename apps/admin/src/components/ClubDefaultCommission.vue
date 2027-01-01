<script setup lang="ts">
import {computed,onMounted,onBeforeUnmount,ref,watch} from 'vue';
import {ElMessage} from 'element-plus';
import {ApiError,type ClubDefaultCommission} from '@stellar/core';
import {api,useStaff} from '../store';

const staff=useStaff();
const emit=defineEmits<{expired:[];loaded:[number]}>();
const original=ref<ClubDefaultCommission>(),rate=ref<number>(),referral=ref<number>();
function apply(result:ClubDefaultCommission){
  original.value=result;
  rate.value=result.defaultCommissionBps/100;
  referral.value=result.referralBps/100;
  emit('loaded',result.referralBps);
}
const locked=computed(()=>loading.value||saving.value||!original.value);
const exceeds=computed(()=>rate.value!=null&&referral.value!=null&&referral.value>rate.value);
const changes=computed(()=>{
  if(!original.value||rate.value==null||referral.value==null||exceeds.value)return;
  if(![rate.value,referral.value].every(value=>Number.isFinite(value)&&value>=0&&value<=100))return;
  const defaultCommissionBps=Math.round(rate.value*100),referralBps=Math.round(referral.value*100);
  if(defaultCommissionBps!==original.value.defaultCommissionBps||referralBps!==original.value.referralBps)
    return {defaultCommissionBps,referralBps};
});
const loading=ref(false),saving=ref(false),error=ref('');
let revision=0;
async function load(){
  const session=staff.session,request=++revision;
  if(session?.role!=='admin')return;
  loading.value=true;error.value='';
  try{
    const result=await api.clubDefaultCommission();
    if(request!==revision||staff.session!==session)return;
    apply(result);
  }catch(cause){
    if(request!==revision||staff.session!==session)return;
    if(cause instanceof ApiError&&cause.code===401)emit('expired');
    else error.value=cause instanceof Error?cause.message:'默认抽佣读取失败';
  }finally{if(request===revision)loading.value=false;}
}
async function save(){
  const session=staff.session,request=revision;
  const next=changes.value;
  if(locked.value||!next)return;
  saving.value=true;
  try{
    const result=await api.updateClubDefaultCommission(next.defaultCommissionBps,next.referralBps);
    if(request!==revision||staff.session!==session)return;
    apply(result);
    ElMessage.success('佣金与推荐返点已保存');
  }catch(cause){
    if(request!==revision||staff.session!==session)return;
    if(cause instanceof ApiError&&cause.code===401)emit('expired');
    else ElMessage.error(cause instanceof Error?cause.message:'保存失败，请重试');
  }finally{if(request===revision)saving.value=false;}
}
watch(()=>staff.session,()=>{original.value=undefined;rate.value=undefined;referral.value=undefined;saving.value=false;void load();});
onMounted(load);
onBeforeUnmount(()=>{revision++;});
</script>

<template>
  <section class="panel commission-settings" aria-label="佣金与推荐返点">
    <template v-if="original">
      <div class="commission-row">
        <div>
          <label for="default-rate">默认佣金（俱乐部抽佣比例）</label>
          <p>适用于新入驻成员。俱乐部和平台分别按订单金额抽佣，合计不超过 100%。</p>
        </div>
        <div class="commission-controls">
          <el-input-number id="default-rate" v-model="rate" :min="0" :max="100" :precision="2" :controls="false" :disabled="locked" aria-label="默认佣金百分比"/>
          <span>%</span>
        </div>
      </div>
      <div class="commission-row">
        <div>
          <label for="referral-rate">推荐返点</label>
          <p>订单结算后，从俱乐部收益中按订单净额给介绍人返点。比例不能超过默认佣金或任一成员的抽佣比例。</p>
          <p v-if="exceeds" class="rate-error" role="alert">推荐返点不能超过默认佣金。</p>
        </div>
        <div class="commission-controls">
          <el-input-number id="referral-rate" v-model="referral" :min="0" :max="100" :precision="2" :controls="false" :disabled="locked" aria-label="推荐返点百分比"/>
          <span>%</span>
        </div>
      </div>
      <el-button class="save-rates" type="primary" :loading="saving" :disabled="locked||!changes" @click="save">保存</el-button>
    </template>
    <div v-else-if="error" class="commission-controls retry">
      <el-alert :title="error" type="error" :closable="false" show-icon/>
      <el-button :loading="loading" @click="load">重试</el-button>
    </div>
    <p v-else class="commission-row" role="status">正在加载佣金设置…</p>
  </section>
</template>

<style scoped>
.commission-settings{display:grid;grid-template-columns:minmax(0,1fr) auto;align-items:center;column-gap:16px;padding:4px 20px}
.commission-row{display:flex;justify-content:space-between;align-items:center;gap:12px;flex-wrap:wrap;padding:14px 0;grid-column:1}
.commission-row+.commission-row{border-top:1px solid var(--club-border)}
.commission-settings label{font-weight:600}
.commission-settings p{margin:4px 0 0;font-size:13px;line-height:1.6;color:var(--club-secondary)}
.commission-settings .rate-error{color:var(--el-color-danger)}
.commission-controls{display:flex;align-items:center;gap:8px}
.commission-controls .el-input-number{width:110px}
.save-rates{grid-column:2;grid-row:1/3}
.retry{grid-column:1/-1;padding-bottom:12px}
@media(max-width:760px){
  .commission-settings{display:block;padding:2px 16px 16px}
  .save-rates{width:100%}
}
</style>
