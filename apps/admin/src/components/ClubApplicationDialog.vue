<script setup lang="ts">
import {computed, reactive, ref} from 'vue';
import {ArrowRight, CircleCheck, Clock, Warning} from '@element-plus/icons-vue';
import {ApiError, type ClubApplicationInput, type OperatingClub} from '@stellar/core';
import {clubApplicationStatus,readClubApplicationReceipt,saveClubApplicationReceipt,submitClubApplication} from '../store';
import {clubPayoutInput,emptyClubPayout} from '../club-payout';
import ClubPayoutFields from './ClubPayoutFields.vue';

defineProps<{disabled:boolean}>();
const emit=defineEmits<{submitted:[account:string]}>();
type Status=OperatingClub['status'];
const messages:Record<Status,[string,string]>={
  pending:['等待官方审核','审核通过后，用申请时设置的管理账号和密码登录。'],
  active:['入驻已通过','现在可以登录俱乐部管理后台，管理商品、订单和打手。'],
  paused:['俱乐部已暂停营业','你仍可以登录，处理已有订单和售后。'],
  rejected:['入驻申请未通过','请核对俱乐部资料后重新提交申请。'],
  removed:['俱乐部已清退','原管理账号已停用。']
};
const receipt=ref(readClubApplicationReceipt());
function remember(value:string){
  receipt.value=value;
  saveClubApplicationReceipt(value);
}
const initial=()=>({name:'',ownerName:'',username:'',password:'',rate:20 as number|undefined});
const form=reactive(initial());
const payout=ref(emptyClubPayout());
const open=ref(false),busy=ref(false),encoding=ref(false),error=ref(''),status=ref<Status>();
const isForm=computed(()=>!receipt.value);
const canReapply=computed(()=>status.value==='rejected'||status.value==='removed');
const title=computed(()=>isForm.value?'俱乐部入驻':'入驻进度');
function resetForm(){
  Object.assign(form,initial());
  payout.value=emptyClubPayout();
  error.value='';
}
function show(){
  open.value=true;
  if(receipt.value)void refresh();
}
function reapply(){
  remember('');
  status.value=undefined;
  resetForm();
}
async function refresh(){
  if(busy.value||!receipt.value)return;
  error.value='';busy.value=true;
  try{status.value=(await clubApplicationStatus(receipt.value)).status;}
  catch(e){
    if(e instanceof ApiError && e.code===404)reapply();
    error.value=e instanceof Error?e.message:'暂时无法查询进度，请稍后重试';
  }finally{busy.value=false;}
}
async function submit(){
  if(busy.value||encoding.value||!isForm.value)return;
  error.value='';
  const name=form.name.trim(),ownerName=form.ownerName.trim(),username=form.username.trim();
  if(name.length<2){error.value='请填写至少 2 个字的俱乐部名称';return;}
  if(ownerName.length<2){error.value='请填写主理人姓名，至少 2 个字';return;}
  if(form.rate==null||!Number.isFinite(form.rate)||form.rate<0||form.rate>100){error.value='请填写 0～100% 的默认抽佣比例';return;}
  if(!/^[a-zA-Z0-9_.-]{3,64}$/.test(username)){error.value='管理账号需为 3 到 64 位，支持字母、数字、点、下划线和短横线';return;}
  if(form.password.length<8||!/[a-zA-Z]/.test(form.password)||!/[0-9]/.test(form.password)
      ||new TextEncoder().encode(form.password).length>72){
    error.value='密码须包含字母和数字，至少 8 位且不超过 72 字节';return;
  }
  busy.value=true;
  try{
    const input:ClubApplicationInput={name,ownerName,username,password:form.password,
      defaultCommissionBps:Math.round(form.rate*100),...clubPayoutInput(payout.value)};
    const result=await submitClubApplication(input);
    remember(result.receipt);
    status.value=result.status;
    emit('submitted',username);
    resetForm();
  }catch(e){error.value=e instanceof Error?e.message:'提交失败，请稍后重试';}
  finally{busy.value=false;}
}
</script>

<template>
  <div class="apply-entry">
    <span>{{receipt?'已提交入驻申请':'还没有管理账号？'}}</span>
    <button type="button" :disabled="disabled" aria-haspopup="dialog" @click="show">
      {{receipt?'查看入驻进度':'俱乐部入驻'}}<el-icon><ArrowRight/></el-icon>
    </button>
  </div>
  <el-dialog v-model="open" :title="title" width="min(488px, 92vw)" align-center append-to-body
    :show-close="!busy&&!encoding" :close-on-press-escape="!busy&&!encoding" :close-on-click-modal="false" destroy-on-close @closed="resetForm">
    <form v-if="isForm" id="apply-club" class="application-form" @submit.prevent="submit">
      <p>官方审核通过后，即可用下方账号登录。</p>
      <label for="club-name">俱乐部名称</label>
      <el-input id="club-name" v-model="form.name" placeholder="请输入俱乐部全称" size="large" autocomplete="organization" :maxlength="40" :disabled="busy"/>
      <label for="owner-name">主理人姓名</label>
      <el-input id="owner-name" v-model="form.ownerName" placeholder="请输入主理人姓名" size="large" autocomplete="name" :maxlength="60" :disabled="busy"/>
      <label for="club-default-commission">默认佣金（俱乐部抽佣比例）</label>
      <el-input-number id="club-default-commission" v-model="form.rate" :precision="2" :min="0" :max="100" :controls="false" size="large" :disabled="busy"/>
      <span class="commission-note"> % · 入驻后可在俱乐部管理后台修改。</span>
      <label>俱乐部收款资料</label>
      <ClubPayoutFields v-model="payout" id-prefix="application" :disabled="busy" @processing="encoding=$event"/>
      <label for="applicant-username">管理账号</label>
      <el-input id="applicant-username" v-model="form.username" autocomplete="username" placeholder="设置登录名，至少 3 位" size="large" :maxlength="64" :disabled="busy"/>
      <label for="applicant-password">登录密码</label>
      <el-input id="applicant-password" v-model="form.password" type="password" show-password autocomplete="new-password" placeholder="至少 8 位，包含字母和数字" size="large" :maxlength="72" :disabled="busy"/>
    </form>
    <section v-else class="progress" role="status" aria-live="polite">
      <template v-if="status">
        <el-icon :class="{warning:canReapply||status==='paused'}">
          <Clock v-if="status==='pending'"/><CircleCheck v-else-if="status==='active'"/><Warning v-else/>
        </el-icon>
        <h3>{{messages[status][0]}}</h3>
        <p>{{messages[status][1]}}</p>
        <p v-if="status==='pending'" class="progress-hint">在此标签页可随时查看入驻进度。</p>
      </template>
      <p v-else-if="busy">正在查询入驻进度…</p>
    </section>
    <el-alert v-if="error" class="apply-error" :title="error" type="error" :closable="false" show-icon role="alert"/>
    <template #footer>
      <div class="apply-actions">
        <el-button :disabled="busy||encoding" @click="open=false">返回登录</el-button>
        <el-button v-if="isForm" type="primary" form="apply-club" native-type="submit" :loading="busy" :disabled="encoding">提交入驻申请</el-button>
        <el-button v-else-if="canReapply" type="primary" @click="reapply" :disabled="busy">重新申请</el-button>
        <el-button v-else-if="!status||status==='pending'" type="primary" :loading="busy" @click="refresh">刷新进度</el-button>
      </div>
    </template>
  </el-dialog>
</template>

<style scoped>
.apply-entry,.apply-entry button,.apply-actions{display:flex;align-items:center}
.apply-entry{justify-content:space-between;gap:8px;border-top:1px solid var(--club-border);margin-top:12px;padding-top:12px;color:var(--club-secondary);font-size:13px}
.apply-entry button{background:none;border:0;padding:0;min-height:44px;gap:5px;color:var(--club-primary);font:inherit;font-weight:600;cursor:pointer}
.apply-entry button:focus-visible{outline:2px solid var(--club-primary);outline-offset:3px;border-radius:5px}
.apply-entry button:hover{color:var(--club-primary-hover)}
.apply-entry button:disabled{color:var(--club-muted);cursor:default}
.application-form p,.progress p{margin:0;color:var(--club-secondary);line-height:1.65}
.application-form label{display:block;margin:16px 0 7px;font-weight:500;color:var(--club-text)}
.application-form label span{font-weight:400;color:var(--club-secondary);margin-left:5px;font-size:12px}
.commission-note{font-size:12px;color:var(--club-secondary)}
.progress{text-align:center;padding:10px 0}
.progress .el-icon{font-size:36px;color:var(--club-primary)}
.progress .warning{color:var(--club-warning)}
.progress h3{font-size:18px;color:var(--club-text);margin:14px 0 8px}
.progress-hint{font-size:12px;margin-top:6px!important}
.apply-error{margin-top:14px}
.apply-actions{justify-content:flex-end;padding-top:6px}
.apply-actions .el-button{height:42px;font-size:14px;margin-left:0}
.apply-actions .el-button+.el-button{margin-left:12px}
@media(max-width:480px){
  .apply-actions .el-button{padding:0 12px;font-size:13px}
  .application-form :deep(input){font-size:16px}
}
</style>
