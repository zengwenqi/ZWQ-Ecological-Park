<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { highlightToHtml, languageFromFileName } from '@/utils/highlight'
import type { WorkspaceFileText } from '@/types/domain'

const props = defineProps<{
  modelValue: boolean
  file: WorkspaceFileText | null
  loading?: boolean
  error?: string
}>()

const emit = defineEmits<{
  (event: 'update:modelValue', value: boolean): void
}>()

const html = ref('')
const rendering = ref(false)

const language = computed(() => props.file?.language || languageFromFileName(props.file?.name ?? ''))

const visible = computed({
  get: () => props.modelValue,
  set: (value: boolean) => emit('update:modelValue', value),
})

watch(
  () => [props.file?.id, props.file?.content] as const,
  async () => {
    if (!props.file?.content) {
      html.value = ''
      return
    }
    rendering.value = true
    try {
      html.value = await highlightToHtml(props.file.content, language.value)
    } finally {
      rendering.value = false
    }
  },
  { immediate: true },
)
</script>

<template>
  <el-dialog
    v-model="visible"
    :title="file?.name ?? '文件预览'"
    width="860px"
    :close-on-click-modal="false"
    :close-on-press-escape="false"
    append-to-body
    class="code-preview"
  >
    <div v-if="loading" class="code-preview__state">正在加载文件…</div>
    <div v-else-if="error" class="code-preview__state code-preview__state--error">{{ error }}</div>
    <template v-else-if="file">
      <div class="code-preview__meta">
        <span class="code-preview__path" :title="file.path">{{ file.path }}</span>
        <span class="code-preview__lang">{{ language || '纯文本' }}</span>
      </div>
      <el-alert
        v-if="file.binary"
        type="info"
        :closable="false"
        show-icon
        class="code-preview__alert"
      >
        该文件是二进制内容，无法以文本方式预览。
      </el-alert>
      <el-alert
        v-else-if="file.truncated"
        type="warning"
        :closable="false"
        show-icon
        class="code-preview__alert"
      >
        文件超过 2MB，仅展示前 2MB 内容。
      </el-alert>
      <pre v-if="!file.binary" class="code-preview__pre"><code class="hljs" v-html="html"></code></pre>
      <p v-if="rendering" class="code-preview__state">正在渲染高亮…</p>
    </template>
  </el-dialog>
</template>

<style scoped>
.code-preview__state {
  padding: var(--ah-space-4);
  color: var(--ah-color-text-secondary);
  text-align: center;
}

.code-preview__state--error {
  color: var(--ah-color-danger);
}

.code-preview__meta {
  display: flex;
  align-items: center;
  gap: var(--ah-space-3);
  margin-bottom: var(--ah-space-2);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
}

.code-preview__path {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  font-family: var(--ah-font-mono);
  white-space: nowrap;
  text-overflow: ellipsis;
}

.code-preview__lang {
  padding: 0 var(--ah-space-2);
  background: var(--ah-color-card-muted);
  border-radius: var(--ah-radius-full);
}

.code-preview__alert {
  margin-bottom: var(--ah-space-2);
}

.code-preview__pre {
  max-height: 64vh;
  margin: 0;
  overflow: auto;
  padding: var(--ah-space-3);
  font-family: var(--ah-font-mono);
  font-size: var(--ah-font-size-xs);
  line-height: 1.55;
  background: var(--ah-color-bg);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-md);
}

.code-preview__pre :deep(.hljs-comment),
.code-preview__pre :deep(.hljs-quote) {
  color: #6b7280;
}

.code-preview__pre :deep(.hljs-keyword),
.code-preview__pre :deep(.hljs-selector-tag),
.code-preview__pre :deep(.hljs-literal) {
  color: #7c3aed;
}

.code-preview__pre :deep(.hljs-string),
.code-preview__pre :deep(.hljs-regexp),
.code-preview__pre :deep(.hljs-addition) {
  color: #16a34a;
}

.code-preview__pre :deep(.hljs-number),
.code-preview__pre :deep(.hljs-symbol) {
  color: #d97706;
}

.code-preview__pre :deep(.hljs-title),
.code-preview__pre :deep(.hljs-section),
.code-preview__pre :deep(.hljs-name),
.code-preview__pre :deep(.hljs-built_in) {
  color: #2563eb;
}

.code-preview__pre :deep(.hljs-attr),
.code-preview__pre :deep(.hljs-attribute),
.code-preview__pre :deep(.hljs-variable),
.code-preview__pre :deep(.hljs-template-variable) {
  color: #0891b2;
}

.code-preview__pre :deep(.hljs-deletion) {
  color: #dc2626;
}
</style>
