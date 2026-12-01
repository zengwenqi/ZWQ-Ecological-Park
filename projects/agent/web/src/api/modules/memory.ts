import { del, get, put } from '@/api/http'
import { API_BASE_URL } from '@/api/http'
import { ApiError } from '@/api/errors'
import { getAccessToken } from '@/api/token'
import type { PageResult } from '@/types/api'
import type {
  MemoryClearResult,
  MemoryExport,
  MemorySettings,
  MemoryType,
} from '@/types/memory'
import type { MemoryItem } from '@/types/memory'

export type MemorySort = 'createdAt' | 'lastHit' | 'confidence'

export interface MemoryQuery {
  type?: MemoryType | ''
  status?: 'active' | 'archived' | ''
  keyword?: string
  sort?: MemorySort
  page?: number
  size?: number
}

/** M-01：开关关闭时返回 50004 */
export function listMemories(query: MemoryQuery = {}): Promise<PageResult<MemoryItem>> {
  return get<PageResult<MemoryItem>>('/memories', { ...query })
}

/** M-02 */
export function deleteMemory(id: string): Promise<void> {
  return del<void>(`/memories/${id}`)
}

/** M-03 */
export function clearMemories(): Promise<MemoryClearResult> {
  return del<MemoryClearResult>('/memories')
}

/** M-04 */
export function getMemorySettings(): Promise<MemorySettings> {
  return get<MemorySettings>('/memory/settings')
}

/** M-05 */
export function updateMemorySettings(enabled: boolean): Promise<MemorySettings> {
  return put<MemorySettings>('/memory/settings', { enabled })
}

/** M-06：导出文件需要携带 Access Token */
export async function downloadMemories(): Promise<void> {
  const response = await fetch(`${API_BASE_URL}/memories/export`, {
    headers: { Authorization: `Bearer ${getAccessToken() ?? ''}` },
  })
  if (!response.ok) {
    throw new ApiError('导出失败，请稍后重试', { status: response.status })
  }
  const payload = (await response.json()) as { data?: MemoryExport }
  const blob = new Blob([JSON.stringify(payload.data ?? payload, null, 2)], {
    type: 'application/json',
  })
  const url = URL.createObjectURL(blob)
  const anchor = window.document.createElement('a')
  anchor.href = url
  anchor.download = 'memories.json'
  window.document.body.appendChild(anchor)
  anchor.click()
  anchor.remove()
  URL.revokeObjectURL(url)
}
