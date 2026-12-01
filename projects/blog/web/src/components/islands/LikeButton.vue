<script setup lang="ts">
import { onMounted, ref } from 'vue';

const props = withDefaults(
  defineProps<{
    targetId: string;
    targetType?: 'article' | 'moment' | 'comment';
    initialCount?: number;
  }>(),
  { targetType: 'article', initialCount: 0 }
);

// 生产环境同源代理时留空即可，开发期指向 blog-service
const API_BASE = (import.meta.env.PUBLIC_BLOG_API ?? 'http://localhost:8090').replace(/\/$/, '');
const VISITOR_KEY = 'blog_visitor_id';

const liked = ref(false);
const count = ref(props.initialCount);
const pending = ref(false);
const popping = ref(false);
const error = ref('');

function visitorId(): string {
  let value = localStorage.getItem(VISITOR_KEY);
  if (!value) {
    value = crypto.randomUUID();
    localStorage.setItem(VISITOR_KEY, value);
  }
  return value;
}

async function call<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await fetch(`${API_BASE}${path}`, {
    ...init,
    headers: {
      'Content-Type': 'application/json',
      'X-Visitor-Id': visitorId(),
      ...(init?.headers ?? {})
    }
  });
  const payload = await response.json();
  if (!response.ok || payload.code !== 0) {
    throw new Error(payload.message ?? '请求失败');
  }
  return payload.data as T;
}

function targetQuery(): string {
  return `targetType=${props.targetType}&targetId=${encodeURIComponent(props.targetId)}`;
}

function pop() {
  popping.value = true;
  window.setTimeout(() => (popping.value = false), 300);
}

onMounted(async () => {
  try {
    const data = await call<{ count: number; liked: boolean }>(`/blog/v1/likes/stats?${targetQuery()}`);
    count.value = data.count;
    liked.value = data.liked;
  } catch {
    // 静态阅读优先：接口不可用时保留默认态，不打断页面
  }
});

async function toggle() {
  if (pending.value) return;
  const next = !liked.value;
  liked.value = next;
  count.value += next ? 1 : -1;
  pending.value = true;
  error.value = '';
  try {
    const data = next
      ? await call<{ count: number; liked: boolean }>('/blog/v1/likes', {
          method: 'POST',
          body: JSON.stringify({ targetType: props.targetType, targetId: props.targetId })
        })
      : await call<{ count: number; liked: boolean }>(`/blog/v1/likes?${targetQuery()}`, {
          method: 'DELETE'
        });
    count.value = data.count;
    liked.value = data.liked;
    if (data.liked) pop();
  } catch (e) {
    liked.value = !next;
    count.value += next ? -1 : 1;
    error.value = e instanceof Error ? e.message : '操作失败';
  } finally {
    pending.value = false;
  }
}
</script>

<template>
  <span class="wrap">
    <button
      class="like"
      :class="{ liked, popping }"
      type="button"
      :aria-pressed="liked"
      :aria-label="liked ? '取消点赞' : '点赞'"
      :disabled="pending"
      @click="toggle"
    >
      <svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
        <path
          d="M12 20.4 4.6 13a4.9 4.9 0 0 1 7-6.9l.4.4.4-.4a4.9 4.9 0 0 1 7 6.9L12 20.4Z"
          :fill="liked ? 'url(#likeGrad)' : 'none'"
          :stroke="liked ? 'transparent' : 'currentColor'"
          stroke-width="1.8"
          stroke-linejoin="round"
        />
        <defs>
          <linearGradient id="likeGrad" x1="0" y1="0" x2="1" y2="1">
            <stop offset="0%" stop-color="#2a2a2a" />
            <stop offset="100%" stop-color="#8f8f8f" />
          </linearGradient>
        </defs>
      </svg>
      <span>{{ count }}</span>
    </button>
    <span v-if="error" class="error" role="status">{{ error }}</span>
  </span>
</template>

<style scoped>
.wrap {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.like {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  border: 1px solid var(--line);
  background: var(--surface);
  color: var(--ink-2);
  border-radius: var(--radius-full);
  padding: 6px 14px;
  font-family: var(--font-ui);
  font-size: var(--fs-small);
  cursor: pointer;
  transition: color 80ms linear, border-color 80ms linear;
}

.like:disabled {
  cursor: progress;
  opacity: 0.7;
}

.like.liked {
  color: var(--brand-text);
  border-color: var(--ink-3);
}

.like.popping svg {
  animation: heartbeat 300ms var(--ease-pop);
}

.error {
  color: var(--brand-text);
  font-family: var(--font-ui);
  font-size: var(--fs-caption);
}

@keyframes heartbeat {
  0% {
    transform: scale(1);
  }
  40% {
    transform: scale(1.25);
  }
  100% {
    transform: scale(1);
  }
}

@media (prefers-reduced-motion: reduce) {
  .like.popping svg {
    animation: none;
  }
}
</style>
