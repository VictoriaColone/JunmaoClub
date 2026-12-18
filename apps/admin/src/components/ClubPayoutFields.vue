<script setup lang="ts">
import {onBeforeUnmount,ref} from 'vue';
import type {ClubPayout} from '@stellar/core';
import {encodePayeeQrFile} from '../payee-qr';

const props=defineProps<{idPrefix:string;disabled?:boolean}>();
const payout=defineModel<ClubPayout>({required:true});
const emit=defineEmits<{processing:[value:boolean]}>();
const channels=[{key:'wechatQr',label:'微信收款码'},{key:'alipayQr',label:'支付宝收款码'}] as const;
const encoding=ref<(typeof channels)[number]['key']>();
const error=ref('');
let revision=0;

async function selectQr(channel:(typeof channels)[number]['key'],event:Event){
  const input=event.target as HTMLInputElement;
  const file=input.files?.[0];
  input.value='';
  if(!file||props.disabled||encoding.value)return;
  const request=++revision;
  encoding.value=channel;error.value='';emit('processing',true);
  try{
    const image=await encodePayeeQrFile(file);
    if(request===revision)payout.value={...payout.value,[channel]:image};
  }catch(cause){if(request===revision)error.value=cause instanceof Error?cause.message:'收款码读取失败，请重试。';}
  finally{if(request===revision){encoding.value=undefined;emit('processing',false);}}
}
function removeQr(channel:(typeof channels)[number]['key']){
  payout.value={...payout.value,[channel]:null};error.value='';
}
onBeforeUnmount(()=>{revision++;emit('processing',false);});
</script>

<template>
  <div class="club-payout-fields">
    <p class="payout-instruction">至少登记一种收款方式。结算时使用此处登记的账户。</p>
    <label :for="idPrefix+'-bank-name'">开户银行</label>
    <el-input :id="idPrefix+'-bank-name'" v-model="payout.bankName" :maxlength="80" :disabled="disabled" placeholder="如填写银行卡，请完整填写银行资料" autocomplete="off"/>
    <label :for="idPrefix+'-bank-holder'">开户人 / 账户名称</label>
    <el-input :id="idPrefix+'-bank-holder'" v-model="payout.bankHolder" :maxlength="80" :disabled="disabled" autocomplete="off"/>
    <label :for="idPrefix+'-bank-account'">银行账号</label>
    <el-input :id="idPrefix+'-bank-account'" v-model="payout.bankCard" :maxlength="32" :disabled="disabled" inputmode="numeric" autocomplete="off"/>
    <div class="payout-qr-grid">
      <div v-for="channel in channels" :key="channel.key" class="payout-qr">
        <label :for="idPrefix+'-'+channel.key">{{channel.label}}</label>
        <el-image v-if="payout[channel.key]" :src="payout[channel.key]!" :preview-src-list="[payout[channel.key]!]" preview-teleported fit="contain" class="payout-qr-image" :alt="channel.label"/>
        <span v-else class="cell-muted">未上传</span>
        <input :id="idPrefix+'-'+channel.key" class="payout-file" type="file" accept="image/jpeg,image/png,image/webp" :disabled="disabled||!!encoding" @change="selectQr(channel.key,$event)"/>
        <el-button v-if="payout[channel.key]" type="danger" link :disabled="disabled||!!encoding" @click="removeQr(channel.key)">移除</el-button>
        <span v-if="encoding===channel.key" role="status" class="cell-sub">正在处理图片…</span>
      </div>
    </div>
    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon/>
  </div>
</template>

<style scoped>
.club-payout-fields{display:grid;gap:8px;min-width:0}
.club-payout-fields label{font-weight:500;color:var(--club-text);margin-top:7px}
.payout-instruction{margin:0;font-size:13px;color:var(--club-secondary);line-height:1.5}
.payout-qr-grid{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:12px}
.payout-qr{display:grid;align-content:start;justify-items:start;gap:8px;min-width:0;padding:10px;border:1px solid var(--club-border);border-radius:8px}
.payout-qr-image{width:min(100%,144px);height:140px;background:white;border-radius:4px;cursor:zoom-in}
.payout-file{max-width:100%;font-size:12px}
@media(max-width:420px){.payout-qr-grid{grid-template-columns:1fr}}
</style>
