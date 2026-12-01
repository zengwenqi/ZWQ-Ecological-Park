<script setup lang="ts">
import type { ToolCall, ToolStatus } from '@/types/domain'

defineProps<{
  tools: ToolCall[]
}>()

const statusLabels: Record<ToolStatus, string> = {
  running: '执行中',
  success: '成功',
  failed: '失败',
  timeout: '超时',
  cancelled: '已取消',
}

function formatArguments(tool: ToolCall): string {
  try {
    return JSON.stringify(tool.arguments ?? {}, null, 2)
  } catch {
    return String(tool.arguments)
  }
}

function hasArguments(tool: ToolCall): boolean {
  return Object.keys(tool.arguments ?? {}).length > 0
}
</script>

<template>
  <details class="tool-timeline" :open="tools.some((tool) => tool.status === 'running')">
    <summary class="tool-timeline__summary">
      <span class="tool-timeline__caret" aria-hidden="true">▸</span>
      <span class="tool-timeline__title">工具调用</span>
      <span class="tool-timeline__count">{{ tools.length }} 次</span>
    </summary>
    <ol class="tool-timeline__list">
      <li
        v-for="tool in tools"
        :key="tool.callId"
        class="tool-timeline__item"
        :class="`tool-timeline__item--${tool.status}`"
      >
        <div class="tool-timeline__row">
          <span class="tool-timeline__name">{{ tool.tool }}</span>
          <span class="tool-timeline__status">{{ statusLabels[tool.status] ?? tool.status }}</span>
          <span v-if="tool.durationMs != null" class="text-muted">{{ tool.durationMs }} ms</span>
        </div>
        <pre v-if="hasArguments(tool)" class="tool-timeline__args">{{ formatArguments(tool) }}</pre>
        <p v-if="tool.summary" class="tool-timeline__result" :title="tool.summary">
          {{ tool.summary }}
        </p>
        <p v-if="tool.errorCode" class="tool-timeline__error">错误码 {{ tool.errorCode }}</p>
      </li>
    </ol>
  </details>
</template>

<style scoped>
.tool-timeline {
  margin-bottom: var(--ah-space-3);
  padding: 5px 10px;
  font-size: var(--ah-font-size-xs);
  background: var(--ah-color-card-muted);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-md);
}

.tool-timeline__summary {
  display: flex;
  align-items: center;
  gap: 6px;
  color: var(--ah-color-text-secondary);
  cursor: pointer;
  list-style: none;
  user-select: none;
}

.tool-timeline__summary::-webkit-details-marker {
  display: none;
}

.tool-timeline__caret {
  font-size: 10px;
  transition: transform var(--ah-duration-fast) var(--ah-ease);
}

.tool-timeline[open] > .tool-timeline__summary .tool-timeline__caret {
  transform: rotate(90deg);
}

.tool-timeline__title {
  font-weight: 600;
  color: var(--ah-color-text);
}

.tool-timeline__count {
  padding: 0 6px;
  border-radius: 999px;
  background: var(--ah-color-hover);
  color: var(--ah-color-text-secondary);
}

.tool-timeline__list {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
  margin: var(--ah-space-2) 0 0;
  padding: 0;
  list-style: none;
}

.tool-timeline__item {
  padding-left: var(--ah-space-2);
  border-left: 2px solid var(--ah-color-border-strong);
}

.tool-timeline__item--running {
  border-left-color: var(--ah-color-brand);
}

.tool-timeline__item--success {
  border-left-color: var(--ah-color-success);
}

.tool-timeline__item--failed,
.tool-timeline__item--timeout {
  border-left-color: var(--ah-color-danger);
}

.tool-timeline__row {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
}

.tool-timeline__name {
  font-family: var(--ah-font-mono);
  color: var(--ah-color-text);
}

.tool-timeline__status {
  color: var(--ah-color-text-secondary);
}

.tool-timeline__item--running .tool-timeline__status {
  color: var(--ah-color-brand);
}

.tool-timeline__item--success .tool-timeline__status {
  color: var(--ah-color-success);
}

.tool-timeline__item--failed .tool-timeline__status,
.tool-timeline__item--timeout .tool-timeline__status {
  color: var(--ah-color-danger);
}

.tool-timeline__args {
  max-height: 120px;
  margin: var(--ah-space-1) 0 0;
  padding: var(--ah-space-1) var(--ah-space-2);
  overflow: auto;
  font-family: var(--ah-font-mono);
  font-size: 11px;
  line-height: 16px;
  color: var(--ah-color-text-secondary);
  background: var(--ah-color-bg);
  border-radius: var(--ah-radius-sm);
  white-space: pre-wrap;
  word-break: break-all;
}

.tool-timeline__result {
  margin: var(--ah-space-1) 0 0;
  overflow: hidden;
  color: var(--ah-color-text-secondary);
  white-space: nowrap;
  text-overflow: ellipsis;
}

.tool-timeline__error {
  margin: var(--ah-space-1) 0 0;
  color: var(--ah-color-danger);
}
</style>
