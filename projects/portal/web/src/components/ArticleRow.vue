<script setup lang="ts">
import type { WritingItem } from '@/api/types';
import { formatDate, formatViews } from '@/utils/format';

defineProps<{ item: WritingItem }>();
</script>

<template>
  <a class="article-row" :href="item.url" target="_blank" rel="noopener noreferrer">
    <span class="date mono">{{ formatDate(item.publishedAt) }}</span>

    <div class="body">
      <div class="title-line">
        <h3 class="title">{{ item.title }}</h3>
        <span class="arrow" aria-hidden="true">↗</span>
      </div>
      <span v-if="item.description" class="desc">{{ item.description }}</span>
      <span v-if="item.tags.length" class="tag-list">
        <span v-for="tag in item.tags" :key="tag" class="tag">{{ tag }}</span>
      </span>
    </div>

    <span class="views mono">{{ formatViews(item.viewCount) }} 阅读</span>
  </a>
</template>

<style scoped>
.article-row {
  display: grid;
  grid-template-columns: 92px minmax(0, 1fr) auto;
  gap: 20px;
  padding: 20px 6px;
  border-bottom: 1px solid var(--line);
  transition: background 160ms ease, padding 160ms ease;
}

.article-row:hover {
  background: var(--hover);
  padding-inline: 14px;
}

.date {
  padding-top: 3px;
  color: var(--ink-3);
  font-size: 11px;
}

.body {
  display: flex;
  flex-direction: column;
  gap: 7px;
  min-width: 0;
}

.title-line {
  display: flex;
  align-items: baseline;
  gap: 8px;
}

.title {
  font-size: 17px;
  font-weight: 700;
  letter-spacing: -0.01em;
}

.arrow {
  color: var(--ink-3);
  font-size: 13px;
  transition: transform 160ms ease, color 160ms ease;
}

.article-row:hover .arrow {
  color: var(--ink-2);
  transform: translate(2px, -2px);
}

.desc {
  color: var(--ink-2);
  font-size: var(--fs-small);
  line-height: 1.6;
}

.views {
  padding-top: 4px;
  color: var(--ink-3);
  font-size: 10px;
  white-space: nowrap;
}

@media (max-width: 640px) {
  .article-row {
    display: flex;
    flex-direction: column;
    gap: 8px;
    padding: 18px 2px;
  }

  .views {
    padding-top: 0;
  }
}

@media (prefers-reduced-motion: reduce) {
  .article-row:hover {
    padding-inline: 6px;
  }

  .article-row:hover .arrow {
    transform: none;
  }
}
</style>
