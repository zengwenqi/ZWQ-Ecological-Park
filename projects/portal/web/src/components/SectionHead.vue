<script setup lang="ts">
import { computed } from 'vue';
import { isInternal } from '@/utils/format';

const props = defineProps<{
  index?: string;
  title: string;
  note?: string;
  actionLabel?: string;
  actionHref?: string;
}>();

const internal = computed(() => (props.actionHref ? isInternal(props.actionHref) : false));
</script>

<template>
  <div class="section-head">
    <div class="lead">
      <span v-if="index" class="mono index">{{ index }}</span>
      <h2 class="title">{{ title }}</h2>
      <span v-if="note" class="mono note">{{ note }}</span>
    </div>

    <template v-if="actionLabel && actionHref">
      <RouterLink v-if="internal" :to="actionHref" class="action">
        {{ actionLabel }}
        <span aria-hidden="true">→</span>
      </RouterLink>
      <a v-else :href="actionHref" class="action">
        {{ actionLabel }}
        <span aria-hidden="true">→</span>
      </a>
    </template>
  </div>
</template>

<style scoped>
.section-head {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  padding-bottom: 16px;
  margin-bottom: 28px;
  border-bottom: 1px solid var(--line);
}

.lead {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 12px;
}

.index {
  color: var(--ink-3);
  font-size: 11px;
}

.title {
  font-size: var(--fs-h2);
}

.note {
  color: var(--ink-3);
  font-size: 11px;
}

.action {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--ink-2);
  font-size: var(--fs-small);
  transition: color 160ms ease, gap 160ms ease;
}

.action:hover {
  color: var(--ink);
  gap: 10px;
}
</style>
