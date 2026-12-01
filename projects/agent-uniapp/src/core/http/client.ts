/**
 * 统一 HTTP 工厂：每个模块用 createClient 拿到独立实例，不共享状态。
 *
 * - `unwrap: 'result'`：响应体是 `{ code, message, data }`，code === 0 时取出 data（blog）；
 * - `unwrap: 'none'`：响应体即业务对象（sso），错误体为 `{ error, error_description }`。
 */

export class ApiError extends Error {
  code: number
  status: number
  constructor(message: string, code = -1, status = 0) {
    super(message)
    this.name = 'ApiError'
    this.code = code
    this.status = status
  }
}

export type HttpMethod = 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE'

export interface RequestOptions {
  /** 查询参数，值为 undefined / null / '' 时忽略 */
  query?: Record<string, string | number | boolean | undefined | null>
  /** 查询参数以数组形式重复拼接（如 tags=a&tags=b） */
  arrayQuery?: Record<string, string[] | undefined>
  header?: Record<string, string>
  timeout?: number
}

export interface ClientOptions {
  baseURL: string
  unwrap: 'result' | 'none'
  timeout?: number
  /** H5 预览需要带 Cookie；App 端靠手动持久化，忽略该开关 */
  withCredentials?: boolean
  /** 发请求前注入动态请求头（如 Authorization） */
  headers?: () => Record<string, string>
  /** 请求前读取需要手动回带的 Cookie 串 */
  cookie?: () => string
  /** 收到响应后交给模块处理（如持久化 set-cookie） */
  onHeaders?: (header: Record<string, string>, cookies?: string[]) => void
  /** 业务/网络错误回调（模块内做 401 刷新等） */
  onError?: (error: ApiError) => void
}

export interface HttpClient {
  get<T>(path: string, options?: RequestOptions): Promise<T>
  post<T>(path: string, data?: unknown, options?: RequestOptions): Promise<T>
  put<T>(path: string, data?: unknown, options?: RequestOptions): Promise<T>
  patch<T>(path: string, data?: unknown, options?: RequestOptions): Promise<T>
  delete<T>(path: string, data?: unknown, options?: RequestOptions): Promise<T>
}

function buildQuery(options?: RequestOptions) {
  if (!options) return ''
  const parts: string[] = []
  Object.entries(options.query || {}).forEach(([key, value]) => {
    if (value === undefined || value === null || value === '') return
    parts.push(`${encodeURIComponent(key)}=${encodeURIComponent(String(value))}`)
  })
  Object.entries(options.arrayQuery || {}).forEach(([key, values]) => {
    ;(values || []).forEach((value) => {
      parts.push(`${encodeURIComponent(key)}=${encodeURIComponent(value)}`)
    })
  })
  return parts.length ? `${parts.join('&')}` : ''
}

function isAppPlatform() {
  return typeof uni !== 'undefined' && uni.getSystemInfoSync().uniPlatform === 'app'
}

interface Envelope {
  code?: number
  message?: string
  data?: unknown
  error?: string
  error_description?: string
}

function resolveMessage(body: Envelope | undefined, status: number) {
  return (
    body?.message ||
    body?.error_description ||
    (status ? `请求失败（${status}）` : '请求失败，请稍后重试')
  )
}

export function createClient(options: ClientOptions): HttpClient {
  const timeout = options.timeout ?? 20000

  function request<T>(method: HttpMethod, path: string, data?: unknown, extra?: RequestOptions) {
    const query = buildQuery(extra)
    const url = `${options.baseURL}${path}${query ? `${path.includes('?') ? '&' : '?'}${query}` : ''}`

    const header: Record<string, string> = {
      Accept: 'application/json',
      ...(data === undefined ? {} : { 'Content-Type': 'application/json' }),
      ...options.headers?.(),
      ...extra?.header,
    }

    if (isAppPlatform() && options.cookie) {
      const cookie = options.cookie()
      if (cookie) header.Cookie = cookie
    }

    return new Promise<T>((resolve, reject) => {
      uni.request({
        url,
        method,
        data: data as string | Record<string, unknown> | ArrayBuffer | undefined,
        header,
        timeout: extra?.timeout ?? timeout,
        withCredentials: !!options.withCredentials,
        success: (res) => {
          const responseHeader = (res.header || {}) as Record<string, string>
          const cookies = (res as unknown as { cookies?: string[] }).cookies
          options.onHeaders?.(responseHeader, cookies)

          const status = res.statusCode
          const body = res.data as Envelope | undefined

          if (status >= 200 && status < 300) {
            if (options.unwrap === 'none') {
              resolve(body as T)
              return
            }
            if (body && typeof body === 'object' && typeof body.code === 'number') {
              if (body.code === 0) {
                resolve(body.data as T)
              } else {
                const error = new ApiError(resolveMessage(body, status), body.code, status)
                options.onError?.(error)
                reject(error)
              }
              return
            }
            resolve(body as T)
            return
          }

          const error = new ApiError(
            resolveMessage(body, status),
            typeof body?.code === 'number' ? body.code : -status,
            status,
          )
          options.onError?.(error)
          reject(error)
        },
        fail: () => {
          const error = new ApiError('网络异常，请检查网络后重试', -1, 0)
          options.onError?.(error)
          reject(error)
        },
      })
    })
  }

  return {
    get: (path, extra) => request('GET', path, undefined, extra),
    post: (path, data, extra) => request('POST', path, data, extra),
    put: (path, data, extra) => request('PUT', path, data, extra),
    patch: (path, data, extra) => request('PATCH', path, data, extra),
    delete: (path, data, extra) => request('DELETE', path, data, extra),
  }
}

export function errorText(error: unknown) {
  if (error instanceof ApiError) return error.message
  if (error instanceof Error && error.message) return error.message
  return '操作失败，请稍后重试'
}
