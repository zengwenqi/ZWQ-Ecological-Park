import { ref } from 'vue'
import { defineStore } from 'pinia'
import { fetchQuota, type QuotaSnapshot } from '@/api/modules/usage'

/**
 * 当日 token 额度快照：对话页负责发送后刷新，顶栏负责展示，二者共享同一份数据。
 */
export const useQuotaStore = defineStore('quota', () => {
  const snapshot = ref<QuotaSnapshot | null>(null)

  async function refresh(): Promise<void> {
    try {
      snapshot.value = await fetchQuota()
    } catch {
      // 额度查询失败不阻塞对话，保持上一次快照
    }
  }

  function reset(): void {
    snapshot.value = null
  }

  return { snapshot, refresh, reset }
})
