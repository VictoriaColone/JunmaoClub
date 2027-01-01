<script setup lang="ts">
import {computed,onUnmounted,ref,watch} from 'vue';
import {ElMessage,ElMessageBox} from 'element-plus';
import {ArrowUp,ArrowDown,Close,Plus,Refresh,Search} from '@element-plus/icons-vue';
import {ApiError,type HomeRankingKind,type HomeRanking,type RankingOption} from '@stellar/core';
import {api} from '../store';
import HomeAdDesk from './HomeAdDesk.vue';

const props=defineProps<{readonly?:boolean}>();
const emit=defineEmits<{expired:[]}>();
const groups=[
  {key:'products',name:'商品卡',placeholder:'搜索商品名称、商品 ID 或俱乐部'},
  {key:'clubs',name:'俱乐部',placeholder:'搜索俱乐部名称或六位 ID'},
  {key:'members',name:'陪玩',placeholder:'搜索入驻昵称或俱乐部'},
] as const;
const kind=ref<HomeRankingKind>('products');
const group=computed(()=>groups.find(item=>item.key===kind.value)!);
const saved=ref<HomeRanking>();
const slots=ref<Array<RankingOption|null>>([]);
const loading=ref(false),saving=ref(false),warning=ref('');
const dirty=computed(()=>slots.value.some((slot,i)=>slot?.id!==saved.value?.slots[i]?.id));
const invalid=computed(()=>slots.value.some(item=>item&&!item.active));
const assigned=computed(()=>slots.value.filter(Boolean).length);
const picking=ref<number|null>(null),keyword=ref(''),searching=ref(false),searchError=ref(false);
const options=ref<RankingOption[]>([]);
let loadToken=0,searchToken=0;

function apply(state:HomeRanking){
  saved.value=state;
  slots.value=state.slots.slice();
  warning.value='';
}
function failed(err:unknown){
  if(err instanceof ApiError&&err.code===401){emit('expired');return;}
  warning.value=err instanceof Error?err.message:'读取失败，请重试';
}
async function load(target:HomeRankingKind){
  if(saving.value)return;
  if(dirty.value){
    try{await ElMessageBox.confirm('当前列表有未保存的改动，继续将放弃改动。','放弃本次修改？',
      {confirmButtonText:'放弃改动',cancelButtonText:'继续编辑'});}catch{return;}
  }
  const token=++loadToken;
  kind.value=target;
  saved.value=undefined;
  slots.value=[];
  warning.value='';
  if(target!=='members'){loading.value=false;return;}
  loading.value=true;
  try{
    const result=await api.homeRanking(target);
    if(token===loadToken)apply(result);
  }catch(err){if(token===loadToken)failed(err);}
  finally{if(token===loadToken)loading.value=false;}
}
async function save(){
  if(props.readonly||!dirty.value||saving.value||invalid.value||!saved.value)return;
  const token=loadToken;
  saving.value=true;
  try{
    const result=await api.saveHomeRanking(kind.value,saved.value.revision,slots.value.map(item=>item?.id??null));
    if(token===loadToken){
      apply(result);
      ElMessage.success(group.value.name+'广告位已保存');
    }
  }catch(err){if(token===loadToken)failed(err);}
  finally{saving.value=false;}
}
function exchange(i:number,j:number){
  const list=slots.value;
  [list[i],list[j]]=[list[j],list[i]];
}
function select(i:number){
  if(props.readonly)return;
  keyword.value='';
  picking.value=i;
}
function position(item:RankingOption){
  return slots.value.findIndex(slot=>slot?.id===item.id);
}
function choose(item:RankingOption){
  if(picking.value===null||position(item)>=0)return;
  slots.value[picking.value]=item;
  picking.value=null;
}
async function search(){
  const token=++searchToken;
  searching.value=true;
  searchError.value=false;
  try{
    const result=await api.homeRankingOptions(kind.value,keyword.value);
    if(token===searchToken)options.value=result;
  }catch(err){
    if(token!==searchToken)return;
    if(err instanceof ApiError&&err.code===401)emit('expired');
    else searchError.value=true;
  }finally{if(token===searchToken)searching.value=false;}
}
watch([keyword,picking],(_values,_before,cleanup)=>{
  if(picking.value===null)return;
  options.value=[];
  searching.value=true;
  const timer=setTimeout(search,keyword.value?240:0);
  cleanup(()=>{++searchToken;clearTimeout(timer);});
});
onUnmounted(()=>{++loadToken;});
void load(kind.value);
</script>

<template>
  <section class="panel ranking-panel" :class="{commercial:kind!=='members'}" aria-label="广告位管理">
    <div class="ranking-top">
      <div class="ranking-tabs" role="group" aria-label="选择列表">
        <button v-for="item in groups" :key="item.key" :aria-pressed="item.key===kind" :disabled="saving"
          @click="item.key!==kind&&load(item.key)">{{item.name}}</button>
      </div>
      <el-button v-if="kind==='members'" :icon="Refresh" :disabled="loading||saving" @click="load(kind)">刷新</el-button>
    </div>
    <HomeAdDesk v-if="kind!=='members'" :key="kind" :kind="kind" official :readonly="readonly" @expired="emit('expired')"/>
    <template v-else>
    <p class="ranking-note">留空的位置自动补齐。停业或不符合筛选条件的成员会自动跳过。<span>对应「大神」页的成员列表。</span></p>
    <p v-if="warning" class="ranking-error" role="alert">{{warning}} <el-button link @click="load(kind)">重新读取</el-button></p>
    <p v-if="loading" class="ranking-note" role="status">正在读取广告位…</p>
    <template v-if="saved">
      <ol class="ranking-list">
        <li v-for="(slot,i) in slots" :key="i" :class="{assigned:slot,invalid:slot&&!slot.active}">
          <span class="ranking-number">{{i+1}}</span>
          <div v-if="readonly" class="ranking-entry">
            <span v-if="slot" class="ranking-copy"><strong>{{slot.name}}</strong><small>{{slot.detail}}</small></span>
            <span v-else class="ranking-auto">自动排序</span>
          </div>
          <button v-else class="ranking-entry" :disabled="saving" :aria-label="'选择第 '+(i+1)+' 位'+group.name+(slot?'，当前为'+slot.name:'')" @click="select(i)">
            <span v-if="slot" class="ranking-copy"><strong>{{slot.name}}</strong><small>{{slot.detail}}</small></span>
            <span v-else class="ranking-auto">自动排序</span>
            <span class="ranking-select"><el-icon v-if="!slot"><Plus/></el-icon>{{slot?'更换':'选择'+group.name}}</span>
          </button>
          <div v-if="!readonly" class="ranking-actions">
            <button :disabled="saving||!i||!slot&&!slots[i-1]" :aria-label="'上移第 '+(i+1)+' 位'" title="上移" @click="exchange(i,i-1)"><el-icon><ArrowUp/></el-icon></button>
            <button :disabled="saving||i===4||!slot&&!slots[i+1]" :aria-label="'下移第 '+(i+1)+' 位'" title="下移" @click="exchange(i,i+1)"><el-icon><ArrowDown/></el-icon></button>
            <button :disabled="saving||!slot" :aria-label="'清空第 '+(i+1)+' 位'" title="清空" @click="slots[i]=null"><el-icon><Close/></el-icon></button>
          </div>
        </li>
      </ol>
      <div v-if="!readonly" class="ranking-footer">
        <span role="status">{{invalid?'请清空或更换不可用的条目':dirty?'有未保存的改动':'已指定 '+assigned+' / 5'}}</span>
        <el-button :disabled="saving||!assigned" @click="slots=slots.map(()=>null)">全部自动</el-button>
        <el-button :disabled="saving||!dirty" @click="apply(saved)">撤销修改</el-button>
        <el-button type="primary" :loading="saving" :disabled="!dirty||invalid" @click="save">保存设置</el-button>
      </div>
    </template>
    <el-dialog v-if="!readonly" :model-value="picking!==null" :title="'选择第 '+((picking??0)+1)+' 位'+group.name" width="min(540px,92vw)" top="10vh" append-to-body @close="picking=null">
      <el-input v-model="keyword" size="large" :prefix-icon="Search" :placeholder="group.placeholder" :aria-label="group.placeholder" :maxlength="100" clearable/>
      <div class="ranking-options">
        <p v-if="searching" role="status">正在搜索…</p>
        <p v-else-if="searchError" role="alert">读取失败 <el-button link @click="search">重试</el-button></p>
        <p v-else-if="!options.length">未找到可展示的{{group.name}}</p>
        <template v-else>
          <button v-for="item in options" :key="item.id" :disabled="position(item)>=0" @click="choose(item)">
            <span class="ranking-copy"><strong>{{item.name}}</strong><small>{{item.detail}}</small></span>
            <span class="ranking-select">{{position(item)>=0?'已在第 '+(position(item)+1)+' 位':'选择'}}</span>
          </button>
          <p v-if="options.length===80">已显示前 80 条，请输入关键词缩小范围</p>
        </template>
      </div>
    </el-dialog>
    </template>
  </section>
</template>

<style scoped>
.ranking-panel{max-width:960px;padding:0 24px;overflow:hidden}
.ranking-panel.commercial{max-width:1160px}
.ranking-top,.ranking-tabs,.ranking-footer,.ranking-actions,.ranking-select{display:flex;align-items:center}
.ranking-top{justify-content:space-between;border-bottom:1px solid var(--club-border)}
.ranking-tabs{gap:24px}
.ranking-tabs button{height:56px;border-bottom:2px solid transparent;padding:0 4px;font-size:15px;font-weight:600;color:#adb7c9}
.ranking-tabs button[aria-pressed=true]{color:var(--club-primary);border-color:currentColor}
.ranking-note,.ranking-error{color:#adb7c9;font-size:14px;line-height:1.7;margin:16px 0}
.ranking-note span{display:block;color:#d4cdfa}
.ranking-error,.invalid .ranking-copy strong{color:#ffb1ab}
.ranking-list{padding:0;margin:0;list-style:none}
.ranking-list li{display:grid;grid-template-columns:34px minmax(0,1fr) auto;align-items:center;gap:16px;min-height:80px;border-top:1px solid var(--club-border)}
.ranking-number{display:grid;place-items:center;border-radius:10px;background:#8893a51c;font-size:15px;font-weight:650;width:32px;height:32px;color:#adb7c9}
.assigned .ranking-number{background:#d9fd8818;color:var(--club-primary)}
.ranking-entry,.ranking-options button{display:flex;justify-content:space-between;align-items:center;gap:8px;text-align:left;min-height:64px;padding:8px 0;min-width:0;color:inherit}
.ranking-copy{display:grid;min-width:0;gap:5px;line-height:1.45;overflow-wrap:anywhere}
.ranking-copy strong{font-size:15px;color:#edf1f8;font-weight:600}
.ranking-copy small,.ranking-auto,.ranking-footer{color:#adb7c9;font-size:13px}
.ranking-select{color:var(--club-primary);white-space:nowrap;font-size:14px;gap:4px}
.ranking-actions{border-left:1px solid var(--club-border);padding-left:12px}
.ranking-actions button{width:40px;height:40px;display:grid;place-items:center;border-radius:9px;color:#d2d9e6;font-size:17px}
.ranking-actions button:disabled{color:#515d70;cursor:default}
.ranking-panel button:focus-visible,.ranking-options button:focus-visible{outline:2px solid var(--club-primary);outline-offset:-2px}
.ranking-footer{border-top:1px solid var(--club-border);padding:20px 0;gap:10px}
.ranking-footer span{margin-right:auto}
.ranking-footer .el-button{margin:0;min-height:40px}
.ranking-options{max-height:53vh;overflow:auto;overscroll-behavior:contain;margin:12px -8px 0}
.ranking-options p{text-align:center;color:#adb7c9}
.ranking-options button{width:100%;padding:12px;border-bottom:1px solid var(--club-border)}
.ranking-options button:disabled .ranking-select{color:#adb7c9}
@media(hover:hover){
  .ranking-actions button:enabled:hover,.ranking-options button:enabled:hover{background:#d9fd8810;color:var(--club-primary)}
  .ranking-entry:hover .ranking-select{text-decoration:underline}
}
@media(max-width:700px){
  .ranking-panel{padding:0 12px}
  .ranking-tabs{gap:14px}
  .ranking-tabs button{font-size:14px;padding:0}
  .ranking-top .el-button{padding:0 8px}
  .ranking-list li{gap:0 8px;grid-template-columns:28px minmax(0,1fr)}
  .ranking-number{width:28px;height:28px}
  .ranking-actions{grid-column:2;justify-content:flex-end;border:0;margin:-4px 0 4px}
  .ranking-actions button{width:44px;height:44px}
  .ranking-entry{min-height:48px}
  .ranking-footer{flex-wrap:wrap;gap:6px}
  .ranking-footer span{width:100%;padding-bottom:8px}
  .ranking-footer .el-button{flex:auto;padding:0 6px;min-height:44px}
}
</style>
