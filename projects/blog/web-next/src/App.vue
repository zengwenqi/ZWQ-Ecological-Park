<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch, watchEffect } from 'vue';
import { useRoute } from 'vue-router';
import SiteHeader from '@/components/SiteHeader.vue';
import SiteFooter from '@/components/SiteFooter.vue';
import GlobalPlayer from '@/components/islands/GlobalPlayer.vue';
import WallpaperLayer from '@/components/WallpaperLayer.vue';
import CursorGlow from '@/components/CursorGlow.vue';
import { loadWallpaper } from '@/lib/wallpaper';

/**
 * 全站壳：DOM 结构与 BaseLayout.astro 同构。
 * SPA 内 .sheet / .player-host 持续存在，路由切换只替换 sheet-body 内容，
 * 播放器音频由 player store 的 window.__blogAudio 单例持有，天然跨页连续播放。
 */
const route = useRoute();

const bare = computed(() => route.meta.bare === true);
const flush = computed(() => route.meta.flush === true);
/** 顶栏文字是否用深色：滚动进入看板后切深色。背景始终透明 */
const headInk = ref(false);

watchEffect(() => {
  document.title = (route.meta.title as string) ?? '小站';
});

// ---------- 以下交互平移自 BaseLayout.astro 的内联脚本，去掉 astro:after-swap，改为路由钩子 ----------

// sheet 页：顶部壁纸透出用白字，滚动进入看板实底后切深色字。
// 首页 hero 是满屏壁纸，白字必须保持到滚过首屏（≈100vh）再切，不能在 44px 就变黑字导致「白图吞字」。
// bare 满屏页（留言墙壁纸、管理台内容）壁纸常驻，文字色固定：solidHeader 决定深色字与否。
const INK_AT = 44;
const syncHead = () => {
  if (bare.value) {
    headInk.value = route.meta.solidHeader === true;
    return;
  }
  const threshold = route.meta.hero === true
    ? Math.max(innerHeight - 120, INK_AT)
    : INK_AT;
  headInk.value = window.scrollY > threshold;
};

// 页面内自定义滚动条：滚动时浮现，静止后淡出
let railIdle: ReturnType<typeof setTimeout> | undefined;
let railRaf = 0;
const paintRail = () => {
  const rail = document.querySelector('[data-scroll-rail]');
  const thumb = rail?.querySelector('.scroll-thumb');
  if (!rail || !thumb) return;
  const doc = document.documentElement;
  const max = doc.scrollHeight - innerHeight;
  if (max <= 4) {
    rail.classList.remove('active');
    return;
  }
  const railH = rail.clientHeight;
  const h = Math.max(36, Math.round((railH * innerHeight) / doc.scrollHeight));
  const y = Math.round((doc.scrollTop / max) * (railH - h));
  (thumb as HTMLElement).style.height = `${h}px`;
  (thumb as HTMLElement).style.transform = `translate3d(0, ${y}px, 0)`;
};
const onRailScroll = () => {
  const rail = document.querySelector('[data-scroll-rail]');
  if (!rail) return;
  rail.classList.add('active');
  clearTimeout(railIdle);
  railIdle = setTimeout(() => rail.classList.remove('active'), 900);
  if (!railRaf) {
    railRaf = requestAnimationFrame(() => {
      railRaf = 0;
      paintRail();
    });
  }
};

// 元素进入视口时柔和上浮
const revealIO = new IntersectionObserver(
  (entries) => {
    for (const entry of entries) {
      if (!entry.isIntersecting) continue;
      entry.target.classList.add('is-in');
      revealIO.unobserve(entry.target);
    }
  },
  { rootMargin: '0px 0px -10% 0px', threshold: 0.08 }
);
const initReveal = () => {
  if (!matchMedia('(prefers-reduced-motion: reduce)').matches) {
    document.documentElement.classList.add('reveal-ready');
  }
  document.querySelectorAll('[data-reveal]').forEach((el) => {
    // 已在视口内或上方的元素直接显现，避免直接命中锚点时内容空白
    if (el.getBoundingClientRect().top < innerHeight * 0.92) {
      el.classList.add('is-in');
    } else {
      revealIO.observe(el);
    }
  });
  paintRail();
};

// 路由组件是懒加载的，挂载时间晚于路由切换的 nextTick；
// 用 DOM 变化补挂 reveal，否则新页面的 [data-reveal] 会一直停在透明状态
let revealTimer: ReturnType<typeof setTimeout> | undefined;
let revealDomObserver: MutationObserver | undefined;
const scheduleReveal = () => {
  clearTimeout(revealTimer);
  revealTimer = setTimeout(() => {
    if (document.querySelector('[data-reveal]:not(.is-in)')) {
      initReveal();
    } else {
      paintRail();
    }
  }, 40);
};

onMounted(() => {
  syncHead();
  void loadWallpaper();
  addEventListener('scroll', syncHead, { passive: true });
  addEventListener('resize', syncHead);
  addEventListener('scroll', onRailScroll, { passive: true });
  addEventListener('resize', paintRail);
  addEventListener('load', paintRail);

  initReveal();
  revealDomObserver = new MutationObserver(scheduleReveal);
  revealDomObserver.observe(document.body, { childList: true, subtree: true });
});

onBeforeUnmount(() => {
  removeEventListener('scroll', syncHead);
  removeEventListener('resize', syncHead);
  removeEventListener('scroll', onRailScroll);
  removeEventListener('resize', paintRail);
  removeEventListener('load', paintRail);
  revealIO.disconnect();
  revealDomObserver?.disconnect();
  clearTimeout(revealTimer);
});

// 路由切换：复位顶栏文字色、重新挂接 reveal（对应 astro:after-swap 的职责）
watch(
  () => route.path,
  async () => {
    headInk.value = bare.value && route.meta.solidHeader === true;
    await nextTick();
    syncHead();
    scheduleReveal();
  }
);
</script>

<template>
  <WallpaperLayer />
  <CursorGlow />
  <div class="scroll-rail" data-scroll-rail aria-hidden="true"><span class="scroll-thumb"></span></div>
  <SiteHeader v-if="route.meta.hideHeader !== true" :ink="headInk" />
  <main v-if="bare" class="bare" :class="{ 'bare-padless': route.meta.padless === true }">
    <RouterView v-slot="{ Component, route: view }">
      <Transition name="page" mode="out-in">
        <component :is="Component" :key="view.path" />
      </Transition>
    </RouterView>
  </main>
  <div v-else class="sheet" :class="{ flush, 'with-hero': route.meta.hero === true }">
    <div class="sheet-body">
      <RouterView v-slot="{ Component, route: view }">
        <Transition name="page" mode="out-in">
          <component :is="Component" :key="view.path" />
        </Transition>
      </RouterView>
    </div>
    <SiteFooter />
  </div>
  <!-- 全局播放器：SPA 内 DOM 天然跨路由保留 -->
  <div class="player-host">
    <GlobalPlayer />
  </div>
</template>
