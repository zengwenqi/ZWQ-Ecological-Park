import { createRouter, createWebHistory } from 'vue-router';
import { applySeo } from '@/utils/seo';

const router = createRouter({
  history: createWebHistory(),
  scrollBehavior(_to, _from, savedPosition) {
    return savedPosition ?? { top: 0 };
  },
  routes: [
    {
      path: '/',
      name: 'home',
      component: () => import('@/pages/HomeView.vue'),
      meta: {
        title: 'AgentHub · 个人开发者生态',
        description: '把做过的项目摆出来，让它们彼此可达。Agent 工作台、内容博客与统一身份。'
      }
    },
    {
      path: '/projects',
      name: 'projects',
      component: () => import('@/pages/ProjectsView.vue'),
      meta: {
        title: '项目 · AgentHub',
        description: 'AgentHub 生态里的作品：Agent 工作台、内容博客与更多长期维护的项目。'
      }
    },
    {
      path: '/projects/:id',
      name: 'project-detail',
      component: () => import('@/pages/ProjectDetailView.vue'),
      meta: {
        title: '项目详情 · AgentHub',
        description: '项目定位、技术栈与进入方式。'
      }
    },
    {
      path: '/ecosystem',
      name: 'ecosystem',
      component: () => import('@/pages/EcosystemView.vue'),
      meta: {
        title: '生态关系图 · AgentHub',
        description: '门户、Agent 工作台、博客与统一身份如何彼此连接。'
      }
    },
    {
      path: '/now',
      name: 'now',
      component: () => import('@/pages/NowView.vue'),
      meta: {
        title: '动态 · AgentHub',
        description: '正在做的事、最近的进展与完整时间线。'
      }
    },
    {
      path: '/lab',
      name: 'lab',
      component: () => import('@/pages/LabView.vue'),
      meta: {
        title: '实验室 · AgentHub',
        description: '技术栈、工具链与这个生态的工作方式。'
      }
    },
    {
      path: '/writing',
      name: 'writing',
      component: () => import('@/pages/WritingView.vue'),
      meta: {
        title: '文章 · AgentHub',
        description: '来自小站博客的技术与生活记录：Agent 工程、内容系统、身份与设计。'
      }
    },
    {
      path: '/about',
      name: 'about',
      component: () => import('@/pages/AboutView.vue'),
      meta: {
        title: '关于 · AgentHub',
        description: '关于这个生态：我在做什么、做过什么、接下来想做什么。'
      }
    },
    {
      path: '/admin',
      name: 'admin',
      component: () => import('@/pages/AdminView.vue'),
      meta: {
        title: '后台管理 · AgentHub',
        description: '维护站点文案、项目清单与媒体库。',
        admin: true
      }
    },
    {
      path: '/:pathMatch(.*)*',
      name: 'not-found',
      component: () => import('@/pages/NotFoundView.vue'),
      meta: {
        title: '页面不存在 · AgentHub',
        description: '这个地址没有对应的页面。'
      }
    }
  ]
});

router.afterEach((to) => {
  applySeo(
    (to.meta.title as string) || 'AgentHub',
    (to.meta.description as string) || 'AgentHub · 个人开发者生态'
  );
});

export default router;
