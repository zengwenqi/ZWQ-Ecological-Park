<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import type { User } from '@/session';

const props = withDefaults(
  defineProps<{
    user?: User | null;
    name?: string;
    size?: number;
  }>(),
  { size: 38 }
);

const failed = ref(false);
watch(
  () => props.user?.avatarUrl,
  () => {
    failed.value = false;
  }
);

const label = computed(() => {
  const raw = props.user?.nickname || props.user?.username || props.name || 'A';
  return raw.trim().slice(0, 1).toUpperCase();
});

const src = computed(() => props.user?.avatarUrl || '');
const showImage = computed(() => Boolean(src.value) && !failed.value);
</script>

<template>
  <span class="avatar" :style="{ '--size': `${size}px` }">
    <img v-if="showImage" :src="src" :alt="label" @error="failed = true" />
    <template v-else>{{ label }}</template>
  </span>
</template>
