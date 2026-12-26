<script setup lang="ts">
import {onMounted,onUnmounted,ref} from 'vue';
import {CircleCheck,Loading,Refresh} from '@element-plus/icons-vue';
import qrcode from 'qrcode-generator';
import {ApiError} from '@stellar/core';
import {staffWechat,useStaff,type StaffQr} from '../store';

const props=defineProps<{official:boolean;binding?:StaffQr}>();
const emit=defineEmits<{bound:[];retry:[]}>();
const workspace=props.official?'official':'club';
const staff=useStaff();
const phase=ref<'loading'|'pending'|'scanned'|'pairing'|'expired'>('loading');
const image=ref(''),message=ref(''),code=ref(''),busy=ref(false);
let active:StaffQr|undefined,closed=false;
let next:number,expiry:number;
function clear(){
  clearTimeout(next);clearTimeout(expiry);
  image.value='';code.value='';
  const old=active;active=undefined;
  if(old)void staffWechat.cancel(workspace,old.ticket).catch(()=>{});
}
function fail(reason:string){
  clear();phase.value='expired';message.value=reason;
}
async function start(){
  clear();phase.value='loading';message.value='';
  try{
    const qr=props.binding??await staffWechat.start(workspace);
    active=qr;
    if(closed){clear();return;}
    const matrix=qrcode(0,'M');
    matrix.addData(qr.url);matrix.make();
    image.value=matrix.createDataURL(5,20);
    phase.value='pending';
    expiry=window.setTimeout(()=>fail('二维码已过期'),qr.expiresIn*1000);
    next=window.setTimeout(()=>poll(qr),1700);
  }catch(e){
    fail(e instanceof Error?e.message:'二维码加载失败');
  }
}
async function poll(qr:StaffQr){
  if(active!==qr)return;
  try{
    const result=await staffWechat.poll(workspace,qr.ticket);
    if(active!==qr)return;
    if(result.status==='authenticated'&&result.session){
      active=undefined;clear();
      staff.acceptLogin(result.session);return;
    }
    if(result.status==='cancelled'){active=undefined;fail('已取消操作');return;}
    if(result.status==='pairing'){image.value='';phase.value='pairing';return;}
    if(result.status==='scanned'){image.value='';phase.value='scanned';}
    next=window.setTimeout(()=>poll(qr),phase.value==='scanned'?1200:2000);
  }catch(e){
    if(active!==qr)return;
    // A dropped response may already have set the staff cookies.
    if(!props.binding&&(!(e instanceof ApiError)||e.code>=500||e.code===410)){
      try{if(await staff.restore(props.official))return;}catch{ /* Show the retry action. */ }
    }
    if(active===qr)fail(e instanceof Error?e.message:'连接失败，请刷新二维码');
  }
}
async function pair(){
  if(!active||busy.value||!/^\d{6}$/.test(code.value))return;
  const qr=active;
  busy.value=true;message.value='';
  try{
    const result=await staffWechat.pair(workspace,qr.ticket,code.value);
    if(active!==qr)return;
    if(result.status!=='bound'){fail('配对已失效');return;}
    active=undefined;clear();emit('bound');
  }catch(e){
    if(active!==qr)return;
    if(e instanceof ApiError&&e.code===400){code.value='';message.value=e.message;}
    else fail(e instanceof Error?e.message:'配对失败，请重试');
  }finally{busy.value=false;}
}
function hide(){if(active)fail('请重新获取二维码');}
onMounted(()=>{window.addEventListener('pagehide',hide);void start();});
onUnmounted(()=>{closed=true;window.removeEventListener('pagehide',hide);clear();});
</script>

<template>
  <form v-if="phase==='pairing'" class="pair" @submit.prevent="pair">
    <label for="staff-pair-code">输入微信页面上的 6 位配对码</label>
    <el-input v-model="code" id="staff-pair-code" inputmode="numeric" maxlength="6" autocomplete="one-time-code" :disabled="busy" placeholder="6 位数字" size="large"/>
    <span v-if="message" role="alert">{{message}}</span>
    <el-button type="primary" native-type="submit" :disabled="!/^\d{6}$/.test(code)" :loading="busy">确认绑定</el-button>
  </form>
  <div v-else class="scan" role="status" aria-live="polite">
    <template v-if="phase==='pending'">
      <img :src="image" :alt="binding?'管理账号微信绑定二维码':'管理后台微信登录二维码'"/>
      <strong>{{binding?'请用要绑定的微信扫一扫':'请用已绑定的微信扫一扫'}}</strong>
      <p>{{binding?'在手机上确认后，回到这里输入配对码':'二维码 2 分钟内有效'}}</p>
    </template>
    <template v-else-if="phase==='scanned'">
      <el-icon :size="38"><CircleCheck/></el-icon>
      <strong>已扫码</strong>
      <p>请在微信中核对账号和设备并确认</p>
    </template>
    <template v-else-if="phase==='expired'">
      <p>{{message}}</p>
      <el-button :icon="Refresh" @click="binding?emit('retry'):start()">{{binding?'重新验证':'刷新二维码'}}</el-button>
    </template>
    <template v-else><el-icon class="is-loading" :size="22"><Loading/></el-icon><p>正在获取二维码…</p></template>
  </div>
</template>

<style scoped>
.scan{min-height:262px;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:10px;text-align:center;font-size:14px;color:var(--club-text)}
.scan img{display:block;width:min(184px,100%);aspect-ratio:1;border-radius:8px;image-rendering:pixelated;margin-bottom:4px}
.scan .el-icon{color:var(--club-primary)}
.scan p,.pair label{margin:0;font-size:13px;line-height:1.5;color:var(--club-secondary)}
.pair{display:grid;gap:12px;margin:20px 0}
.pair span{color:var(--el-color-danger);font-size:13px}
.scan .el-button,.pair .el-button{min-height:44px}
</style>
