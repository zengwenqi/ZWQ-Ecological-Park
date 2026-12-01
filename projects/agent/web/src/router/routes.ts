import type { RouteRecordRaw } from 'vue-router'
import type { UserRole } from '@/types/domain'
import AuthLayout from '@/layouts/AuthLayout.vue'
import AppLayout from '@/layouts/AppLayout.vue'

// 页面级懒加载，ECharts / Vue Flow 等重依赖留给各自页面再引入
const LoginView = () => import('@/views/auth/LoginView.vue')
const RegisterView = () => import('@/views/auth/RegisterView.vue')
const ForgotPasswordView = () => import('@/views/auth/ForgotPasswordView.vue')
const SsoCallbackView = () => import('@/views/auth/SsoCallbackView.vue')
const ChatView = () => import('@/views/chat/ChatView.vue')
const WorkspaceView = () => import('@/views/workspace/WorkspaceView.vue')
const KnowledgeListView = () => import('@/views/knowledge/KnowledgeListView.vue')
const KnowledgeDetailView = () => import('@/views/knowledge/KnowledgeDetailView.vue')
const ToolCenterView = () => import('@/views/tools/ToolCenterView.vue')
const ToolAuditView = () => import('@/views/tools/ToolAuditView.vue')
const AuditTrailView = () => import('@/views/admin/AuditTrailView.vue')
const MemoryView = () => import('@/views/memory/MemoryView.vue')
const EvalView = () => import('@/views/eval/EvalView.vue')
const EvalReportView = () => import('@/views/eval/EvalReportView.vue')
const DashboardView = () => import('@/views/dashboard/DashboardView.vue')
const AdminUsersView = () => import('@/views/admin/AdminUsersView.vue')
const PromptAdminView = () => import('@/views/admin/PromptAdminView.vue')
const AdminAnnouncementView = () => import('@/views/admin/AdminAnnouncementView.vue')
const AdminSystemView = () => import('@/views/admin/AdminSystemView.vue')
const AdminModelsView = () => import('@/views/admin/AdminModelsView.vue')
const MyModelsView = () => import('@/views/models/MyModelsView.vue')
const SettingsView = () => import('@/views/settings/SettingsView.vue')
const WorkflowListView = () => import('@/views/workflow/WorkflowListView.vue')
const WorkflowEditorView = () => import('@/views/workflow/WorkflowEditorView.vue')
const NotificationView = () => import('@/views/notification/NotificationView.vue')
const ExportView = () => import('@/views/export/ExportView.vue')
const SharedConversationView = () => import('@/views/shared/SharedConversationView.vue')
const ForbiddenView = () => import('@/views/error/ForbiddenView.vue')
const NotFoundView = () => import('@/views/error/NotFoundView.vue')

declare module 'vue-router' {
  interface RouteMeta {
    title: string
    requiresAuth?: boolean
    roles?: UserRole[]
    layout?: 'auth' | 'app' | 'canvas'
    /** false 时内容区不套纯色地板背景（对话、工作空间、画布页） */
    floor?: boolean
  }
}

export const routes: RouteRecordRaw[] = [
  {
    path: '/login',
    component: AuthLayout,
    children: [
      {
        path: '',
        name: 'login',
        component: LoginView,
        meta: { title: '登录', layout: 'auth' },
      },
    ],
  },
  {
    path: '/auth/callback',
    component: AuthLayout,
    children: [
      {
        path: '',
        name: 'sso-callback',
        component: SsoCallbackView,
        meta: { title: '统一身份登录', layout: 'auth' },
      },
    ],
  },
  {
    path: '/register',
    component: AuthLayout,
    children: [
      {
        path: '',
        name: 'register',
        component: RegisterView,
        meta: { title: '注册', layout: 'auth' },
      },
    ],
  },
  {
    path: '/forgot-password',
    component: AuthLayout,
    children: [
      {
        path: '',
        name: 'forgot-password',
        component: ForgotPasswordView,
        meta: { title: '找回密码', layout: 'auth' },
      },
    ],
  },
  {
    path: '/shared/:token',
    name: 'shared-conversation',
    component: SharedConversationView,
    meta: { title: '会话分享' },
  },
  {
    path: '/',
    component: AppLayout,
    children: [
      { path: '', redirect: '/chat' },
      {
        path: 'chat',
        name: 'chat',
        component: ChatView,
        meta: { title: '对话', requiresAuth: true, layout: 'app', floor: false },
      },
      {
        path: 'chat/:id',
        name: 'chat-detail',
        component: ChatView,
        meta: { title: '对话', requiresAuth: true, layout: 'app', floor: false },
      },
      {
        path: 'workspace',
        name: 'workspace',
        component: WorkspaceView,
        meta: { title: '工作空间', requiresAuth: true, layout: 'app', floor: false },
      },
      {
        path: 'knowledge',
        name: 'knowledge',
        component: KnowledgeListView,
        meta: { title: '知识库', requiresAuth: true, layout: 'app' },
      },
      {
        path: 'knowledge/:id',
        name: 'knowledge-detail',
        component: KnowledgeDetailView,
        meta: { title: '知识库详情', requiresAuth: true, layout: 'app' },
      },
      {
        path: 'tools',
        name: 'tools',
        component: ToolCenterView,
        meta: { title: '工具中心', requiresAuth: true, layout: 'app' },
      },
      {
        path: 'tools/audit',
        name: 'tool-audit',
        component: ToolAuditView,
        meta: { title: '调用审计', requiresAuth: true, roles: ['admin'], layout: 'app' },
      },
      {
        path: 'memory',
        name: 'memory',
        component: MemoryView,
        meta: { title: '记忆管理', requiresAuth: true, layout: 'app' },
      },
      {
        path: 'eval',
        name: 'eval',
        component: EvalView,
        meta: { title: '评测中心', requiresAuth: true, layout: 'app' },
      },
      {
        path: 'eval/runs/:runId',
        name: 'eval-report',
        component: EvalReportView,
        meta: { title: '评测报告', requiresAuth: true, layout: 'app' },
      },
      {
        path: 'workflow',
        name: 'workflow',
        component: WorkflowListView,
        meta: { title: '工作流', requiresAuth: true, layout: 'app' },
      },
      {
        path: 'workflow/:id/edit',
        name: 'workflow-editor',
        component: WorkflowEditorView,
        meta: { title: '工作流编辑器', requiresAuth: true, layout: 'canvas', floor: false },
      },
      {
        path: 'dashboard',
        name: 'dashboard',
        component: DashboardView,
        meta: { title: '数据看板', requiresAuth: true, layout: 'app' },
      },
      {
        path: 'settings',
        name: 'settings',
        component: SettingsView,
        meta: { title: '设置', requiresAuth: true, layout: 'app' },
      },
      {
        path: 'notifications',
        name: 'notifications',
        component: NotificationView,
        meta: { title: '通知中心', requiresAuth: true, layout: 'app' },
      },
      {
        path: 'exports',
        name: 'exports',
        component: ExportView,
        meta: { title: '导出中心', requiresAuth: true, layout: 'app' },
      },
      {
        path: 'models',
        name: 'models',
        component: MyModelsView,
        meta: { title: '模型配置', requiresAuth: true, layout: 'app' },
      },
      {
        path: 'admin/audit-logs',
        name: 'admin-audit-logs',
        component: AuditTrailView,
        meta: { title: '操作留痕', requiresAuth: true, roles: ['admin'], layout: 'app' },
      },
      {
        path: 'admin/users',
        name: 'admin-users',
        component: AdminUsersView,
        meta: { title: '用户管理', requiresAuth: true, roles: ['admin'], layout: 'app' },
      },
      {
        path: 'admin/prompts',
        name: 'admin-prompts',
        component: PromptAdminView,
        meta: { title: 'Prompt 管理', requiresAuth: true, roles: ['admin'], layout: 'app' },
      },
      {
        path: 'admin/announcements',
        name: 'admin-announcements',
        component: AdminAnnouncementView,
        meta: { title: '公告管理', requiresAuth: true, roles: ['admin'], layout: 'app' },
      },
      {
        path: 'admin/system',
        name: 'admin-system',
        component: AdminSystemView,
        meta: { title: '系统自检', requiresAuth: true, roles: ['admin'], layout: 'app' },
      },
      {
        path: 'admin/models',
        name: 'admin-models',
        component: AdminModelsView,
        meta: { title: '官方模型', requiresAuth: true, roles: ['admin'], layout: 'app' },
      },
      {
        path: '403',
        name: 'forbidden',
        component: ForbiddenView,
        meta: { title: '无权限', layout: 'app' },
      },
      {
        path: '404',
        name: 'not-found',
        component: NotFoundView,
        meta: { title: '页面不存在', layout: 'app' },
      },
      {
        path: ':pathMatch(.*)*',
        name: 'catch-all',
        component: NotFoundView,
        meta: { title: '页面不存在', layout: 'app' },
      },
    ],
  },
]
