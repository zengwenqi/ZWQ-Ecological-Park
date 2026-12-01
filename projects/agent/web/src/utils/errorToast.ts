import { h } from 'vue'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { ApiError } from '@/api/errors'
import { copyText } from '@/utils/clipboard'

/**
 * 内联错误文案：附加服务端追踪号，便于用户反馈问题时直接提供。
 */
export function apiErrorMessage(error: unknown, fallback: string): string {
  if (error instanceof ApiError) {
    return error.traceId ? `${error.message}（追踪号：${error.traceId}）` : error.message
  }
  return fallback
}

/**
 * 统一错误 toast：服务端返回 traceId 时展示追踪号与复制按钮（T-19）。
 */
export function showApiError(error: unknown, fallback: string): void {
  if (!(error instanceof ApiError)) {
    ElMessage.error(fallback)
    return
  }
  const traceId = error.traceId
  if (!traceId) {
    ElMessage.error(error.message)
    return
  }
  ElMessage({
    type: 'error',
    duration: 6000,
    showClose: true,
    message: h('span', { class: 'api-error-toast' }, [
      h('span', { class: 'api-error-toast__text' }, error.message),
      h('span', { class: 'api-error-toast__trace' }, `追踪号：${traceId}`),
      h(
        'button',
        {
          type: 'button',
          class: 'api-error-toast__copy',
          onClick: () => {
            void copyTraceId(traceId)
          },
        },
        '复制',
      ),
    ]),
  })
}

async function copyTraceId(traceId: string): Promise<void> {
  const copied = await copyText(traceId)
  if (copied) {
    ElMessage.success('追踪号已复制')
  } else {
    ElMessage.warning('复制失败，请手动选择追踪号')
  }
}
