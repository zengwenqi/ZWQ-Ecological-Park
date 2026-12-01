<script setup lang="ts">
/**
 * 日夜切换开关：与博客站保持同一套交互与动效。
 * v-model 绑定 isDark（true = 深色）。
 */
import { computed } from 'vue';

const props = withDefaults(
  defineProps<{
    modelValue: boolean;
    /** 缩小比例，用于顶栏紧凑布局 */
    compact?: boolean;
    label?: string;
  }>(),
  { compact: true, label: '切换明暗主题' }
);

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void;
  (e: 'change', value: boolean): void;
}>();

const active = computed(() => props.modelValue === true);

function toggle() {
  const next = !active.value;
  emit('update:modelValue', next);
  emit('change', next);
}
</script>

<template>
  <button
    type="button"
    class="day-night-switch"
    :class="{ active, compact }"
    :aria-label="label"
    :aria-pressed="active"
    :title="active ? '切换到浅色模式' : '切换到深色模式'"
    @click="toggle"
  >
    <span class="dns-sr">{{ active ? '深色' : '浅色' }}</span>
  </button>
</template>

<style scoped>
.day-night-switch {
  position: relative;
  flex: 0 0 auto;
  width: 80px;
  height: 32px;
  padding: 0;
  border: 0;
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
  border-radius: 32px;
  box-shadow:
    0 -1px 2px rgba(153, 153, 153, 0.45),
    inset 0 1px 2px rgba(51, 51, 51, 0.6),
    0 1.5px 1.5px rgba(255, 255, 238, 0.7),
    inset 0 -1px 2px rgba(221, 221, 221, 0.7);
  cursor: pointer;
  overflow: hidden;
  transition: background-position 500ms ease, transform 200ms var(--ease-out), scale 300ms var(--ease-pop);
  vertical-align: middle;
}

.day-night-switch:hover {
  scale: 1.04;
}

.day-night-switch:active {
  scale: 0.96;
}

.day-night-switch.compact {
  transform: scale(0.78);
  margin: 0 -6px;
}

.day-night-switch::before,
.day-night-switch::after {
  content: '';
  position: absolute;
  transition: transform 500ms ease, translate 500ms ease, box-shadow 500ms ease, background 500ms ease;
}

.day-night-switch::before {
  width: 26px;
  height: 26px;
  border-radius: 50%;
  background: #e9cb50;
  inset: 3px;
  box-shadow:
    0 0 2px #333,
    inset 1px 1px 1.5px #f8f4e4,
    inset -1px -1px 1.5px #665613;
  z-index: 1;
}

.day-night-switch::after {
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

.day-night-switch:hover::before {
  filter: contrast(90%) brightness(110%);
  scale: 1.05;
}

.day-night-switch.active {
  background-position: 0 0;
}

.day-night-switch.active::before {
  translate: 48px;
  background:
    radial-gradient(circle at 50% 5px, #939aa5, #939aa5 1.625px, transparent 1.75px, transparent),
    radial-gradient(circle at 35% 11.25px, #939aa5, #939aa5 2.875px, transparent 3px, transparent),
    radial-gradient(circle at 72% 12.5px, #939aa5, #939aa5 2.125px, transparent 2.25px, transparent),
    radial-gradient(#cbcdda, #cbcdda);
}

.day-night-switch.active::after {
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

.dns-sr {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip: rect(0 0 0 0);
  white-space: nowrap;
}

@media (max-width: 420px) {
  .day-night-switch.compact {
    transform: scale(0.62);
    margin: 0 -14px;
  }
}
</style>
