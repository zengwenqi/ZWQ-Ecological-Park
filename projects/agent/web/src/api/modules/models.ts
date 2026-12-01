import { del, get, post, put } from '@/api/http'

/** 对话可选模型（仅启用项，后端不返回密钥） */
export interface ModelOption {
  id: string
  name: string
  modelName: string
  /** 官方配置所有用户可用；个人配置仅属主可用 */
  official: boolean
}

export interface AdminModelConfig extends ModelOption {
  baseUrl: string
  enabled: boolean
  /** 后端返回的掩码，例如 sk-****1a2b */
  apiKeyMasked: string
  /** 服务端配置文件内置的官方模型，网页端只读 */
  builtin?: boolean
  /** 所属用户；官方配置为 null */
  ownerId?: string | null
  ownerName?: string | null
  updatedAt?: number | string | null
}

export interface ModelConfigPayload {
  name: string
  baseUrl: string
  /** 更新时传空字符串表示保留原密钥 */
  apiKey: string
  modelName: string
  enabled: boolean
}

/** 任意已登录用户：可用于对话的模型列表（官方 + 自己的个人配置） */
export function listModelOptions(): Promise<ModelOption[]> {
  return get<ModelOption[]>('/models')
}

/** 任意已登录用户：官方配置只读列表（所有用户可用） */
export function listOfficialModelConfigs(): Promise<AdminModelConfig[]> {
  return get<AdminModelConfig[]>('/models/official')
}

/** 管理端：官方配置列表，所有用户可用 */
export function listModelConfigs(): Promise<AdminModelConfig[]> {
  return get<AdminModelConfig[]>('/admin/models')
}

export function createModelConfig(payload: ModelConfigPayload): Promise<AdminModelConfig> {
  return post<AdminModelConfig>('/admin/models', payload)
}

export function updateModelConfig(
  id: string,
  payload: ModelConfigPayload,
): Promise<AdminModelConfig> {
  return put<AdminModelConfig>(`/admin/models/${id}`, payload)
}

export function deleteModelConfig(id: string): Promise<void> {
  return del<void>(`/admin/models/${id}`)
}

/** 管理端：全部个人配置（含所属用户） */
export function listAllPersonalModelConfigs(): Promise<AdminModelConfig[]> {
  return get<AdminModelConfig[]>('/admin/models/personal')
}

/** 管理端：变更归属；ownerId 为 null 表示转为官方配置 */
export function transferModelConfig(
  id: string,
  ownerId: string | null,
): Promise<AdminModelConfig> {
  return post<AdminModelConfig>(`/admin/models/${id}/transfer`, { ownerId })
}

/** 当前用户的个人配置，互相隔离 */
export function listMyModelConfigs(): Promise<AdminModelConfig[]> {
  return get<AdminModelConfig[]>('/models/mine')
}

export function createMyModelConfig(payload: ModelConfigPayload): Promise<AdminModelConfig> {
  return post<AdminModelConfig>('/models/mine', payload)
}

export function updateMyModelConfig(
  id: string,
  payload: ModelConfigPayload,
): Promise<AdminModelConfig> {
  return put<AdminModelConfig>(`/models/mine/${id}`, payload)
}

export function deleteMyModelConfig(id: string): Promise<void> {
  return del<void>(`/models/mine/${id}`)
}
