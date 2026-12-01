<script setup lang="ts">
/**
 * 轻量氛围粒子：纯 CSS 动画，不依赖 canvas，滚动/主题切换都无额外开销。
 * 用于首屏 hero、留言墙等需要「活着」的感觉的场景。
 */
import { computed } from 'vue';

const props = withDefaults(
  defineProps<{
    count?: number;
    /** 浅色背景时用深色粒子 */
    dark?: boolean;
    prefix?: string;
  }>(),
  { count: 18, dark: false, prefix: 'p' }
);

const particles = computed(() =>
  Array.from({ length: props.count }, (_, i) => {
    const seed = (i * 9301 + 49297) % 233280;
    const rand = seed / 233280;
    const seed2 = ((i + 7) * 7919 + 104729) % 233280;
    const rand2 = seed2 / 233280;
    return {
      id: i,
      left: `${(rand * 100).toFixed(2)}%`,
      size: `${(2 + rand2 * 4).toFixed(1)}px`,
      delay: `${(rand * 14).toFixed(2)}s`,
      duration: `${(9 + rand2 * 12).toFixed(1)}s`,
      drift: `${((rand2 - 0.5) * 120).toFixed(0)}px`,
      opacity: (0.18 + rand2 * 0.5).toFixed(2)
    };
  })
);
</script>

<template>
  <div class="particles" :class="{ 'is-dark': dark }" aria-hidden="true">
    <span
      v-for="p in particles"
      :key="p.id"
      class="particle"
      :style="{
        left: p.left,
        width: p.size,
        height: p.size,
        animationDelay: p.delay,
        animationDuration: p.duration,
        '--drift': p.drift,
        '--p-opacity': p.opacity
      }"
    ></span>
  </div>
</template>

<style scoped>
.particles {
  position: absolute;
  inset: 0;
  overflow: hidden;
  pointer-events: none;
  z-index: 0;
}
.particle {
  position: absolute;
  bottom: -20px;
  border-radius: 50%;
  background: #fff;
  box-shadow: 0 0 8px rgba(255, 255, 255, 0.75);
  opacity: 0;
  animation-name: float-up;
  animation-timing-function: linear;
  animation-iteration-count: infinite;
  will-change: transform, opacity;
}
.particles.is-dark .particle {
  background: #2b2b2b;
  box-shadow: 0 0 8px rgba(0, 0, 0, 0.16);
}
@keyframes float-up {
  0% {
    transform: translate3d(0, 0, 0) scale(0.7);
    opacity: 0;
  }
  12% {
    opacity: var(--p-opacity);
  }
  80% {
    opacity: var(--p-opacity);
  }
  100% {
    transform: translate3d(var(--drift), -105vh, 0) scale(1.1);
    opacity: 0;
  }
}
@media (prefers-reduced-motion: reduce) {
  .particle {
    animation: none;
    opacity: 0.18;
  }
}
</style>
