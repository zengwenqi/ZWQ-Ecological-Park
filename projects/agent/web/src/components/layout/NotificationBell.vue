<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Bell } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { listNotifications, markAllNotificationsRead } from '@/api/modules/notifications'
import type { AppNotification, NotificationLevel, NotificationType } from '@/types/notification'
import { useNotifications } from '@/composables/useNotifications'
import { formatDateTime } from '@/utils/time'
import { showApiError } from '@/utils/errorToast'

const PREVIEW_SIZE = 5

const TYPE_LABELS: Record<NotificationType, string> = {
  quota: '配额',
  security: '安全',
  eval: '评测',
  workflow: '工作流',
  system: '系统',
  tool: '工具',
}

const LEVEL_COLORS: Record<NotificationLevel, string> = {
  info: 'var(--ah-color-info)',
  success: 'var(--ah-color-success)',
  warning: 'var(--ah-color-warning)',
  error: 'var(--ah-color-danger)',
}

const router = useRouter()
const { unread, refreshUnread } = useNotifications()

const visible = ref(false)
const loading = ref(false)
const recent = ref<AppNotification[]>([])
const unreadTotal = ref(0)

const badge = computed(() => (unread.value > 99 ? '99+' : String(unread.value)))

onMounted(() => {
  void refreshUnread()
})

/** 展开即拉取最近未读，卡片内点击消息或「查看全部」再进通知中心 */
async function onShow(): Promise<void> {
  loading.value = true
  try {
    const result = await listNotifications({ unreadOnly: true, page: 1, size: PREVIEW_SIZE })
    recent.value = result.items
    unreadTotal.value = result.total
  } catch {
    recent.value = []
    unreadTotal.value = 0
  } finally {
    loading.value = false
  }
}

function goNotifications(): void {
  visible.value = false
  void router.push('/notifications')
}

const markingAll = ref(false)

/** 卡片内一键全部已读，成功后同步清空预览与铃铛角标 */
async function markAllRead(): Promise<void> {
  if (markingAll.value || !unreadTotal.value) {
    return
  }
  markingAll.value = true
  try {
    await markAllNotificationsRead()
    recent.value = []
    unreadTotal.value = 0
    await refreshUnread()
    ElMessage.success('已全部标记为已读')
  } catch (error) {
    showApiError(error, '标记已读失败')
  } finally {
    markingAll.value = false
  }
}
</script>

<template>
  <el-popover
    v-model:visible="visible"
    placement="bottom-end"
    :width="360"
    trigger="click"
    :show-arrow="false"
    :offset="10"
    popper-class="notify-popper"
    @show="onShow"
  >
    <template #reference>
      <button
        type="button"
        class="notify-bell"
        aria-label="消息通知"
        title="消息通知"
      >
        <el-icon :size="18"><Bell /></el-icon>
        <span v-if="unread > 0" class="notify-bell__badge">{{ badge }}</span>
      </button>
    </template>

    <div class="notify-card">
      <div class="notify-card__head">
        <span class="notify-card__title">消息通知</span>
        <div class="notify-card__head-right">
          <span v-if="unreadTotal" class="notify-card__count">{{ unreadTotal }} 条未读</span>
          <button
            v-if="unreadTotal"
            type="button"
            class="notify-card__readall"
            :disabled="markingAll"
            @click="markAllRead"
          >
            {{ markingAll ? '处理中…' : '全部已读' }}
          </button>
        </div>
      </div>

      <div v-if="loading" class="notify-card__hint">加载中…</div>
      <ul v-else-if="recent.length" class="notify-card__list">
        <li v-for="item in recent" :key="item.id">
          <button type="button" class="notify-card__item" @click="goNotifications">
            <span class="notify-card__dot" :style="{ background: LEVEL_COLORS[item.level] }"></span>
            <span class="notify-card__body">
              <span class="notify-card__name">{{ item.title }}</span>
              <span class="notify-card__meta">
                {{ TYPE_LABELS[item.type] }}
                <template v-if="item.createdAt"> · {{ formatDateTime(item.createdAt) }}</template>
              </span>
            </span>
          </button>
        </li>
      </ul>
      <div v-else class="notify-card__hint">暂无未读消息</div>

      <button type="button" class="notify-card__foot" @click="goNotifications">
        查看全部通知
      </button>
    </div>
  </el-popover>
</template>

<style scoped>
.notify-bell {
  position: relative;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 32px;
  height: 32px;
  padding: 0;
  border: none;
  border-radius: var(--ah-radius-md);
  background: transparent;
  color: var(--ah-color-text-secondary);
  cursor: pointer;
}

.notify-bell:hover {
  background: var(--ah-color-card-muted);
  color: var(--ah-color-text);
}

.notify-bell__badge {
  position: absolute;
  top: 2px;
  right: 1px;
  min-width: 15px;
  height: 15px;
  padding: 0 3px;
  border-radius: 8px;
  background: var(--ah-color-danger, #f56c6c);
  color: #fff;
  font-size: 10px;
  line-height: 15px;
  text-align: center;
}

.notify-card {
  display: flex;
  flex-direction: column;
}

.notify-card__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-2);
  padding: 0 4px 8px;
}

.notify-card__title {
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
  color: var(--ah-color-text);
}

.notify-card__count {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.notify-card__head-right {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
}

.notify-card__readall {
  padding: 0;
  border: none;
  background: transparent;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-brand);
  cursor: pointer;
}

.notify-card__readall:hover:not(:disabled) {
  text-decoration: underline;
}

.notify-card__readall:disabled {
  color: var(--ah-color-text-muted);
  cursor: not-allowed;
}

.notify-card__list {
  display: flex;
  flex-direction: column;
  margin: 0;
  padding: 0;
  list-style: none;
  max-height: 320px;
  overflow-y: auto;
}

.notify-card__item {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  width: 100%;
  padding: 9px 8px;
  text-align: left;
  border: none;
  border-radius: var(--ah-radius-md);
  background: transparent;
  cursor: pointer;
  transition: background var(--ah-duration-fast) var(--ah-ease);
}

.notify-card__item:hover {
  background: var(--ah-color-card-muted);
}

.notify-card__dot {
  flex: 0 0 auto;
  width: 7px;
  height: 7px;
  margin-top: 6px;
  border-radius: var(--ah-radius-full);
}

.notify-card__body {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}

.notify-card__name {
  overflow: hidden;
  font-size: var(--ah-font-size-sm);
  line-height: 19px;
  color: var(--ah-color-text);
  white-space: nowrap;
  text-overflow: ellipsis;
}

.notify-card__meta {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.notify-card__hint {
  padding: var(--ah-space-6) 0;
  text-align: center;
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text-muted);
}

.notify-card__foot {
  margin-top: 8px;
  padding: 9px 0 2px;
  border: none;
  border-top: 1px solid var(--ah-color-border);
  background: transparent;
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-brand);
  cursor: pointer;
}

.notify-card__foot:hover {
  color: var(--ah-color-brand);
  text-decoration: underline;
}
</style>

<style>
/* 弹层容器由 el-popover 渲染在 body 下，这里去掉默认内边距 */
.notify-popper.el-popover.el-popper {
  padding: 12px;
  border-radius: var(--ah-radius-lg);
  border: 1px solid var(--ah-color-border);
  box-shadow: var(--ah-shadow-md);
}
</style>
