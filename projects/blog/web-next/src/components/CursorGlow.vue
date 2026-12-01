<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue';

/**
 * 全站鼠标柔光：一层跟随指针的氛围光斑。
 * fixed 全屏、pointer-events:none，层级放在壁纸之上、看板之下——
 * 壁纸透出的区域（首页 hero、满屏页）能看到光晕流动，正文实色区自然被盖住不影响阅读。
 * 用 rAF 缓动追随指针，光斑带一点"拖尾"的流动感，而不是硬贴鼠标。
 */
const el = ref<HTMLElement | null>(null);
const HALF = 340; // 光斑半径（元素 680px）
const enabled = ref(false);

let raf = 0;
let x = 0;
let y = 0;
let tx = 0;
let ty = 0;

function onMove(event: MouseEvent) {
  tx = event.clientX;
  ty = event.clientY;
}

function loop() {
  x += (tx - x) * 0.14;
  y += (ty - y) * 0.14;
  if (el.value) {
    el.value.style.transform = `translate3d(${(x - HALF).toFixed(1)}px, ${(y - HALF).toFixed(1)}px, 0)`;
  }
  raf = requestAnimationFrame(loop);
}

onMounted(() => {
  // 尊重减弱动效偏好；触屏设备没有鼠标跟随的意义，直接不渲染
  if (matchMedia('(prefers-reduced-motion: reduce)').matches) return;
  if (!matchMedia('(hover: hover) and (pointer: fine)').matches) return;
  enabled.value = true;
  x = tx = innerWidth / 2;
  y = ty = innerHeight * 0.42;
  addEventListener('mousemove', onMove, { passive: true });
  raf = requestAnimationFrame(loop);
});

onBeforeUnmount(() => {
  removeEventListener('mousemove', onMove);
  cancelAnimationFrame(raf);
});
</script>

<template>
  <div v-if="enabled" ref="el" class="cursor-glow" aria-hidden="true"></div>
</template>

<style scoped>
.cursor-glow {
  position: fixed;
  top: 0;
  left: 0;
  width: 680px;
  height: 680px;
  z-index: 1;
  border-radius: 50%;
  background: radial-gradient(
    circle,
    rgba(255, 255, 255, 0.09) 0%,
    rgba(255, 255, 255, 0.035) 40%,
    rgba(255, 255, 255, 0) 68%
  );
  pointer-events: none;
  will-change: transform;
}
</style>
