import { computed, ref } from 'vue';
import { call, message } from './useAdminAuth';
import type { AdminPage, NotifyFn } from './types';

interface ListRow {
  id: string;
  status?: number;
}

/**
 * 管理端列表通用逻辑：分页 / 搜索 / 状态筛选 / 勾选批量 / 单条操作。
 * 批量操作通过循环调用现有单条接口实现，逐条累计成败后统一刷新。
 */
export function useAdminList<T extends ListRow>(path: string, label: string, notify: NotifyFn) {
  const rows = ref<T[]>([]);
  const total = ref(0);
  const page = ref(1);
  const size = ref(20);
  const keyword = ref('');
  const status = ref<number | null>(null);
  const loading = ref(false);
  const failed = ref(false);
  const busyId = ref('');
  const selected = ref<Set<string>>(new Set());

  const pages = computed(() => Math.max(1, Math.ceil(total.value / size.value)));
  const selectedCount = computed(() => selected.value.size);

  function hasFilters() {
    return !!keyword.value.trim() || status.value !== null;
  }

  async function fetch() {
    loading.value = true;
    failed.value = false;
    try {
      const query = new URLSearchParams({ page: String(page.value), size: String(size.value) });
      const word = keyword.value.trim();
      if (word) query.set('keyword', word);
      if (status.value !== null) query.set('status', String(status.value));
      const data = (await call(`/blog/v1/admin/${path}?${query.toString()}`)) as AdminPage<T>;
      rows.value = data.items;
      total.value = data.total;
      selected.value = new Set();
    } catch (e) {
      failed.value = true;
      notify('err', message(e, '加载失败'));
    } finally {
      loading.value = false;
    }
  }

  function goPage(next: number) {
    const target = Math.min(Math.max(1, next), pages.value);
    if (target === page.value) return;
    page.value = target;
    fetch();
  }

  function setSize(next: number) {
    if (next === size.value) return;
    size.value = next;
    page.value = 1;
    fetch();
  }

  function search() {
    page.value = 1;
    fetch();
  }

  function setStatus(next: number | null) {
    status.value = next;
    page.value = 1;
    fetch();
  }

  async function toggleStatus(row: T) {
    const next = row.status === 1 ? 0 : 1;
    busyId.value = row.id;
    try {
      await call(`/blog/v1/admin/${path}/${row.id}/status`, {
        method: 'POST',
        body: JSON.stringify({ status: next })
      });
      row.status = next;
      notify('ok', next === 1 ? '已恢复展示' : '已隐藏，前台不再显示');
    } catch (e) {
      notify('err', message(e, '操作失败'));
    } finally {
      busyId.value = '';
    }
  }

  async function remove(row: T) {
    busyId.value = row.id;
    try {
      await call(`/blog/v1/admin/${path}/${row.id}`, { method: 'DELETE' });
      rows.value = rows.value.filter((item) => item.id !== row.id);
      total.value = Math.max(0, total.value - 1);
      notify('ok', `已删除 1 条${label}`);
      if (!rows.value.length && page.value > 1) {
        page.value -= 1;
        await fetch();
      }
    } catch (e) {
      notify('err', message(e, '删除失败'));
    } finally {
      busyId.value = '';
    }
  }

  function toggleSelect(id: string) {
    const set = new Set(selected.value);
    if (set.has(id)) {
      set.delete(id);
    } else {
      set.add(id);
    }
    selected.value = set;
  }

  function selectAll(checked: boolean) {
    selected.value = checked ? new Set(rows.value.map((row) => row.id)) : new Set();
  }

  async function runEach(action: (id: string) => Promise<unknown>) {
    const ids = [...selected.value];
    let ok = 0;
    let fail = 0;
    for (const id of ids) {
      try {
        await action(id);
        ok++;
      } catch {
        fail++;
      }
    }
    selected.value = new Set();
    await fetch();
    return { ok, fail };
  }

  async function batchStatus(next: 0 | 1) {
    if (!selected.value.size) return;
    const verb = next === 0 ? '隐藏' : '恢复';
    const { ok, fail } = await runEach((id) =>
      call(`/blog/v1/admin/${path}/${id}/status`, {
        method: 'POST',
        body: JSON.stringify({ status: next })
      }));
    notify(fail ? 'err' : 'ok', `已${verb} ${ok} 条${label}${fail ? `，${fail} 条失败` : ''}`);
  }

  async function batchDelete() {
    if (!selected.value.size) return;
    const { ok, fail } = await runEach((id) => call(`/blog/v1/admin/${path}/${id}`, { method: 'DELETE' }));
    notify(fail ? 'err' : 'ok', `已删除 ${ok} 条${label}${fail ? `，${fail} 条失败` : ''}`);
  }

  return {
    rows,
    total,
    page,
    size,
    keyword,
    status,
    loading,
    failed,
    busyId,
    selected,
    pages,
    selectedCount,
    hasFilters,
    fetch,
    goPage,
    setSize,
    search,
    setStatus,
    toggleStatus,
    remove,
    toggleSelect,
    selectAll,
    batchStatus,
    batchDelete
  };
}
