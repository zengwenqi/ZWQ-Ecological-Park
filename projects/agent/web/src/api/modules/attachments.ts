import { upload } from '@/api/http'
import type { AttachmentBrief } from '@/types/domain'

/**
 * POST /attachments：单文件上传，返回 docId 与就绪状态。
 *
 * <p>未接入 Python 智能面时服务端会直接返回 {@code status=ready}。</p>
 */
export function uploadAttachment(
  file: File,
  onProgress?: (percent: number) => void,
): Promise<AttachmentBrief> {
  const form = new FormData()
  form.append('file', file)
  return upload<AttachmentBrief>('/attachments', form, onProgress)
}
