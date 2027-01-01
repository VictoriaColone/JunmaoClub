<script setup lang="ts">
import {ref,watch} from 'vue';
import {ElMessage} from 'element-plus';
import {money} from '@stellar/core';
import {homeAds} from '../store';
import {dailyCents,type AdSlot,type AdKind} from '../home-ads';

const maxDailyCents=Math.floor(2_147_483_647/15);
const props=defineProps<{kind:AdKind;readonly?:boolean;refresh:number}>();
const emit=defineEmits<{error:[error:unknown]}>();
const slots=ref<AdSlot[]>([]),draft=ref<AdSlot>(),price=ref(''),saving=ref(false);
const open=ref(false),warning=ref('');
let read=0;

watch(()=>props.refresh,async()=>{
  const token=++read;
  try{
    const result=await homeAds.slots(props.kind);
    if(token===read)slots.value=result;
  }catch(e){if(token===read)emit('error',e);}
},{immediate:true});
function edit(slot:AdSlot){
  draft.value={...slot};
  price.value=slot.dailyPrice?money(slot.dailyPrice):'';
  warning.value='';
  open.value=true;
}
async function save(){
  if(!draft.value||saving.value||props.readonly||!dailyCents(price.value)||dailyCents(price.value)>maxDailyCents)return;
  saving.value=true;
  try{
    ++read;
    slots.value=await homeAds.configure(props.kind,{...draft.value,dailyPrice:dailyCents(price.value)});
    open.value=false;
    ElMessage.success('坑位设置已保存');
  }catch(e){warning.value=e instanceof Error?e.message:'保存失败';emit('error',e);}
  finally{saving.value=false;}
}
</script>

<template>
  <div class="slots">
    <div v-for="slot in slots" :key="slot.slotNo" class="slot">
      <div><strong>{{slot.slotNo}} 号位</strong><span :class="{on:slot.enabled}">{{slot.enabled?'开放':slot.revision?'暂停':'未配置'}}</span></div>
      <p v-if="slot.dailyPrice"><b>¥{{money(slot.dailyPrice)}}</b> / 天</p>
      <p v-else>暂未定价</p>
      <div v-if="!readonly">
        <el-button link type="primary" :aria-label="'设置'+slot.slotNo+'号位'" @click="edit(slot)">设置</el-button>
      </div>
    </div>
  </div>
  <p class="caption">主理人在 15 天内选择起止日期，仅选今天起投且当天过审时赠送当天。调价或暂停预约不影响已预留的档期。</p>
  <el-dialog v-model="open" :title="(kind==='products'?'商品卡':'俱乐部')+' · '+draft?.slotNo+' 号位'" append-to-body
    width="min(420px,92vw)" :close-on-click-modal="false" :show-close="!saving">
    <el-form v-if="draft" label-position="top" :disabled="saving" @submit.prevent="save">
      <el-form-item label="每日价格（元）">
        <el-input v-model="price" inputmode="decimal" placeholder="输入每日价格" maxlength="11"/>
        <small v-if="price&&!dailyCents(price)" role="alert">请输入大于 0 的金额，最多两位小数</small>
      </el-form-item>
      <el-form-item><el-switch v-model="draft.enabled" active-text="开放预约"/></el-form-item>
      <p v-if="!draft.revision" class="caption">首次保存后，原手动置顶由付费排期接替。空档按自然排序展示。</p>
      <p v-if="dailyCents(price)>maxDailyCents" role="alert">日价过高，请调低价格</p>
      <el-alert v-if="warning" type="error" :title="warning" :closable="false"/>
    </el-form>
    <template #footer><el-button :disabled="saving" @click="open=false">取消</el-button>
      <el-button type="primary" :loading="saving" :disabled="!dailyCents(price)||dailyCents(price)>maxDailyCents" @click="save">保存</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.slots{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,154px),1fr));gap:12px}
.slot{padding:14px 15px 10px;border:1px solid var(--club-border);border-radius:12px;background:#ffffff03}
.slot>div{display:flex;align-items:center;justify-content:space-between;gap:4px}
.slot p{font-size:13px;margin:18px 0 12px;color:#adb7c9}
.slot b{font-size:19px;color:var(--el-text-color-primary);font-variant-numeric:tabular-nums}
.slot span,.slot small,.caption{font-size:13px;color:#adb7c9;line-height:1.6}
.slot .on{color:var(--club-primary)}
.slot .el-button{height:32px}
.caption{margin:12px 0}
</style>
