<script setup lang="ts">
import { onMounted, ref } from 'vue';

interface CheckinState {
  checkedToday: boolean;
  todayCount: number;
  totalCount: number;
  streak: number;
}

const API_BASE = (import.meta.env.PUBLIC_BLOG_API ?? 'http://localhost:8090').replace(/\/$/, '');
const VISITOR_KEY = 'blog_visitor_id';
const NICKNAME_KEY = 'blog_nickname';

const state = ref<CheckinState>({ checkedToday: false, todayCount: 0, totalCount: 0, streak: 0 });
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

async function load() {
  try {
    const res = await fetch(`${API_BASE}/blog/v1/checkins`, {
      headers: { 'X-Visitor-Id': visitorId() }
    });
    const body = await res.json();
    if (body.code === 0) state.value = body.data;
  } catch {
    // 静态阅读优先：接口不可用时保持默认态
  }
}

async function checkin() {
  if (pending.value || state.value.checkedToday) return;
  pending.value = true;
  error.value = '';
  try {
    const res = await fetch(`${API_BASE}/blog/v1/checkins`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Visitor-Id': visitorId() },
      body: JSON.stringify({ nickname: localStorage.getItem(NICKNAME_KEY) ?? '' })
    });
    const body = await res.json();
    if (body.code !== 0) throw new Error(body.message || '打卡失败');
    state.value = body.data;
    popping.value = true;
    window.setTimeout(() => (popping.value = false), 420);
  } catch (e) {
    error.value = e instanceof Error ? e.message : '打卡失败';
  } finally {
    pending.value = false;
  }
}

onMounted(load);
</script>

<template>
  <div class="checkin">
    <button
      type="button"
      class="stamp"
      :class="{ done: state.checkedToday, popping }"
      :disabled="pending || state.checkedToday"
      @click="checkin"
    >
      <span class="mark">{{ state.checkedToday ? '已打卡' : '打卡' }}</span>
    </button>
    <div class="stats">
      <p><strong>{{ state.todayCount }}</strong> 人今天来过</p>
      <p>我的连续 <strong>{{ state.streak }}</strong> 天</p>
      <p class="total">累计 {{ state.totalCount }} 次</p>
    </div>
    <p v-if="error" class="err">{{ error }}</p>
  </div>
</template>

<style scoped>
.checkin {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 14px 15px 0;
}
.stamp {
  flex: 0 0 62px;
  width: 62px;
  height: 62px;
  border: 2px dashed var(--line-dash);
  border-radius: var(--radius-full);
  background: radial-gradient(circle at 50% 40%, var(--surface-2), var(--surface));
  color: var(--ink);
  font-family: var(--font-title);
  font-size: 15px;
  cursor: pointer;
  transition: transform 160ms var(--ease-out), background 160ms linear, border-color 160ms linear;
}
.stamp:hover:not(:disabled) {
  transform: scale(1.05) rotate(-4deg);
  border-color: var(--ink-2);
}
.stamp:disabled {
  cursor: default;
}
.stamp.done {
  border-style: solid;
  border-color: var(--ink-3);
  background: var(--ink);
  color: var(--surface);
}
.stamp.popping {
  animation: stamp-pop 420ms var(--ease-pop);
}
@keyframes stamp-pop {
  0% {
    transform: scale(1);
  }
  45% {
    transform: scale(1.18) rotate(6deg);
  }
  100% {
    transform: scale(1);
  }
}
.stats {
  flex: 1;
  min-width: 0;
  font-family: var(--font-ui);
  font-size: 12px;
  color: var(--ink-2);
}
.stats p {
  margin: 0 0 3px;
}
.stats strong {
  color: var(--brand-text);
  font-family: var(--font-mono);
  font-size: 13px;
}
.total {
  color: var(--ink-3);
  font-size: 11px;
}
.err {
  flex-basis: 100%;
  margin: 8px 0 0;
  color: #d1436b;
  font-family: var(--font-ui);
  font-size: 11px;
}
@media (prefers-reduced-motion: reduce) {
  .stamp.popping {
    animation: none;
  }
}
</style>
