import { createRouter, createWebHistory } from 'vue-router';
import { loadSession, session } from './session';

const router = createRouter({
  history: createWebHistory(),
  scrollBehavior: () => ({ top: 0 }),
  routes: [
    { path: '/', name: 'home', component: () => import('./views/HomeView.vue'), meta: { title: 'AgentHub 身份中心' } },
    { path: '/login', name: 'login', component: () => import('./views/LoginView.vue'), meta: { title: '登录 · 身份中心' } },
    { path: '/register', name: 'register', component: () => import('./views/RegisterView.vue'), meta: { title: '创建账号 · 身份中心' } },
    { path: '/forgot-password', name: 'forgot-password', component: () => import('./views/ForgotPasswordView.vue'), meta: { title: '找回密码 · 身份中心' } },
    { path: '/authorize', name: 'authorize', component: () => import('./views/AuthorizeView.vue'), meta: { title: '确认授权 · 身份中心', bare: true } },
    { path: '/account', name: 'account', component: () => import('./views/AccountView.vue'), meta: { title: '账号中心 · 身份中心', auth: true } },
    { path: '/admin', name: 'admin', component: () => import('./views/AdminView.vue'), meta: { title: '管理台 · 身份中心', auth: true, admin: true } },
    { path: '/oops', name: 'oops', component: () => import('./views/OopsView.vue'), meta: { title: '出了点问题 · 身份中心' } },
    { path: '/:pathMatch(.*)*', name: 'not-found', component: () => import('./views/OopsView.vue'), meta: { title: '页面不存在 · 身份中心' } }
  ]
});

router.beforeEach(async (to) => {
  if (session.loading) {
    await loadSession();
  }
  if (to.meta.auth && !session.loggedIn) {
    return { name: 'login', query: { redirect: to.fullPath } };
  }
  if (to.meta.admin && session.user?.role !== 'admin') {
    return { name: 'home' };
  }
  return true;
});

router.afterEach((to) => {
  const title = (to.meta.title as string) || 'AgentHub 身份中心';
  document.title = title;
});

export default router;
