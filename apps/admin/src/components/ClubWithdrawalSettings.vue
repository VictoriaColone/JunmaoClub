<script setup lang="ts">
import {computed,onBeforeUnmount,ref,watch} from 'vue';
import {ElMessage} from 'element-plus';
import {ApiError,type ClubWithdrawalSettings} from '@stellar/core';
import {api,useStaff} from '../store';
import {withdrawalSettingsDraft} from '../club-withdrawal-settings';

const staff=useStaff();
const emit=defineEmits<{expired:[]}>();
const weekdays=['周一','周二','周三','周四','周五','周六','周日'];
const original=ref<ClubWithdrawalSettings>();
const days=ref<number[]>([]),freezeText=ref('');
const loading=ref(false),saving=ref(false),error=ref('');
const disabled=computed(()=>!original.value||loading.value||saving.value);
const daily=computed(()=>days.value.length===7);
const draft=computed(()=>withdrawalSettingsDraft(days.value,freezeText.value));
const changed=computed(()=>{
  const saved=original.value,next=draft.value;
  return saved&&next&&(saved.freezeDays!==next.freezeDays||saved.withdrawalDays.join()!==next.withdrawalDays.join());
});

function apply(settings:ClubWithdrawalSettings){
  const value=withdrawalSettingsDraft(settings.withdrawalDays,String(settings.freezeDays));
  if(!value)throw new Error('提现设置无效，请重新读取');
  original.value=value;
  days.value=[...value.withdrawalDays];
  freezeText.value=String(value.freezeDays);
}
let revision=0;
async function load(){
  const session=staff.session,request=++revision;
  original.value=undefined;days.value=[];freezeText.value='';error.value='';saving.value=false;
  if(session?.role!=='admin')return;
  loading.value=true;
  try{
    const settings=await api.clubWithdrawalSettings();
    if(request===revision&&staff.session===session)apply(settings);
  }catch(cause){
    if(request!==revision||staff.session!==session)return;
    if(cause instanceof ApiError&&cause.code===401)emit('expired');
    else error.value=cause instanceof Error?cause.message:'提现设置读取失败';
  }finally{if(request===revision)loading.value=false;}
}
async function save(){
  const session=staff.session,request=revision;
  if(session?.role!=='admin'||disabled.value||!draft.value||!changed.value)return;
  saving.value=true;
  try{
    const updated=await api.updateClubWithdrawalSettings(draft.value);
    if(request!==revision||staff.session!==session)return;
    apply(updated);
    ElMessage.success('提现设置已保存');
  }catch(cause){
    if(request!==revision||staff.session!==session)return;
    if(cause instanceof ApiError&&cause.code===401)emit('expired');
    else ElMessage.error(cause instanceof Error?cause.message:'保存失败，请重试');
  }finally{if(request===revision)saving.value=false;}
}
watch(()=>staff.session,load,{immediate:true});
onBeforeUnmount(()=>{revision++;});
</script>

<template>
  <section class="panel withdrawal-settings" aria-label="打手提现设置" :aria-busy="loading||saving">
    <div v-if="error" class="setting-row" role="alert">
      <span class="warning">{{error}}</span>
      <el-button @click="load">重试</el-button>
    </div>
    <template v-else>
      <div class="setting-row">
        <div>
          <strong>提现开放日</strong>
          <p>打手仅可在选定日申请提现，按北京时间计算，可多选。</p>
          <p v-if="original&&!days.length" class="warning" role="alert">请至少选择一天</p>
        </div>
        <div class="weekdays" role="group" aria-label="每周开放提现的日期">
          <label v-for="(day,index) in weekdays" :key="day">
            <input v-model="days" type="checkbox" :value="index+1" :disabled="disabled"/>
            <span>{{day}}</span>
          </label>
          <el-checkbox :model-value="daily" :disabled="disabled" :indeterminate="!!days.length&&!daily"
            @change="days=$event?weekdays.map((_,index)=>index+1):[]">每天</el-checkbox>
        </div>
      </div>
      <div class="setting-row">
        <div>
          <strong>资金冻结期</strong>
          <p>订单确认完成后开始计时，最长 30 天。设为 0 不额外冻结。修改不影响已入账收入。</p>
          <p v-if="original&&days.length&&!draft" class="warning" role="alert">请输入 0 至 30 的整数</p>
        </div>
        <div class="freeze-controls">
          <el-input v-model="freezeText" inputmode="numeric" aria-label="资金冻结天数" placeholder="0–30"
            :disabled="disabled" @keyup.enter="save"/>
          <span>天</span>
          <el-button type="primary" :loading="saving" :disabled="disabled||!changed" @click="save">保存提现设置</el-button>
        </div>
      </div>
    </template>
  </section>
</template>

<style scoped>
.withdrawal-settings{margin:12px 0 18px;padding:0 20px}
.setting-row{display:flex;align-items:center;justify-content:space-between;gap:12px 20px;flex-wrap:wrap;padding:16px 0}
.setting-row+.setting-row{border-top:1px solid var(--club-border)}
.setting-row p{margin:6px 0 0;font-size:13px;line-height:1.6;color:var(--club-secondary)}
.setting-row .warning{color:var(--club-danger)}
.weekdays{display:grid;grid-template-columns:repeat(7,46px) auto;align-items:center;gap:6px}
.weekdays label{position:relative;margin:0;cursor:pointer}
.weekdays input{position:absolute;inset:0;opacity:0;cursor:pointer;width:100%;height:100%;margin:0}
.weekdays span{display:grid;place-items:center;height:36px;border-radius:7px;border:1px solid var(--el-border-color);font-size:13px;color:var(--club-secondary)}
.weekdays input:checked+span{color:var(--club-primary);background:var(--club-green-bg);border-color:var(--el-color-primary-light-7);font-weight:600}
.weekdays input:enabled:hover+span{border-color:var(--club-primary)}
.weekdays input:focus-visible+span{outline:2px solid var(--club-primary);outline-offset:2px}
.weekdays input:disabled{cursor:not-allowed}
.weekdays input:disabled+span{opacity:.6}
.weekdays .el-checkbox{margin-left:6px}
.freeze-controls{display:flex;align-items:center;gap:8px}
.freeze-controls .el-input{width:110px}
.freeze-controls :deep(input){text-align:center}
@media(max-width:600px){
  .withdrawal-settings{padding:0 14px}
  .weekdays{width:100%;grid-template-columns:repeat(4,minmax(0,1fr))}
  .weekdays span{height:42px}
  .weekdays .el-checkbox{justify-self:center;margin:0}
  .freeze-controls{width:100%}
  .freeze-controls .el-input{width:auto;max-width:110px;min-width:0;flex:1}
  .freeze-controls .el-button{margin-left:auto}
}
</style>
