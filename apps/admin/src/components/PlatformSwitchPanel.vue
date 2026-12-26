<script setup lang="ts">
import {Iphone} from '@element-plus/icons-vue';
import {computed} from 'vue';
import type {PlatformSwitches} from '@stellar/core';

const props=defineProps<{readonly?:boolean;state:PlatformSwitches|null;saving:boolean;error:boolean}>();
defineEmits<{change:[hidden:boolean]}>();
const hidden=computed(()=>props.state?.miniIosOrderingEnabled===false);
</script>

<template>
  <section class="panel switch-panel" aria-labelledby="order-switch-title">
    <h2 id="order-switch-title">商品展示</h2>
    <div class="switch-body">
      <div class="switch-icon" aria-hidden="true"><el-icon><Iphone/></el-icon></div>
      <div class="switch-name">iOS小程序商品不可见</div>
      <div class="switch-action" :aria-busy="saving">
        <span role="status" :class="{active:hidden}">
          {{saving?'保存中…':state?(hidden?'已隐藏':'展示中'):error?'读取失败':'读取中…'}}
        </span>
        <el-switch v-if="!readonly" size="large" aria-label="iOS小程序商品不可见" :disabled="!state||saving" :loading="saving"
          :model-value="hidden" @change="$emit('change',$event===true)"/>
      </div>
      <p>开启后，iPhone 和 iPad 的小程序首页隐藏商品，用户可点击「预约」前往君茂竞技服务号。关闭后恢复商品展示和下单。</p>
    </div>
    <div class="switch-scope">隐藏期间暂停 iOS 小程序新招募。已创建的订单、接单大厅、安卓和 H5 不受影响。</div>
  </section>
</template>

<style scoped>
.switch-panel{padding:0;max-width:960px;overflow:hidden}
.switch-panel h2{font-size:16px;line-height:24px;margin:0;padding:18px 24px;border-bottom:1px solid var(--club-border)}
.switch-body{display:grid;grid-template-columns:auto 1fr auto;gap:4px 16px;align-items:center;padding:20px 24px 24px}
.switch-icon{grid-row:1/3;align-self:start;margin-top:3px;display:grid;place-items:center;width:44px;height:44px;border-radius:12px;font-size:23px;color:var(--club-primary);background:#d9fd8812}
.switch-name{font-weight:600;font-size:16px;line-height:1.5}
.switch-body p,.switch-scope{font-size:14px;line-height:1.75;color:#adb7c9;margin:0}
.switch-body p{grid-column:2;max-width:38em}
.switch-scope{padding:14px 24px;background:#ffffff03;border-top:1px solid var(--club-border);font-size:13px}
.switch-action{display:flex;align-items:center;gap:12px;min-height:44px;color:#bec6d6;font-size:14px;white-space:nowrap}
.switch-action .active{color:var(--club-primary)}
.switch-action :deep(.el-switch){--el-switch-off-color:#596578;--el-switch-on-color:var(--club-primary);height:44px}
.switch-action :deep(.is-checked .el-switch__action){background:#20261a}
@media(max-width:700px){
  .switch-panel h2,.switch-scope{padding:14px 16px}
  .switch-body{padding:12px 16px 18px;grid-template-columns:1fr auto;gap:6px 8px}
  .switch-icon{display:none}
  .switch-action{gap:6px;font-size:13px}
  .switch-body p{grid-column:1/-1}
}
</style>
