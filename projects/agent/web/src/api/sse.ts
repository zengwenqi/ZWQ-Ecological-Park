import { API_BASE_URL } from './http'
import { ApiError, NETWORK_ERROR_MESSAGE, toApiError } from './errors'
import { getAccessToken } from './token'
import { ulid } from '@/utils/id'
import type { SseMessage } from '@/types/sse'

export interface SseParser {
  feed(chunk: string): SseMessage[]
}

function parseFrame(frame: string): SseMessage | null {
  let event: string | undefined
  let id: string | undefined
  let retry: number | undefined
  const dataLines: string[] = []
  let hasData = false

  for (const line of frame.split(/\r?\n/)) {
    if (!line || line.startsWith(':')) {
      continue
    }
    const colon = line.indexOf(':')
    const field = colon === -1 ? line : line.slice(0, colon)
    let value = colon === -1 ? '' : line.slice(colon + 1)
    if (value.startsWith(' ')) {
      value = value.slice(1)
    }

    switch (field) {
      case 'event':
        event = value
        break
      case 'data':
        dataLines.push(value)
        hasData = true
        break
      case 'id':
        id = value
        break
      case 'retry': {
        const parsed = Number.parseInt(value, 10)
        if (!Number.isNaN(parsed)) {
          retry = parsed
        }
        break
      }
      default:
        break
    }
  }

  if (!hasData && event === undefined) {
    return null
  }

  return {
    ...(id !== undefined ? { id } : {}),
    event: event ?? 'message',
    data: dataLines.join('\n'),
    ...(retry !== undefined ? { retry } : {}),
  }
}

/**
 * 按空行切帧；兼容 \r\n；多行 data 用 \n 拼接；`:` 开头的注释帧（心跳）忽略。
 */
export function createSseParser(): SseParser {
  let buffer = ''

  return {
    feed(chunk: string): SseMessage[] {
      buffer += chunk
      const frames = buffer.split(/\r?\n\r?\n/)
      buffer = frames.pop() ?? ''

      const messages: SseMessage[] = []
      for (const frame of frames) {
        const message = parseFrame(frame)
        if (message) {
          messages.push(message)
        }
      }
      return messages
    },
  }
}

export interface StreamPostOptions {
  url: string
  body?: unknown
  headers?: Record<string, string>
  signal?: AbortSignal
  onEvent: (message: SseMessage) => void
  onOpen?: (traceId?: string) => void
  /** 收到任意字节（含心跳注释帧）时回调，用于刷新连接存活计时 */
  onActivity?: () => void
}

/**
 * POST + fetch ReadableStream 的 SSE 客户端。
 * 请求头固定 Accept、Content-Type、X-Event-Version，写操作注入 X-Request-Id。
 */
export async function streamPost(options: StreamPostOptions): Promise<void> {
  const headers: Record<string, string> = {
    Accept: 'text/event-stream',
    'Content-Type': 'application/json',
    'X-Event-Version': 'v1',
    ...options.headers,
  }
  if (!headers['X-Request-Id']) {
    headers['X-Request-Id'] = ulid()
  }
  const accessToken = getAccessToken()
  if (accessToken) {
    headers.Authorization = `Bearer ${accessToken}`
  }

  let response: Response
  try {
    response = await fetch(`${API_BASE_URL}${options.url}`, {
      method: 'POST',
      headers,
      body: options.body === undefined ? undefined : JSON.stringify(options.body),
      signal: options.signal,
    })
  } catch (error) {
    if (options.signal?.aborted) {
      throw error
    }
    throw new ApiError(NETWORK_ERROR_MESSAGE, { retryable: true })
  }

  const headerTraceId = response.headers.get('X-Trace-Id') ?? undefined

  if (!response.ok) {
    const text = await response.text()
    let payload: { code?: number; message?: string; traceId?: string; data?: unknown } | null = null
    if (text) {
      try {
        payload = JSON.parse(text)
      } catch {
        payload = null
      }
    }
    throw toApiError(payload, response.status, headerTraceId, response.headers.get('Retry-After'))
  }

  if (!response.body) {
    throw new ApiError('连接中断，请稍后重试', { retryable: true })
  }

  options.onOpen?.(headerTraceId)

  const reader = response.body.getReader()
  const decoder = new TextDecoder()
  const parser = createSseParser()

  try {
    for (;;) {
      const { done, value } = await reader.read()
      if (done) {
        break
      }
      const text = decoder.decode(value, { stream: true })
      options.onActivity?.()
      for (const message of parser.feed(text)) {
        options.onEvent(message)
      }
    }
    const tail = decoder.decode()
    if (tail) {
      for (const message of parser.feed(tail)) {
        options.onEvent(message)
      }
    }
    // 流末尾可能缺少空行，补一帧边界把残留事件吐出
    for (const message of parser.feed('\n\n')) {
      options.onEvent(message)
    }
  } catch (error) {
    if (options.signal?.aborted) {
      throw error
    }
    throw new ApiError('连接中断，请稍后重试', { retryable: true })
  } finally {
    reader.releaseLock()
  }
}
