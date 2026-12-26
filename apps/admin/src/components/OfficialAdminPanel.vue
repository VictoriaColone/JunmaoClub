<script setup lang="ts">
import {computed, onBeforeUnmount, ref} from 'vue';
import {ElMessage, ElMessageBox} from 'element-plus';
import {Plus, Search} from '@element-plus/icons-vue';
import {ApiError, time} from '@stellar/core';
import {officialAdmins, useStaff} from '../store';
import {canManageAdmin, isOfficialAdmin, validateAdministrator,
  type AdminChange, type NewAdministrator, type OfficialAdministrator} from '../official-admin';

const props=defineProps<{rows:OfficialAdministrator[];compact:boolean}>();
const emit=defineEmits<{reload:[];expired:[]}>();
const staff=useStaff();
const writable=computed(()=>isOfficialAdmin(staff.session)&&staff.session?.role==='admin');
const query=ref(''),busy=ref(false),creating=ref(false),error=ref('');
const visible=computed(()=>{
  const keyword=query.value.trim().toLowerCase();
  return props.rows.filter(row=>[row.name,row.username].some(value=>value.toLowerCase().includes(keyword)));
});
const empty=():NewAdministrator=>({name:'',username:'',password:'',access:'view'});
const draft=ref(empty());
const accessNames={view:'可浏览',operate:'可操作'};
let active=true;
onBeforeUnmount(()=>{active=false;draft.value=empty();});

function openCreate(){
  draft.value=empty();
  error.value='';
  creating.value=true;
}
function failed(reason:unknown){
  if(reason instanceof ApiError&&reason.code===401){emit('expired');return;}
  if(reason==='cancel'||reason==='close')return;
  const message=reason instanceof Error?reason.message:'操作失败，请稍后重试';
  if(creating.value)error.value=message;
  else ElMessage.error(message);
}
async function create(){
  if(!writable.value||busy.value)return;
  error.value=validateAdministrator(draft.value);
  if(error.value)return;
  const session=staff.session;
  busy.value=true;
  try{
    const input=draft.value;
    await officialAdmins.create({...input,username:input.username.trim(),name:input.name.trim()});
    if(!active||session!==staff.session)return;
    creating.value=false;
    query.value='';
    ElMessage.success('已新增官方管理员');
    emit('reload');
  }catch(reason){if(active&&session===staff.session)failed(reason);}
  finally{draft.value.password='';busy.value=false;}
}
async function change(row:OfficialAdministrator,patch:AdminChange){
  if(!canManageAdmin(staff.session,row)||busy.value)return;
  const session=staff.session;
  const action=patch.access?'设为'+accessNames[patch.access]:patch.disabled?'禁用':'恢复';
  const note=patch.access==='operate'?'该账号将能修改平台设置、办理结算和管理其他管理员。'
    :patch.access==='view'?'该账号下次登录后只能浏览后台。'
    :patch.disabled?'该账号将立即退出，无法再次登录。':'该账号可重新登录，保留「'+accessNames[row.access]+'」权限。';
  busy.value=true;
  try{
    const question=patch.access?'将「'+row.username+'」'+action+'？':action+'「'+row.username+'」？';
    await ElMessageBox.confirm(question+note+(patch.access?'现有登录会话将失效。':''),action+' · '+row.name,
      {confirmButtonText:action,cancelButtonText:'取消',type:'warning'});
    if(!active||session!==staff.session)return;
    const current=props.rows.find(item=>item.id===row.id);
    if(!current||!canManageAdmin(session,current)||current.access!==row.access||current.disabled!==row.disabled){
      ElMessage.warning('账号已变更，请重新确认');
      return;
    }
    await officialAdmins.change(row.id,patch);
    if(!active||session!==staff.session)return;
    ElMessage.success(patch.access?'权限已更新':patch.disabled?'账号已禁用':'账号已恢复');
    emit('reload');
  }catch(reason){if(active&&session===staff.session)failed(reason);}
  finally{busy.value=false;}
}
</script>

<template>
  <div class="table-toolbar admin-tools">
    <el-input v-model="query" :prefix-icon="Search" clearable aria-label="搜索管理员" placeholder="搜索管理员姓名或账号" class="search-input"/>
    <span class="result-count">共 {{visible.length}} 位管理员</span>
    <el-button v-if="writable" type="primary" :icon="Plus" :disabled="busy" @click="openCreate">新增管理员</el-button>
  </div>
  <el-table :key="compact?'compact':'wide'" :data="visible" row-key="id" empty-text="没有找到匹配的管理员">
    <el-table-column label="管理员" :min-width="compact?130:160">
      <template #default="{row}">
        {{row.name}}<span v-if="row.id===staff.session?.userId" class="current">当前账号</span>
        <template v-if="compact">
          <div class="cell-sub">{{row.username}}</div>
          <div class="condensed-access">
            <span :class="{operator:row.access==='operate'}">{{row.access==='operate'?'可操作':'可浏览'}}</span>
            <span class="status" :class="{disabled:row.disabled}">{{row.disabled?'已禁用':'正常'}}</span>
          </div>
        </template>
      </template>
    </el-table-column>
    <el-table-column v-if="!compact" label="登录账号" prop="username" min-width="150"/>
    <el-table-column v-if="!compact" label="权限" width="110">
      <template #default="{row}"><span :class="{operator:row.access==='operate'}">{{row.access==='operate'?'可操作':'可浏览'}}</span></template>
    </el-table-column>
    <el-table-column v-if="!compact" label="状态" width="105">
      <template #default="{row}"><span class="status" :class="{disabled:row.disabled}">{{row.disabled?'已禁用':'正常'}}</span></template>
    </el-table-column>
    <el-table-column v-if="!compact" label="创建时间" min-width="165"><template #default="{row}">{{time(row.createdAt)}}</template></el-table-column>
    <el-table-column v-if="writable" label="操作" :width="compact?112:188" :fixed="compact?false:'right'">
      <template #default="{row}">
        <div v-if="canManageAdmin(staff.session,row)" :class="{'compact-actions':compact}">
          <el-button link type="primary" :disabled="busy" @click="change(row,{access:row.access==='view'?'operate':'view'})">
            {{row.access==='view'?'设为可操作':'设为可浏览'}}
          </el-button>
          <el-button link :type="row.disabled?'primary':'danger'" :disabled="busy" @click="change(row,{disabled:!row.disabled})">
            {{row.disabled?'恢复':'禁用'}}
          </el-button>
        </div>
        <span v-else class="cell-muted">{{row.protectedAccount?'内置管理员':'—'}}</span>
      </template>
    </el-table-column>
  </el-table>
  <el-dialog v-if="writable" v-model="creating" title="新增管理员" width="min(430px,92vw)" destroy-on-close
    :show-close="!busy" :close-on-click-modal="false" :close-on-press-escape="!busy" @closed="draft=empty()">
    <el-form label-position="top" :disabled="busy" @submit.prevent="create">
      <el-form-item label="姓名或昵称" required><el-input v-model="draft.name" maxlength="60" autocomplete="off" placeholder="管理员显示名称"/></el-form-item>
      <el-form-item label="登录账号" required><el-input v-model="draft.username" maxlength="64" autocomplete="off" placeholder="3 至 64 位字母、数字、点、下划线或短横线"/></el-form-item>
      <el-form-item label="密码" required><el-input v-model="draft.password" type="password" maxlength="72" autocomplete="new-password" show-password placeholder="至少 8 位，包含字母和数字"/></el-form-item>
      <el-form-item label="官方后台权限" required>
        <el-radio-group v-model="draft.access" aria-label="官方后台权限">
          <el-radio value="view">可浏览</el-radio>
          <el-radio value="operate">可操作</el-radio>
        </el-radio-group>
        <p class="permission-hint">{{draft.access==='view'?'仅可浏览列表、报表和配置，无法修改业务数据。':'可管理其他管理员、修改平台设置和办理结算。'}}</p>
      </el-form-item>
      <el-alert v-if="error" :title="error" type="error" :closable="false" role="alert"/>
      <div class="form-actions">
        <el-button @click="creating=false">取消</el-button>
        <el-button type="primary" native-type="submit" :loading="busy">确认新增</el-button>
      </div>
    </el-form>
  </el-dialog>
</template>

<style scoped>
.admin-tools{flex-wrap:wrap}
.admin-tools .result-count{margin-left:0}
.condensed-access{display:flex;gap:12px;flex-wrap:wrap;font-size:12px;margin-top:5px}
.compact-actions{display:flex;flex-direction:column;align-items:flex-start}
.compact-actions .el-button{min-height:36px;margin:0}
@media(max-width:600px){.admin-tools .search-input{width:100%;max-width:none}}
.admin-tools .el-button--primary{margin-left:auto;color:var(--el-button-text-color);font-size:13px}
.current{margin-left:8px;border-radius:4px;padding:3px 6px;font-size:11px;white-space:nowrap;background:var(--club-purple-bg);color:var(--club-primary)}
.operator{color:var(--club-primary)}
.status{display:inline-flex;align-items:center;gap:7px}
.status::before{content:"";width:6px;height:6px;border-radius:50%;background:var(--el-color-success)}
.status.disabled{color:var(--club-secondary)}
.status.disabled::before{background:var(--club-muted)}
.permission-hint{width:100%;font-size:12px;line-height:1.6;color:var(--club-secondary)}
.form-actions{display:flex;justify-content:flex-end;margin-top:20px}
</style>
