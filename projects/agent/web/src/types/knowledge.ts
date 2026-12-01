/** 知识库与文档领域类型，字段与 05 §12.0/§12.3 对齐 */

export type KbVisibility = 'private' | 'public'

export type KbStatus = 'active' | 'rebuilding' | 'failed' | 'deleted'

export type KnowledgeDocumentStatus =
  | 'pending'
  | 'parsing'
  | 'chunking'
  | 'embedding'
  | 'indexing'
  | 'ready'
  | 'failed'
  | 'deleted'

/** 页码分页响应，对应契约 §10.3 */
export interface PageResult<T> {
  items: T[]
  total: number
  page: number
  size: number
}

export interface KnowledgeBase {
  id: string
  name: string
  description: string
  visibility: KbVisibility
  kind: string
  ownerId: string
  ownerName: string
  indexVersion: number
  status: KbStatus
  docCount: number
  chunkCount: number
  createdAt: number
  updatedAt: number
}

export interface KnowledgeDocument {
  id: string
  kbId: string
  name: string
  ext: string
  mime: string
  sizeBytes: number
  status: KnowledgeDocumentStatus
  errorCode?: string | null
  errorMessage?: string | null
  pageCount: number
  /** 仅详情返回，列表为 0 */
  chunkCount: number
  /** 是否强制扫描件 OCR */
  ocr: boolean
  /** 入库进度 0-100，取自最新入库任务 */
  progress: number
  /** OCR 受页数上限限制只识别了部分页面 */
  ocrTruncated: boolean
  /** OCR 实际识别页数 */
  ocrProcessedPages: number
  createdAt: number
  parsedAt?: number | null
}

export interface KnowledgeChunk {
  chunkId: string
  parentId: string
  level: number
  seq: number
  content: string
  tokenCount: number
  pageStart?: number | null
  pageEnd?: number | null
  headingPath: string
  enabled: boolean
}

/** 引用角标「查看原文」返回的切片详情，字段对应 K-16 */
export interface KnowledgeChunkDetail {
  chunkId: string
  docId: string
  docName?: string | null
  kbId: string
  kbName: string
  level: number
  seq: number
  content: string
  tokenCount: number
  pageStart?: number | null
  pageEnd?: number | null
  headingPath?: string | null
  enabled: boolean
  parent?: KnowledgeChunk | null
  previous?: KnowledgeChunk | null
  next?: KnowledgeChunk | null
}

export interface UploadItem {
  fileName: string
  docId?: string | null
  status: string
  duplicate: boolean
  errorCode?: string | null
  errorMessage?: string | null
}

export interface UploadResult {
  items: UploadItem[]
  accepted: number
  rejected: number
}

export interface RebuildResult {
  indexVersion: number
  status: KbStatus
  taskCount: number
}

export interface RetryResult {
  docId: string
  taskId: string
  status: string
}

export interface RetrievalDebugHit {
  chunkId: string
  docId: string
  score: number
  snippet: string
}

export interface RetrievalDebugFusedHit {
  chunkId: string
  rrf: number
  denseRank: number
  sparseRank: number
}

export interface RetrievalDebugRerankHit {
  chunkId: string
  score: number
  snippet: string
  title: string
  page?: number | null
}

export interface RetrievalDebugTimings {
  rewrite: number
  dense: number
  sparse: number
  fusion: number
  rerank: number
  pack: number
}

export interface RetrievalDebugResult {
  rewritten: string
  dense: RetrievalDebugHit[]
  sparse: RetrievalDebugHit[]
  fused: RetrievalDebugFusedHit[]
  reranked: RetrievalDebugRerankHit[]
  timings: RetrievalDebugTimings
  /** 降级标记，例如 dense_failed / rerank_failed；为空表示四路均正常 */
  degraded?: string[]
}

/** 入库未结束的状态，用于详情页轮询 */
export const DOCUMENT_PROCESSING_STATUSES: KnowledgeDocumentStatus[] = [
  'pending',
  'parsing',
  'chunking',
  'embedding',
  'indexing',
]
