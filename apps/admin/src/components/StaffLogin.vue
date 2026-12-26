<script setup lang="ts">
import {ref,onMounted} from 'vue';
import {CLUB_NAME,CLUB_NAME_EN} from '@stellar/core';
import {useStaff,staffWechat} from '../store';
import StaffWechatQr from './StaffWechatQr.vue';
import ClubApplicationDialog from './ClubApplicationDialog.vue';
const props=defineProps<{icpBeian?:string;title:string;official:boolean}>();
const staff=useStaff();
const username=ref(''),password=ref(''),error=ref(''),busy=ref(false);
// Show the password option immediately, even if channel discovery is slow.
const scanAvailable=ref<boolean>(),scanMode=ref(true);
onMounted(async()=>{
  try{scanAvailable.value=(await staffWechat.status()).enabled;}
  catch{scanAvailable.value=false;}
  if(!scanAvailable.value)scanMode.value=false;
});
function useApplicantLogin(account:string){
  scanMode.value=false;
  username.value=account;
  password.value='';
  error.value='';
}
async function submit(){
  if(busy.value)return;error.value='';
  if(!username.value.trim()||!password.value){error.value='请输入账号和密码';return;}
  busy.value=true;
  try{await staff.login(username.value.trim(),password.value,props.official);password.value='';}
  catch(e){password.value='';error.value=e instanceof Error?e.message:'登录失败，请稍后重试';}finally{busy.value=false;}
}
</script>

<template>
  <main class="staff-login">
    <div class="staff-login-brand"><span>✳</span><div>{{props.official?'君茂后台':CLUB_NAME}}<small>{{CLUB_NAME_EN}}</small></div></div>
    <section class="staff-login-card">
      <p class="staff-login-kicker">CLUB WORKSPACE</p><h1>{{props.title}}</h1>
      <p class="staff-login-intro">{{scanMode?'首次请用密码登录，再点右上角头像绑定微信。':props.official?'仅限官方管理员登录。':'使用管理账号登录，处理俱乐部日常事务。'}}</p>
      <div v-if="scanAvailable!==false" class="login-options" role="group" aria-label="登录方式">
        <button type="button" :aria-pressed="scanMode" :disabled="busy" @click="scanMode=true">微信扫码</button>
        <button type="button" :aria-pressed="!scanMode" :disabled="busy" @click="scanMode=false">账号密码</button>
      </div>
      <div v-if="scanMode&&scanAvailable===undefined" role="status" class="login-loading">正在连接微信登录…</div>
      <StaffWechatQr v-else-if="scanMode" :official="props.official"/>
      <form v-else @submit.prevent="submit">
        <label for="staff-username">管理账号</label><el-input id="staff-username" v-model="username" autocomplete="username" placeholder="请输入管理账号" :maxlength="64" size="large" :disabled="busy"/>
        <label for="staff-password">密码</label><el-input id="staff-password" v-model="password" type="password" autocomplete="current-password" show-password placeholder="请输入密码" :maxlength="72" size="large" :disabled="busy"/>
        <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon role="alert"/>
        <el-button native-type="submit" type="primary" size="large" :loading="busy" class="staff-login-submit">登录</el-button>
      </form>
      <ClubApplicationDialog v-if="!props.official" :disabled="busy" @submitted="useApplicantLogin"/>
      <p v-else class="staff-login-footnote">请妥善保管管理账号，使用完毕后退出登录。</p>
    </section>
    <a v-if="props.icpBeian" class="staff-login-icp" href="https://beian.miit.gov.cn/" target="_blank" rel="noopener noreferrer">{{props.icpBeian}}</a>
  </main>
</template>

<style scoped>
.login-loading{min-height:262px;display:grid;place-items:center;color:var(--club-secondary)}
.login-options{display:flex;margin:17px 0 6px;border-bottom:1px solid var(--club-border);gap:24px}
.login-options button{background:none;cursor:pointer;color:var(--club-secondary);font:inherit;font-size:14px;font-weight:600;border:0;border-bottom:2px solid transparent;min-height:44px;padding:0 2px}
.login-options button[aria-pressed=true]{color:var(--club-primary);border-color:currentColor}
.login-options button:focus-visible{outline:2px solid var(--club-primary);outline-offset:3px}
.staff-login{min-height:100vh;display:flex;flex-direction:column;align-items:center;justify-content:center;padding:40px 24px;background:radial-gradient(ellipse at 50% 0,#25283a 0,transparent 60%),var(--club-bg);gap:30px}.staff-login-brand{display:flex;align-items:center;gap:12px;font-weight:700;font-size:25px;color:var(--club-text)}.staff-login-brand>span{color:var(--club-primary);font-size:44px}.staff-login-brand small{display:block;font-size:10px;color:var(--club-muted);letter-spacing:3px;margin-top:4px}.staff-login-card{width:100%;max-width:420px;padding:34px;border:1px solid var(--club-border);border-radius:18px;background:var(--club-surface);box-shadow:0 20px 80px #0003}.staff-login-kicker{font-size:10px;letter-spacing:2px;color:var(--club-purple);margin-bottom:10px}.staff-login-intro{color:var(--club-secondary);font-size:13px;line-height:1.8;margin-top:10px}.staff-login-card form{margin-top:24px}.staff-login-card label{display:block;font-size:13px;color:var(--club-text);margin:20px 0 9px}.staff-login-card .el-alert{margin-top:20px}.staff-login-submit{width:100%;margin:26px 0 12px}.staff-login-footnote{color:var(--club-secondary);font-size:12px;line-height:1.8;margin-top:20px}.staff-login-icp{color:var(--club-muted);font-size:12px;text-decoration:none}@media(max-width:480px){
  .staff-login{padding:24px 16px;gap:20px}
  .staff-login-card{padding:24px 20px}
}
</style>
