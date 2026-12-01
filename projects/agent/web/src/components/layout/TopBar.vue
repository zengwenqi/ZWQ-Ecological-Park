<script setup lang="ts">
import { computed, onBeforeUnmount, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  ArrowDown,
  Compass,
  Expand,
  Fold,
  Odometer,
  Search,
  Setting,
  SwitchButton,
} from '@element-plus/icons-vue'
import { useAppStore } from '@/stores/app'
import { useAuthStore } from '@/stores/auth'
import { useQuotaStore } from '@/stores/quota'
import { useGlobalSearch } from '@/composables/useGlobalSearch'
import { useIsMobile } from '@/composables/useIsMobile'
import DayNightSwitch from '@/components/layout/DayNightSwitch.vue'
import NotificationBell from '@/components/layout/NotificationBell.vue'

const appStore = useAppStore()
const authStore = useAuthStore()
const quotaStore = useQuotaStore()
const { open: openSearch } = useGlobalSearch()
const isMobile = useIsMobile()
const route = useRoute()
const router = useRouter()

const pageTitle = computed(() => route.meta.title ?? '工作台')
// 生态门户地址：由后端 /system/config 运行时下发，改地址无需重新构建前端
const portalUrl = computed(() => appStore.portalUrl)
const isCanvas = computed(() => route.meta.layout === 'canvas')
const displayName = computed(
  () => authStore.user?.nickname || authStore.user?.username || '未登录',
)
const roleLabel = computed(() => (authStore.isAdmin ? '管理员' : '普通用户'))
const avatarText = computed(() => displayName.value.trim().slice(0, 1).toUpperCase() || 'U')
const avatarUrl = computed(() => authStore.user?.avatarUrl ?? '')
const isDark = computed({
  get: () => appStore.theme === 'dark',
  set: (value: boolean) => appStore.setTheme(value ? 'dark' : 'light'),
})

/** 顶栏额度胶囊：dailyQuota=0 表示不限额，不展示 */
const quotaView = computed(() => {
  const snapshot = quotaStore.snapshot
  if (!snapshot || snapshot.dailyQuota <= 0) {
    return null
  }
  const percent = Math.min(100, Math.round(snapshot.ratio * 100))
  return {
    used: compactTokens(snapshot.used),
    total: compactTokens(snapshot.dailyQuota),
    barWidth: `${snapshot.used > 0 ? Math.max(percent, 2) : 0}%`,
    level: snapshot.exhausted ? 'danger' : snapshot.ratio >= 0.8 ? 'warning' : 'normal',
    title: snapshot.exhausted
      ? `今日额度已用尽（${snapshot.used} / ${snapshot.dailyQuota} tokens）`
      : `今日已用 ${snapshot.used} / ${snapshot.dailyQuota} tokens，剩余 ${snapshot.remaining}`,
  }
})

function compactTokens(value: number): string {
  if (value >= 1_000_000) {
    return `${(value / 1_000_000).toFixed(1)}M`
  }
  if (value >= 10_000) {
    return `${(value / 1000).toFixed(1)}K`
  }
  return String(value)
}

let quotaTimer = 0

watch(
  () => authStore.user?.id,
  (userId) => {
    if (userId) {
      void quotaStore.refresh()
    } else {
      quotaStore.reset()
    }
  },
  { immediate: true },
)

watch(
  () => authStore.user?.id,
  (userId) => {
    window.clearInterval(quotaTimer)
    if (!userId) {
      return
    }
    // 顶栏常驻展示，定时刷新兜底；对话页发送前后也会主动刷新
    quotaTimer = window.setInterval(() => void quotaStore.refresh(), 60000)
  },
  { immediate: true },
)

onBeforeUnmount(() => window.clearInterval(quotaTimer))

async function handleCommand(command: string): Promise<void> {
  if (command === 'settings') {
    await router.push('/settings')
  } else if (command === 'logout') {
    await authStore.logout()
  }
}
</script>

<template>
  <header class="top-bar">
    <div class="top-bar__left">
      <el-button
        v-if="!isCanvas && !isMobile"
        class="top-bar__collapse"
        text
        :aria-label="appStore.sidebarCollapsed ? '展开侧栏' : '折叠侧栏'"
        @click="appStore.toggleSidebar()"
      >
        <el-icon :size="18">
          <Expand v-if="appStore.sidebarCollapsed" />
          <Fold v-else />
        </el-icon>
      </el-button>

      <router-link class="top-bar__brand" to="/chat">
        <img class="top-bar__logo" src="/logo-icon.png" alt="枢栈跃迁" />
        <span class="top-bar__brand-name">枢栈跃迁</span>
      </router-link>

      <nav class="top-bar__crumb">
        <span class="top-bar__separator">/</span>
        <span class="top-bar__title">{{ pageTitle }}</span>
      </nav>
    </div>

    <div class="top-bar__right">
      <el-tooltip v-if="quotaView" :content="quotaView.title" placement="bottom">
        <div class="top-bar__quota" :class="`top-bar__quota--${quotaView.level}`">
          <el-icon :size="14"><Odometer /></el-icon>
          <span class="top-bar__quota-label">额度</span>
          <span class="top-bar__quota-value">{{ quotaView.used }} / {{ quotaView.total }}</span>
          <span class="top-bar__quota-bar" aria-hidden="true">
            <span class="top-bar__quota-fill" :style="{ width: quotaView.barWidth }" />
          </span>
        </div>
      </el-tooltip>

      <button
        v-if="!isCanvas"
        type="button"
        class="top-bar__search"
        aria-label="全局搜索"
        @click="openSearch()"
      >
        <el-icon :size="14"><Search /></el-icon>
        <span class="top-bar__search-text">搜索</span>
        <kbd class="top-bar__kbd">Ctrl K</kbd>
      </button>

      <NotificationBell v-if="authStore.user && !isCanvas" />

      <a
        v-if="!isCanvas && portalUrl"
        class="top-bar__portal"
        :href="portalUrl"
        target="_blank"
        rel="noopener"
        title="生态门户"
      >
        <el-icon :size="14"><Compass /></el-icon>
        <span class="top-bar__portal-text">生态</span>
      </a>

      <DayNightSwitch v-model="isDark" />

      <el-dropdown v-if="authStore.user" trigger="click" @command="handleCommand">
        <button type="button" class="top-bar__user">
          <span class="top-bar__avatar">
            <img v-if="avatarUrl" :src="avatarUrl" alt="" class="top-bar__avatar-img" />
            <template v-else>{{ avatarText }}</template>
          </span>
          <span class="top-bar__user-name">{{ displayName }}</span>
          <el-tag size="small" :type="authStore.isAdmin ? 'warning' : 'info'">
            {{ roleLabel }}
          </el-tag>
          <el-icon :size="14" class="top-bar__user-arrow"><ArrowDown /></el-icon>
        </button>
        <template #dropdown>
          <el-dropdown-menu>
            <el-dropdown-item command="settings">
              <el-icon><Setting /></el-icon>设置
            </el-dropdown-item>
            <el-dropdown-item command="logout" divided>
              <el-icon><SwitchButton /></el-icon>退出登录
            </el-dropdown-item>
          </el-dropdown-menu>
        </template>
      </el-dropdown>

      <router-link v-else class="top-bar__login" to="/login">登录</router-link>
    </div>
  </header>
</template>

<style scoped>
.top-bar {
  position: relative;
  z-index: 20;
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-4);
  height: var(--ah-topbar-height);
  padding: 0 var(--ah-space-5);
  background: var(--ah-color-topbar);
  backdrop-filter: saturate(180%) blur(16px);
  -webkit-backdrop-filter: saturate(180%) blur(16px);
  border-bottom: 1px solid var(--ah-color-border);
}

.top-bar__left,
.top-bar__right {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  min-width: 0;
}

.top-bar__collapse {
  padding: var(--ah-space-1);
  color: var(--ah-color-text-secondary);
}

.top-bar__brand {
  display: inline-flex;
  align-items: center;
  gap: var(--ah-space-2);
  padding: 2px 6px;
  border-radius: var(--ah-radius-sm);
  color: var(--ah-color-text);
  transition: background-color var(--ah-duration-fast) var(--ah-ease);
}

.top-bar__brand:hover {
  background: var(--ah-color-hover);
  color: var(--ah-color-text);
}

.top-bar__logo {
  width: 26px;
  height: 26px;
  object-fit: contain;
  transition: transform var(--ah-duration) var(--ah-ease-spring);
}

.top-bar__brand:hover .top-bar__logo {
  transform: scale(1.08) rotate(-3deg);
}

.top-bar__brand-name {
  font-size: var(--ah-font-size-lg);
  font-weight: 700;
  letter-spacing: 0.01em;
  background: linear-gradient(120deg, var(--ah-color-text) 30%, var(--ah-color-brand) 100%);
  -webkit-background-clip: text;
  background-clip: text;
  color: transparent;
}

.top-bar__crumb {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  min-width: 0;
  padding-left: var(--ah-space-2);
  border-left: 1px solid var(--ah-color-border);
  height: 20px;
}

.top-bar__separator {
  color: var(--ah-color-text-muted);
}

.top-bar__title {
  color: var(--ah-color-text-secondary);
  font-weight: 500;
  font-size: var(--ah-font-size-sm);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.top-bar__search {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  height: 34px;
  padding: 0 var(--ah-space-3);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-full);
  background: var(--ah-color-card-muted);
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-sm);
  cursor: pointer;
  transition:
    border-color var(--ah-duration) var(--ah-ease),
    color var(--ah-duration) var(--ah-ease),
    background-color var(--ah-duration) var(--ah-ease),
    box-shadow var(--ah-duration) var(--ah-ease);
}

.top-bar__search:hover {
  color: var(--ah-color-text);
  border-color: var(--ah-color-brand);
  background: var(--ah-color-card);
  box-shadow: 0 0 0 3px var(--ah-color-hover);
}

.top-bar__quota {
  display: flex;
  align-items: center;
  gap: 6px;
  height: 34px;
  padding: 0 10px;
  color: var(--ah-color-text-secondary);
  background: var(--ah-color-card-muted);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-full);
  font-size: var(--ah-font-size-xs);
  cursor: default;
  transition:
    border-color var(--ah-duration) var(--ah-ease),
    color var(--ah-duration) var(--ah-ease);
}

.top-bar__quota :deep(.el-icon) {
  color: var(--ah-color-brand);
}

.top-bar__quota-label {
  color: var(--ah-color-text-muted);
}

.top-bar__quota-value {
  color: var(--ah-color-text);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.top-bar__quota-bar {
  width: 42px;
  height: 4px;
  overflow: hidden;
  background: var(--ah-color-border);
  border-radius: 999px;
}

.top-bar__quota-fill {
  display: block;
  height: 100%;
  background: var(--ah-color-brand);
  border-radius: 999px;
  transition: width 0.3s ease;
}

.top-bar__quota--warning {
  color: var(--ah-color-warning, #f59e0b);
}

.top-bar__quota--warning .top-bar__quota-fill {
  background: var(--ah-color-warning, #f59e0b);
}

.top-bar__quota--danger {
  color: var(--ah-color-danger, #d9534f);
  border-color: var(--ah-color-danger, #d9534f);
}

.top-bar__quota--danger .top-bar__quota-fill {
  background: var(--ah-color-danger, #d9534f);
}

.top-bar__kbd {
  padding: 0 6px;
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-xs);
  background: var(--ah-color-bg-elevated);
  color: var(--ah-color-text-muted);
  font-family: inherit;
  font-size: 10px;
  line-height: 16px;
}

.top-bar__portal {
  display: inline-flex;
  align-items: center;
  gap: var(--ah-space-2);
  height: 34px;
  padding: 0 var(--ah-space-3);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-full);
  background: var(--ah-color-card-muted);
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-sm);
  transition:
    border-color var(--ah-duration) var(--ah-ease),
    color var(--ah-duration) var(--ah-ease),
    background-color var(--ah-duration) var(--ah-ease);
}

.top-bar__portal:hover {
  color: var(--ah-color-text);
  border-color: var(--ah-color-brand);
  background: var(--ah-color-card);
}

.top-bar__portal :deep(.el-icon) {
  color: var(--ah-color-brand);
}

.top-bar__user {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  height: 38px;
  padding: 0 var(--ah-space-2) 0 4px;
  border: 1px solid transparent;
  border-radius: var(--ah-radius-full);
  background: transparent;
  color: var(--ah-color-text);
  cursor: pointer;
  transition:
    background-color var(--ah-duration-fast) var(--ah-ease),
    border-color var(--ah-duration-fast) var(--ah-ease);
}

.top-bar__user:hover {
  background: var(--ah-color-card-muted);
  border-color: var(--ah-color-border);
}

.top-bar__avatar {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  flex: 0 0 28px;
  overflow: hidden;
  border-radius: 50%;
  background: linear-gradient(135deg, #0e7490, #22d3ee);
  color: #ffffff;
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
  letter-spacing: 0.02em;
}

.top-bar__avatar-img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  border-radius: 50%;
}

.top-bar__user-name {
  max-width: 140px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--ah-font-size-sm);
}

.top-bar__user-arrow {
  color: var(--ah-color-text-muted);
}

.top-bar__login {
  font-size: var(--ah-font-size-sm);
}

@media (max-width: 1100px) {
  .top-bar__quota-label,
  .top-bar__quota-bar {
    display: none;
  }
}

@media (max-width: 820px) {
  .top-bar__search-text,
  .top-bar__kbd,
  .top-bar__portal-text,
  .top-bar__user-name {
    display: none;
  }

  .top-bar__search,
  .top-bar__portal {
    width: 34px;
    justify-content: center;
    padding: 0;
  }
}

/* 手机端：顶栏收紧，只保留品牌、通知、主题与账号入口 */
@media (max-width: 768px) {
  .top-bar {
    gap: var(--ah-space-2);
    padding: 0 var(--ah-space-3);
  }

  .top-bar__brand-name,
  .top-bar__crumb {
    display: none;
  }

  .top-bar__right {
    gap: var(--ah-space-2);
  }

  .top-bar__quota {
    display: none;
  }
}
</style>
