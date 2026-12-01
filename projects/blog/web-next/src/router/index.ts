import { createRouter, createWebHistory } from 'vue-router';

// 14 个业务路由 + 404，全部懒加载；meta 与 BaseLayout.astro 的 props 对应：
// bare=内容直接铺在壁纸上（满屏页文字色固定），solidHeader=满屏页顶栏深色字，
// flush=封面直接顶到看板顶部，hero=首页满屏壁纸区（with-hero 上提抽屉）。
// wallpaperScene=该页面使用的背景场景；未配置时由后端回退到 global 全站默认。
// 所有 sheet 页统一：顶部壁纸透出白字、滚动进白底切深色字。
const router = createRouter({
  history: createWebHistory(),
  scrollBehavior(to, _from, savedPosition) {
    if (savedPosition) return savedPosition;
    // 目录/锚点跳转：滚到目标标题，留出固定顶栏高度
    if (to.hash) return { el: to.hash, top: 84, behavior: 'smooth' };
    return { top: 0 };
  },
  routes: [
    {
      path: '/',
      name: 'home',
      component: () => import('@/pages/HomeView.vue'),
      meta: { title: '小站 · 记录技术与生活', hero: true, wallpaperScene: 'home' }
    },
    {
      path: '/posts/:slug',
      name: 'post',
      component: () => import('@/pages/PostView.vue'),
      meta: { title: '文章 · 小站', flush: true, wallpaperScene: 'reading' }
    },
    {
      path: '/tags',
      name: 'tags',
      component: () => import('@/pages/TagsView.vue'),
      meta: { title: '标签 · 小站', wallpaperScene: 'reading' }
    },
    {
      path: '/tags/:tag',
      name: 'tag',
      component: () => import('@/pages/TagView.vue'),
      meta: { title: '标签 · 小站', wallpaperScene: 'reading' }
    },
    {
      path: '/archive',
      name: 'archive',
      component: () => import('@/pages/ArchiveView.vue'),
      meta: { title: '归档 · 小站', wallpaperScene: 'reading' }
    },
    {
      // 独立搜索页已移除：搜索统一为顶栏搜索浮层，旧链接直接回首页
      path: '/search',
      redirect: '/'
    },
    {
      path: '/moments',
      name: 'moments',
      component: () => import('@/pages/MomentsView.vue'),
      meta: { title: '动态 · 小站', wallpaperScene: 'moments' }
    },
    {
      path: '/food',
      name: 'food',
      component: () => import('@/pages/FoodView.vue'),
      meta: { title: '食记 · 小站', wallpaperScene: 'food' }
    },
    {
      path: '/food/mine',
      name: 'food-mine',
      component: () => import('@/pages/FoodMineView.vue'),
      meta: { title: '我的食记 · 小站', wallpaperScene: 'food' }
    },
    {
      path: '/food/map',
      name: 'food-map',
      component: () => import('@/pages/FoodMapView.vue'),
      meta: { title: '味觉地图 · 小站', wallpaperScene: 'food' }
    },
    {
      path: '/food/album',
      name: 'food-album',
      component: () => import('@/pages/FoodAlbumView.vue'),
      meta: { title: '打卡相册 · 小站', wallpaperScene: 'food' }
    },
    {
      path: '/wall',
      name: 'wall',
      component: () => import('@/pages/WallView.vue'),
      meta: { title: '留言墙 · 小站', bare: true, padless: true, bg: '/images/hero.jpg', wallpaperScene: 'wall' }
    },
    {
      path: '/about',
      name: 'about',
      component: () => import('@/pages/AboutView.vue'),
      meta: { title: '关于 · 小站', wallpaperScene: 'about' }
    },
    {
      path: '/music',
      name: 'music',
      component: () => import('@/pages/MusicView.vue'),
      meta: { title: '音乐 · 小站', solidHeader: true, wallpaperScene: 'music' }
    },
    {
      path: '/me',
      name: 'me',
      component: () => import('@/pages/MeView.vue'),
      meta: { title: '个人中心 · 小站', solidHeader: true, wallpaperScene: 'space' }
    },
    {
      path: '/u/:id(\\d+)',
      name: 'author',
      component: () => import('@/pages/AuthorView.vue'),
      meta: { title: '作者 · 小站', wallpaperScene: 'about' }
    },
    {
      path: '/write',
      name: 'write',
      component: () => import('@/pages/WriteView.vue'),
      meta: { title: '投稿文章 · 小站', solidHeader: true, wallpaperScene: 'space' }
    },
    {
      path: '/login',
      name: 'login',
      component: () => import('@/pages/LoginView.vue'),
      meta: { title: '登录 · 小站', wallpaperScene: 'space' }
    },
    {
      path: '/auth/callback',
      name: 'auth-callback',
      component: () => import('@/pages/AuthCallbackView.vue'),
      meta: { title: '正在登录 · 小站', wallpaperScene: 'space' }
    },
    {
      path: '/admin',
      name: 'admin',
      component: () => import('@/pages/AdminView.vue'),
      // hideHeader：管理台自带顶栏/侧栏，隐藏站点公共导航
      meta: { title: '站长管理台 · 小站', bare: true, solidHeader: true, padless: true, hideHeader: true, wallpaperScene: 'global' }
    },
    {
      path: '/:pathMatch(.*)*',
      name: 'not-found',
      component: () => import('@/pages/NotFoundView.vue'),
      meta: { title: '页面不存在 · 小站', wallpaperScene: 'global' }
    }
  ]
});

export default router;
