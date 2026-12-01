/** 身份中心前端的最小请求层：同源 Cookie 会话，错误统一成中文文案 */

export class ApiError extends Error {
  status: number;

  constructor(message: string, status: number) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
  }
}

type Init = Omit<RequestInit, 'body'> & { body?: unknown };

export async function api<T>(path: string, init: Init = {}): Promise<T> {
  const { body, headers, ...rest } = init;
  const response = await fetch(path, {
    credentials: 'include',
    ...rest,
    headers: {
      Accept: 'application/json',
      ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}),
      ...(headers ?? {})
    },
    body: body === undefined ? undefined : JSON.stringify(body)
  });

  const text = await response.text();
  let data: unknown = null;
  if (text) {
    try {
      data = JSON.parse(text);
    } catch {
      data = null;
    }
  }

  if (!response.ok) {
    const payload = (data ?? {}) as { error_description?: string; error?: string };
    throw new ApiError(payload.error_description || payload.error || '请求失败，请稍后再试', response.status);
  }
  return data as T;
}

export function errorText(error: unknown, fallback = '出了点问题，请稍后再试'): string {
  if (error instanceof ApiError) return error.message;
  if (error instanceof Error && error.message) return error.message;
  return fallback;
}
