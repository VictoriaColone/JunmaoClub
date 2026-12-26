<script setup lang="ts">
import {onMounted,ref} from 'vue';
import {ElMessage} from 'element-plus';
import {staffWechat,type StaffQr} from '../store';
import StaffWechatQr from './StaffWechatQr.vue';

const props=defineProps<{official:boolean}>();
const status=ref<{enabled:boolean;bound:boolean}>();
const action=ref<'bind'|'unbind'>();
const qr=ref<StaffQr>(),password=ref(''),busy=ref(false),error=ref('');
async function load(){
  error.value='';
  try{status.value=await staffWechat.status();}
  catch{error.value='暂时无法获取微信绑定状态';}
}
function reset(){
  action.value=undefined;qr.value=undefined;error.value='';password.value='';
}
async function submit(){
  if(busy.value||!password.value)return;
  busy.value=true;error.value='';
  try{
    if(action.value==='unbind'){
      await staffWechat.unbind(password.value);
      reset();ElMessage.success('已解除微信绑定');await load();
    }else{
      qr.value=await staffWechat.bind(props.official?'official':'club',password.value);
    }
  }catch(e){error.value=e instanceof Error?e.message:'请重新验证';}
  finally{password.value='';busy.value=false;}
}
function bound(){
  reset();ElMessage.success('微信已绑定，下次可扫码登录');void load();
}
onMounted(load);
</script>

<template>
  <section v-if="status?.enabled||error" class="wechat-account">
    <div class="row"><strong>微信扫码登录</strong><span v-if="status" :class="{bound:status.bound}">{{status.bound?'已绑定':'未绑定'}}</span></div>
    <div v-if="!status"><span role="alert">{{error}}</span> <el-button link @click="load">重试</el-button></div>
    <div v-else-if="!action" class="controls">
      <el-button type="primary" plain @click="action='bind'">{{status.bound?'更换微信':'绑定微信'}}</el-button>
      <el-button v-if="status.bound" type="danger" link @click="action='unbind'">解除绑定</el-button>
    </div>
    <template v-else>
      <StaffWechatQr v-if="qr" :official="props.official" :binding="qr" @bound="bound" @retry="qr=undefined"/>
      <form v-else @submit.prevent="submit">
        <p v-if="action==='unbind'">解绑后，原微信将无法扫码登录，其他设备的管理会话也会退出。</p>
        <p v-else>{{status.bound?'新微信绑定成功后，原微信将失效。':''}}绑定完成后，其他设备的管理会话会退出。</p>
        <label for="staff-verify-password">验证管理密码</label>
        <el-input id="staff-verify-password" v-model="password" type="password" autocomplete="current-password" show-password maxlength="72" :disabled="busy" size="large"/>
        <span v-if="error" role="alert">{{error}}</span>
        <el-button :type="action==='unbind'?'danger':'primary'" native-type="submit" :loading="busy" :disabled="!password">{{action==='unbind'?'确认解绑':'获取绑定二维码'}}</el-button>
      </form>
      <el-button link :disabled="busy" @click="reset">取消操作</el-button>
    </template>
  </section>
</template>

<style scoped>
.wechat-account{padding-top:18px;margin-top:18px;border-top:1px solid var(--club-border);line-height:1.6;color:var(--club-secondary)}
.row{display:flex;align-items:center;justify-content:space-between;gap:12px}
.row strong{color:var(--club-text)}
.bound{color:var(--club-primary)}
.controls{display:flex;gap:12px;margin-top:12px}
.wechat-account form{display:grid;gap:10px;margin:14px 0 4px}
.wechat-account .el-button{min-height:44px}
.wechat-account p,.row span{margin:0;font-size:13px}
[role=alert]{color:var(--el-color-danger)}
</style>
