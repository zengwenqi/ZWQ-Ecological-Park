import { API_BASE_URL, del, get, patch, post, upload } from '@/api/http'
import { ApiError } from '@/api/errors'
import { getAccessToken } from '@/api/token'
import type {
  KnowledgeBase,
  KnowledgeChunk,
  KnowledgeChunkDetail,
  KnowledgeDocument,
  KbVisibility,
  PageResult,
  RebuildResult,
  RetrievalDebugResult,
  RetryResult,
  UploadResult,
} from '@/types/knowledge'

export interface KbQuery {
  visibility?: KbVisibility | ''
  keyword?: string
  page?: number
  size?: number
}

export interface KbPayload {
  name?: string
  description?: string
  visibility?: KbVisibility
}

export interface DocumentQuery {
  status?: string
  keyword?: string
  page?: number
  size?: number
}

export interface ChunkQuery {
  level?: number
  enabled?: boolean
  page?: number
  size?: number
}

export interface RetrievalDebugPayload {
  query: string
  topK?: number
  kbIds?: string[]
}

export interface RebuildPayload {
  chunkOptions?: { childTarget?: number; childOverlap?: number }
  embeddingModel?: string | null
}

/** K-01：可见私有库 + 全部公共库，临时附件库不返回 */
export function listKnowledgeBases(query: KbQuery = {}): Promise<PageResult<KnowledgeBase>> {
  return get<PageResult<KnowledgeBase>>('/knowledge-bases', { ...query })
}

/** K-02 */
export function createKnowledgeBase(payload: KbPayload): Promise<KnowledgeBase> {
  return post<KnowledgeBase>('/knowledge-bases', payload)
}

/** K-03 */
export function getKnowledgeBase(id: string): Promise<KnowledgeBase> {
  return get<KnowledgeBase>(`/knowledge-bases/${id}`)
}

/** K-04：visibility 仅管理员可改 */
export function updateKnowledgeBase(id: string, payload: KbPayload): Promise<KnowledgeBase> {
  return patch<KnowledgeBase>(`/knowledge-bases/${id}`, payload)
}

/** K-05 */
export function deleteKnowledgeBase(id: string): Promise<void> {
  return del<void>(`/knowledge-bases/${id}`)
}

/** K-06 */
export function listDocuments(
  kbId: string,
  query: DocumentQuery = {},
): Promise<PageResult<KnowledgeDocument>> {
  return get<PageResult<KnowledgeDocument>>(`/knowledge-bases/${kbId}/documents`, { ...query })
}

/** K-07：1 到 5 个文件，单个失败不影响其他文件；ocr=true 时强制扫描件 OCR */
export function uploadDocuments(
  kbId: string,
  files: File[],
  onProgress?: (percent: number) => void,
  ocr = false,
): Promise<UploadResult> {
  const form = new FormData()
  files.forEach((file) => form.append('files', file))
  if (ocr) {
    form.append('ocr', 'true')
  }
  return upload<UploadResult>(`/knowledge-bases/${kbId}/documents`, form, onProgress)
}

/** K-08 */
export function getDocument(id: string): Promise<KnowledgeDocument> {
  return get<KnowledgeDocument>(`/documents/${id}`)
}

/** K-10 */
export function deleteDocument(id: string): Promise<void> {
  return del<void>(`/documents/${id}`)
}

/** K-11：仅 failed 可重试，超过 3 次返回 30029；ocr=true 时强制扫描件 OCR */
export function retryDocument(id: string, ocr = false): Promise<RetryResult> {
  return post<RetryResult>(`/documents/${id}/retry`, undefined, {
    query: ocr ? { ocr: true } : undefined,
  })
}

/** K-12 */
export function listChunks(
  docId: string,
  query: ChunkQuery = {},
): Promise<PageResult<KnowledgeChunk>> {
  return get<PageResult<KnowledgeChunk>>(`/documents/${docId}/chunks`, { ...query })
}

/** K-13 */
export function updateChunk(chunkId: string, enabled: boolean): Promise<KnowledgeChunk> {
  return patch<KnowledgeChunk>(`/chunks/${chunkId}`, { enabled })
}

/** K-16：引用角标定位切片原文，附前后同级切片 */
export function getChunkDetail(chunkId: string): Promise<KnowledgeChunkDetail> {
  return get<KnowledgeChunkDetail>(`/chunks/${chunkId}`)
}

/** K-14 */
export function rebuildKnowledgeBase(id: string, payload: RebuildPayload = {}): Promise<RebuildResult> {
  return post<RebuildResult>(`/knowledge-bases/${id}/rebuild`, payload)
}

/** K-15：DEBUG 10 次/分钟，超限 80006 */
export function retrievalDebug(
  id: string,
  payload: RetrievalDebugPayload,
): Promise<RetrievalDebugResult> {
  return post<RetrievalDebugResult>(`/knowledge-bases/${id}/retrieval-debug`, payload)
}

/**
 * K-09：下载需要携带 Access Token，不能用普通 a[href]，
 * 因此走 fetch 取 blob 再由临时链接触发保存。
 */
export async function downloadDocument(doc: KnowledgeDocument): Promise<void> {
  const response = await fetch(`${API_BASE_URL}/documents/${doc.id}/download`, {
    headers: { Authorization: `Bearer ${getAccessToken() ?? ''}` },
  })
  if (!response.ok) {
    throw new ApiError('下载失败，请稍后重试', { status: response.status })
  }
  const blob = await response.blob()
  const url = URL.createObjectURL(blob)
  const anchor = window.document.createElement('a')
  anchor.href = url
  anchor.download = doc.name
  window.document.body.appendChild(anchor)
  anchor.click()
  anchor.remove()
  URL.revokeObjectURL(url)
}
