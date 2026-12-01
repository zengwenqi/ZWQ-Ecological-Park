<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue';

interface Barrage {
  id: string;
  nickname: string;
  content: string;
  color: string;
  createdAt: string;
}

const props = withDefaults(defineProps<{ limit?: number }>(), { limit: 12 });

const API_BASE = (import.meta.env.PUBLIC_BLOG_API ?? 'http://localhost:8090').replace(/\/$/, '');
const VISITOR_KEY = 'blog_visitor_id';
const NICKNAME_KEY = 'blog_nickname';

const items = ref<Barrage[]>([]);
const content = ref('');
const loading = ref(false);
const sending = ref(false);
const paused = ref(false);
const error = ref('');
const notice = ref('');

let timer: number | undefined;

function visitorId(): string {
  let value = localStorage.getItem(VISITOR_KEY);
  if (!value) {
    value = crypto.randomUUID();
    localStorage.setItem(VISITOR_KEY, value);
  }
  return value;
}

async function load() {
  loading.value = true;
  try {
    const res = await fetch(`${API_BASE}/blog/v1/barrage?limit=${props.limit}`, {
      headers: { 'X-Visitor-Id': visitorId() }
    });
    const body = await res.json();
    if (body.code !== 0) throw new Error(body.message || '弹幕加载失败');
    items.value = body.data;
  } catch (e) {
    error.value = e instanceof Error ? e.message : '弹幕加载失败';
  } finally {
    loading.value = false;
  }
}

async function send() {
  const text = content.value.trim();
  if (!text) {
    error.value = '先写点什么吧';
    return;
  }
  sending.value = true;
  error.value = '';
  notice.value = '';
  try {
    const res = await fetch(`${API_BASE}/blog/v1/barrage`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Visitor-Id': visitorId() },
      body: JSON.stringify({ nickname: localStorage.getItem(NICKNAME_KEY) ?? '', content: text })
    });
    const body = await res.json();
    if (body.code !== 0) throw new Error(body.message || '发射失败');
    items.value = [body.data, ...items.value].slice(0, props.limit);
    content.value = '';
    notice.value = '弹幕已发射';
  } catch (e) {
    error.value = e instanceof Error ? e.message : '发射失败';
  } finally {
    sending.value = false;
  }
}

function roll() {
  if (paused.value || items.value.length < 4) return;
  items.value = [...items.value.slice(1), items.value[0]];
}

onMounted(() => {
  visitorId();
  load();
  timer = window.setInterval(roll, 4000);
});

onBeforeUnmount(() => {
  if (timer) window.clearInterval(timer);
});
</script>

<template>
  <div class="barrage">
    <ul
      class="list"
      :class="{ loading }"
      @mouseenter="paused = true"
      @mouseleave="paused = false"
    >
      <TransitionGroup name="roll">
        <li v-for="item in items" :key="item.id" :title="item.content">
          <span class="who" :style="{ color: item.color }">{{ item.nickname }}</span>
          <span class="txt">{{ item.content }}</span>
        </li>
      </TransitionGroup>
    </ul>
    <p v-if="!items.length && !loading" class="empty">还没有弹幕，发射第一条吧。</p>

    <form class="send" @submit.prevent="send">
      <input
        v-model="content"
        maxlength="60"
        placeholder="发条弹幕…"
        aria-label="弹幕内容"
        @focus="paused = true"
        @blur="paused = false"
      />
      <button type="submit" :disabled="sending">{{ sending ? '发射中' : '发射' }}</button>
    </form>
    <p v-if="error" class="msg err">{{ error }}</p>
    <p v-else-if="notice" class="msg ok">{{ notice }}</p>
  </div>
</template>

<style scoped>
.barrage {
  padding: 10px 15px 0;
}
.list {
  position: relative;
  max-height: 130px;
  min-height: 52px;
  margin: 0;
  padding: 0;
  list-style: none;
  overflow: hidden;
}
.list li {
  display: flex;
  gap: 6px;
  height: 26px;
  line-height: 26px;
  font-family: var(--font-ui);
  font-size: 12px;
  white-space: nowrap;
  overflow: hidden;
}
.who {
  flex: 0 0 auto;
  max-width: 78px;
  overflow: hidden;
  text-overflow: ellipsis;
  font-weight: 600;
}
.txt {
  flex: 1;
  min-width: 0;
  color: var(--ink-2);
  overflow: hidden;
  text-overflow: ellipsis;
}
.roll-move {
  transition: transform 320ms var(--ease-out);
}
.roll-enter-from {
  opacity: 0;
  transform: translateY(14px);
}
.roll-enter-active {
  transition: opacity 320ms var(--ease-out), transform 320ms var(--ease-out);
}
.roll-leave-active {
  position: absolute;
  left: 0;
  right: 0;
  transition: opacity 300ms var(--ease-out), transform 300ms var(--ease-out);
}
.roll-leave-to {
  opacity: 0;
  transform: translateY(-14px);
}
.empty {
  margin: 0;
  min-height: 52px;
  display: grid;
  place-items: center;
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 12px;
}
.send {
  display: flex;
  gap: 6px;
  margin-top: 8px;
}
.send input {
  flex: 1;
  min-width: 0;
  height: 30px;
  padding: 0 10px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: var(--surface-2);
  color: var(--ink);
  font-family: var(--font-ui);
  font-size: 12px;
  outline: none;
}
.send input:focus {
  border-color: var(--brand);
  background: var(--surface);
}
.send button {
  flex: 0 0 auto;
  padding: 0 12px;
  height: 30px;
  border: 0;
  border-radius: var(--radius-full);
  background: var(--grad);
  color: #fff;
  font-family: var(--font-ui);
  font-size: 12px;
  cursor: pointer;
}
.send button:disabled {
  opacity: 0.6;
  cursor: default;
}
.msg {
  margin: 6px 0 0;
  font-family: var(--font-ui);
  font-size: 11px;
}
.msg.err {
  color: #d1436b;
}
.msg.ok {
  color: #2f9e8f;
}
</style>
