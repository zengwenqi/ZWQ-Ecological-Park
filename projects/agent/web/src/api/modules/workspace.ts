import { API_BASE_URL, del, get, patch, post, upload } from '@/api/http'
import { getAccessToken } from '@/api/token'
import type { WorkspaceChange, WorkspaceChangeDetail, WorkspaceFileText } from '@/types/domain'

export interface WorkspaceNode {
  id: string
  parentId: string | null
  name: string
  path: string
  nodeType: 'folder' | 'file'
  mimeType: string | null
  sizeBytes: number
  source: string
  conversationId: string | null
  updatedAt: string
}

/**
 * 后端开启了 NON_NULL 序列化，根目录节点的 parentId 等空字段不会出现在 JSON 里，
 * 前端拿到的是 undefined 而不是 null，直接与 null 比较会全部失配，这里统一补齐。
 */
function normalizeNode(node: WorkspaceNode): WorkspaceNode {
  return {
    ...node,
    parentId: node.parentId ?? null,
    mimeType: node.mimeType ?? null,
    conversationId: node.conversationId ?? null,
  }
}

/** GET /workspace/tree：整棵树的扁平列表，前端按 parentId 组装 */
export async function fetchWorkspaceTree(): Promise<WorkspaceNode[]> {
  const nodes = await get<WorkspaceNode[]>('/workspace/tree')
  return nodes.map(normalizeNode)
}

export function createFolder(parentId: string | null, name: string): Promise<WorkspaceNode> {
  return post<WorkspaceNode>('/workspace/folders', { parentId, name })
}

export function uploadWorkspaceFile(
  parentId: string | null,
  file: File,
  onProgress?: (percent: number) => void,
): Promise<WorkspaceNode> {
  const form = new FormData()
  form.append('file', file)
  const query = parentId ? `?parentId=${encodeURIComponent(parentId)}` : ''
  return upload<WorkspaceNode>(`/workspace/files${query}`, form, onProgress)
}

export function renameWorkspaceNode(id: string, name: string): Promise<WorkspaceNode> {
  return patch<WorkspaceNode>(`/workspace/nodes/${id}`, { name })
}

/** 移动到目标文件夹，parentId 为 null 表示根目录 */
export function moveWorkspaceNode(id: string, parentId: string | null): Promise<WorkspaceNode> {
  return patch<WorkspaceNode>(`/workspace/nodes/${id}/move`, { parentId })
}

export function deleteWorkspaceNode(id: string): Promise<void> {
  return del<void>(`/workspace/nodes/${id}`)
}

/** 带鉴权取流；下载与预览都必须走这里，不能用裸 <a href> */
async function fetchAuthedBlob(path: string, failMessage: string): Promise<Blob> {
  const token = getAccessToken()
  const response = await fetch(`${API_BASE_URL}${path}`, {
    method: 'GET',
    headers: token ? { Authorization: `Bearer ${token}` } : {},
  })
  if (!response.ok) {
    throw new Error(response.status === 401 ? '登录已过期，请重新登录' : failMessage)
  }
  return response.blob()
}

function fetchFileBlob(id: string, mode: 'download' | 'preview'): Promise<Blob> {
  return fetchAuthedBlob(`/workspace/files/${id}/${mode}`, '文件获取失败')
}

function saveBlob(blob: Blob, fileName: string): void {
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = fileName
  document.body.appendChild(link)
  link.click()
  link.remove()
  window.setTimeout(() => URL.revokeObjectURL(url), 1500)
}

export async function downloadWorkspaceFile(node: WorkspaceNode): Promise<void> {
  saveBlob(await fetchFileBlob(node.id, 'download'), node.name)
}

/** 把文件夹打包成 ZIP 下载，用于导出整个项目 */
export async function downloadWorkspaceArchive(node: WorkspaceNode): Promise<void> {
  const blob = await fetchAuthedBlob(`/workspace/nodes/${node.id}/archive`, '项目打包失败')
  saveBlob(blob, `${node.name}.zip`)
}

export function fetchWorkspacePreview(id: string): Promise<Blob> {
  return fetchFileBlob(id, 'preview')
}

/** 会话内待确认的智能体文件变更 */
export function listWorkspaceChanges(conversationId: string): Promise<WorkspaceChange[]> {
  return get<WorkspaceChange[]>(`/workspace/changes?conversationId=${encodeURIComponent(conversationId)}`)
}

/** 变更详情，含服务端生成的结构化行级 diff */
export function getWorkspaceChange(id: string): Promise<WorkspaceChangeDetail> {
  return get<WorkspaceChangeDetail>(`/workspace/changes/${id}`)
}

/** approve 保留改动，revert 按基线快照还原 */
export function decideWorkspaceChange(id: string, action: 'approve' | 'revert'): Promise<WorkspaceChange> {
  return post<WorkspaceChange>(`/workspace/changes/${id}/decision`, { action })
}

/** 读取文本文件内容（≤2MB），供看板预览与语法高亮 */
export function fetchWorkspaceFileText(id: string): Promise<WorkspaceFileText> {
  return get<WorkspaceFileText>(`/workspace/files/${id}/content`)
}
