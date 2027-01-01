<script setup lang="ts">
import {copyText} from '../services/display';
import { money, orderUnits, serviceLabels, type Order } from '@stellar/core';
import { miniCashAmount } from '../services/mobile-amounts';
import type { HallScope } from '../services/hall-orders';
import GameIcon from './GameIcon.vue';
import {useButtonKeys} from '../services/button-keys';

defineOptions({ options: { styleIsolation: 'apply-shared' } });
useButtonKeys('uni-button.workbench-claim[role="button"]');

const props=defineProps<{
  scope: HallScope;
  orders: Order[];
  receiving: boolean;
  memberships?:import('@stellar/core').ClubMembership[];
  busy: boolean;
  unavailableReason?: string;
}>();

function canAccept(o:Order){
  return props.receiving&&(!props.memberships||props.memberships.some(q=>q.clubId===o.clubId&&q.gameId===o.gameId&&q.serviceType===o.serviceType&&q.available));
}
const emit = defineEmits<{
  'select-scope': [scope: HallScope];
  accept: [order: Order];
}>();

const scopes = [
  { id: 'public', title: '公开招募', detail: '未指定成员 · 自由接单' },
  { id: 'private', title: '定向招募', detail: '指定我接单 · 专属邀请' },
] as const;
</script>

<template>
  <view class="club-hall">
    <view class="workbench-heading">
      <view class="workbench-title">接单大厅</view>
      <view class="workbench-status" :class="{ receiving }" role="status">
        <view class="workbench-status-dot" aria-hidden="true"/>
        <text>{{ receiving ? '可接单' : '暂不可接单' }}</text>
      </view>
    </view>

    <view class="workbench-switch" role="tablist" aria-label="接单订单范围">
      <button v-for="item in scopes" :key="item.id" class="workbench-option" :class="{ active: scope === item.id }"
        role="tab" :aria-selected="scope === item.id" hover-class="club-pressed" @tap="emit('select-scope', item.id)">
        <text class="workbench-option-title">{{ item.title }}</text>
        <text class="workbench-option-detail">{{ item.detail }}</text>
      </button>
    </view>

    <view v-if="!receiving && unavailableReason" class="workbench-notice" role="status">{{ unavailableReason }}</view>
    <view class="workbench-list-heading">
      <view class="workbench-list-title">{{ scope === 'private' ? '指定邀请' : '待接订单' }}</view>
      <text class="workbench-meta">{{ orders.length }} 单</text>
    </view>

    <view class="workbench-list">
      <view v-for="order in orders" :key="order.id" class="workbench-card">
        <view class="workbench-card-heading">
          <view class="workbench-task">{{ orderUnits(order) }}</view>
          <text class="workbench-badge" :class="{ invitation: scope === 'private' }">
            {{ scope === 'private' ? '指定我接单' : serviceLabels[order.serviceType] }}
          </text>
        </view>

        <view class="workbench-row">
          <text class="workbench-label">俱乐部</text>
          <text class="workbench-value">{{order.clubName||'君茂电竞'}}</text>
        </view>
        <view class="workbench-row">
          <text class="workbench-label">游戏</text>
          <view class="workbench-value workbench-game">
            <GameIcon :game-id="order.gameId" :size="16"/>
            <text>{{ order.gameName }} · {{ order.region }}</text>
          </view>
        </view>
        <view class="workbench-row">
          <text class="workbench-label">发起人</text>
          <text class="workbench-value" @longpress.stop="copyText(order.bossName)">{{ order.bossName }}</text>
        </view>
        <view v-if="scope === 'private'" class="workbench-row">
          <text class="workbench-label">类型</text>
          <text class="workbench-value">{{ serviceLabels[order.serviceType] }}</text>
        </view>
        <view v-if="order.note" class="workbench-row">
          <text class="workbench-label">备注</text>
          <text class="workbench-value">{{ order.note }}</text>
        </view>

        <view class="workbench-footer">
          <view class="workbench-income">
            <text class="workbench-meta">预计收入</text>
            <!-- #ifdef MP-WEIXIN -->
            <view class="workbench-amount">{{ miniCashAmount(order.earnings) }}</view>
            <!-- #endif -->
            <!-- #ifndef MP-WEIXIN -->
            <view class="workbench-amount"><text class="workbench-currency">¥</text>{{ money(order.earnings) }}</view>
            <!-- #endif -->
          </view>
          <button class="workbench-claim" role="button" :tabindex="busy || !canAccept(order) ? -1 : 0" :aria-disabled="busy || !canAccept(order)"
            :disabled="busy || !canAccept(order)" hover-class="club-pressed" @tap="emit('accept', order)">
            {{ !canAccept(order)?'暂停接单':scope === 'private' ? '接受邀请' : '立即抢单' }}
          </button>
        </view>
      </view>
      <view v-if="!orders.length" class="workbench-card workbench-empty">
        <view class="workbench-task">{{ scope === 'private' ? '暂无定向招募' : '暂无公开招募' }}</view>
        <text class="workbench-meta">{{ scope === 'private' ? '指定你接单的邀请会显示在这里。' : '这里仅展示你已入驻游戏和服务类型的公开招募。' }}</text>
      </view>
    </view>
  </view>
</template>

<style scoped lang="scss">
@use "../styles/press-feedback";
@use "../styles/materials";

.club-hall {
  color: var(--club-text);
}
.workbench-heading,
.workbench-list-heading,
.workbench-card-heading,
.workbench-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.workbench-heading {
  margin-bottom: 12px;
  padding: 10px 0;
}
.workbench-title {
  font-size: 26px;
  font-weight: 700;
  line-height: 1.25;
}
.workbench-status {
  display: flex;
  flex: none;
  align-items: center;
  gap: 6px;
  padding: 4px 8px;
  border-radius: 12px;
  background: var(--club-wash);
  color: var(--club-link);
  font-size: 12px;
  line-height: 1.4;
}
.workbench-status.receiving {
  background: var(--club-success-bg);
  color: var(--club-success);
}
.workbench-status-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: currentColor;
}
.workbench-switch {
  @include materials.track;
  display: flex;
  border-radius: var(--club-radius);
  margin-bottom: 22px;
}
.workbench-option {
  flex: 1;
  min-width: 0;
  min-height: 58px;
  padding: 8px 2px;
  border-radius: 18px;
  color: var(--club-secondary);
  line-height: 1.4;
}
.workbench-option.active { @include materials.selected; }

.workbench-option-title,
.workbench-option-detail {
  display: block;
}
.workbench-option-title {
  font-size: 15px;
  font-weight: 700;
}
.workbench-option-detail {
  overflow-wrap: anywhere;
  margin-top: 3px;
  color: var(--club-secondary);
  font-size: 12px;
}
.workbench-notice {
  margin-bottom: 15px;
  padding: 9px 11px;
  border: 1px solid var(--club-border);
  border-radius: var(--club-radius-sm);
  background: var(--club-wash);
  color: var(--club-link);
  font-size: 13px;
  line-height: 1.5;
}
.workbench-list-heading {
  margin-bottom: 9px;
}
.workbench-list-title {
  font-size: 19px;
  font-weight: 700;
}
.workbench-meta {
  color: var(--club-secondary);
  font-size: 13px;
  line-height: 1.45;
}
.workbench-list {
  display: grid;
  gap: 0;
  border-radius: var(--club-radius);
  background: var(--club-surface);
}
.workbench-card {
  min-width: 0;
  padding: 18px 16px;
}
.workbench-card + .workbench-card {
  border-top: 1px solid var(--club-border);
}
.workbench-card-heading {
  align-items: flex-start;
  margin-bottom: 9px;
}
.workbench-task {
  flex: 1;
  min-width: 0;
  font-size: 16px;
  font-weight: 700;
  line-height: 1.35;
  overflow-wrap: anywhere;
}
.workbench-badge {
  flex: none;
  padding: 3px 6px;
  border-radius: 9px;
  background: var(--club-tint);
  color: var(--club-primary);
  font-size: 12px;
  line-height: 1.45;
}
.workbench-badge.invitation {
  background: var(--club-wash);
  color: var(--club-link);
}
.workbench-row {
  display: flex;
  align-items: flex-start;
  gap: 7px;
  margin: 4px 0;
  font-size: 13px;
  line-height: 1.55;
}
.workbench-label {
  flex: 0 0 43px;
  color: var(--club-secondary);
}
.workbench-value {
  flex: 1;
  min-width: 0;
  overflow-wrap: anywhere;
}
.workbench-game {
  display: flex;
  align-items: center;
  gap: 5px;
}
.workbench-footer {
  flex-wrap: wrap;
  margin-top: 11px;
  padding-top: 11px;
  border-top: 1px solid var(--club-border);
}
.workbench-income {
  min-width: 0;
}
.workbench-amount {
  overflow-wrap: anywhere;
  color: var(--club-primary);
  font-size: 26px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  line-height: 1.2;
}
.workbench-currency {
  padding-right: 2px;
  font-size: 14px;
}
.workbench-claim {
  display: inline-flex;
  flex: none;
  align-items: center;
  justify-content: center;
  min-height: 44px;
  margin: 0 0 0 auto;
  padding: 8px 14px;
  border-radius: var(--club-pill);
  background: var(--club-primary);
  color: #fff;
  font-size: 13px;
  font-weight: 750;
  line-height: 1.4;
  text-align: center;
  white-space: nowrap;
}
.workbench-footer .workbench-claim[disabled] {
  color: var(--club-secondary);
  background: var(--club-raised);
  opacity: 1;
}
.workbench-empty {
  display: grid;
  gap: 6px;
  padding: 20px 14px;
  text-align: center;
}
</style>
