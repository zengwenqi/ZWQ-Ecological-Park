import { get } from '@/api/http'

export type SearchHitType = 'conversation' | 'message' | 'document'

export interface SearchHit {
  type: SearchHitType
  id: string
  title: string
  snippet: string
  conversationId: string | null
  kbId: string | null
  updatedAt: number
}

export type SearchScope = 'all' | SearchHitType

/** G-01：全局搜索会话标题、消息正文与知识库文档名，可限定类型 */
export function searchAll(
  keyword: string,
  limit = 10,
  type: SearchScope = 'all',
): Promise<{ items: SearchHit[] }> {
  return get<{ items: SearchHit[] }>('/search', {
    q: keyword,
    limit,
    type: type === 'all' ? undefined : type,
  })
}
