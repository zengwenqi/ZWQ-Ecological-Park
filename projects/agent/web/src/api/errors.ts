const ERROR_MESSAGES: Record<number, string> = {
  10001: '账号或密码不正确',
  10002: '登录已过期，请重新登录',
  10003: '账号已锁定，请稍后再试',
  10004: '无权限访问该资源',
  10005: '账号已被禁用',
  10006: '登录凭证已失效，请重新登录',
  80001: '今日配额已用尽',
  80002: '并发回答数超出限制，请稍后再试',
  80003: '请求过于频繁，请稍后再试',
  90001: '智能服务暂不可用，请稍后重试',
  40001: '工具调用超时，请稍后重试',
  40002: '当前账号未被授权使用该工具',
  40003: '工具地址不安全，已被拒绝',
  40004: '工具参数校验失败',
  40005: 'MCP 服务暂不可用',
  40006: '工具不存在或已下线',
  40007: '工具调用次数已达上限',
  40008: '工具执行失败',
  40009: 'MCP 配置无效，请检查传输方式与必填字段',
  50003: '记忆不存在或无权访问',
  50004: '长期记忆未开启，请先在设置中开启',
  50005: '记忆条数已达上限，请先清理',
}

const RETRYABLE_CODES = new Set([10002, 10003, 40001, 40005, 80002, 80003, 90001])

const FALLBACK_MESSAGE = '请求失败，请稍后重试'

export const NETWORK_ERROR_MESSAGE = '网络异常，请检查网络连接后重试'
export const TIMEOUT_ERROR_MESSAGE = '请求超时，请稍后重试'

export interface ApiErrorOptions {
  code?: number
  status?: number
  traceId?: string
  retryable?: boolean
  retryAfterSeconds?: number
}

export class ApiError extends Error {
  code: number
  status?: number
  traceId?: string
  retryable: boolean
  /** 限流 80003 时服务端给出的建议等待秒数 */
  retryAfterSeconds?: number

  constructor(message: string, options: ApiErrorOptions = {}) {
    super(message)
    this.name = 'ApiError'
    this.code = options.code ?? -1
    this.status = options.status
    this.traceId = options.traceId
    this.retryable = options.retryable ?? isRetryable(this.code, options.status)
    this.retryAfterSeconds = options.retryAfterSeconds
  }
}

export function messageForCode(code: number): string | undefined {
  return ERROR_MESSAGES[code]
}

export function isRetryable(code: number, status?: number): boolean {
  if (RETRYABLE_CODES.has(code)) {
    return true
  }
  return status === 429 || status === 408 || (status !== undefined && status >= 500)
}

interface ErrorPayload {
  code?: number
  message?: string
  traceId?: string
  data?: unknown
}

/** 限流响应体的 data 形如 {retryAfterSeconds: 42}，缺失时回退到 Retry-After 头 */
function extractRetryAfter(data: unknown): number | undefined {
  if (data && typeof data === 'object' && 'retryAfterSeconds' in data) {
    const seconds = Number((data as { retryAfterSeconds?: unknown }).retryAfterSeconds)
    if (Number.isFinite(seconds) && seconds > 0) {
      return Math.ceil(seconds)
    }
  }
  return undefined
}

/** 把 HTTP 状态与响应体归一为 ApiError；优先使用响应体 code/message */
export function toApiError(
  payload: ErrorPayload | null,
  status: number,
  headerTraceId?: string | null,
  headerRetryAfter?: string | null,
): ApiError {
  const code = payload?.code ?? fallbackCodeByStatus(status)
  const retryAfterSeconds =
    extractRetryAfter(payload?.data) ?? parseRetryAfterHeader(headerRetryAfter)
  let message =
    (code !== -1 ? messageForCode(code) : undefined) ?? payload?.message ?? FALLBACK_MESSAGE
  // T-15：账号锁定由后端给出剩余分钟数，优先展示服务端文案
  if (code === 10003 && payload?.message) {
    message = payload.message
  }
  if (code === 80003 && retryAfterSeconds) {
    message = `请求过于频繁，请 ${retryAfterSeconds} 秒后再试`
  }
  return new ApiError(message, {
    code,
    status,
    traceId: payload?.traceId ?? headerTraceId ?? undefined,
    retryAfterSeconds,
  })
}

function parseRetryAfterHeader(value?: string | null): number | undefined {
  if (!value) {
    return undefined
  }
  const seconds = Number(value)
  return Number.isFinite(seconds) && seconds > 0 ? Math.ceil(seconds) : undefined
}

function fallbackCodeByStatus(status: number): number {
  switch (status) {
    case 401:
      return 10002
    case 403:
      return 10004
    case 429:
      return 80003
    case 503:
      return 90001
    default:
      return -1
  }
}
