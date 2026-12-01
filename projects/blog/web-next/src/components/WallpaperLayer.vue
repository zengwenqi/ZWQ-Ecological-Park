<script setup lang="ts">
import { computed, watch } from 'vue';
import { useRoute } from 'vue-router';
import {
  DEFAULT_WALLPAPER,
  WALL_BG,
  loadWallpaper,
  normalizeScene,
  wallpaperFor,
  wallpaperVersion
} from '@/lib/wallpaper';

/**
 * 全站固定壁纸层：按当前路由的场景取后台配置。
 * 后台配置了场景背景就用它；该场景未配置时后端已回退全站默认；再没有用本地图。
 * 视频只作氛围背景，muted + autoplay + loop + playsinline 强制静音。
 */
const route = useRoute();

const scene = computed(() => normalizeScene(route.meta.wallpaperScene as string | undefined));
const wp = computed(() => wallpaperFor(scene.value));
const mono = computed(() => wp.value?.tone === 'mono');

const localBg = computed(() => {
  const metaBg = route.meta.bg as string | undefined;
  if (metaBg) return metaBg;
  return scene.value === 'wall' ? WALL_BG : DEFAULT_WALLPAPER;
});

const imageUrl = computed(() => {
  const current = wp.value;
  return current && current.type !== 'video' && current.url ? current.url : localBg.value;
});
const showVideo = computed(() => !!wp.value && wp.value.type === 'video' && !!wp.value.url);
const videoUrl = computed(() => wp.value?.url ?? '');
const videoPoster = computed(() => wp.value?.coverUrl || localBg.value);

// 场景切换或后台改配置（版本号变化）都要重新拉取，避免首页配图后当前页面不刷新
watch([scene, wallpaperVersion], ([next]) => { void loadWallpaper(next); }, { immediate: true });
</script>

<template>
  <div class="wallpaper" :class="[`wallpaper--${scene}`, { 'is-mono': mono }]" aria-hidden="true">
    <!-- 静音氛围视频：muted 为硬性属性，循环铺底，不接管任何声音 -->
    <video
      v-if="showVideo"
      class="wp-video"
      :class="{ 'is-mono': mono }"
      :src="videoUrl"
      :poster="videoPoster"
      autoplay
      muted
      loop
      playsinline
      preload="auto"
      disablepictureinpicture
    ></video>
    <div
      v-else
      class="wp-image"
      :class="{ 'is-mono': mono }"
      :style="{ backgroundImage: `url('${imageUrl}')` }"
    ></div>
  </div>
</template>

<style scoped>
.wp-image,
.wp-video {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
}

.wp-image {
  background-position: center;
  background-size: cover;
  background-repeat: no-repeat;
}

.wp-video {
  object-fit: cover;
  object-position: center;
}

/* 灰阶只作用于显式选择 mono 的背景；留言墙默认保留原图彩色 */
.is-mono {
  filter: grayscale(1) contrast(1.02) brightness(0.94);
}

/* 留言墙：轻一点的粉紫遮罩，让彩色樱花湖景透出来，同时托住白色文字 */
.wallpaper--wall::after {
  background: linear-gradient(
    180deg,
    rgba(52, 26, 66, 0.34) 0%,
    rgba(52, 26, 66, 0.12) 42%,
    rgba(52, 26, 66, 0.36) 100%
  );
}

.wallpaper--wall:not(.is-mono) .wp-image,
.wallpaper--wall:not(.is-mono) .wp-video {
  filter: saturate(1.06);
}
</style>
