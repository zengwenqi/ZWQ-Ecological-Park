import { ref } from 'vue'
import { fetchUnreadCount } from '@/api/modules/notifications'

const unread = ref(0)
let timer: number | undefined

/** 顶栏铃铛与通知页共享的未读状态，60 秒轮询一次 */
export function useNotifications() {
  async function refreshUnread(): Promise<void> {
    try {
      const result = await fetchUnreadCount()
      unread.value = result.unread ?? 0
    } catch {
      // 未登录或网络异常时保持上一次计数，不打断页面
    }
  }

  function startPolling(): void {
    if (timer) {
      return
    }
    void refreshUnread()
    timer = window.setInterval(() => {
      void refreshUnread()
    }, 60_000)
  }

  function stopPolling(): void {
    if (timer) {
      window.clearInterval(timer)
      timer = undefined
    }
  }

  function setUnread(value: number): void {
    unread.value = Math.max(0, value)
  }

  return { unread, refreshUnread, startPolling, stopPolling, setUnread }
}
