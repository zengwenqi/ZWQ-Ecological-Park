<script setup lang="ts">
/**
 * 日夜切换开关：复刻网页端 web-next/src/components/DayNightSwitch.vue 的星空/月亮动效。
 */
import { computed } from 'vue'
import { isDark as darkRef, toggleTheme } from './theme'

const isDark = computed(() => darkRef.value)

function toggle() {
  toggleTheme()
}
</script>

<template>
  <view class="dns-wrap" @tap="toggle">
    <view class="dns" :class="{ active: isDark }">
      <text class="dns__sr">{{ isDark ? '深色' : '浅色' }}</text>
    </view>
  </view>
</template>

<style scoped lang="scss">
/* 顶部工具条内统一用紧凑尺寸：外层 63×26，内部按 80×32 绘制后等比缩小 */
.dns-wrap {
  position: relative;
  flex: 0 0 auto;
  width: 63px;
  height: 26px;
}

.dns {
  position: absolute;
  left: 0;
  top: 0;
  width: 80px;
  height: 32px;
  transform: scale(0.78);
  transform-origin: left center;
  border-radius: 32px;
  overflow: hidden;
  background:
    radial-gradient(circle at 18% 15px, #fff, #fff 4px, transparent 4.5px, transparent),
    radial-gradient(circle at 35% 32px, #fff, #fff 1px, transparent 1.5px, transparent),
    radial-gradient(circle at 10% 50px, #fff, #fff 2px, transparent 2.5px, transparent),
    radial-gradient(circle at 25% 12px, #fff, #fff 2px, transparent 2.5px, transparent),
    radial-gradient(circle at 15% 35px, #fff, #fff 1px, transparent 1.5px, transparent),
    radial-gradient(circle at 30% 52px, #fff, #fff 3px, transparent 3.5px, transparent),
    radial-gradient(circle at 5% 22px, #fff, #fff 0.5px, transparent 1px, transparent),
    radial-gradient(circle at 25% 42px, #fff, #fff 0.5px, transparent 1px, transparent),
    radial-gradient(circle at 7% 25px, #fff, #fff 0.5px, transparent 1px, transparent),
    linear-gradient(90deg, #2b303e, #2b303e 50%, #5a81b4 50%, #5a81b4);
  background-repeat: no-repeat;
  background-size: 200% 100%;
  background-position: 100% 0;
  box-shadow:
    0 -1px 2px rgba(153, 153, 153, 0.45),
    inset 0 1px 2px rgba(51, 51, 51, 0.6),
    0 1.5px 1.5px rgba(255, 255, 238, 0.7),
    inset 0 -1px 2px rgba(221, 221, 221, 0.7);
  transition: background-position 500ms ease;
}

.dns::before,
.dns::after {
  content: '';
  position: absolute;
  transition:
    transform 500ms ease,
    translate 500ms ease,
    box-shadow 500ms ease,
    background 500ms ease;
}

.dns::before {
  width: 26px;
  height: 26px;
  border-radius: 50%;
  background: #e9cb50;
  inset: 3px;
  z-index: 1;
  box-shadow:
    0 0 2px #333,
    inset 1px 1px 1.5px #f8f4e4,
    inset -1px -1px 1.5px #665613;
}

.dns::after {
  width: 24px;
  height: 24px;
  inset: 4px;
  border-radius: 50%;
  box-shadow:
    2.5px 15px 0 2.5px #fff,
    16.25px 15px 0 1.25px #fff,
    23.75px 17.5px 0 2.5px #fff,
    33.75px 11.25px 0 1.25px #fff,
    42.5px 8.75px 0 2.5px #fff,
    48.75px -1.25px 0 2.5px #fff,
    -2.5px 0 0 12.5px rgba(255, 255, 255, 0.2),
    3.75px 0 0 12.5px rgba(255, 255, 255, 0.15),
    10px 0 0 12.5px rgba(255, 255, 255, 0.21),
    2.5px 10px 0 2.5px #abc1d9,
    17.5px 8.75px 0 2.5px #abc1d9,
    23.75px 10px 0 2.5px #abc1d9,
    33.75px 5px 0 2.5px #abc1d9,
    38.75px 3.75px 0 2.5px #abc1d9,
    47.5px -5px 0 2.5px #abc1d9;
}

.dns.active {
  background-position: 0 0;
}

.dns.active::before {
  translate: 48px;
  background:
    radial-gradient(circle at 50% 5px, #939aa5, #939aa5 1.625px, transparent 1.75px, transparent),
    radial-gradient(circle at 35% 11.25px, #939aa5, #939aa5 2.875px, transparent 3px, transparent),
    radial-gradient(circle at 72% 12.5px, #939aa5, #939aa5 2.125px, transparent 2.25px, transparent),
    radial-gradient(#cbcdda, #cbcdda);
}

.dns.active::after {
  transform: translate(48px);
  box-shadow:
    2.5px 15px 0 2.5px transparent,
    16.25px 15px 0 1.25px transparent,
    23.75px 17.5px 0 2.5px transparent,
    33.75px 11.25px 0 1.25px transparent,
    42.5px 8.75px 0 2.5px transparent,
    48.75px -1.25px 0 2.5px transparent,
    5px 0 0 25px rgba(255, 255, 255, 0.2),
    -7.5px 0 0 25px rgba(255, 255, 255, 0.15),
    -20px 0 0 25px rgba(255, 255, 255, 0.21),
    5px 20px 0 5px transparent,
    35px 17.5px 0 5px transparent,
    47.5px 20px 0 5px transparent,
    67.5px 10px 0 5px transparent,
    77.5px 7.5px 0 5px transparent,
    95px -10px 0 5px transparent;
}

.dns__sr {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip: rect(0 0 0 0);
  white-space: nowrap;
}
</style>
