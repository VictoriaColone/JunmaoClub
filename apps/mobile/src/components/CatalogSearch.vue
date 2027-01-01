<script setup lang="ts">
import {computed,ref} from 'vue';
import UniIcons from '@club-ui/uni-icons/uni-icons.vue';
import {useButtonKeys} from '../services/button-keys';

defineOptions({options:{styleIsolation:'apply-shared'}});
const props=defineProps<{modelValue:string;placeholder:string;maxlength:number}>();
const emit=defineEmits<{'update:modelValue':[value:string]}>();
const value=computed({get:()=>props.modelValue,set:(text:string)=>emit('update:modelValue',text)});
const focused=ref(false);
useButtonKeys('.catalog-search-clear');
</script>

<template>
  <view class="catalog-search" :class="{focused}" @tap="focused=true">
    <input class="catalog-input" v-model="value" :focus="focused" :maxlength="maxlength" confirm-type="search"
      :aria-label="placeholder" :placeholder="placeholder" placeholder-class="catalog-placeholder"
      @focus="focused=true" @blur="focused=false"/>
    <view class="catalog-magnifier" aria-hidden="true"><UniIcons type="search" color="var(--club-muted)" :size="19"/></view>
    <button v-if="value" class="catalog-search-clear" aria-label="清空搜索" role="button" tabindex="0"
      hover-class="club-pressed" @tap.stop="value='';focused=true"><UniIcons type="clear" color="var(--club-muted)" :size="17"/></button>
  </view>
</template>

<style scoped lang="scss">
@use "../styles/press-feedback";
.catalog-search {position:relative;display:flex;align-items:center;border-radius:var(--club-pill);background:var(--club-surface);box-shadow:inset 0 0 0 1px var(--club-border);}
.catalog-search.focused {box-shadow:inset 0 0 0 2px var(--club-primary);}
.catalog-input {height:46px;min-width:0;flex:1;padding:0 10px 0 44px;box-sizing:border-box;color:var(--club-text);font-size:16px;}
.catalog-placeholder {color:var(--club-muted);}
.catalog-magnifier {position:absolute;left:16px;display:flex;pointer-events:none;}
.catalog-search-clear {display:flex;width:44px;height:44px;align-items:center;justify-content:center;flex:none;cursor:pointer;}
</style>
