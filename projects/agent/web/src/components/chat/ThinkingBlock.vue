<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'

const props = defineProps<{
  /** 推理模型输出的思考内容，普通模型为空时不应渲染本组件 */
  content: string
  /** 仍在输出思考内容；正式回答开始后变为 false */
  streaming?: boolean
}>()

/** 用户在本次思考过程中手动切换过，就不再自动收起，避免打断阅读 */
let userToggled = false
const open = ref(Boolean(props.streaming))
const bodyRef = ref<HTMLDivElement | null>(null)

watch(
  () => props.streaming,
  (value) => {
    if (value) {
      userToggled = false
      open.value = true
      return
    }
    if (!userToggled) {
      open.value = false
    }
  },
)

watch(
  () => props.content,
  () => {
    if (!props.streaming || !open.value) {
      return
    }
    void nextTick(() => {
      const el = bodyRef.value
      if (el) {
        el.scrollTop = el.scrollHeight
      }
    })
  },
)

function toggle(): void {
  userToggled = true
  open.value = !open.value
}

const label = computed(() => (props.streaming ? '正在思考' : '思考过程'))
const summary = computed(() => `${props.content.length} 字`)
</script>

<template>
  <section class="thinking" :class="{ 'thinking--active': streaming, 'thinking--open': open }">
    <button
      type="button"
      class="thinking__head"
      :aria-expanded="open"
      :title="open ? '收起思考过程' : '展开思考过程'"
      @click="toggle"
    >
      <span class="thinking__icon" aria-hidden="true">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6">
          <path
            stroke-linecap="round"
            stroke-linejoin="round"
            d="M12 3l1.7 4.3L18 9l-4.3 1.7L12 15l-1.7-4.3L6 9l4.3-1.7L12 3z"
          />
          <path stroke-linecap="round" d="M18.5 15.5l.8 2 2 .8-2 .8-.8 2-.8-2-2-.8 2-.8.8-2z" />
        </svg>
      </span>
      <span class="thinking__label">{{ label }}</span>
      <span v-if="streaming" class="thinking__dots" aria-hidden="true">
        <i></i><i></i><i></i>
      </span>
      <span v-else class="thinking__meta">{{ summary }}</span>
      <svg
        class="thinking__chevron"
        viewBox="0 0 16 16"
        fill="none"
        stroke="currentColor"
        stroke-width="1.6"
        aria-hidden="true"
      >
        <path stroke-linecap="round" stroke-linejoin="round" d="M4 6l4 4 4-4" />
      </svg>
    </button>
    <div class="thinking__collapse">
      <div class="thinking__clip">
        <div ref="bodyRef" class="thinking__body">{{ content }}</div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.thinking {
  margin-bottom: var(--ah-space-2);
  overflow: hidden;
  border: 1px solid transparent;
  border-radius: var(--ah-radius-md);
  background: var(--ah-color-card-muted);
  transition:
    border-color var(--ah-duration) var(--ah-ease-out),
    background-color var(--ah-duration) var(--ah-ease-out);
}

.thinking--active {
  border-color: var(--ah-color-brand-soft);
}

.thinking__head {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  width: 100%;
  padding: 9px var(--ah-space-3);
  font-family: inherit;
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text-secondary);
  text-align: left;
  background: transparent;
  border: none;
  cursor: pointer;
  transition:
    color var(--ah-duration-fast) var(--ah-ease),
    background-color var(--ah-duration-fast) var(--ah-ease);
}

.thinking__head:hover {
  color: var(--ah-color-brand);
  background: var(--ah-color-hover);
}

.thinking__icon {
  display: inline-flex;
  flex: 0 0 auto;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 18px;
  color: var(--ah-color-brand);
}

.thinking__icon svg {
  width: 16px;
  height: 16px;
}

.thinking--active .thinking__icon {
  animation: thinking-breathe 2.4s var(--ah-ease) infinite;
}

.thinking__label {
  flex: 0 0 auto;
  font-weight: 600;
  letter-spacing: 0.02em;
}

.thinking__meta {
  flex: 0 0 auto;
  color: var(--ah-color-text-muted);
  font-variant-numeric: tabular-nums;
}

.thinking__dots {
  display: inline-flex;
  flex: 0 0 auto;
  align-items: center;
  gap: 3px;
}

.thinking__dots i {
  width: 4px;
  height: 4px;
  border-radius: 50%;
  background: currentColor;
  opacity: 0.25;
  animation: thinking-dot 1.2s var(--ah-ease) infinite;
}

.thinking__dots i:nth-child(2) {
  animation-delay: 0.16s;
}

.thinking__dots i:nth-child(3) {
  animation-delay: 0.32s;
}

.thinking__chevron {
  flex: 0 0 auto;
  width: 14px;
  height: 14px;
  margin-left: auto;
  color: var(--ah-color-text-muted);
  transition: transform var(--ah-duration) var(--ah-ease-out);
}

.thinking--open .thinking__chevron {
  transform: rotate(180deg);
}

/* 0fr → 1fr 做高度过渡，避免 max-height 大数值导致的动画跳变 */
.thinking__collapse {
  display: grid;
  grid-template-rows: 0fr;
  transition: grid-template-rows var(--ah-duration-slow) var(--ah-ease-out);
}

.thinking--open .thinking__collapse {
  grid-template-rows: 1fr;
}

.thinking__clip {
  min-height: 0;
  overflow: hidden;
}

.thinking__body {
  max-height: 320px;
  padding: var(--ah-space-1) var(--ah-space-3) var(--ah-space-3);
  overflow-y: auto;
  font-size: var(--ah-font-size-sm);
  line-height: 1.75;
  color: var(--ah-color-text-secondary);
  white-space: pre-wrap;
  word-break: break-word;
  scrollbar-width: thin;
  scrollbar-color: var(--ah-color-border-strong) transparent;
}

.thinking__body::-webkit-scrollbar {
  width: 6px;
}

.thinking__body::-webkit-scrollbar-thumb {
  background: var(--ah-color-border-strong);
  border-radius: 999px;
}

@keyframes thinking-breathe {
  0%,
  100% {
    opacity: 0.65;
    transform: scale(0.94);
  }

  50% {
    opacity: 1;
    transform: scale(1.06);
  }
}

@keyframes thinking-dot {
  0%,
  100% {
    opacity: 0.25;
    transform: translateY(0);
  }

  50% {
    opacity: 0.85;
    transform: translateY(-2px);
  }
}

@media (prefers-reduced-motion: reduce) {
  .thinking__collapse,
  .thinking__chevron {
    transition: none;
  }

  .thinking--active .thinking__icon,
  .thinking__dots i {
    animation: none;
  }
}
</style>
