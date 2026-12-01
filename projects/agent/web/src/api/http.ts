import type { ApiResponse } from '@/types/api'
import { ulid } from '@/utils/id'
import {
  ApiError,
  NETWORK_ERROR_MESSAGE,
  TIMEOUT_ERROR_MESSAGE,
  messageForCode,
  toApiError,
} from './errors'
import { clearSession, getAccessToken, getRefreshToken, setSession } from './token'
import { refresh as refreshTokens } from './modules/auth'

export const API_BASE_URL = '/api/v1'

const DEFAULT_TIMEOUT = 15_000
const UPLOAD_TIMEOUT = 120_000

type HttpMethod = 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE'

export type QueryParams = Record<string, string | number | boolean | null | undefined>

export interface RequestOptions {
  query?: QueryParams
  body?: unknown
  headers?: Record<string, string>
  /** true 自动生成 ULID，也可直接传入字符串；缺省时写操作自动生成 */
  requestId?: string | boolean
  traceId?: string
  signal?: AbortSignal
  timeoutMs?: number
  /** 登录、刷新等接口自身不触发刷新重放，避免递归 */
  skipAuthRefresh?: boolean
  /** 是否注入 Authorization，登录/注册/刷新等公开接口可置 false */
  withAuth?: boolean
}

let refreshPromise: Promise<string> | null = null

function refreshAccessToken(): Promise<string> {
  if (!refreshPromise) {
    const task = (async () => {
      const refreshToken = getRefreshToken()
      if (!refreshToken) {
        throw new ApiError('登录已过期，请重新登录', { code: 10006 })
      }
      try {
        const result = await refreshTokens(refreshToken)
        setSession(result)
        return result.accessToken
      } catch (error) {
        clearSession()
        // 区分被顶替与自然过期，登录页据此展示不同提示
        const kicked = error instanceof ApiError && error.code === 10023
        window.dispatchEvent(new CustomEvent('agenthub:auth-expired', {
          detail: { reason: kicked ? 'kicked' : 'expired' },
        }))
        throw error
      }
    })()
    refreshPromise = task.finally(() => {
      refreshPromise = null
    })
  }
  return refreshPromise
}

function buildUrl(url: string, params?: QueryParams): string {
  const base = `${API_BASE_URL}${url}`
  if (!params) {
    return base
  }
  const search = new URLSearchParams()
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined && value !== null) {
      search.append(key, String(value))
    }
  }
  const query = search.toString()
  if (!query) {
    return base
  }
  return `${base}${base.includes('?') ? '&' : '?'}${query}`
}

function parseJson<T>(text: string): ApiResponse<T> | null {
  if (!text) {
    return null
  }
  try {
    return JSON.parse(text) as ApiResponse<T>
  } catch {
    return null
  }
}

function buildHeaders(
  options: RequestOptions,
  hasBody: boolean,
): Record<string, string> {
  const headers: Record<string, string> = {
    Accept: 'application/json',
    ...options.headers,
  }
  if (hasBody && !headers['Content-Type']) {
    headers['Content-Type'] = 'application/json'
  }
  if (options.withAuth !== false) {
    const accessToken = getAccessToken()
    if (accessToken) {
      headers.Authorization = `Bearer ${accessToken}`
    }
  }
  const requestId = options.requestId
  if (requestId) {
    headers['X-Request-Id'] = typeof requestId === 'string' ? requestId : ulid()
  }
  if (options.traceId) {
    headers['X-Trace-Id'] = options.traceId
  }
  return headers
}

async function execute<T>(
  method: HttpMethod,
  url: string,
  options: RequestOptions,
  retried: boolean,
): Promise<T> {
  const controller = new AbortController()
  let timedOut = false
  const timeoutMs = options.timeoutMs ?? DEFAULT_TIMEOUT
  const timer = window.setTimeout(() => {
    timedOut = true
    controller.abort()
  }, timeoutMs)

  const externalSignal = options.signal
  const abortByCaller = () => controller.abort()
  if (externalSignal) {
    if (externalSignal.aborted) {
      controller.abort()
    } else {
      externalSignal.addEventListener('abort', abortByCaller, { once: true })
    }
  }

  const hasBody = options.body !== undefined
  // 写操作自动生成幂等键；重放时复用同一个 X-Request-Id
  const requestOptions: RequestOptions = { ...options }
  if (requestOptions.requestId === true) {
    requestOptions.requestId = ulid()
  } else if (requestOptions.requestId === undefined && method !== 'GET') {
    requestOptions.requestId = ulid()
  }
  const headers = buildHeaders(requestOptions, hasBody)

  try {
    let response: Response
    try {
      response = await fetch(buildUrl(url, options.query), {
        method,
        headers,
        body: hasBody ? JSON.stringify(options.body) : undefined,
        signal: controller.signal,
      })
    } catch (error) {
      if (timedOut) {
        throw new ApiError(TIMEOUT_ERROR_MESSAGE, { retryable: true })
      }
      if (externalSignal?.aborted) {
        throw error
      }
      throw new ApiError(NETWORK_ERROR_MESSAGE, { retryable: true })
    }

    const text = await response.text()
    const payload = parseJson<T>(text)
    const headerTraceId = response.headers.get('X-Trace-Id')
    const unauthorized = response.status === 401 || payload?.code === 10002

    if (unauthorized && !retried && !options.skipAuthRefresh) {
      await refreshAccessToken()
      return execute<T>(method, url, requestOptions, true)
    }

    if (!response.ok) {
      throw toApiError(payload, response.status, headerTraceId, response.headers.get('Retry-After'))
    }

    if (payload && payload.code !== 0) {
      throw toApiError(payload, response.status, headerTraceId, response.headers.get('Retry-After'))
    }

    return payload?.data as T
  } finally {
    window.clearTimeout(timer)
    externalSignal?.removeEventListener('abort', abortByCaller)
  }
}

export function get<T>(url: string, params?: QueryParams): Promise<T> {
  return execute<T>('GET', url, { query: params }, false)
}

export function post<T>(url: string, body?: unknown, options: RequestOptions = {}): Promise<T> {
  return execute<T>('POST', url, { ...options, body }, false)
}

export function patch<T>(url: string, body?: unknown, options: RequestOptions = {}): Promise<T> {
  return execute<T>('PATCH', url, { ...options, body }, false)
}

export function put<T>(url: string, body?: unknown, options: RequestOptions = {}): Promise<T> {
  return execute<T>('PUT', url, { ...options, body }, false)
}

export function del<T>(url: string, options: RequestOptions = {}): Promise<T> {
  return execute<T>('DELETE', url, options, false)
}

/**
 * 上传使用 XHR 以获得进度回调；遇到 401 时刷新令牌并重试一次。
 */
export function upload<T>(
  url: string,
  formData: FormData,
  onProgress?: (percent: number) => void,
): Promise<T> {
  return sendUpload<T>(url, formData, onProgress, false)
}

function sendUpload<T>(
  url: string,
  formData: FormData,
  onProgress: ((percent: number) => void) | undefined,
  retried: boolean,
): Promise<T> {
  return new Promise<T>((resolve, reject) => {
    const xhr = new XMLHttpRequest()
    xhr.open('POST', buildUrl(url))
    xhr.timeout = UPLOAD_TIMEOUT
    xhr.responseType = 'text'

    const accessToken = getAccessToken()
    if (accessToken) {
      xhr.setRequestHeader('Authorization', `Bearer ${accessToken}`)
    }
    xhr.setRequestHeader('Accept', 'application/json')
    xhr.setRequestHeader('X-Request-Id', ulid())

    xhr.upload.onprogress = (event) => {
      if (event.lengthComputable && onProgress) {
        onProgress(Math.round((event.loaded / event.total) * 100))
      }
    }

    xhr.onload = () => {
      const payload = parseJson<T>(xhr.responseText ?? '')
      const headerTraceId = xhr.getResponseHeader('X-Trace-Id')

      if (xhr.status === 401 && !retried) {
        refreshAccessToken()
          .then(() => sendUpload<T>(url, formData, onProgress, true))
          .then(resolve, reject)
        return
      }

      if (xhr.status < 200 || xhr.status >= 300) {
        reject(toApiError(payload, xhr.status, headerTraceId, xhr.getResponseHeader('Retry-After')))
        return
      }

      if (payload && payload.code !== 0) {
        reject(
          new ApiError(messageForCode(payload.code) ?? payload.message, {
            code: payload.code,
            status: xhr.status,
            traceId: payload.traceId ?? headerTraceId ?? undefined,
          }),
        )
        return
      }

      resolve(payload?.data as T)
    }

    xhr.onerror = () => {
      reject(new ApiError(NETWORK_ERROR_MESSAGE, { retryable: true }))
    }
    xhr.ontimeout = () => {
      reject(new ApiError(TIMEOUT_ERROR_MESSAGE, { retryable: true }))
    }

    xhr.send(formData)
  })
}
