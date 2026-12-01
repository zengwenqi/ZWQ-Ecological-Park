import type { ChatMode, UserRole } from '@/types/domain'

export interface AdminUser {
  id: string
  username: string
  email?: string | null
  nickname: string
  avatarUrl?: string | null
  role: UserRole
  status: number
  dailyTokenQuota: number
  memoryEnabled: boolean
  defaultMode: ChatMode
  lastLoginAt?: number | null
  createdAt: number
}

export interface AdminUserPayload {
  status?: number
  dailyTokenQuota?: number
  role?: UserRole
}

export type PromptVersionStatus = 'draft' | 'active' | 'archived'

export interface PromptSummary {
  key: string
  name: string
  description?: string | null
  activeVersion?: number | null
  updatedAt: number
}

export interface PromptVersion {
  id: string
  version: number
  status: PromptVersionStatus
  hash: string
  changeNote?: string | null
  createdBy?: string | null
  createdAt: number
  content: string
  /** 变量定义，用于编辑草稿时回填 */
  variables?: Record<string, unknown> | null
}

export interface PromptDetail {
  key: string
  versions: PromptVersion[]
}

export interface PromptVersionPayload {
  content: string
  variables?: Record<string, unknown>
  changeNote?: string
}

export interface CreatePromptPayload {
  key: string
  name?: string
  description?: string
  content: string
  variables?: Record<string, unknown>
  changeNote?: string
}

export interface PromptPublishResult {
  key: string
  activeVersion: number
  hash: string
}

export interface PromptRollbackResult {
  key: string
  activeVersion: number
}
