<script setup lang="ts">
import {openReservation} from '../services/club-reservation';
</script>

<template>
  <view class="reservation-notice">
    <text>俱乐部繁忙中，联系客服</text><button class="reservation-link" hover-class="club-pressed"
      aria-label="预约，打开君茂竞技服务号" @tap="openReservation">预约</button>
  </view>
</template>

<style scoped>
.reservation-notice { display:flex; flex-wrap:wrap; align-items:center; justify-content:center; padding:14px 8px; background:var(--club-surface); border:1px solid var(--club-border); border-radius:var(--club-radius); color:var(--club-text); font-size:14px; line-height:1.6; }
.reservation-link { display:inline-flex; align-items:center; justify-content:center; color:var(--club-primary); background:transparent; border:0; padding:0; margin:0; min-width:44px; min-height:44px; font-size:14px; line-height:1.6; font-weight:650; text-decoration:underline; text-underline-offset:4px; }
.reservation-link::after { border:0; }
</style>
