<script setup lang="ts">
import { computed } from 'vue';

const props = defineProps<{ total: number; page: number; pages: number; size: number }>();
const emit = defineEmits<{
  (e: 'go', value: number): void;
  (e: 'size', value: number): void;
}>();

const SIZES = [20, 50, 100];

/** 页码窗口：总数 ≤7 全显，否则显示首尾与当前页 ±1，中间折叠为省略号 */
const windowItems = computed<(number | '…')[]>(() => {
  const total = props.pages;
  const cur = props.page;
  if (total <= 7) {
    return Array.from({ length: total }, (_, i) => i + 1);
  }
  const nums = [...new Set([1, 2, cur - 1, cur, cur + 1, total - 1, total])]
    .filter((n) => n >= 1 && n <= total)
    .sort((a, b) => a - b);
  const out: (number | '…')[] = [];
  let prev = 0;
  for (const n of nums) {
    if (n - prev > 1) out.push('…');
    out.push(n);
    prev = n;
  }
  return out;
});
</script>

<template>
  <div class="a-pager">
    <span class="a-pager-sum">共 {{ total }} 条 · 第 {{ page }} / {{ pages }} 页</span>
    <div class="a-pager-pages">
      <button type="button" class="a-page-btn" :disabled="page <= 1" @click="emit('go', page - 1)">‹</button>
      <template v-for="(item, i) in windowItems" :key="i">
        <span v-if="item === '…'" class="a-page-gap">…</span>
        <button
          v-else
          type="button"
          class="a-page-btn"
          :class="{ active: item === page }"
          @click="emit('go', item)"
        >{{ item }}</button>
      </template>
      <button type="button" class="a-page-btn" :disabled="page >= pages" @click="emit('go', page + 1)">›</button>
    </div>
    <div class="a-size">
      <button
        v-for="s in SIZES"
        :key="s"
        type="button"
        :class="{ active: s === size }"
        @click="emit('size', s)"
      >{{ s }} 条/页</button>
    </div>
  </div>
</template>
