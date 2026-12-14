import type { Order } from '@stellar/core';

export function orderConfirmation(order: Pick<Order, 'status' | 'refundStatus' | 'autoConfirmAt'>, now: number, worker = false) {
  if (order.status !== 'confirming') return null;
  if (order.refundStatus === 'pending' || order.refundStatus === 'processing') {
    return { label: '售后处理中，暂停自动确认', dueAt: null, due: false };
  }
  const dueAt = order.autoConfirmAt;
  if (typeof dueAt !== 'number' || !Number.isFinite(dueAt) || dueAt <= 0) {
    return { label: '等待下单用户确认', dueAt: null, due: false };
  }
  const seconds = Math.ceil((dueAt - now) / 1000);
  if (seconds <= 0) return { label: '等待系统自动确认', dueAt, due: true };
  const minutes = Math.floor(seconds / 60);
  const remainder = seconds % 60;
  if (worker) {
    const label = '用户未确认，如无售后问题，' + Math.floor(minutes / 1440) + '天' +
      Math.floor(minutes / 60) % 24 + '小时' + minutes % 60 + '分' + remainder + '秒后自动结单';
    return { label, dueAt, due:false };
  }
  return { label: `剩余 ${minutes} 分 ${remainder} 秒自动确认`, dueAt, due: false };
}
