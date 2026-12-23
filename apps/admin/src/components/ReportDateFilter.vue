<script setup lang="ts">
import {computed, onUnmounted, ref} from 'vue';
import {CircleClose} from '@element-plus/icons-vue';
import type {ReportDates} from '@stellar/core';

defineProps<{label:string}>();
const dates=defineModel<ReportDates>({required:true});
const viewport=window.matchMedia('(max-width: 680px)');
const singlePanel=ref(viewport.matches);
function resize(){singlePanel.value=viewport.matches;}
viewport.addEventListener('change',resize);
onUnmounted(()=>viewport.removeEventListener('change',resize));
// Keep calendar dates as strings. Converting local midnights to UTC here can shift a day.
const range=computed<[string,string]|null>({
  get(){
    const {startDate,endDate}=dates.value;
    return startDate&&endDate?[startDate,endDate]:null;
  },
  set(value){
    dates.value=value?.length===2?{startDate:value[0],endDate:value[1]}:{};
  },
});
</script>

<template>
  <div class="report-date" role="group" :aria-label="label+'（北京时间，含首尾两天）'">
    <span class="report-date-label">{{label}}</span>
    <div class="report-range">
      <el-date-picker v-model="range" type="daterange" format="YYYY-MM-DD" value-format="YYYY-MM-DD"
        start-placeholder="开始日期" range-separator="至" end-placeholder="结束日期" :aria-label="label"
        :single-panel="singlePanel" :clearable="false" popper-class="report-calendar" />
      <button v-if="range" type="button" class="clear-range" :aria-label="'清除'+label" @click="range=null">
        <el-icon><CircleClose /></el-icon>
      </button>
    </div>
  </div>
</template>

<style scoped>
.report-date{display:flex;align-items:center;gap:10px;min-width:0;max-width:100%;flex-wrap:wrap}
.report-date-label{font-size:13px;color:var(--club-secondary);white-space:nowrap}
.report-range{position:relative;min-width:0;flex:1 1 276px;width:276px;max-width:100%}
.report-range :deep(.el-date-editor){width:100%;height:44px;min-width:0;box-sizing:border-box;padding:0 10px;font-size:13px}
.report-range :deep(.el-range-input){min-width:0;font-size:13px;font-variant-numeric:tabular-nums}
.report-range :deep(.el-range-separator){font-size:12px;color:var(--club-secondary);padding:0 4px;flex:0 0 auto}
.clear-range{position:absolute;top:0;right:0;display:grid;place-items:center;width:34px;height:44px;color:var(--club-secondary);font-size:15px;border-radius:6px}
.clear-range:hover{color:var(--club-text)}
.clear-range:focus-visible{outline:2px solid var(--club-primary);outline-offset:-3px}
@media(max-width:560px){
  .report-date{flex-basis:100%;gap:6px;flex-direction:column;align-items:stretch}
  .report-range{flex-basis:auto;width:100%}
}
</style>

<style>
.report-calendar .el-date-range-picker.single-panel{width:min(322px,calc(100vw - 28px));max-height:80vh;overflow-y:auto}
.report-calendar .single-panel .el-picker-panel__body{min-width:0;width:100%}
.report-calendar .single-panel .el-picker-panel__content{width:auto;margin:10px}
</style>
