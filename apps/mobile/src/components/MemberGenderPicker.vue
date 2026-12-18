<script setup lang="ts">
import {computed} from 'vue';
import type {MemberGender} from '@stellar/core';
import {useButtonKeys} from '../services/button-keys';

defineOptions({options:{styleIsolation:'apply-shared'}});
const props=defineProps<{modelValue:MemberGender;disabled?:boolean;allowPrivate?:boolean}>();
const emit=defineEmits<{'update:modelValue':[value:MemberGender]}>();
const options=computed(()=>{
  const items:{value:MemberGender;label:string}[]=[{value:'male',label:'男'},{value:'female',label:'女'}];
  if(props.allowPrivate)items.push({value:'unknown',label:'不公开'});
  return items;
});
useButtonKeys('.member-gender uni-button');
</script>

<template>
  <view class="member-gender" role="group" aria-label="公开性别">
    <text class="gender-title">公开性别</text>
    <view class="gender-values">
      <button v-for="option in options" :key="option.value" class="gender-option" role="button"
        :class="{chosen:modelValue===option.value}" :disabled="disabled" :tabindex="disabled?-1:0"
        :aria-pressed="modelValue===option.value" hover-class="club-pressed" :hover-stay-time="65"
        @tap.stop="!disabled&&emit('update:modelValue',option.value)">
        <view class="gender-radio" aria-hidden="true"/><text>{{option.label}}</text>
      </button>
    </view>
  </view>
</template>

<style lang="scss" scoped>
@use "../styles/press-feedback";
.member-gender,.gender-values,.gender-option,.gender-radio { display:flex;align-items:center; }
.member-gender { justify-content:space-between;gap:4px;flex-wrap:wrap;min-height:48px; }
.gender-title { color:var(--club-text);font-size:14px;font-weight:500;line-height:1.5; }
.gender-values { margin-left:auto;gap:8px; }
.gender-option {
  margin:0;padding:0 2px;gap:5px;justify-content:center;min-width:44px;min-height:44px;
  background:transparent;border:0;color:var(--club-secondary);font-size:13px;font-weight:400;line-height:1.4;
  border-radius:8px;white-space:nowrap;
}
.gender-option::after { border:0; }
.gender-option:focus-visible { outline:2px solid var(--club-primary);outline-offset:-2px; }
.gender-radio { width:14px;height:14px;box-sizing:border-box;justify-content:center;border:1px solid currentColor;border-radius:50%; }
.chosen { color:var(--club-primary);font-weight:550; }
.chosen .gender-radio::after { content:'';width:8px;height:8px;border-radius:50%;background:currentColor; }
</style>
