<script setup lang="ts">
import { computed } from 'vue'
import type { DiffLine, WorkspaceChangeDetail } from '@/types/domain'

const props = defineProps<{
  detail: WorkspaceChangeDetail | null
  loading?: boolean
}>()

const lines = computed<DiffLine[]>(() => props.detail?.diff.lines ?? [])

const opLabels: Record<string, string> = {
  create: '新建',
  modify: '修改',
  delete: '删除',
}

function lineSign(line: DiffLine): string {
  if (line.type === 'add') {
    return '+'
  }
  if (line.type === 'del') {
    return '-'
  }
  return ' '
}
</script>

<template>
  <div class="diff-view">
    <div v-if="loading" class="diff-view__state">正在生成差异…</div>
    <template v-else-if="detail">
      <div class="diff-view__head">
        <span class="diff-view__path" :title="detail.change.path">{{ detail.change.path }}</span>
        <span class="diff-view__op">{{ opLabels[detail.change.op] ?? detail.change.op }}</span>
        <span class="diff-view__stat diff-view__stat--add">+{{ detail.change.additions }}</span>
        <span class="diff-view__stat diff-view__stat--del">-{{ detail.change.deletions }}</span>
      </div>

      <el-alert
        v-if="detail.diff.binary"
        type="info"
        :closable="false"
        show-icon
        class="diff-view__alert"
      >
        该文件是二进制或超过 2MB，只展示统计，无法自动还原。
      </el-alert>
      <el-alert
        v-else-if="detail.diff.truncated"
        type="warning"
        :closable="false"
        show-icon
        class="diff-view__alert"
      >
        文件行数过多，仅展示新增 / 删除统计。
      </el-alert>

      <div v-if="lines.length" class="diff-view__body">
        <div
          v-for="(line, index) in lines"
          :key="`${index}-${line.oldLine}-${line.newLine}`"
          class="diff-line"
          :class="`diff-line--${line.type}`"
        >
          <span class="diff-line__no">{{ line.oldLine ?? '' }}</span>
          <span class="diff-line__no">{{ line.newLine ?? '' }}</span>
          <span class="diff-line__sign">{{ lineSign(line) }}</span>
          <span class="diff-line__text">{{ line.text || ' ' }}</span>
        </div>
      </div>
      <p v-else-if="!detail.diff.binary && !detail.diff.truncated" class="diff-view__state">
        没有行级差异
      </p>
    </template>
    <div v-else class="diff-view__state">选择文件查看改动</div>
  </div>
</template>

<style scoped>
.diff-view {
  display: flex;
  flex-direction: column;
  min-height: 0;
  font-size: var(--ah-font-size-xs);
}

.diff-view__state {
  padding: var(--ah-space-3);
  color: var(--ah-color-text-secondary);
  text-align: center;
}

.diff-view__head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--ah-space-2);
  padding: var(--ah-space-2) var(--ah-space-3);
  border-bottom: 1px solid var(--ah-color-border);
}

.diff-view__path {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  font-family: var(--ah-font-mono);
  color: var(--ah-color-text);
  white-space: nowrap;
  text-overflow: ellipsis;
}

.diff-view__op {
  padding: 0 var(--ah-space-2);
  color: var(--ah-color-brand-contrast);
  background: var(--ah-color-brand);
  border-radius: var(--ah-radius-full);
}

.diff-view__stat--add {
  color: #22c55e;
}

.diff-view__stat--del {
  color: #ef4444;
}

.diff-view__alert {
  margin: var(--ah-space-2) var(--ah-space-3) 0;
}

.diff-view__body {
  flex: 1;
  min-height: 0;
  overflow: auto;
  padding: var(--ah-space-1) 0;
  font-family: var(--ah-font-mono);
  background: var(--ah-color-bg);
}

.diff-line {
  display: flex;
  align-items: flex-start;
  gap: var(--ah-space-1);
  padding: 0 var(--ah-space-2);
  line-height: 1.5;
  white-space: pre;
}

.diff-line--add {
  background: rgba(34, 197, 94, 0.14);
  color: #15803d;
}

.diff-line--del {
  background: rgba(239, 68, 68, 0.14);
  color: #b91c1c;
}

.diff-line__no {
  flex: 0 0 32px;
  color: var(--ah-color-text-muted);
  text-align: right;
  user-select: none;
}

.diff-line__sign {
  flex: 0 0 10px;
  text-align: center;
  user-select: none;
}

.diff-line__text {
  flex: 1;
  min-width: 0;
}
</style>
