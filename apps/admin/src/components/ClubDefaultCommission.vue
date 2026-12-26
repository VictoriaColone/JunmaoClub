<script setup lang="ts">
import {onMounted,onBeforeUnmount,ref,watch} from 'vue';
import {ElMessage} from 'element-plus';
import {ApiError} from '@stellar/core';
import {api,useStaff} from '../store';

const staff=useStaff();
const emit=defineEmits<{expired:[]}>();
const original=ref<number>(),rate=ref<number>();
const loading=ref(false),saving=ref(false),error=ref('');
let revision=0;
async function load(){
  const session=staff.session,request=++revision;
  if(session?.role!=='admin')return;
  loading.value=true;error.value='';
  try{
    const result=await api.clubDefaultCommission();
    if(request!==revision||staff.session!==session)return;
    original.value=result.defaultCommissionBps;rate.value=result.defaultCommissionBps/100;
  }catch(cause){
    if(request!==revision||staff.session!==session)return;
    if(cause instanceof ApiError&&cause.code===401)emit('expired');
    else error.value=cause instanceof Error?cause.message:'默认抽佣读取失败';
  }finally{if(request===revision)loading.value=false;}
}
async function save(){
  const session=staff.session,request=revision;
  if(loading.value||saving.value||original.value==null||rate.value==null||!Number.isFinite(rate.value)||rate.value<0||rate.value>100)return;
  saving.value=true;
  try{
    const result=await api.updateClubDefaultCommission(Math.round(rate.value*100));
    if(request!==revision||staff.session!==session)return;
    original.value=result.defaultCommissionBps;rate.value=result.defaultCommissionBps/100;
    ElMessage.success('默认抽佣比例已更新');
  }catch(cause){
    if(request!==revision||staff.session!==session)return;
    if(cause instanceof ApiError&&cause.code===401)emit('expired');
    else ElMessage.error(cause instanceof Error?cause.message:'保存失败，请重试');
  }finally{if(request===revision)saving.value=false;}
}
watch(()=>staff.session,()=>{original.value=undefined;rate.value=undefined;saving.value=false;void load();});
onMounted(load);
onBeforeUnmount(()=>{revision++;});
</script>

<template>
  <section class="panel commission-settings" aria-label="默认佣金设置">
    <div><strong>默认佣金（俱乐部抽佣比例）</strong><p>仅用于新入驻成员。俱乐部和平台分别按订单金额抽佣，合计不超过 100%。</p></div>
    <div class="commission-controls">
      <el-input-number v-model="rate" :min="0" :max="100" :precision="2" :controls="false" :disabled="loading||saving||original==null" aria-label="默认佣金百分比"/>
      <span>%</span><el-button type="primary" :loading="saving" :disabled="loading||original==null||rate==null||Math.round(rate*100)===original" @click="save">保存</el-button>
    </div>
    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon/><el-button v-if="error" :loading="loading" @click="load">重试</el-button>
  </section>
</template>

<style scoped>
.commission-settings{display:flex;align-items:center;justify-content:space-between;gap:14px;flex-wrap:wrap;padding:16px 20px}
.commission-settings p{margin:6px 0 0;font-size:13px;line-height:1.6;color:var(--club-secondary)}
.commission-controls{display:flex;align-items:center;gap:8px}
.commission-controls .el-input-number{width:110px}
</style>
