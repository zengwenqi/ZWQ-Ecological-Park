export type MemoryType = 'preference' | 'fact' | 'constraint'

export type MemoryStatus = 'active' | 'archived' | 'deleted'

export interface MemoryItem {
  id: string
  type: MemoryType
  key: string
  value: string
  confidence: number
  status: MemoryStatus
  lastHitAt?: number | null
  createdAt: number
  updatedAt: number
}

export interface MemoryTypeCounts {
  preference: number
  fact: number
  constraint: number
}

export interface MemorySettings {
  enabled: boolean
  itemCount: number
  /** 生效中条数 */
  activeCount?: number
  /** 已归档条数 */
  archivedCount?: number
  /** 生效中记忆的类型分布 */
  typeCounts?: Partial<MemoryTypeCounts>
  /** 最近新增记忆时间 */
  lastExtractedAt?: number | null
  /** 最近一次被对话注入使用的时间 */
  lastUsedAt?: number | null
}

export interface MemoryExport {
  exportedAt: number
  userId: string
  items: MemoryItem[]
}

export interface MemoryClearResult {
  deletedCount: number
}
