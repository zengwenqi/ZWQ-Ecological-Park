<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import { API_BASE } from '@/lib/api';
import { bootstrap, loggedIn, user } from '@/lib/auth';
import { visitorId } from '@/lib/visitor';

interface Msg {
  id: string;
  nickname: string;
  content: string;
}

interface Shot {
  uid: number;
  id: string;
  nickname: string;
  content: string;
  lane: number;
  top: number;
  duration: number;
  delay: number;
}

const NICK_KEY = 'blog_nickname';
const NICK_MAX = 12;
const LANE_H = 42;
const STAGE_TOP = 84;
const STAGE_BOTTOM = 150;
const SILENCE_LIMIT = 70000;

const pool = ref<Msg[]>([]);
const shots = ref<Shot[]>([]);
const text = ref('');
const loading = ref(true);
const sending = ref(false);
const notice = ref('');
const failed = ref(false);
const reduceMotion = ref(false);
const live = ref(false);
const nickname = ref('');
const draft = ref('');
const editing = ref(false);

/**
 * 发送身份：
 * - 登录：默认用账户昵称发送，可手动切「匿名」或改用自定义名字
 * - 未登录：默认匿名，点击后可手动输入名字
 */
const mode = ref<'anon' | 'account' | 'custom'>('anon');
const accountName = ref('');

/** 发送时实际使用的昵称（空串即匿名） */
function effectiveNickname(): string {
  if (mode.value === 'account') return accountName.value;
  if (mode.value === 'custom') return nickname.value;
  return '';
}

/** 昵称按钮上展示的名字 */
const displayNickname = computed(() => {
  if (mode.value === 'account') return accountName.value || '匿名';
  if (mode.value === 'custom') return nickname.value;
  return '匿名';
});
const accountMode = computed(() => mode.value === 'account');

let laneCount = 8;
let laneFreeAt = new Map<number, number>();
let cursor = 0;
let uid = 0;
let nextLane = 0;
let seeded = false;
let restFallbackUsed = false;
let spawnTimer: ReturnType<typeof setInterval> | undefined;
let watchdogTimer: ReturnType<typeof setInterval> | undefined;
let reconnectTimer: ReturnType<typeof setTimeout> | undefined;
let reconnectDelay = 1500;
let lastSeen = 0;
let socket: WebSocket | null = null;

function initial(name: string) {
  return (name || '匿').trim().slice(0, 1).toUpperCase();
}

function openNickname() {
  draft.value = mode.value === 'custom' ? nickname.value : '';
  editing.value = true;
}

/** 匿名：清空身份，发送不带名字 */
function useAnonymous() {
  mode.value = 'anon';
  nickname.value = '';
  editing.value = false;
  localStorage.removeItem(NICK_KEY);
}

/** 用账户名发送（仅登录后可见） */
function useAccount() {
  mode.value = 'account';
  editing.value = false;
}

/** 保存自定义昵称 */
function saveNickname() {
  const value = draft.value.trim().slice(0, NICK_MAX);
  if (value) {
    nickname.value = value;
    mode.value = 'custom';
    localStorage.setItem(NICK_KEY, value);
  } else {
    useAnonymous();
  }
  editing.value = false;
}

function estimateWidth(msg: Msg) {
  const raw = (msg.nickname ? msg.nickname.length * 10 : 0) + msg.content.length * 13 + 44;
  return Math.min(Math.max(raw, 96), window.innerWidth * 0.62);
}

function measureLanes() {
  laneCount = Math.max(4, Math.floor((window.innerHeight - STAGE_TOP - STAGE_BOTTOM) / LANE_H));
}

function pickLane(now: number) {
  for (let i = 0; i < laneCount; i += 1) {
    const lane = (nextLane + i) % laneCount;
    if ((laneFreeAt.get(lane) ?? 0) <= now) {
      nextLane = (lane + 1) % laneCount;
      return lane;
    }
  }
  return -1;
}

/** 发一条弹幕：从右往左穿过整屏，播完即从 DOM 移除 */
function shoot(msg: Msg, prefill = false) {
  if (reduceMotion.value) return;
  // 同一条留言在墙上同时只允许存在一个实例，避免发送后出现两条
  if (shots.value.some((item) => item.id === msg.id)) return;
  const now = performance.now();
  const lane = prefill ? cursor % laneCount : pickLane(now);
  if (lane < 0) return;

  const width = estimateWidth(msg);
  const speed = 78 + Math.random() * 26; // px/s
  const duration = Math.min(26, Math.max(9, (window.innerWidth + width) / speed));
  const delay = prefill ? -Math.random() * Math.min(8, duration * 0.6) : 0;

  laneFreeAt.set(lane, now + ((width + 170) / speed) * 1000 + delay * 1000);
  shots.value.push({
    uid: uid++,
    id: msg.id,
    nickname: msg.nickname,
    content: msg.content,
    lane,
    top: STAGE_TOP + lane * LANE_H,
    duration: Number(duration.toFixed(2)),
    delay: Number(delay.toFixed(2))
  });
}

function dispatch() {
  if (reduceMotion.value || document.hidden || !pool.value.length) return;
  const msg = pool.value[cursor % pool.value.length];
  cursor += 1;
  shoot(msg);
}

function remove(shot: Shot) {
  shots.value = shots.value.filter((item) => item.uid !== shot.uid);
}

function wsUrl() {
  return `${API_BASE.replace(/^http/, 'ws')}/blog/v1/barrage/ws`;
}

/** 首屏预铺几条，避免开场空屏 */
function seed() {
  if (seeded || reduceMotion.value) return;
  seeded = true;
  for (let i = 0; i < 6 && pool.value.length; i += 1) {
    shoot(pool.value[cursor % pool.value.length], true);
    cursor += 1;
  }
}

function enter(msg: Msg) {
  // 自己发的消息先由 REST 响应入池，服务端广播到达时按 id 去重
  pool.value = [msg, ...pool.value.filter((item) => item.id !== msg.id)].slice(0, 60);
  shoot(msg);
}

function onMessage(event: MessageEvent) {
  lastSeen = Date.now();
  let payload: { type?: string; items?: Msg[]; item?: Msg };
  try {
    payload = JSON.parse(event.data as string);
  } catch {
    return;
  }
  if (payload.type === 'snapshot') {
    const seen = new Set<string>();
    pool.value = (payload.items ?? []).filter((item) => {
      if (seen.has(item.id)) return false;
      seen.add(item.id);
      return true;
    });
    loading.value = false;
    failed.value = false;
    seed();
  } else if (payload.type === 'new' && payload.item) {
    loading.value = false;
    enter(payload.item);
  }
}

function scheduleReconnect() {
  clearTimeout(reconnectTimer);
  reconnectTimer = setTimeout(() => {
    reconnectDelay = Math.min(reconnectDelay * 1.8, 15000);
    connect();
  }, reconnectDelay);
}

function connect() {
  clearTimeout(reconnectTimer);
  // 已有连接（或正在连接）时不再新建，防止多条实时通道同时收到同一广播
  if (socket && (socket.readyState === WebSocket.OPEN || socket.readyState === WebSocket.CONNECTING)) return;
  let ws: WebSocket;
  try {
    ws = new WebSocket(wsUrl());
  } catch {
    scheduleReconnect();
    return;
  }
  socket = ws;
  ws.onopen = () => {
    live.value = true;
    reconnectDelay = 1500;
    lastSeen = Date.now();
    notice.value = '';
  };
  ws.onmessage = onMessage;
  ws.onerror = () => ws.close();
  ws.onclose = () => {
    live.value = false;
    if (socket === ws) socket = null;
    // 实时通道不可用时，退化为一次性拉取，至少页面有内容
    if (!seeded && !restFallbackUsed) {
      restFallbackUsed = true;
      load().then(seed);
    }
    scheduleReconnect();
  };
}

async function load() {
  try {
    const res = await fetch(`${API_BASE}/blog/v1/barrage?limit=60`, {
      headers: { 'X-Visitor-Id': visitorId() }
    });
    const body = await res.json();
    if (body.code !== 0) throw new Error(body.message || '读取失败');
    pool.value = body.data ?? [];
    failed.value = false;
  } catch {
    failed.value = true;
  } finally {
    loading.value = false;
  }
}

async function send() {
  const content = text.value.trim();
  if (!content || sending.value) return;
  sending.value = true;
  notice.value = '';
  try {
    const res = await fetch(`${API_BASE}/blog/v1/barrage`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Visitor-Id': visitorId() },
      body: JSON.stringify({ nickname: effectiveNickname(), content })
    });
    const body = await res.json();
    if (body.code !== 0) throw new Error(body.message || '发送失败');
    // 先按 id 去重入池；实时通道可用时交给服务端广播触发飞屏，避免自己再飞一次
    pool.value = [body.data, ...pool.value.filter((item) => item.id !== body.data.id)].slice(0, 60);
    text.value = '';
    notice.value = '已贴上墙';
    if (socket?.readyState !== WebSocket.OPEN) {
      // 没有实时通道时立即飞屏；已有同 id 在飞时 shoot 会自动跳过
      enter(body.data);
    }
  } catch {
    failed.value = true;
    notice.value = '暂时发送失败，稍后再试';
  } finally {
    sending.value = false;
  }
}

let resizeTimer: ReturnType<typeof setTimeout> | undefined;
const onResize = () => {
  clearTimeout(resizeTimer);
  resizeTimer = setTimeout(measureLanes, 160);
};

const onVisible = () => {
  if (!document.hidden && socket?.readyState !== WebSocket.OPEN) connect();
};

onMounted(async () => {
  visitorId();
  reduceMotion.value = matchMedia('(prefers-reduced-motion: reduce)').matches;
  measureLanes();
  // 身份初始化：先读本地缓存昵称，登录后默认切到账户名
  nickname.value = localStorage.getItem(NICK_KEY) ?? '';
  await bootstrap();
  if (loggedIn.value) {
    accountName.value = user.value?.nickname || user.value?.username || '';
    mode.value = 'account';
  } else if (nickname.value) {
    mode.value = 'custom';
  } else {
    mode.value = 'anon';
  }
  connect();
  spawnTimer = setInterval(dispatch, 1000);
  // 服务端每 25 秒心跳一次，长时间静默说明连接已死，主动重连
  watchdogTimer = setInterval(() => {
    if (socket?.readyState === WebSocket.OPEN && Date.now() - lastSeen > SILENCE_LIMIT) {
      socket.close();
    }
  }, 15000);
  addEventListener('resize', onResize);
  document.addEventListener('visibilitychange', onVisible);
});

onBeforeUnmount(() => {
  clearInterval(spawnTimer);
  clearInterval(watchdogTimer);
  clearTimeout(resizeTimer);
  clearTimeout(reconnectTimer);
  socket?.close();
  socket = null;
  removeEventListener('resize', onResize);
  document.removeEventListener('visibilitychange', onVisible);
});
</script>

<template>
  <div class="wall">
    <!-- 弹幕舞台：从右向左循环飘过 -->
    <div v-if="!reduceMotion" class="stage" aria-hidden="true">
      <span
        v-for="shot in shots"
        :key="shot.uid"
        class="danmaku"
        :style="{
          top: `${shot.top}px`,
          animationDuration: `${shot.duration}s`,
          animationDelay: `${shot.delay}s`
        }"
        @animationend="remove(shot)"
      >
        <span class="avatar">{{ initial(shot.nickname) }}</span>
        <span class="name" v-if="shot.nickname">{{ shot.nickname }}</span>
        <span class="text">{{ shot.content }}</span>
      </span>
    </div>

    <!-- 关闭动效时退化为静态气泡 -->
    <ul v-else-if="pool.length" class="cloud">
      <li v-for="item in pool" :key="item.id">
        <span class="avatar">{{ initial(item.nickname) }}</span>
        <span class="name" v-if="item.nickname">{{ item.nickname }}</span>
        <span class="text">{{ item.content }}</span>
      </li>
    </ul>

    <p v-if="loading" class="state">正在把留言捞上来…</p>
    <p v-else-if="!pool.length" class="state">
      {{ failed ? '留言墙暂时没有接通，稍后再来。' : '还没有人留言，写下第一句吧。' }}
    </p>

    <p class="status">
      {{ pool.length }} 条留言 · {{ live ? '实时推送' : '正在连接…' }}
      <span v-if="notice"> · {{ notice }}</span>
    </p>

    <form class="composer" @submit.prevent="send">
      <div v-if="editing" class="nick-panel">
        <input
          v-model="draft"
          :maxlength="NICK_MAX"
          :placeholder="loggedIn ? '换个名字，或选择匿名 / 账户名' : '留个名字，最长 12 字'"
          aria-label="留言署名"
          autocomplete="off"
          @keydown.enter.prevent="saveNickname"
        />
        <button type="button" class="nick-clear" @click="useAnonymous">匿名</button>
        <button
          v-if="loggedIn && accountName"
          type="button"
          class="nick-clear"
          :class="{ on: accountMode }"
          @click="useAccount"
        >{{ accountName }}</button>
        <button type="button" class="nick-save" @click="saveNickname">保存</button>
      </div>
      <button
        type="button"
        class="nick"
        :class="{ account: accountMode }"
        :title="accountMode ? '已用账户名发送，点击可匿名或改名' : '设置署名'"
        @click="editing ? (editing = false) : openNickname()"
      >
        <span v-if="accountMode" class="nick-dot" aria-hidden="true"></span>
        {{ displayNickname }}
      </button>
      <input
        v-model="text"
        maxlength="60"
        placeholder="留下点什么吧~"
        aria-label="留言内容"
        autocomplete="off"
      />
      <button type="submit" :disabled="sending || !text.trim()">
        {{ sending ? '发送中…' : '贴上墙' }}
      </button>
    </form>
  </div>
</template>

<style scoped>
.wall {
  position: relative;
  min-height: 100vh;
}
/* 弹幕层：全局置顶，飞过刊头/输入条/播放器之上，仅让搜索浮层(90)盖住它 */
.stage {
  position: fixed;
  inset: 0;
  z-index: 75;
  overflow: hidden;
  pointer-events: none;
}
.danmaku {
  position: absolute;
  left: 100%;
  display: inline-flex;
  align-items: center;
  gap: 7px;
  max-width: 62vw;
  padding: 5px 14px 5px 5px;
  border: 1px solid rgba(255, 255, 255, 0.72);
  border-radius: var(--radius-full);
  background: rgba(255, 255, 255, 0.92);
  color: #111;
  font-family: var(--font-ui);
  font-size: 13px;
  line-height: 1.5;
  white-space: nowrap;
  box-shadow: 0 6px 18px rgba(0, 0, 0, 0.22);
  animation-name: danmaku-fly;
  animation-timing-function: linear;
  animation-fill-mode: forwards;
  will-change: transform;
  pointer-events: auto;
}
/* 悬停只暂停鼠标下的那一条，其余继续流动 */
@media (hover: hover) {
  .danmaku:hover {
    animation-play-state: paused;
  }
}
@keyframes danmaku-fly {
  from {
    transform: translateX(0);
  }
  to {
    transform: translateX(calc(-100vw - 100%));
  }
}
.avatar {
  flex: 0 0 auto;
  width: 24px;
  height: 24px;
  display: grid;
  place-items: center;
  border-radius: 50%;
  background: #111;
  color: #fff;
  font-size: 11px;
  letter-spacing: 0;
}
.name {
  flex: 0 0 auto;
  max-width: 96px;
  overflow: hidden;
  text-overflow: ellipsis;
  color: rgba(0, 0, 0, 0.5);
  font-size: 11px;
}
.text {
  overflow: hidden;
  text-overflow: ellipsis;
}
/* 静态退化布局 */
.cloud {
  margin: 0;
  padding: 108px 6vw 190px;
  list-style: none;
  display: flex;
  flex-wrap: wrap;
  align-content: flex-start;
  justify-content: center;
  gap: 14px 18px;
}
.cloud li {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  max-width: min(420px, 82vw);
  padding: 5px 15px 5px 5px;
  border: 1px solid rgba(255, 255, 255, 0.72);
  border-radius: var(--radius-full);
  background: rgba(255, 255, 255, 0.9);
  color: #111;
  font-family: var(--font-ui);
  font-size: 13px;
  line-height: 1.5;
  box-shadow: 0 6px 20px rgba(0, 0, 0, 0.18);
}
.cloud .text {
  white-space: nowrap;
}
.state {
  position: fixed;
  left: 50%;
  top: 46%;
  transform: translate(-50%, -50%);
  margin: 0;
  font-family: var(--font-ui);
  font-size: 13px;
  letter-spacing: 2px;
  color: rgba(255, 255, 255, 0.8);
  text-shadow: 0 2px 14px rgba(0, 0, 0, 0.5);
}
.status {
  position: fixed;
  left: 50%;
  bottom: 92px;
  transform: translateX(-50%);
  margin: 0;
  font-family: var(--font-ui);
  font-size: 10px;
  letter-spacing: 2px;
  white-space: nowrap;
  color: rgba(255, 255, 255, 0.55);
  text-shadow: 0 1px 10px rgba(0, 0, 0, 0.6);
}
.composer {
  position: fixed;
  left: 50%;
  bottom: 26px;
  transform: translateX(-50%);
  z-index: 20;
  width: min(520px, 90vw);
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 7px 7px 7px 8px;
  border: 1px solid rgba(255, 255, 255, 0.8);
  border-radius: var(--radius-full);
  background: rgba(255, 255, 255, 0.94);
  box-shadow: 0 14px 44px rgba(0, 0, 0, 0.3);
  backdrop-filter: blur(10px);
}
.composer input {
  flex: 1;
  min-width: 0;
  height: 34px;
  border: 0;
  outline: none;
  background: transparent;
  color: #111;
  font-family: var(--font-ui);
  font-size: 13px;
}
.composer input::placeholder {
  color: rgba(0, 0, 0, 0.35);
}
.composer button {
  flex: 0 0 auto;
  height: 34px;
  padding: 0 18px;
  border: 0;
  border-radius: var(--radius-full);
  background: #111;
  color: #fff;
  font-family: var(--font-ui);
  font-size: 12px;
  letter-spacing: 1px;
  cursor: pointer;
  transition: opacity 160ms linear, transform 160ms var(--ease-out);
}
.composer button:hover:not(:disabled) {
  transform: translateY(-1px);
}
.composer button:disabled {
  opacity: 0.4;
  cursor: default;
}
/* 昵称：左侧胶囊按钮，点开在输入框上方展开编辑条 */
.composer .nick {
  height: 30px;
  padding: 0 12px;
  max-width: 110px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  border: 1px solid rgba(0, 0, 0, 0.14);
  background: transparent;
  color: rgba(0, 0, 0, 0.55);
  font-size: 11px;
  letter-spacing: 0;
}
.composer .nick:hover {
  border-color: rgba(0, 0, 0, 0.42);
  color: #111;
  transform: none;
}
/* 账户名模式：青绿小点标识真实身份 */
.composer .nick.account {
  border-color: rgba(13, 111, 99, 0.45);
  color: #0d6f63;
}
.nick-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #0d6f63;
}
.nick-clear.on {
  border-color: rgba(13, 111, 99, 0.55);
  color: #0d6f63;
}
.nick-panel {
  position: absolute;
  left: 0;
  right: 0;
  bottom: calc(100% + 10px);
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 7px 7px 7px 16px;
  border: 1px solid rgba(255, 255, 255, 0.85);
  border-radius: var(--radius-full);
  background: rgba(255, 255, 255, 0.96);
  box-shadow: 0 14px 44px rgba(0, 0, 0, 0.28);
  backdrop-filter: blur(10px);
}
.nick-panel input {
  height: 30px;
  letter-spacing: 0;
}
.nick-panel input::placeholder {
  color: rgba(0, 0, 0, 0.32);
  letter-spacing: 0;
}
.composer .nick-clear,
.composer .nick-save {
  height: 28px;
  padding: 0 12px;
  font-size: 11px;
  letter-spacing: 0;
}
.composer .nick-clear {
  border: 1px solid rgba(0, 0, 0, 0.14);
  background: transparent;
  color: rgba(0, 0, 0, 0.5);
}
.composer .nick-clear:hover {
  border-color: rgba(0, 0, 0, 0.4);
  color: #111;
  transform: none;
}
@media (max-width: 760px) {
  .danmaku {
    max-width: 74vw;
    font-size: 12px;
    padding: 4px 12px 4px 4px;
  }
  .avatar {
    width: 22px;
    height: 22px;
  }
  .name {
    max-width: 64px;
  }
  .cloud {
    padding: 92px 14px 180px;
    gap: 10px;
  }
}
</style>
