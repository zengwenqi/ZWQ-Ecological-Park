<script setup lang="ts">
import { computed } from 'vue'
import type { Component } from 'vue'
import { useRoute } from 'vue-router'
import {
  Bell,
  ChatDotRound,
  Collection,
  Cpu,
  DataAnalysis,
  Document,
  Download,
  Folder,
  List,
  MagicStick,
  Odometer,
  Promotion,
  Setting,
  Share,
  Star,
  Tickets,
  Tools,
  User,
} from '@element-plus/icons-vue'
import { useAppStore } from '@/stores/app'
import { useAuthStore } from '@/stores/auth'

interface NavItem {
  path: string
  label: string
  icon: Component
}

const appStore = useAppStore()
const authStore = useAuthStore()
const route = useRoute()

const primaryItems: NavItem[] = [
  { path: '/chat', label: '对话', icon: ChatDotRound },
  { path: '/workspace', label: '工作空间', icon: Folder },
  { path: '/knowledge', label: '知识库', icon: Collection },
  { path: '/tools', label: '工具', icon: Tools },
  { path: '/memory', label: '记忆', icon: Cpu },
  { path: '/eval', label: '评测', icon: DataAnalysis },
  { path: '/workflow', label: '工作流', icon: Share },
  { path: '/dashboard', label: '数据看板', icon: Odometer },
  { path: '/notifications', label: '通知中心', icon: Bell },
  { path: '/exports', label: '导出中心', icon: Download },
  { path: '/models', label: '模型配置', icon: Star },
  { path: '/settings', label: '设置', icon: Setting },
]

const adminItems: NavItem[] = [
  { path: '/admin/audit-logs', label: '操作留痕', icon: List },
  { path: '/tools/audit', label: '调用审计', icon: Tickets },
  { path: '/admin/users', label: '用户管理', icon: User },
  { path: '/admin/prompts', label: 'Prompt 管理', icon: Document },
  { path: '/admin/announcements', label: '公告管理', icon: Promotion },
  { path: '/admin/models', label: '官方模型', icon: MagicStick },
  { path: '/admin/system', label: '系统自检', icon: Odometer },
]

const activeMenu = computed(() => {
  const path = route.path
  if (path.startsWith('/admin')) return path
  if (path.startsWith('/knowledge')) return '/knowledge'
  if (path.startsWith('/tools/audit')) return '/tools/audit'
  if (path.startsWith('/tools')) return '/tools'
  if (path.startsWith('/eval')) return '/eval'
  if (path.startsWith('/workflow')) return '/workflow'
  if (path.startsWith('/chat')) return '/chat'
  return path
})

const collapsed = computed(() => appStore.sidebarCollapsed)
</script>

<template>
  <aside class="side-nav" :class="{ 'side-nav--collapsed': collapsed }">
    <div v-if="!collapsed" class="side-nav__scroll">
      <div class="side-nav__group">
        <span class="side-nav__group-title">工作台</span>
        <el-menu
          :default-active="activeMenu"
          :collapse-transition="false"
          router
          class="side-nav__menu"
        >
          <el-menu-item v-for="item in primaryItems" :key="item.path" :index="item.path">
            <el-icon><component :is="item.icon" /></el-icon>
            <template #title>{{ item.label }}</template>
          </el-menu-item>
        </el-menu>
      </div>

      <div v-if="authStore.isAdmin" class="side-nav__group">
        <span class="side-nav__group-title">管理</span>
        <el-menu
          :default-active="activeMenu"
          :collapse-transition="false"
          router
          class="side-nav__menu"
        >
          <el-menu-item v-for="item in adminItems" :key="item.path" :index="item.path">
            <el-icon><component :is="item.icon" /></el-icon>
            <template #title>{{ item.label }}</template>
          </el-menu-item>
        </el-menu>
      </div>
    </div>
  </aside>
</template>

<style scoped>
.side-nav {
  position: relative;
  flex: 0 0 auto;
  width: var(--ah-sidenav-width);
  border-right: 1px solid var(--ah-color-border);
  background: var(--ah-color-bg-elevated);
  overflow: hidden;
  transition: width var(--ah-duration) var(--ah-ease-out);
  will-change: width;
}

.side-nav--collapsed {
  width: 0;
  border-right-color: transparent;
}

.side-nav__scroll {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-5);
  height: 100%;
  padding: var(--ah-space-4) var(--ah-space-2) var(--ah-space-6);
  overflow-x: hidden;
  overflow-y: auto;
}

.side-nav__group {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-1);
}

.side-nav__group-title {
  padding: 0 var(--ah-space-3) var(--ah-space-1);
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.08em;
  text-transform: uppercase;
  color: var(--ah-color-text-muted);
  animation: ah-fade-in var(--ah-duration) var(--ah-ease-out);
}

.side-nav__menu {
  width: 100%;
  border-right: none;
  background: transparent;
}

.side-nav__menu.el-menu--collapse {
  width: 100%;
}

.side-nav__menu :deep(.el-menu-item) {
  position: relative;
  height: 42px;
  margin: 2px 0;
  padding: 0 var(--ah-space-3) !important;
  border-radius: var(--ah-radius-md);
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-sm);
  transition:
    background-color var(--ah-duration-fast) var(--ah-ease),
    color var(--ah-duration-fast) var(--ah-ease),
    transform var(--ah-duration-fast) var(--ah-ease);
}

.side-nav__menu :deep(.el-menu-item:hover) {
  background: var(--ah-color-hover);
  color: var(--ah-color-text);
  transform: translateX(1px);
}

.side-nav__menu :deep(.el-menu-item.is-active) {
  background: linear-gradient(
    90deg,
    var(--ah-color-brand-soft) 0%,
    color-mix(in srgb, var(--ah-color-brand-soft) 32%, transparent) 100%
  );
  color: var(--ah-color-brand);
  font-weight: 600;
}

.side-nav__menu :deep(.el-menu-item.is-active)::before {
  content: '';
  position: absolute;
  left: 0;
  top: 50%;
  width: 3px;
  height: 18px;
  border-radius: var(--ah-radius-full);
  background: linear-gradient(180deg, var(--ah-color-accent), var(--ah-color-brand));
  transform: translateY(-50%);
  animation: ah-indicator-in var(--ah-duration) var(--ah-ease-spring);
}

.side-nav__menu :deep(.el-menu-item .el-icon) {
  transition: transform var(--ah-duration) var(--ah-ease-spring);
}

.side-nav__menu :deep(.el-menu-item:hover .el-icon) {
  transform: scale(1.08);
}

.side-nav__menu.el-menu--collapse :deep(.el-menu-item) {
  justify-content: center;
  padding: 0 !important;
}

.side-nav__menu.el-menu--collapse :deep(.el-menu-item .el-icon) {
  margin-right: 0;
}

.side-nav__hint {
  display: flex;
  align-items: center;
  justify-content: center;
  margin-top: auto;
  color: var(--ah-color-text-muted);
  opacity: 0.6;
}

@keyframes ah-indicator-in {
  from {
    opacity: 0;
    transform: translateY(-50%) scaleY(0.2);
  }
  to {
    opacity: 1;
    transform: translateY(-50%) scaleY(1);
  }
}

@keyframes ah-fade-in {
  from {
    opacity: 0;
  }
  to {
    opacity: 1;
  }
}
</style>
