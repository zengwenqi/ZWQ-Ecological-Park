import { ApiError } from '@/core/http/client'

export interface SseFrame {
  event: string
  data: string
}

/** 按空行切帧、忽略心跳注释的最小 SSE 解析器 */
export function createSseParser() {
  let buffer = ''
  return {
    feed(chunk: string): SseFrame[] {
      buffer += chunk
      const frames = buffer.split(/\r?\n\r?\n/)
      buffer = frames.pop() ?? ''
      const result: SseFrame[] = []
      frames.forEach((raw) => {
        let event = 'message'
        const dataLines: string[] = []
        raw.split(/\r?\n/).forEach((line) => {
          if (!line || line.startsWith(':')) return
          const at = line.indexOf(':')
          const field = at === -1 ? line : line.slice(0, at)
          let value = at === -1 ? '' : line.slice(at + 1)
          if (value.startsWith(' ')) value = value.slice(1)
          if (field === 'event') event = value
          if (field === 'data') dataLines.push(value)
        })
        if (dataLines.length) result.push({ event, data: dataLines.join('\n') })
      })
      return result
    },
  }
}

export interface StreamOptions {
  url: string
  token: string
  body: unknown
  requestId: string
  signal?: AbortSignal
  onFrame: (frame: SseFrame) => void
}

interface PlusXhr {
  open(method: string, url: string, async: boolean): void
  setRequestHeader(name: string, value: string): void
  send(body?: string): void
  abort(): void
  status: number
  responseText: string
  onprogress: ((event: unknown) => void) | null
  onload: ((event: unknown) => void) | null
  onerror: ((event: unknown) => void) | null
  onabort: ((event: unknown) => void) | null
}

declare const plus: { net: { XMLHttpRequest: new () => PlusXhr } } | undefined

const SSE_HEADERS = {
  Accept: 'text/event-stream',
  'Content-Type': 'application/json',
  'X-Event-Version': 'v1',
}

function headersOf(options: StreamOptions) {
  return { ...SSE_HEADERS, 'X-Request-Id': options.requestId, Authorization: `Bearer ${options.token}` }
}

/**
 * 聊天流式请求：H5 走 fetch ReadableStream；App 端 fetch 不可用时
 * 走 plus.net.XMLHttpRequest 的 onprogress 增量读取。两者都失败时抛错由页面提示重试。
 */
export async function streamChat(options: StreamOptions) {
  if (typeof fetch === 'function' && typeof ReadableStream !== 'undefined') {
    return streamByFetch(options)
  }
  if (typeof plus !== 'undefined' && plus?.net?.XMLHttpRequest) {
    return streamByXhr(options)
  }
  throw new ApiError('当前环境不支持流式输出，请升级 App 后重试', -1, 0)
}

async function streamByFetch(options: StreamOptions) {
  let response: Response
  try {
    response = await fetch(options.url, {
      method: 'POST',
      headers: headersOf(options),
      body: JSON.stringify(options.body),
      signal: options.signal,
    })
  } catch (error) {
    if (options.signal?.aborted) throw error
    throw new ApiError('连接失败，请检查网络后重试', -1, 0)
  }

  if (!response.ok) {
    const text = await response.text().catch(() => '')
    let message = `请求失败（${response.status}）`
    let code = -response.status
    try {
      const body = JSON.parse(text) as { code?: number; message?: string }
      if (body?.message) message = body.message
      if (typeof body?.code === 'number') code = body.code
    } catch {
      /* 非 JSON 错误体，用默认文案 */
    }
    throw new ApiError(message, code, response.status)
  }

  if (!response.body) throw new ApiError('连接中断，请稍后重试', -1, 0)

  const reader = response.body.getReader()
  const decoder = new TextDecoder()
  const parser = createSseParser()
  try {
    for (;;) {
      const { done, value } = await reader.read()
      if (done) break
      parser.feed(decoder.decode(value, { stream: true })).forEach(options.onFrame)
    }
    parser.feed('\n\n').forEach(options.onFrame)
  } catch (error) {
    if (options.signal?.aborted) throw error
    throw new ApiError('连接中断，请稍后重试', -1, 0)
  } finally {
    reader.releaseLock()
  }
}

function streamByXhr(options: StreamOptions) {
  return new Promise<void>((resolve, reject) => {
    const xhr = new plus!.net.XMLHttpRequest()
    const parser = createSseParser()
    let cursor = 0
    let settled = false

    const abort = () => {
      if (!settled) {
        settled = true
        try {
          xhr.abort()
        } catch {
          /* ignore */
        }
        reject(new ApiError('已停止生成', -1, 0))
      }
    }

    if (options.signal?.aborted) {
      reject(new ApiError('已停止生成', -1, 0))
      return
    }
    options.signal?.addEventListener?.('abort', abort, { once: true })

    const readChunk = () => {
      const text = xhr.responseText || ''
      if (text.length <= cursor) return
      const chunk = text.slice(cursor)
      cursor = text.length
      parser.feed(chunk).forEach(options.onFrame)
    }

    xhr.open('POST', options.url, true)
    Object.entries(headersOf(options)).forEach(([name, value]) => xhr.setRequestHeader(name, value))

    xhr.onprogress = () => {
      if (xhr.status === 200) readChunk()
    }
    xhr.onload = () => {
      if (settled) return
      settled = true
      if (xhr.status >= 200 && xhr.status < 300) {
        readChunk()
        parser.feed('\n\n').forEach(options.onFrame)
        resolve()
      } else {
        reject(new ApiError(`请求失败（${xhr.status}）`, -xhr.status, xhr.status))
      }
    }
    xhr.onerror = () => {
      if (settled) return
      settled = true
      reject(new ApiError('连接中断，请稍后重试', -1, 0))
    }
    xhr.onabort = () => {
      if (settled) return
      settled = true
      reject(new ApiError('已停止生成', -1, 0))
    }

    try {
      xhr.send(JSON.stringify(options.body))
    } catch {
      settled = true
      reject(new ApiError('请求发送失败，请稍后重试', -1, 0))
    }
  })
}
