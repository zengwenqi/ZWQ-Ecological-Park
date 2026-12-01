import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { ApiError } from '@/api/errors'
import { uploadAttachment } from '@/api/modules/attachments'
import type { AttachmentBrief } from '@/types/domain'
import { ulid } from '@/utils/id'

export type AttachmentState = 'uploading' | 'ready' | 'parsing' | 'error'

export interface PendingAttachment {
  uid: string
  name: string
  size: number
  progress: number
  state: AttachmentState
  attachment?: AttachmentBrief
  message?: string
}

const MAX_FILES = 5
const MAX_BYTES = 50 * 1024 * 1024
const ALLOWED_EXT = ['pdf', 'docx', 'md', 'txt']

/**
 * 发送区附件队列：负责本地预校验、逐文件上传进度与可发送判定。
 */
export function useAttachments() {
  const items = ref<PendingAttachment[]>([])
  const dragging = ref(false)

  const uploading = computed(() => items.value.some((item) => item.state === 'uploading'))
  const blocked = computed(() =>
    items.value.some((item) => item.state === 'uploading' || item.state === 'parsing' || item.state === 'error'),
  )
  /** 可随消息发送的已就绪文档 */
  const readyIds = computed(() =>
    items.value
      .filter((item) => item.state === 'ready' && item.attachment)
      .map((item) => (item.attachment as AttachmentBrief).docId),
  )

  async function addFiles(files: FileList | File[]): Promise<void> {
    for (const file of Array.from(files)) {
      if (items.value.length >= MAX_FILES) {
        ElMessage.warning(`单轮最多 ${MAX_FILES} 个附件`)
        break
      }
      if (items.value.some((item) => item.name === file.name && item.size === file.size)) {
        ElMessage.warning(`${file.name} 已在列表中`)
        continue
      }
      const ext = file.name.includes('.') ? file.name.split('.').pop()?.toLowerCase() ?? '' : ''
      if (!ALLOWED_EXT.includes(ext)) {
        ElMessage.error(`仅支持 ${ALLOWED_EXT.join('、')} 格式的文件`)
        continue
      }
      if (file.size > MAX_BYTES) {
        ElMessage.error(`${file.name} 超过 50MB 限制`)
        continue
      }
      const item: PendingAttachment = {
        uid: ulid(),
        name: file.name,
        size: file.size,
        progress: 0,
        state: 'uploading',
      }
      items.value = [...items.value, item]
      void uploadOne(item, file)
    }
  }

  async function uploadOne(item: PendingAttachment, file: File): Promise<void> {
    try {
      const result = await uploadAttachment(file, (percent) => {
        item.progress = percent
      })
      item.attachment = result
      item.progress = 100
      item.state = result.status === 'ready' ? 'ready' : 'parsing'
    } catch (error) {
      item.state = 'error'
      item.message = error instanceof ApiError ? error.message : '上传失败'
      ElMessage.error(`${item.name} ${item.message}`)
    }
  }

  function remove(uid: string): void {
    items.value = items.value.filter((item) => item.uid !== uid)
  }

  function clear(): void {
    items.value = []
    dragging.value = false
  }

  /** 切换会话时恢复该会话的附件队列 */
  function replace(next: PendingAttachment[]): void {
    items.value = [...next]
    dragging.value = false
  }

  return { items, dragging, uploading, blocked, readyIds, addFiles, remove, clear, replace }
}
