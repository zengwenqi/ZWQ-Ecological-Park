<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import {
  listActiveAnnouncements,
  markAllAnnouncementsRead,
  markAnnouncementRead,
} from '@/api/modules/announcements'
import type { Announcement } from '@/types/announcement'

const STORAGE_KEY = 'ah_dismissed_announcements'

const announcements = ref<Announcement[]>([])
const dismissed = ref<string[]>(readDismissed())
/** L-2：本次会话内已标记已读的公告，避免重复请求 */
const readIds = ref<string[]>([])

function readDismissed(): string[] {
  try {
    const raw = sessionStorage.getItem(STORAGE_KEY)
    const parsed = raw ? (JSON.parse(raw) as unknown) : []
    return Array.isArray(parsed) ? parsed.filter((item): item is string => typeof item === 'string') : []
  } catch {
    return []
  }
}

function persistDismissed(): void {
  try {
    sessionStorage.setItem(STORAGE_KEY, JSON.stringify(dismissed.value))
  } catch {
    // 忽略存储失败，关闭状态仅在当前渲染内生效
  }
}

const visible = computed(() =>
  announcements.value.filter((item) => !dismissed.value.includes(item.id)),
)

/** L-2：是否存在未读公告 */
const hasUnread = computed(() =>
  visible.value.some((item) => !item.read && !readIds.value.includes(item.id)),
)

const levelLabels: Record<string, string> = {
  info: '公告',
  success: '公告',
  warning: '提醒',
  error: '重要',
}

function isUnread(item: Announcement): boolean {
  return !item.read && !readIds.value.includes(item.id)
}

function rememberRead(id: string): void {
  if (!readIds.value.includes(id)) {
    readIds.value = [...readIds.value, id]
  }
}

function markRead(item: Announcement): void {
  if (!isUnread(item)) {
    return
  }
  rememberRead(item.id)
  void markAnnouncementRead(item.id).catch(() => {
    // 已读回执失败不阻塞用户，下一次进入页面会重新拉取
  })
}

function markAllRead(): void {
  if (!hasUnread.value) {
    return
  }
  readIds.value = announcements.value.map((item) => item.id)
  void markAllAnnouncementsRead().catch(() => {
    // 忽略失败，保持本地已读状态以改善体验
  })
}

function dismiss(item: Announcement): void {
  markRead(item)
  dismissed.value = [...dismissed.value, item.id]
  persistDismissed()
}

onMounted(async () => {
  try {
    announcements.value = await listActiveAnnouncements()
  } catch {
    announcements.value = []
  }
})
</script>

<template>
  <div v-if="visible.length" class="ann-bar">
    <div
      v-for="item in visible"
      :key="item.id"
      class="ann-bar__item"
      :class="[`ann-bar__item--${item.level}`, { 'ann-bar__item--unread': isUnread(item) }]"
    >
      <span v-if="isUnread(item)" class="ann-bar__dot" title="未读" />
      <span class="ann-bar__tag">{{ levelLabels[item.level] ?? '公告' }}</span>
      <span class="ann-bar__title">{{ item.title }}</span>
      <span class="ann-bar__content">{{ item.content }}</span>
      <button
        v-if="isUnread(item)"
        type="button"
        class="ann-bar__action"
        @click="markRead(item)"
      >
        标记已读
      </button>
      <button type="button" class="ann-bar__close" title="关闭" @click="dismiss(item)">×</button>
    </div>
    <div v-if="hasUnread" class="ann-bar__footer">
      <button type="button" class="ann-bar__action" @click="markAllRead">全部已读</button>
    </div>
  </div>
</template>

<style scoped>
.ann-bar {
  display: flex;
  flex-direction: column;
  flex: 0 0 auto;
}

.ann-bar__item {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  padding: 6px var(--ah-space-4);
  border-bottom: 1px solid var(--ah-color-border);
  background: var(--ah-color-brand-soft);
  color: var(--ah-color-text);
  font-size: var(--ah-font-size-xs);
}

.ann-bar__item--success {
  background: var(--ah-color-success-soft, #e8f7ee);
}

.ann-bar__item--warning {
  background: var(--ah-color-warning-soft, #fff6e5);
}

.ann-bar__item--error {
  background: var(--ah-color-danger-soft, #fdecec);
}

.ann-bar__tag {
  flex: 0 0 auto;
  padding: 1px 6px;
  border-radius: 999px;
  background: var(--ah-color-card);
  color: var(--ah-color-brand);
  font-weight: 600;
}

.ann-bar__title {
  flex: 0 0 auto;
  font-weight: 600;
}

.ann-bar__content {
  flex: 1 1 auto;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--ah-color-text-secondary);
}

.ann-bar__dot {
  flex: 0 0 auto;
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--ah-color-danger, #e34d59);
}

.ann-bar__action {
  flex: 0 0 auto;
  border: none;
  background: transparent;
  color: var(--ah-color-brand);
  font-size: var(--ah-font-size-xs);
  cursor: pointer;
  padding: 0 2px;
}

.ann-bar__action:hover {
  text-decoration: underline;
}

.ann-bar__footer {
  display: flex;
  justify-content: flex-end;
  padding: 2px var(--ah-space-4) 4px;
  background: var(--ah-color-brand-soft);
  border-bottom: 1px solid var(--ah-color-border);
}

.ann-bar__close {
  flex: 0 0 auto;
  border: none;
  background: transparent;
  color: var(--ah-color-text-secondary);
  font-size: 16px;
  line-height: 1;
  cursor: pointer;
}

.ann-bar__close:hover {
  color: var(--ah-color-text);
}
</style>
