<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Expand } from '@element-plus/icons-vue'
import AnnouncementBar from '@/components/layout/AnnouncementBar.vue'
import GlobalSearch from '@/components/layout/GlobalSearch.vue'
import MobileUnsupported from '@/components/layout/MobileUnsupported.vue'
import SideNav from '@/components/layout/SideNav.vue'
import StatusBar from '@/components/layout/StatusBar.vue'
import TopBar from '@/components/layout/TopBar.vue'
import { useGlobalSearch } from '@/composables/useGlobalSearch'
import { useIsMobile } from '@/composables/useIsMobile'
import { useNotifications } from '@/composables/useNotifications'
import { useAppStore } from '@/stores/app'

const appStore = useAppStore()
const route = useRoute()
const router = useRouter()
const isMobile = useIsMobile()
const isCanvas = computed(() => route.meta.layout === 'canvas')

/** 除对话、工作空间、画布页外，内容区套一层纯色地板背景 */
const hasFloor = computed(() => !isCanvas.value && route.meta.floor !== false)

/** 移动端仅放行登录后的基础页面，其余模块统一给出提示 */
const MOBILE_SUPPORTED_PREFIXES = ['/chat', '/settings', '/notifications']
const isMobileSupported = computed(() =>
  MOBILE_SUPPORTED_PREFIXES.some((prefix) => route.path === prefix || route.path.startsWith(`${prefix}/`)),
)

/**
 * /chat 与 /chat/:id 共用同一个 ChatView 实例，切换会话时只刷新右侧消息区，
 * 不做整页重建（否则左侧会话列表、输入态、滚动位置都会被重置）。
 */
function viewKey(current: { name?: unknown; path: string }): string {
  return current.name === 'chat' || current.name === 'chat-detail' ? 'chat' : current.path
}

const { toggle } = useGlobalSearch()
const { startPolling, stopPolling } = useNotifications()

/** Ctrl/Cmd + K 打开全局搜索，画布页不拦截，避免与编辑器快捷键冲突 */
function onKeydown(event: KeyboardEvent): void {
  if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k' && !isCanvas.value) {
    event.preventDefault()
    toggle()
    return
  }
  /** T-20：Ctrl/Cmd + N 新建会话；会话页由 ChatView 直接新建，其它页面跳转后新建 */
  if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'n' && !isCanvas.value) {
    event.preventDefault()
    if (route.path !== '/chat') {
      void router.push({ path: '/chat', query: { new: '1' } })
    }
  }
}

onMounted(() => {
  window.addEventListener('keydown', onKeydown)
  startPolling()
})
onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKeydown)
  stopPolling()
})
</script>

<template>
  <div class="app-layout">
    <TopBar />
    <AnnouncementBar v-if="!isCanvas" />
    <div class="app-layout__body">
      <SideNav v-if="!isCanvas && !isMobile" />
      <!-- 侧栏完全收起后，仅保留这个贴边把手用于重新展开 -->
      <button
        v-if="!isCanvas && !isMobile && appStore.sidebarCollapsed"
        type="button"
        class="app-layout__nav-handle"
        aria-label="展开侧栏"
        @click="appStore.toggleSidebar()"
      >
        <el-icon :size="14"><Expand /></el-icon>
      </button>
      <main class="app-layout__main">
        <MobileUnsupported v-if="isMobile && !isCanvas && !isMobileSupported" />
        <div v-else class="app-layout__page" :class="{ 'app-layout__page--floor': hasFloor }">
          <router-view v-slot="{ Component, route: current }">
            <transition name="fade-slide" mode="out-in">
              <!-- 缓存对话页，切到其它模块再返回时草稿与进行中的生成不会丢失 -->
              <keep-alive :include="['ChatView']">
                <component :is="Component" :key="viewKey(current)" />
              </keep-alive>
            </transition>
          </router-view>
        </div>
      </main>
    </div>
    <StatusBar v-if="!isCanvas && !isMobile" />
    <GlobalSearch />
  </div>
</template>

<style scoped>
.app-layout {
  position: relative;
  display: flex;
  flex-direction: column;
  height: 100%;
  background: var(--ah-color-bg);
  isolation: isolate;
}

.app-layout::before {
  content: '';
  position: absolute;
  inset: 0;
  z-index: -1;
  background: var(--ah-color-bg-glow);
  pointer-events: none;
}

.app-layout__body {
  position: relative;
  flex: 1 1 auto;
  display: flex;
  min-height: 0;
}

.app-layout__nav-handle {
  position: absolute;
  left: 0;
  top: 50%;
  z-index: 18;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 56px;
  padding: 0;
  border: 1px solid var(--ah-color-border);
  border-left: none;
  border-radius: 0 var(--ah-radius-md) var(--ah-radius-md) 0;
  background: var(--ah-color-bg-elevated);
  color: var(--ah-color-text-secondary);
  cursor: pointer;
  transform: translateY(-50%);
  box-shadow: var(--ah-shadow-sm);
  transition:
    color var(--ah-duration-fast) var(--ah-ease),
    background-color var(--ah-duration-fast) var(--ah-ease),
    box-shadow var(--ah-duration-fast) var(--ah-ease);
}

.app-layout__nav-handle:hover {
  color: var(--ah-color-brand);
  background: var(--ah-color-card);
  box-shadow: var(--ah-shadow-md);
}

.app-layout__main {
  flex: 1 1 auto;
  min-width: 0;
  overflow: auto;
  scroll-behavior: smooth;
}

/* 无地板页面（对话/工作空间）该容器透明化，不影响既有布局 */
.app-layout__page {
  display: contents;
}

/* 纯色地板：内容像摆在一块台面上，与侧栏、顶栏、状态栏留出间距 */
.app-layout__page--floor {
  display: block;
  min-height: calc(100% - 28px);
  margin: 14px;
  background: var(--ah-color-card-muted);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
  box-shadow: var(--ah-shadow-xs);
}
</style>
