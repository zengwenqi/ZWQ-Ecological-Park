import { computed, reactive } from 'vue'

/**
 * 全局操作锁。
 *
 * <p>所有异步操作统一用 {@link useActionLoading} 的 run 包裹：同一 key 重复触发会被直接忽略，
 * 保证「加载期间不可重复操作」。key 约定为 {@code scope.action:rowId}，行级判断依赖结尾的
 * {@code :rowId}，因此行内任意操作进行中时，该行其余按钮可统一置灰。</p>
 *
 * <p>放在模块作用域而非组件内，页面切换、弹窗关闭都不会丢失进行中的状态。</p>
 */
const pending = reactive(new Set<string>())

/**
 * 加载态最短展示时长（毫秒）。
 * 多数接口 10~80ms 就返回，若立即收起动画会一闪而过、用户完全感知不到，
 * 因此操作完成后仍保留到满 300ms；慢接口不受影响。
 */
const MIN_VISIBLE_MS = 300

/** 任一操作进行中，用于顶部进度条与页面级降级提示 */
export const anyPending = computed(() => pending.size > 0)

/** 指定 key 是否进行中 */
export function isPending(key: string): boolean {
  return pending.has(key)
}

/** 该行是否有任意操作进行中，rowId 需与 run 时传入的一致 */
export function isRowPending(rowId: string): boolean {
  const suffix = `:${rowId}`
  for (const key of pending) {
    if (key.endsWith(suffix)) {
      return true
    }
  }
  return false
}

export function useActionLoading(scope: string) {
  function keyOf(action: string, rowId?: string): string {
    return rowId ? `${scope}.${action}:${rowId}` : `${scope}.${action}`
  }

  /**
   * 执行异步操作并挂载加载态。
   *
   * @param action 动作名，如 submit / remove / publish
   * @param fn     实际请求
   * @param rowId  表格行 ID；传了就进入行级加载，该行其余按钮应同步禁用
   * @returns 请求结果；重复触发时返回 undefined
   */
  async function run<T>(action: string, fn: () => Promise<T> | T, rowId?: string): Promise<T | undefined> {
    const key = keyOf(action, rowId)
    if (pending.has(key)) {
      return undefined
    }
    pending.add(key)
    const startedAt = Date.now()
    try {
      return await fn()
    } finally {
      // 短请求补足最短展示时长，保证动画可被感知；长请求立即收起
      const remaining = MIN_VISIBLE_MS - (Date.now() - startedAt)
      if (remaining > 0) {
        window.setTimeout(() => pending.delete(key), remaining)
      } else {
        pending.delete(key)
      }
    }
  }

  /** 按钮 loading 绑定：isLoading('remove', item.id) */
  function isLoading(action: string, rowId?: string): boolean {
    return pending.has(keyOf(action, rowId))
  }

  /** 弹窗/表单提交中：禁用整个表单交互 */
  const busy = computed(() => pending.size > 0)

  return { run, isLoading, isRowPending, busy }
}
