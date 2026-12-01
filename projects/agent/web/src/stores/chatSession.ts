import type { ChatMode, ChatMessage, Conversation, LocalImage, WorkspaceChange } from '@/types/domain'
import type { PendingAttachment } from '@/composables/useAttachments'

/** 单个会话的内存快照：切换会话或离开对话页后恢复，避免草稿与进行中的流丢失 */
export interface ChatSessionState {
  messages: ChatMessage[]
  draft: string
  mode: ChatMode
  modelId: string
  attachments: PendingAttachment[]
  images: LocalImage[]
  conversation: Conversation | null
  loaded: boolean
  nextCursor: string | null
  hasOlder: boolean
  expandedOffset: number
  pendingChanges: WorkspaceChange[]
  updatedAt: number
}

const sessions = new Map<string, ChatSessionState>()

export function saveChatSession(id: string, state: Omit<ChatSessionState, 'updatedAt'>): void {
  if (!id) {
    return
  }
  sessions.set(id, { ...state, updatedAt: Date.now() })
}

export function getChatSession(id: string): ChatSessionState | undefined {
  return sessions.get(id)
}

export function dropChatSession(id: string): void {
  sessions.delete(id)
}

/** 清空全部内存快照，避免切换账号后套用上一个账号的会话内容 */
export function resetChatSessions(): void {
  sessions.clear()
}
