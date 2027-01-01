<script setup lang="ts">
import {onUnmounted,ref} from 'vue';
import {ElMessage} from 'element-plus';
import {Refresh} from '@element-plus/icons-vue';
import {ApiError,money} from '@stellar/core';
import {homeAds} from '../store';
import {adDay,adTime,adStatus,type AdBooking,type AdHistory,type AdKind,type AdState} from '../home-ads';
import AdSlotSettings from './AdSlotSettings.vue';
import ClubAdCheckout from './ClubAdCheckout.vue';

const props=defineProps<{kind:AdKind;official?:boolean;readonly?:boolean}>();
const emit=defineEmits<{expired:[]}>();
const refresh=ref(0),history=ref<AdHistory>(),page=ref(1),filter=ref<AdState|''>('');
const reading=ref(false),warning=ref(''),reviewing=ref<AdBooking>(),reason=ref(''),saving=ref(false);
const checkout=ref<InstanceType<typeof ClubAdCheckout>>();
const preview=ref(''),previewError=ref(''),reviewError=ref('');
const options=[['','全部状态'],['pending','待审核'],['approved','已通过'],['refunding','退款中'],['refunded','已退款'],['refund_issue','退款异常']] as const;
let serial=0;
function fail(e:unknown){
  if(e instanceof ApiError&&e.code===401){emit('expired');return;}
  warning.value=e instanceof Error?e.message:'读取失败，请刷新后重试';
}
async function read(){
  const request=++serial;
  reading.value=true;
  try{
    const result=await homeAds.history(props.kind,!!props.official,page.value,filter.value);
    if(request===serial)history.value=result;
  }catch(e){if(request===serial)fail(e);}
  finally{if(request===serial)reading.value=false;}
}
function reload(){warning.value='';refresh.value++;void read();}
function changed(){page.value=1;filter.value='';reload();}
function search(){page.value=1;void read();}
async function inspect(row:AdBooking){
  reviewing.value=row;reason.value='';reviewError.value='';preview.value='';previewError.value='';
  if(!props.official||row.unavailable||!row.hasCover)return;
  try{
    const image=await homeAds.cover(props.kind,row.id);
    if(reviewing.value?.id===row.id)preview.value=image;
  }catch(e){
    if(e instanceof ApiError&&e.code===401)emit('expired');
    if(reviewing.value?.id===row.id)previewError.value='封面不可用或内容已修改，请刷新核对。';
  }
}
async function review(approve:boolean){
  const row=reviewing.value;
  if(!row||saving.value||props.readonly||!props.official)return;
  saving.value=true;
  try{
    const result=await homeAds.review(props.kind,row.id,approve,reason.value.trim());
    if(result.status==='refund_issue')ElMessage.error('原路退款异常，请在微信商户平台核对')
    else ElMessage.success(result.status==='approved'?'已通过审核，按所选档期投放':result.status==='refunded'?'已原路退款':'已进入原路退款流程');
    reviewing.value=undefined;warning.value='';
    if(page.value>1&&filter.value==='pending'&&history.value?.items.length===1)page.value--;
    await read();
  }catch(e){
    if(e instanceof ApiError&&e.code===401)emit('expired');
    reviewError.value=e instanceof Error?e.message:'审核暂未完成，请刷新核对';
  }finally{saving.value=false;}
}
onUnmounted(()=>{++serial;reviewing.value=undefined;});
void read();
</script>

<template>
  <section class="ad-desk" :class="{panel:!official}">
    <div class="heading">
      <h3>{{official?'坑位设置':kind==='products'?'选择商品卡':'本俱乐部卡片'}}</h3>
      <el-button :icon="Refresh" :loading="reading" @click="reload">刷新</el-button>
    </div>
    <el-alert v-if="warning" type="error" :title="warning" show-icon @close="warning=''"/>
    <AdSlotSettings v-if="official" :kind="kind" :readonly="readonly" :refresh="refresh" @error="fail"/>
    <ClubAdCheckout v-else ref="checkout" :kind="kind" :refresh="refresh" @error="fail" @changed="changed"/>
    <div class="heading records">
      <h3>{{official?'投放审核':'申请记录'}} <button v-if="history?.pending" class="pending" @click="filter='pending';search()">待审核 {{history.pending}}</button></h3>
      <el-select v-model="filter" aria-label="申请状态" placeholder="全部状态" style="width:128px" @change="search">
        <el-option v-for="[id,label] in options" :key="id" :label="label" :value="id"/>
        <el-option v-if="!official" label="待扫码" value="unpaid"/>
        <el-option v-if="!official" label="已关闭" value="closed"/>
      </el-select>
    </div>
    <el-table v-if="history" :data="history.items" row-key="id" :empty-text="official?'暂无匹配的已付款申请':'暂无匹配的申请记录'">
      <el-table-column label="坑位" width="74"><template #default="{row}"><b>{{row.slotNo}} 号位</b></template></el-table-column>
      <el-table-column :label="kind==='products'?'商品卡':'俱乐部'" min-width="190">
        <template #default="{row}">
          <strong>{{row.title}}</strong>
          <small v-if="kind==='products'">{{row.detail}}</small>
          <small>{{kind==='products'?row.clubName+' · ':''}}ID {{row.clubNo}}</small>
        </template>
      </el-table-column>
      <el-table-column label="投放日期" min-width="150">
        <template #default="{row}">{{adDay(row.startsAt)}} 起<small>至 {{adDay(row.endsAt-1)}}</small>
          <small v-if="row.startsAt<row.billFrom" class="gift">{{adDay(row.startsAt).slice(5)}} 免费</small>
        </template>
      </el-table-column>
      <el-table-column label="整期金额" min-width="132"><template #default="{row}">
        <b>¥{{money(row.amount)}}</b><small>¥{{money(row.dailyPrice)}} × {{row.periodDays}} 天</small>
      </template></el-table-column>
      <el-table-column label="状态" min-width="164"><template #default="{row}">
        <span :class="row.status">{{adStatus(row)}}</span>
        <small v-if="row.status==='pending'">截止 {{adTime(row.billFrom)}}</small>
        <small v-if="row.status==='refund_issue'" class="sync">{{official?'请在微信商户平台核对原退款单':'请联系平台核对退款'}}</small>
        <small v-if="row.unavailable" class="sync">卡片已变更或不可用</small>
        <small v-if="row.reason">{{row.reason}}</small>
        <small v-if="row.syncError" class="sync">渠道核验异常，正在重试</small>
        <small v-if="row.refundedAt">{{adTime(row.refundedAt)}}</small>
      </template></el-table-column>
      <el-table-column label="操作" width="92" align="right">
        <template #default="{row}">
          <el-button v-if="!official&&row.status==='unpaid'&&row.expiresAt>Date.now()" link type="primary" @click="checkout?.resume(row.id)">继续支付</el-button>
          <el-button v-else link type="primary" @click="inspect(row)">{{official&&!readonly&&row.status==='pending'?'审核':'详情'}}</el-button>
        </template>
      </el-table-column>
    </el-table>
    <el-pagination v-if="history&&history.total>20" v-model:current-page="page" layout="total,prev,pager,next"
      :page-size="20" :total="history.total" :pager-count="5" @current-change="read"/>
    <el-dialog :model-value="!!reviewing" append-to-body :close-on-click-modal="!saving" :close-on-press-escape="!saving" :show-close="!saving"
      width="min(510px,94vw)" title="投放申请" @close="reviewing=undefined">
      <div v-if="reviewing" class="review">
        <div class="creative">
          <el-image v-if="preview" :src="preview" :preview-src-list="[preview]" fit="cover" preview-teleported alt="申请商品封面"/>
          <div><strong>{{reviewing.title}}</strong><small>{{reviewing.detail}}</small><small v-if="kind==='products'">{{reviewing.clubName}} · ID {{reviewing.clubNo}}</small></div>
        </div>
        <small v-if="reviewing.unavailable" class="sync">卡片已改变或不可用，须恢复原内容才可展示。</small>
        <small v-else-if="previewError" class="sync">{{previewError}}</small>
        <dl>
          <dt>广告单号</dt><dd>{{reviewing.id}}</dd>
          <dt>申请位置</dt><dd>{{kind==='products'?'商品卡':'俱乐部'}} · {{reviewing.slotNo}} 号位</dd>
          <dt>投放日期</dt><dd>{{adDay(reviewing.startsAt)}} 至 {{adDay(reviewing.endsAt-1)}}</dd>
          <template v-if="reviewing.startsAt<reviewing.billFrom">
            <dt>赠送时段</dt><dd>{{adDay(reviewing.startsAt)}} 当天过审后至当天结束</dd>
          </template>
          <dt>计费日期</dt><dd>{{adDay(reviewing.billFrom)}} 至 {{adDay(reviewing.endsAt-1)}}</dd>
          <dt>金额</dt><dd>¥{{money(reviewing.dailyPrice)}} × {{reviewing.periodDays}} 天 ＝ ¥{{money(reviewing.amount)}}</dd>
          <dt>当前状态</dt><dd>{{adStatus(reviewing)}}</dd>
          <template v-if="reviewing.paidAt"><dt>付款时间</dt><dd>{{adTime(reviewing.paidAt)}}</dd></template>
          <template v-if="reviewing.status==='pending'"><dt>审核截止</dt><dd>{{adTime(reviewing.billFrom)}}（北京时间）</dd></template>
          <template v-if="reviewing.reviewedAt"><dt>审核时间</dt><dd>{{adTime(reviewing.reviewedAt)}}</dd></template>
          <template v-if="reviewing.reason"><dt>退款原因</dt><dd>{{reviewing.reason}}</dd></template>
        </dl>
        <el-input v-if="official&&!readonly&&reviewing.status==='pending'" v-model="reason" type="textarea" :rows="2" maxlength="120"
          :disabled="saving" aria-label="拒绝原因" placeholder="拒绝原因（选填），拒绝后将全额原路退款" show-word-limit/>
        <el-alert v-if="reviewError" type="error" :title="reviewError" :closable="false"/>
      </div>
      <template v-if="official&&!readonly&&reviewing?.status==='pending'" #footer>
        <el-button type="danger" plain :disabled="saving" @click="review(false)">拒绝并退款</el-button>
        <el-button type="primary" :loading="saving" :disabled="reviewing.unavailable||!!reason.trim()||reviewing.hasCover&&!preview" @click="review(true)">通过审核</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<style scoped>
.ad-desk{padding:20px 0 24px;min-width:0}
.ad-desk.panel{padding:20px 24px}
.heading,.creative{display:flex;gap:12px;align-items:center}
.heading{justify-content:space-between;flex-wrap:wrap;margin-bottom:16px}
h3{margin:0;display:flex;gap:10px;align-items:center;font-size:16px}
.records{padding-top:20px;margin-top:22px;border-top:1px solid var(--club-border)}
.pending,.refunding{color:#ffd089}
button.pending{background:#ffc77713;border-radius:12px;padding:5px 10px;font-size:13px}
.approved,.gift{color:var(--club-primary)}
small,dt{display:block;color:#adb7c9;font-size:13px;line-height:1.65}
.sync,.refund_issue{color:#ffb6ad}
.el-alert{margin:12px 0}
.el-pagination{margin-top:16px;justify-content:flex-end}
.el-image{width:76px;height:76px;flex:none;border-radius:10px}
.review{overflow-wrap:anywhere}
.review strong{font-size:16px}
dl{display:grid;grid-template-columns:72px 1fr;gap:9px;margin:16px 0}
dd{margin:0}
@media(max-width:600px){.ad-desk.panel{padding:14px 10px}.el-pagination{justify-content:start;overflow:auto}}
</style>
