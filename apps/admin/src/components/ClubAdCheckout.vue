<script setup lang="ts">
import {computed,onUnmounted,ref,watch} from 'vue';
import {ElMessage} from 'element-plus';
import qrcode from 'qrcode-generator';
import {ApiError,money,requestKey} from '@stellar/core';
import {homeAds} from '../store';
import {adDay,adTime,endOptions,adStatus,type AdBooking,type AdInventory,type AdKind} from '../home-ads';

const props=defineProps<{kind:AdKind;refresh:number}>();
const emit=defineEmits<{error:[error:unknown];changed:[]}>();
const inventory=ref<AdInventory>(),target=ref(''),slot=ref<number>(),startDate=ref(''),endDate=ref('');
const busy=ref(false),loading=ref(false),dialog=ref(false),receipt=ref<AdBooking>(),qr=ref(''),pollError=ref('');
const selected=computed(()=>inventory.value?.choices.find(c=>c.id===target.value));
const offer=computed(()=>inventory.value?.offers.find(s=>s.slotNo===slot.value));
const range=computed(()=>offer.value?.ranges.find(r=>r.startDate===startDate.value));
const endings=computed(()=>endOptions(range.value));
const gift=computed(()=>startDate.value===inventory.value?.today);
const days=computed(()=>endings.value.indexOf(endDate.value)+1);
const amount=computed(()=>(offer.value?.dailyPrice??0)*days.value);
let token=0,checkoutKey='',session=0,timer=0;
function resetDay(){startDate.value='';resetEnd();}
function resetEnd(){endDate.value='';checkoutKey='';}
async function load(id=''){
  const serial=++token;
  loading.value=true;
  resetDay();slot.value=undefined;
  try{
    const data=await homeAds.available(props.kind,id);
    if(serial!==token)return;
    inventory.value=data;
    target.value=id||(data.choices.length===1?data.choices[0].id:'');
  }catch(e){if(serial===token){inventory.value=undefined;target.value='';emit('error',e);}}
  finally{if(serial===token)loading.value=false;}
}
watch(()=>props.refresh,()=>load(),{immediate:true});
function chooseSlot(number:number){if(slot.value!==number){slot.value=number;resetDay();}}
function stop(){session++;window.clearTimeout(timer);}
function close(){stop();dialog.value=false;qr.value='';receipt.value=undefined;}
onUnmounted(()=>{++token;stop();});
function show(row:AdBooking){
  stop();
  receipt.value=row;
  qr.value='';pollError.value='';
  dialog.value=true;
  if(row.status!=='unpaid')return;
  if(row.codeUrl&&row.expiresAt>Date.now()){
    const code=qrcode(0,'M');
    code.addData(row.codeUrl);code.make();
    qr.value=code.createDataURL(6,24);
  }
  const attempt=session;
  timer=window.setTimeout(()=>poll(row.id,attempt),2500);
}
async function poll(id:string,attempt:number){
  if(attempt!==session)return;
  try{
    const row=await homeAds.payment(props.kind,id);
    if(attempt!==session)return;
    receipt.value=row;pollError.value='';
    if(row.expiresAt<=Date.now())qr.value='';
    if(row.status!=='unpaid'){
      qr.value='';
      if(row.status==='pending')ElMessage.success('付款成功，已自动提交审核');
      emit('changed');return;
    }
  }catch(e){
    if(attempt!==session)return;
    if(e instanceof ApiError&&e.code===401){close();emit('error',e);return;}
    pollError.value='正在重新获取微信支付结果，请勿重复付款。';
  }
  timer=window.setTimeout(()=>poll(id,attempt),pollError.value?6000:3000);
}
async function checkout(){
  if(!selected.value||!offer.value||!days.value||busy.value||!inventory.value||inventory.value.unavailable)return;
  busy.value=true;
  checkoutKey||=requestKey();
  const attempt=session;
  try{
    const row=await homeAds.checkout(props.kind,{slotNo:offer.value.slotNo,revision:offer.value.revision,
      targetId:selected.value.id,version:selected.value.version,startDate:startDate.value,endDate:endDate.value,
      quoteDay:inventory.value.today,requestKey:checkoutKey});
    if(attempt!==session)return;
    show(row);emit('changed');
  }catch(e){
    if(attempt!==session)return;
    if(e instanceof ApiError&&e.code<500)emit('changed');
    emit('error',e);
  }finally{busy.value=false;}
}
async function resume(id:string){
  const attempt=session;
  try{
    const row=await homeAds.payment(props.kind,id);
    if(attempt===session)show(row);
  }catch(e){emit('error',e);}
}
defineExpose({resume});
</script>

<template>
  <div v-if="loading&&!inventory" role="status">正在读取可用档期…</div>
  <template v-if="inventory">
    <div v-if="!inventory.choices.length" class="hint">暂无可用卡片，请先确认俱乐部正在营业，并上架商品。</div>
    <template v-else>
      <el-select v-if="kind==='products'" v-model="target" filterable :disabled="busy||loading" aria-label="选择本店在售商品"
        placeholder="选择本店在售商品" class="product-select" @change="load">
        <el-option v-for="c in inventory.choices" :key="c.id" :value="c.id" :label="c.title+' · '+c.detail"/>
      </el-select>
      <p v-else-if="selected" class="identity"><strong>{{selected.title}}</strong>　{{selected.detail}}</p>
      <p class="hint">可选含今天在内的 15 天。仅选今天起投且当天过审时，赠送今天剩余时间，需另选至少 1 个计费日。未来起投按所选起止日期全额计费。</p>
      <p v-if="inventory.unavailable" class="unavailable" role="status">{{inventory.unavailable}}</p>
      <div v-if="target&&!loading" class="booking">
        <div v-if="inventory.offers.length" class="rates" role="group" aria-label="可用坑位">
          <button v-for="s in inventory.offers" :key="s.slotNo" type="button" :aria-pressed="slot===s.slotNo"
            :disabled="busy" @click="chooseSlot(s.slotNo)">
            <strong>{{s.slotNo}} 号位</strong>
            <span>¥{{money(s.dailyPrice)}} / 天</span>
          </button>
        </div>
        <p v-else class="hint">当前卡片在 15 天内暂无可预约档期。</p>
        <template v-if="offer">
          <h4>投放日期 <small>北京时间，含结束当天</small></h4>
          <div class="dates">
            <el-select v-model="startDate" :disabled="busy" aria-label="开始日期" placeholder="选择开始日期" @change="resetEnd">
              <el-option v-for="r in offer.ranges" :key="r.startDate" :value="r.startDate"
                :label="r.startDate+(r.startDate===inventory.today?'（今天赠送）':'')"/>
            </el-select>
            <span>至</span>
            <el-select v-model="endDate" :disabled="busy||!range" aria-label="结束日期" placeholder="选择结束日期" @change="checkoutKey=''">
              <el-option v-for="d in endings" :key="d" :value="d" :label="d"/>
            </el-select>
          </div>
          <div v-if="range&&days" class="summary">
            <div><strong>{{gift?'今天过审即投，当天免费':startDate+' 00:00 起投'}}</strong>
              <p>计费 {{range.firstEnd}} 至 {{endDate}}，共 {{days}} 天 × ¥{{money(offer.dailyPrice)}}</p>
              <small>付款后自动送审。{{range.firstEnd}} 00:00 前未通过审核或审核被拒，原路全额退款。</small>
            </div>
            <el-button type="primary" :loading="busy" :disabled="!!inventory.unavailable" @click="checkout">微信扫码支付 ¥{{money(amount)}}</el-button>
          </div>
        </template>
      </div>
    </template>
  </template>
  <el-dialog :model-value="dialog" :title="receipt?.status==='unpaid'?'微信扫码支付':'广告申请进度'" append-to-body width="min(396px,92vw)" @close="close">
    <div v-if="receipt" class="qr">
      <strong>{{receipt.title}} · {{receipt.slotNo}} 号位</strong>
      <b>¥{{money(receipt.amount)}}</b>
      <span>计费 {{adDay(receipt.billFrom)}} 至 {{adDay(receipt.endsAt-1)}} · {{receipt.periodDays}} 天</span>
      <small v-if="receipt.startsAt<receipt.billFrom">{{adDay(receipt.startsAt)}} 当天过审即展示，当天免费</small>
      <template v-if="receipt.status==='unpaid'">
        <img v-if="qr" :src="qr" alt="请使用微信扫描支付二维码" width="206" height="206"/>
        <p v-else>正在核对微信支付结果，请勿重复付款。</p>
        <span>支付截止 {{adTime(receipt.expiresAt)}}</span>
        <small role="status">{{pollError||'付款后自动提交审核，可在申请记录中查看进度。'}}</small>
      </template>
      <template v-else><strong role="status">{{adStatus(receipt)}}</strong><small>{{receipt.reason}}</small></template>
    </div>
  </el-dialog>
</template>

<style scoped>
.product-select{max-width:550px}
.hint,.unavailable{margin:12px 0 16px}
.identity{margin:0}
.hint,.summary p,.summary small,.qr small,.qr span,.rates small,h4 small{color:#adb7c9;line-height:1.6;font-size:13px;font-weight:400}
.unavailable{font-size:14px;color:#ffcf93}
.rates{display:grid;gap:10px;grid-template-columns:repeat(auto-fit,minmax(min(154px,100%),1fr))}
.rates button{border:1px solid var(--club-border);border-radius:12px;color:inherit;font-size:14px;min-height:44px}
.rates button{display:grid;gap:6px;padding:14px;text-align:left}
.rates span{font-size:16px;font-weight:600}
.rates button[aria-pressed=true]{border-color:var(--club-primary);color:var(--club-primary);background:#d9fd880a}
.dates{display:grid;grid-template-columns:minmax(0,1fr) auto minmax(0,1fr);gap:12px;align-items:center;max-width:550px;color:#adb7c9}
@media(max-width:600px){.dates{grid-template-columns:1fr}.dates>span{display:none}}
h4{margin:20px 0 12px}
h4 small{margin-left:8px}
.summary{display:flex;justify-content:space-between;align-items:center;gap:16px;flex-wrap:wrap;padding:18px 0 4px;border-top:1px solid var(--club-border);margin-top:18px}
.summary p{margin:6px 0 2px}
.qr{display:grid;justify-items:center;gap:12px;text-align:center}
.qr b{font-size:26px;color:var(--club-primary)}
.qr strong{overflow-wrap:anywhere}
.qr img{border-radius:10px}
</style>
