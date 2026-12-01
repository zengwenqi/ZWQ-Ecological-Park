<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { copyText } from '@/utils/clipboard'
import { renderMarkdown } from '@/utils/markdown'

const props = defineProps<{
  content: string
  /** 流式阶段按节流渐进渲染，让代码配色边生成边出现 */
  streaming?: boolean
}>()

// 组件有多个根节点，手动把父级 class 等属性透传到正文容器
defineOptions({ inheritAttrs: false })

/** 流式渲染节流间隔：太小会频繁重排，太大则配色出现有明显延迟 */
const STREAM_INTERVAL = 140

const html = ref('')
const streamHtml = ref('')
const zoomSrc = ref('')
const zoomAlt = ref('')
let seq = 0
let timer: number | undefined
let lastRenderAt = 0

function render(content: string, streaming: boolean): void {
  if (!content) {
    html.value = ''
    streamHtml.value = ''
    return
  }
  const current = ++seq
  renderMarkdown(content)
    .then((rendered) => {
      if (current !== seq) {
        return
      }
      if (streaming) {
        streamHtml.value = rendered
      } else {
        html.value = rendered
        streamHtml.value = ''
      }
    })
    .catch(() => {
      if (current === seq && streaming) {
        streamHtml.value = ''
      }
    })
}

function scheduleStreamRender(content: string): void {
  const wait = Math.max(0, STREAM_INTERVAL - (Date.now() - lastRenderAt))
  timer = window.setTimeout(() => {
    timer = undefined
    lastRenderAt = Date.now()
    render(content, true)
  }, wait)
}

watch(
  () => [props.content, props.streaming] as const,
  ([content, streaming]) => {
    if (timer !== undefined) {
      window.clearTimeout(timer)
      timer = undefined
    }
    if (!streaming) {
      // 流式结束后做一次完整渲染，修正未闭合代码块等中间态
      render(content, false)
      return
    }
    scheduleStreamRender(content)
  },
  { immediate: true },
)

onBeforeUnmount(() => {
  if (timer !== undefined) {
    window.clearTimeout(timer)
    timer = undefined
  }
  document.removeEventListener('keydown', onKeydown)
})

function closeZoom(): void {
  zoomSrc.value = ''
  zoomAlt.value = ''
  document.removeEventListener('keydown', onKeydown)
}

function onKeydown(event: KeyboardEvent): void {
  if (event.key === 'Escape') {
    closeZoom()
  }
}

/** 事件委托处理代码复制与图片放大，避免为每个块单独绑定 */
async function handleClick(event: MouseEvent): Promise<void> {
  const target = event.target as HTMLElement
  const image = target.closest<HTMLImageElement>('img.md-image')
  if (image) {
    zoomSrc.value = image.currentSrc || image.src
    zoomAlt.value = image.alt
    document.addEventListener('keydown', onKeydown)
    return
  }
  const button = target.closest<HTMLElement>('[data-copy-code]')
  if (!button) {
    return
  }
  const code = button.closest('.md-code')?.querySelector('code')
  if (!code) {
    return
  }
  const ok = await copyText(code.textContent ?? '')
  button.textContent = ok ? '已复制' : '复制失败'
  window.setTimeout(() => {
    button.textContent = '复制'
  }, 1500)
}
</script>

<template>
  <div
    v-if="streaming && streamHtml"
    v-bind="$attrs"
    class="md-body md-body--streaming"
    @click="handleClick"
    v-html="streamHtml"
  ></div>
  <div
    v-else-if="!streaming && html"
    v-bind="$attrs"
    class="md-body"
    @click="handleClick"
    v-html="html"
  ></div>
  <div v-else v-bind="$attrs" class="md-stream">{{ content }}</div>

  <Teleport to="body">
    <div v-if="zoomSrc" class="md-lightbox" @click="closeZoom">
      <img class="md-lightbox__img" :src="zoomSrc" :alt="zoomAlt" />
    </div>
  </Teleport>
</template>

<style scoped>
.md-stream {
  margin: 0;
  white-space: pre-wrap;
  word-break: break-word;
}

.md-body {
  font-size: var(--ah-font-size-base);
  line-height: var(--ah-line-height-base);
  word-break: break-word;
}

.md-body :deep(p) {
  margin: 0 0 0.7em;
}

.md-body :deep(p:last-child) {
  margin-bottom: 0;
}

/* 首个块级元素不吃顶距，卡片内不留白边 */
.md-body :deep(> :first-child) {
  margin-top: 0;
}

.md-body :deep(h1),
.md-body :deep(h2),
.md-body :deep(h3),
.md-body :deep(h4) {
  margin: 1.3em 0 0.55em;
  line-height: 1.4;
  color: var(--ah-color-text);
  font-weight: 650;
}

.md-body :deep(h1) {
  font-size: 1.28em;
}

.md-body :deep(h2) {
  font-size: 1.16em;
}

.md-body :deep(h3) {
  font-size: 1.07em;
}

.md-body :deep(h4) {
  font-size: 1em;
}

.md-body :deep(strong) {
  font-weight: 650;
  color: var(--ah-color-text);
}

.md-body :deep(ul),
.md-body :deep(ol) {
  margin: 0.2em 0 0.85em;
  padding-left: 1.4em;
}

.md-body :deep(li) {
  margin-bottom: 0.35em;
  line-height: 1.7;
}

.md-body :deep(li:last-child) {
  margin-bottom: 0;
}

.md-body :deep(li ::marker) {
  color: var(--ah-color-text-secondary);
}

.md-body :deep(blockquote) {
  margin: 0 0 var(--ah-space-2);
  padding: var(--ah-space-1) var(--ah-space-3);
  border-left: 3px solid var(--ah-color-border-strong);
  color: var(--ah-color-text-secondary);
}

.md-body :deep(a) {
  color: var(--ah-color-brand);
  text-decoration: none;
}

.md-body :deep(a:hover) {
  text-decoration: underline;
}

.md-body :deep(code) {
  padding: 1px 5px;
  font-family: var(--ah-font-mono);
  font-size: var(--ah-font-size-sm);
  color: var(--ah-code-inline-fg);
  background: var(--ah-code-inline-bg);
  border-radius: var(--ah-radius-xs);
}

/* ---------- 代码块 ---------- */
.md-body :deep(.md-code) {
  margin: var(--ah-space-2) 0 var(--ah-space-3);
  border: 1px solid var(--ah-code-border);
  border-radius: var(--ah-radius-md);
  background: var(--ah-code-bg);
  overflow: hidden;
  box-shadow: var(--ah-shadow-xs);
}

.md-body :deep(.md-code__head) {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 var(--ah-space-2) 0 var(--ah-space-3);
  height: 30px;
  font-family: var(--ah-font-mono);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-code-head-fg);
  background: var(--ah-code-head-bg);
  border-bottom: 1px solid var(--ah-code-border);
}

.md-body :deep(.md-code__lang) {
  letter-spacing: 0.04em;
  text-transform: uppercase;
}

.md-body :deep(.md-code__copy) {
  padding: 2px 8px;
  font-family: var(--ah-font-sans);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-code-head-fg);
  background: transparent;
  border: 1px solid transparent;
  border-radius: var(--ah-radius-xs);
  cursor: pointer;
  transition:
    color var(--ah-duration-fast) var(--ah-ease),
    background-color var(--ah-duration-fast) var(--ah-ease),
    border-color var(--ah-duration-fast) var(--ah-ease);
}

.md-body :deep(.md-code__copy:hover) {
  color: var(--ah-color-brand);
  background: var(--ah-color-hover);
  border-color: var(--ah-code-border);
}

.md-body :deep(.md-code__pre) {
  margin: 0;
  padding: var(--ah-space-3);
  overflow-x: auto;
  background: var(--ah-code-bg);
}

.md-body :deep(.md-code__pre code) {
  display: block;
  padding: 0;
  font-size: var(--ah-font-size-sm);
  line-height: 1.65;
  color: var(--ah-code-fg);
  background: transparent;
}

/* ---------- 图片 ---------- */
.md-body :deep(img.md-image) {
  display: block;
  max-width: 100%;
  height: auto;
  margin: var(--ah-space-2) 0;
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-md);
  background: var(--ah-color-card-muted);
  cursor: zoom-in;
  transition:
    transform var(--ah-duration) var(--ah-ease-spring),
    box-shadow var(--ah-duration) var(--ah-ease);
}

.md-body :deep(img.md-image:hover) {
  transform: translateY(-1px);
  box-shadow: var(--ah-shadow-md);
}

/* ---------- 表格 ---------- */
.md-body :deep(table) {
  margin: 0 0 var(--ah-space-2);
  border-collapse: collapse;
  font-size: var(--ah-font-size-sm);
}

.md-body :deep(th),
.md-body :deep(td) {
  padding: var(--ah-space-1) var(--ah-space-2);
  border: 1px solid var(--ah-color-border);
}

.md-body :deep(th) {
  background: var(--ah-color-card-muted);
  font-weight: 600;
}

/* ---------- 语法高亮配色（明暗由 CSS 变量切换） ---------- */
.md-body :deep(.hljs-comment),
.md-body :deep(.hljs-quote),
.md-body :deep(.hljs-doctag) {
  color: var(--ah-code-comment);
  font-style: italic;
}

.md-body :deep(.hljs-keyword),
.md-body :deep(.hljs-formula),
.md-body :deep(.hljs-selector-tag),
.md-body :deep(.hljs-deletion) {
  color: var(--ah-code-keyword);
}

.md-body :deep(.hljs-string),
.md-body :deep(.hljs-regexp),
.md-body :deep(.hljs-addition) {
  color: var(--ah-code-string);
}

.md-body :deep(.hljs-number),
.md-body :deep(.hljs-literal),
.md-body :deep(.hljs-symbol),
.md-body :deep(.hljs-bullet),
.md-body :deep(.hljs-link) {
  color: var(--ah-code-number);
}

.md-body :deep(.hljs-title),
.md-body :deep(.hljs-title.function_),
.md-body :deep(.hljs-title.class_),
.md-body :deep(.hljs-section),
.md-body :deep(.hljs-name) {
  color: var(--ah-code-title);
  font-weight: 600;
}

.md-body :deep(.hljs-built_in),
.md-body :deep(.hljs-type),
.md-body :deep(.hljs-class .hljs-title) {
  color: var(--ah-code-builtin);
}

.md-body :deep(.hljs-attr),
.md-body :deep(.hljs-attribute),
.md-body :deep(.hljs-params),
.md-body :deep(.hljs-selector-attr),
.md-body :deep(.hljs-selector-class),
.md-body :deep(.hljs-selector-id),
.md-body :deep(.hljs-template-variable),
.md-body :deep(.hljs-property) {
  color: var(--ah-code-attr);
}

.md-body :deep(.hljs-variable),
.md-body :deep(.hljs-subst) {
  color: var(--ah-code-variable);
}

.md-body :deep(.hljs-meta),
.md-body :deep(.hljs-meta .hljs-keyword) {
  color: var(--ah-code-meta);
}

.md-body :deep(.hljs-tag),
.md-body :deep(.hljs-selector-pseudo) {
  color: var(--ah-code-tag);
}

.md-body :deep(.hljs-operator),
.md-body :deep(.hljs-punctuation) {
  color: var(--ah-code-fg);
  opacity: 0.75;
}

.md-body :deep(.hljs-emphasis) {
  font-style: italic;
}

.md-body :deep(.hljs-strong) {
  font-weight: 700;
}
</style>

<style>
/* 图片放大层需要挂到 body，故不加 scoped */
.md-lightbox {
  position: fixed;
  inset: 0;
  z-index: 3000;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 6vh 6vw;
  background: rgba(6, 10, 18, 0.78);
  backdrop-filter: blur(4px);
  -webkit-backdrop-filter: blur(4px);
  cursor: zoom-out;
  animation: md-lightbox-in 180ms ease-out;
}

.md-lightbox__img {
  max-width: 100%;
  max-height: 100%;
  border-radius: 10px;
  box-shadow: 0 24px 64px -16px rgba(0, 0, 0, 0.7);
  background: #fff;
}

@keyframes md-lightbox-in {
  from {
    opacity: 0;
  }
  to {
    opacity: 1;
  }
}
</style>
