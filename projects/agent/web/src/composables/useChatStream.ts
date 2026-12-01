import { ref } from 'vue'
import { streamPost } from '@/api/sse'
import { ApiError } from '@/api/errors'
import type { Citation, MemoryBrief, MessageUsage } from '@/types/domain'
import type {
  SseCitationData,
  SseDoneData,
  SseErrorData,
  SseMemoryData,
  SseMessage,
  SseRouteData,
  SseStartData,
  SseTokenData,
  SseToolCallData,
  SseToolResultData,
  SseUsageData,
  SseWorkflowNodeData,
  SseWorkspaceChangeData,
} from '@/types/sse'

export interface ChatStreamHandlers {
  onStart?: (data: SseStartData) => void
  onRoute?: (data: SseRouteData) => void
  /** 本轮注入的长期记忆，最多 5 条 */
  onMemory?: (items: MemoryBrief[]) => void
  onToken?: (delta: string, reasoning: boolean) => void
  onCitation?: (citation: Citation) => void
  onToolCall?: (data: SseToolCallData) => void
  onToolResult?: (data: SseToolResultData) => void
  /** 智能体写/删文件已执行，携带净变更摘要，用于刷新右侧看板 */
  onWorkspaceChange?: (data: SseWorkspaceChangeData) => void
  /** 对话内执行工作流时的节点状态流转 */
  onWorkflowNode?: (data: SseWorkflowNodeData) => void
  onUsage?: (usage: MessageUsage) => void
  onDone?: (data: SseDoneData) => void
  onError?: (message: string, code?: number, retryable?: boolean) => void
  /** 长时间无任何帧时的提示，不中断流 */
  onStall?: () => void
}

const IDLE_WARN = 30_000
/** 连接存活兜底：服务端每 15s 发一次心跳，超过该时长没有心跳才判定断连 */
const IDLE_TIMEOUT = 45_000

/**
 * 单个对话流的生命周期封装：负责 SSE 帧解析分发、结束态收尾、连接保活与中断。
 * 单轮任务不设总时长上限，只受 token 配额约束，长任务必须允许跑完。
 */
export function useChatStream() {
  const streaming = ref(false)
  let controller: AbortController | null = null

  function dispatch(message: SseMessage, handlers: ChatStreamHandlers): void {
    let payload: unknown
    try {
      payload = message.data ? JSON.parse(message.data) : null
    } catch {
      return
    }

    switch (message.event) {
      case 'start':
        handlers.onStart?.(payload as SseStartData)
        break
      case 'route':
        handlers.onRoute?.(payload as SseRouteData)
        break
      case 'memory': {
        const data = payload as SseMemoryData
        const items = Array.isArray(data?.items)
          ? data.items
              .filter((item) => item && typeof item.id === 'string')
              .map((item) => ({
                id: item.id,
                type: item.type ?? '',
                key: item.key ?? '',
                value: item.value ?? '',
              }))
          : []
        if (items.length > 0) {
          handlers.onMemory?.(items)
        }
        break
      }
      case 'token': {
        const data = payload as SseTokenData
        if (data?.delta) {
          handlers.onToken?.(data.delta, Boolean(data.reasoning))
        }
        break
      }
      case 'citation': {
        const data = payload as SseCitationData
        handlers.onCitation?.({
          index: data.index,
          docId: data.docId,
          chunkId: data.chunkId,
          parentId: data.parentId,
          title: data.title,
          page: data.page ?? null,
          score: data.score,
          snippet: data.snippet,
          headingPath: data.headingPath ?? null,
        })
        break
      }
      case 'tool_call': {
        handlers.onToolCall?.(payload as SseToolCallData)
        break
      }
      case 'tool_result': {
        handlers.onToolResult?.(payload as SseToolResultData)
        break
      }
      case 'workspace_change': {
        const data = payload as SseWorkspaceChangeData
        if (data?.changeId) {
          handlers.onWorkspaceChange?.(data)
        }
        break
      }
      case 'workflow_node': {
        const data = payload as SseWorkflowNodeData
        if (data?.nodeId) {
          handlers.onWorkflowNode?.(data)
        }
        break
      }
      case 'usage': {
        const data = payload as SseUsageData
        handlers.onUsage?.({ inputTokens: data.inputTokens, outputTokens: data.outputTokens })
        break
      }
      case 'error': {
        const data = payload as SseErrorData
        handlers.onError?.(data.message, data.code, data.retryable)
        break
      }
      case 'done':
        handlers.onDone?.(payload as SseDoneData)
        break
      default:
        break
    }
  }

  async function start(
    url: string,
    body: unknown,
    handlers: ChatStreamHandlers,
  ): Promise<void> {
    if (streaming.value) {
      return
    }
    streaming.value = true
    controller = new AbortController()
    const current = controller

    let warnTimer: number | undefined
    let idleTimer: number | undefined
    let closed = false

    const clearTimers = (): void => {
      window.clearTimeout(warnTimer)
      window.clearTimeout(idleTimer)
    }

    const fail = (message: string): void => {
      if (closed) {
        return
      }
      closed = true
      clearTimers()
      handlers.onError?.(message, undefined, true)
      current.abort()
    }

    /** 收到任意字节（含心跳注释帧）都说明连接存活，仅刷新断开计时 */
    const touchIdle = (): void => {
      window.clearTimeout(idleTimer)
      idleTimer = window.setTimeout(() => fail('连接中断，请重新生成'), IDLE_TIMEOUT)
    }

    /** 每收到一帧就重置停滞提示；30s 无内容仅提示，不中止任务 */
    const armIdle = (): void => {
      window.clearTimeout(warnTimer)
      warnTimer = window.setTimeout(() => {
        if (!closed) {
          handlers.onStall?.()
        }
      }, IDLE_WARN)
      touchIdle()
    }

    try {
      await streamPost({
        url,
        body,
        signal: current.signal,
        onOpen: () => {
          armIdle()
        },
        onActivity: () => {
          // 长任务（工具执行）期间只有心跳，不因此判定失败
          touchIdle()
        },
        onEvent: (message) => {
          armIdle()
          if (message.event === 'done') {
            closed = true
            clearTimers()
          }
          dispatch(message, handlers)
        },
      })
    } catch (error) {
      if (current.signal.aborted) {
        return
      }
      const apiError = error instanceof ApiError ? error : null
      handlers.onError?.(apiError?.message ?? '连接中断，请稍后重试', apiError?.code, true)
    } finally {
      clearTimers()
      if (controller === current) {
        controller = null
        streaming.value = false
      }
    }
  }

  /** 仅用于页面卸载等场景强制断开；主动停止走 stop 接口，让服务端落库并补发 done */
  function abort(): void {
    controller?.abort()
  }

  return { streaming, start, abort }
}
