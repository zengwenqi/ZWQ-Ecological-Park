<script setup lang="ts">
import { onMounted, ref } from 'vue';

const API_BASE = (import.meta.env.PUBLIC_BLOG_API ?? 'http://localhost:8090').replace(/\/$/, '');
const count = ref<number | null>(null);

// 侧栏两处都要显示动态数，共用同一个请求，避免重复调用
let request: Promise<number> | null = null;

function load(): Promise<number> {
  if (!request) {
    request = fetch(`${API_BASE}/blog/v1/moments?page=1&size=1`)
      .then((response) => response.json().catch(() => ({})))
      .then((payload) => (payload.code === 0 ? Number(payload.data.total) || 0 : 0))
      .catch(() => 0);
  }
  return request;
}

onMounted(async () => {
  count.value = await load();
});
</script>

<template>
  <span>{{ count ?? '—' }}</span>
</template>
