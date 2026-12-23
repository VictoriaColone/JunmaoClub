import {computed, onUnmounted, ref, watch, type ComputedRef} from 'vue';
import {ApiError, type AdminOrderFilters, type AdminOrderPage, type Order} from '@stellar/core';
import {api, useStaff} from './store';

// This report must not replace the recent orders used by the dashboard, member drawer and refunds.
export function useOrderReport(filters: ComputedRef<AdminOrderFilters | null>, expired: () => void) {
  const staff = useStaff();
  const pageSize = 8;
  const currentPage = ref(1);
  const result = ref<AdminOrderPage>();
  const pending = ref(false);
  const error = ref('');
  const counts = computed(() => result.value?.counts ?? {});
  const total = computed(() => result.value?.totalCount ?? 0);
  const items = computed(() => result.value?.page === currentPage.value ? result.value.items : []);
  let revision = 0;
  let typing: ReturnType<typeof setTimeout> | undefined;

  function invalidate() {
    clearTimeout(typing);
    revision++;
  }

  async function refresh() {
    invalidate();
    const owner = staff.session, scope = filters.value, page = currentPage.value;
    if (!scope || !owner) return;
    const request = revision;
    const current = () => request === revision && staff.session === owner && filters.value === scope && currentPage.value === page;
    pending.value = true;
    error.value = '';
    try {
      const next = await api.adminOrders(scope, page, pageSize);
      if (!current()) return;
      if (!next.items.length && page > 1) {
        currentPage.value = Math.max(1, Math.ceil(next.totalCount / pageSize));
        return;
      }
      result.value = next;
    } catch (e) {
      if (!current()) return;
      if (e instanceof ApiError && e.code === 401) expired();
      else error.value = e instanceof Error ? e.message : '订单加载失败';
    } finally {
      if (current()) pending.value = false;
    }
  }

  watch(filters, () => { currentPage.value = 1; });
  watch([filters, currentPage, () => staff.session], ([scope, , owner], [last, , previous]) => {
    invalidate();
    if (scope !== last || owner !== previous) result.value = undefined;
    error.value = '';
    pending.value = false;
    // App.load handles entry, login, manual refresh and polling.
    if (!scope || !last || !owner || owner !== previous) return;
    if (scope.query && scope.query !== last.query) {
      pending.value = true;
      typing = setTimeout(refresh, 300);
    } else void refresh();
  });
  onUnmounted(invalidate);

  async function exportRows() {
    const owner = staff.session, scope = filters.value;
    if (!scope || !owner) return [];
    const rows: Order[] = [];
    const expected = total.value;
    for (let page = 1; rows.length < expected; page++) {
      const next = await api.adminOrders(scope, page, 200);
      if (owner !== staff.session || scope !== filters.value) return [];
      if (next.totalCount !== expected || !next.items.length) throw new Error('订单已变化，请刷新后重新导出');
      rows.push(...next.items);
    }
    if (new Set(rows.map(row => row.id)).size !== expected) throw new Error('订单已变化，请刷新后重新导出');
    return rows;
  }

  return {currentPage, pageSize, counts, total, items, pending, error, refresh, exportRows};
}
