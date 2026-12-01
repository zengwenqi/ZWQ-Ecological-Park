interface Envelope<T> {
  code: number;
  message: string;
  data: T;
  traceId?: string;
  timestamp?: number;
}

export class ApiError extends Error {
  readonly code?: number;
  readonly status?: number;

  constructor(message: string, code?: number, status?: number) {
    super(message);
    this.name = 'ApiError';
    this.code = code;
    this.status = status;
  }
}

const BASE = '/portal/v1';

export function apiUrl(path: string): string {
  return `${BASE}${path}`;
}

function parseEnvelope<T>(status: number, text: string): T {
  let body: Envelope<T> | null = null;
  try {
    body = JSON.parse(text) as Envelope<T>;
  } catch {
    // 非 JSON 响应（例如静态 404 页）按状态码处理
  }
  if (status < 200 || status >= 300) {
    throw new ApiError(body?.message || `请求失败（${status}）`, body?.code, status);
  }
  if (!body || body.code !== 0) {
    throw new ApiError(body?.message || '响应格式异常', body?.code, status);
  }
  return body.data;
}

async function request<T>(path: string, init: RequestInit): Promise<T> {
  let response: Response;
  try {
    response = await fetch(apiUrl(path), init);
  } catch {
    throw new ApiError('网络连接失败，请稍后再试');
  }
  return parseEnvelope<T>(response.status, await response.text());
}

export async function apiGet<T>(path: string): Promise<T> {
  return request<T>(path, {
    headers: { Accept: 'application/json' },
    credentials: 'same-origin'
  });
}

export async function apiSend<T>(
  method: 'POST' | 'PUT' | 'PATCH' | 'DELETE',
  path: string,
  body?: unknown
): Promise<T> {
  const headers: Record<string, string> = { Accept: 'application/json' };
  const init: RequestInit = { method, headers, credentials: 'same-origin' };
  if (body !== undefined) {
    headers['Content-Type'] = 'application/json';
    init.body = JSON.stringify(body);
  }
  return request<T>(path, init);
}

export async function apiUpload<T>(
  path: string,
  file: File,
  options: { method?: 'POST' | 'PUT'; fields?: Record<string, string> } = {}
): Promise<T> {
  const form = new FormData();
  form.append('file', file);
  for (const [key, value] of Object.entries(options.fields ?? {})) {
    if (value !== undefined && value !== null && value !== '') {
      form.append(key, value);
    }
  }
  return request<T>(path, {
    method: options.method ?? 'POST',
    body: form,
    headers: { Accept: 'application/json' },
    credentials: 'same-origin'
  });
}

/** 带上传进度的表单提交：fetch 无法监听上传进度，这里改用 XHR */
export function apiUploadWithProgress<T>(
  path: string,
  form: FormData,
  options: {
    method?: 'POST' | 'PUT';
    onProgress?: (loaded: number, total: number) => void;
    signal?: AbortSignal;
  } = {}
): Promise<T> {
  return new Promise<T>((resolve, reject) => {
    if (options.signal?.aborted) {
      reject(new ApiError('上传已取消'));
      return;
    }
    const xhr = new XMLHttpRequest();
    const cleanup = (): void => {
      options.signal?.removeEventListener('abort', abort);
    };
    const abort = (): void => {
      xhr.abort();
    };
    xhr.open(options.method ?? 'POST', apiUrl(path), true);
    xhr.withCredentials = true;
    xhr.setRequestHeader('Accept', 'application/json');
    xhr.upload.onprogress = (event) => {
      if (event.lengthComputable) {
        options.onProgress?.(event.loaded, event.total);
      }
    };
    xhr.onload = () => {
      cleanup();
      try {
        resolve(parseEnvelope<T>(xhr.status, xhr.responseText));
      } catch (ex) {
        reject(ex);
      }
    };
    xhr.onerror = () => {
      cleanup();
      reject(new ApiError('网络连接失败，请稍后再试'));
    };
    xhr.onabort = () => {
      cleanup();
      reject(new ApiError('上传已取消'));
    };
    options.signal?.addEventListener('abort', abort);
    xhr.send(form);
  });
}
