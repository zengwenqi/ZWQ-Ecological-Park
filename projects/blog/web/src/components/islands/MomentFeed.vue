<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import LikeButton from './LikeButton.vue';
import CommentSection from './CommentSection.vue';

interface Moment {
  id: string;
  content: string;
  images: string[];
  mood: string | null;
  likeCount: number;
  commentCount: number;
  createdAt: string;
  mine: boolean;
}

interface MomentPage {
  total: number;
  page: number;
  size: number;
  items: Moment[];
}

const API_BASE = (import.meta.env.PUBLIC_BLOG_API ?? 'http://localhost:8090').replace(/\/$/, '');
const VISITOR_KEY = 'blog_visitor_id';
const PAGE_SIZE = 10;
const CONTENT_MAX = 2000;
const MOOD_MAX = 32;
const MAX_IMAGES = 9;
const MAX_FILE = 5 * 1024 * 1024;

const list = ref<Moment[]>([]);
const total = ref(0);
const page = ref(1);
const loading = ref(true);
const loadingMore = ref(false);
const failed = ref(false);
const content = ref('');
const mood = ref('');
const images = ref<string[]>([]);
const uploading = ref(false);
const publishing = ref(false);
const notice = ref('');
const error = ref('');
const busyId = ref('');

let visitor = '';

const hasMore = computed(() => list.value.length < total.value);
const remaining = computed(() => CONTENT_MAX - content.value.length);

function visitorId(): string {
  if (visitor) return visitor;
  let value = localStorage.getItem(VISITOR_KEY);
  if (!value) {
    value = crypto.randomUUID();
    localStorage.setItem(VISITOR_KEY, value);
  }
  visitor = value;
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
  const payload = await response.json().catch(() => ({}));
  if (!response.ok || payload.code !== 0) {
    throw new Error(payload.message ?? '请求失败');
  }
  return payload.data as T;
}

function when(value: string) {
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return date.toLocaleString('zh-CN', { hour12: false });
}

async function load(nextPage = 1) {
  if (nextPage === 1) {
    loading.value = true;
  } else {
    loadingMore.value = true;
  }
  error.value = '';
  try {
    const data = await call<MomentPage>(`/blog/v1/moments?page=${nextPage}&size=${PAGE_SIZE}`);
    list.value = nextPage === 1 ? data.items : [...list.value, ...data.items];
    page.value = data.page;
    total.value = data.total;
    failed.value = false;
  } catch (e) {
    if (nextPage === 1) {
      failed.value = true;
    } else {
      error.value = e instanceof Error ? e.message : '加载失败';
    }
  } finally {
    loading.value = false;
    loadingMore.value = false;
  }
}

async function publish() {
  const body = content.value.trim();
  if (!body || publishing.value || uploading.value) return;
  publishing.value = true;
  error.value = '';
  notice.value = '';
  try {
    const created = await call<Moment>('/blog/v1/moments', {
      method: 'POST',
      body: JSON.stringify({ content: body, images: images.value, mood: mood.value.trim() || null })
    });
    list.value = [created, ...list.value];
    total.value += 1;
    content.value = '';
    mood.value = '';
    images.value = [];
    notice.value = '发好了';
  } catch (e) {
    error.value = e instanceof Error ? e.message : '发布失败，稍后再试';
  } finally {
    publishing.value = false;
  }
}

/** 选图即上传，拿到服务端地址后随动态一起提交 */
async function pick(event: Event) {
  const input = event.target as HTMLInputElement;
  const files = Array.from(input.files ?? []);
  input.value = '';
  if (!files.length) return;
  error.value = '';
  notice.value = '';
  const room = MAX_IMAGES - images.value.length;
  if (room <= 0) {
    error.value = `最多只能放 ${MAX_IMAGES} 张图`;
    return;
  }
  uploading.value = true;
  try {
    for (const file of files.slice(0, room)) {
      if (!file.type.startsWith('image/')) {
        error.value = '只支持图片文件';
        continue;
      }
      if (file.size > MAX_FILE) {
        error.value = '单张图片不能超过 5MB';
        continue;
      }
      const form = new FormData();
      form.append('file', file);
      const response = await fetch(`${API_BASE}/blog/v1/uploads`, {
        method: 'POST',
        headers: { 'X-Visitor-Id': visitorId() },
        body: form
      });
      const payload = await response.json().catch(() => ({}));
      if (!response.ok || payload.code !== 0) {
        throw new Error(payload.message ?? '图片上传失败');
      }
      images.value.push(payload.data.url);
    }
  } catch (e) {
    error.value = e instanceof Error ? e.message : '图片上传失败，稍后再试';
  } finally {
    uploading.value = false;
  }
}

function dropImage(index: number) {
  images.value.splice(index, 1);
}

async function remove(moment: Moment) {
  if (!window.confirm('确认删除这条动态？评论和点赞会一起消失。')) return;
  busyId.value = moment.id;
  error.value = '';
  notice.value = '';
  try {
    await call(`/blog/v1/moments/${moment.id}`, { method: 'DELETE' });
    list.value = list.value.filter((item) => item.id !== moment.id);
    total.value = Math.max(0, total.value - 1);
    notice.value = '已删除 1 条动态';
  } catch (e) {
    error.value = e instanceof Error ? e.message : '删除失败';
  } finally {
    busyId.value = '';
  }
}

onMounted(() => load(1));
</script>

<template>
  <section class="feed">
    <form class="compose card" @submit.prevent="publish">
      <textarea
        v-model="content"
        :maxlength="CONTENT_MAX"
        rows="3"
        placeholder="今天想记点什么？"
        aria-label="动态内容"
      ></textarea>
      <ul v-if="images.length" class="previews">
        <li v-for="(src, index) in images" :key="src">
          <img :src="src" alt="待发布配图" />
          <button type="button" aria-label="移除这张图" @click="dropImage(index)">×</button>
        </li>
      </ul>
      <div class="compose-foot">
        <label class="pick" :class="{ busy: uploading || images.length >= MAX_IMAGES }">
          <input
            type="file"
            accept="image/png,image/jpeg,image/webp,image/gif"
            multiple
            hidden
            :disabled="uploading || images.length >= MAX_IMAGES"
            @change="pick"
          />
          {{ uploading ? '上传中…' : images.length ? `配图 ${images.length}/${MAX_IMAGES}` : '配图' }}
        </label>
        <input
          v-model="mood"
          :maxlength="MOOD_MAX"
          class="mood"
          placeholder="心情（可选）"
          aria-label="心情标签"
          autocomplete="off"
        />
        <span class="count" :class="{ warn: remaining < 100 }">{{ remaining }}</span>
        <button type="submit" :disabled="publishing || uploading || !content.trim()">
          {{ publishing ? '发布中…' : '发布' }}
        </button>
      </div>
    </form>

    <p v-if="error" class="msg err">{{ error }}</p>
    <p v-else-if="notice" class="msg ok">{{ notice }}</p>

    <p v-if="loading" class="state">正在把动态捞上来…</p>
    <p v-else-if="failed" class="state">动态暂时没有接通，稍后再来看看。</p>
    <p v-else-if="!list.length" class="state">还没有动态，写下第一条吧。</p>

    <div v-else class="timeline">
      <article v-for="moment in list" :key="moment.id" class="tl-item">
        <div class="tl-date">
          <strong>{{ new Date(moment.createdAt).getDate().toString().padStart(2, '0') }}</strong>
          <span>{{ new Date(moment.createdAt).getMonth() + 1 }} 月</span>
        </div>
        <div class="card tl-card">
          <p class="tl-meta">
            <time :datetime="moment.createdAt">{{ when(moment.createdAt) }}</time>
            <span v-if="moment.mood" class="mood-chip"># {{ moment.mood }}</span>
            <span v-if="moment.mine" class="mine">我的</span>
          </p>
          <p class="body">{{ moment.content }}</p>
          <div v-if="moment.images.length" class="shots">
            <img
              v-for="(src, index) in moment.images"
              :key="src + index"
              :src="src"
              alt="动态配图"
              loading="lazy"
            />
          </div>
          <div class="tl-foot">
            <LikeButton target-type="moment" :target-id="moment.id" :initial-count="moment.likeCount" />
            <span class="comments">{{ moment.commentCount }} 条评论</span>
            <button
              v-if="moment.mine"
              type="button"
              class="del"
              :disabled="busyId === moment.id"
              @click="remove(moment)"
            >
              删除
            </button>
          </div>
          <div class="tl-comments">
            <CommentSection target-type="moment" :target-id="moment.id" bare collapsible />
          </div>
        </div>
      </article>
    </div>

    <div v-if="hasMore" class="more">
      <button type="button" :disabled="loadingMore" @click="load(page + 1)">
        {{ loadingMore ? '加载中…' : '加载更多' }}
      </button>
    </div>
  </section>
</template>

<style scoped>
.feed {
  display: flex;
  flex-direction: column;
  gap: var(--sp-4);
}
.card {
  background: var(--surface);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-1);
}
.compose {
  padding: 12px 14px 10px;
}
.compose textarea {
  width: 100%;
  min-height: 68px;
  padding: 0;
  border: 0;
  outline: none;
  resize: vertical;
  background: transparent;
  color: var(--ink);
  font-family: inherit;
  font-size: 15px;
  line-height: 1.7;
}
.compose textarea::placeholder {
  color: var(--ink-3);
}
.previews {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(72px, 1fr));
  gap: 6px;
  margin: 8px 0 0;
  padding: 0;
  list-style: none;
}
.previews li {
  position: relative;
}
.previews img {
  display: block;
  width: 100%;
  aspect-ratio: 1;
  object-fit: cover;
  border-radius: 10px;
}
.previews button {
  position: absolute;
  top: 3px;
  right: 3px;
  width: 20px;
  height: 20px;
  padding: 0;
  border: 0;
  border-radius: 50%;
  background: rgba(0, 0, 0, 0.55);
  color: #fff;
  font-size: 13px;
  line-height: 20px;
  cursor: pointer;
}
.pick {
  display: inline-flex;
  flex: 0 0 auto;
  align-items: center;
  height: 26px;
  padding: 0 10px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 11px;
  cursor: pointer;
}
.pick.busy {
  opacity: 0.5;
  cursor: default;
}
.compose-foot {
  display: flex;
  align-items: center;
  gap: 10px;
  padding-top: 8px;
  border-top: 1px dashed var(--line);
}
.compose-foot .mood {
  flex: 1;
  min-width: 0;
  height: 30px;
  border: 0;
  outline: none;
  background: transparent;
  color: var(--brand-text);
  font-family: var(--font-ui);
  font-size: 12px;
}
.count {
  color: var(--ink-3);
  font-family: var(--font-mono);
  font-size: 11px;
}
.count.warn {
  color: #d1436b;
}
.compose-foot button {
  flex: 0 0 auto;
  height: 32px;
  padding: 0 18px;
  border: 0;
  border-radius: var(--radius-full);
  background: var(--grad);
  color: #fff;
  font-family: var(--font-ui);
  font-size: 12px;
  letter-spacing: 1px;
  cursor: pointer;
  transition: opacity 160ms linear;
}
.compose-foot button:disabled {
  opacity: 0.4;
  cursor: default;
}
.msg {
  position: fixed;
  right: 20px;
  bottom: 20px;
  z-index: 60;
  margin: 0;
  padding: 8px 16px;
  border-radius: var(--radius-full);
  background: var(--surface);
  box-shadow: var(--shadow-2);
  font-family: var(--font-ui);
  font-size: 12px;
}
.msg.err {
  color: #d1436b;
}
.msg.ok {
  color: #2f9e8f;
}
.state {
  margin: 0;
  padding: 28px 0;
  text-align: center;
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: var(--fs-small);
}
.timeline {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: var(--sp-4);
  padding-left: 4px;
}
.timeline::before {
  content: '';
  position: absolute;
  left: 46px;
  top: 8px;
  bottom: 8px;
  border-left: 1px dashed var(--line-dash);
}
.tl-item {
  position: relative;
  display: flex;
  gap: 16px;
}
.tl-date {
  flex: 0 0 44px;
  text-align: center;
  padding-top: 10px;
  color: var(--ink-3);
  font-family: var(--font-ui);
}
.tl-date strong {
  display: block;
  color: var(--brand-text);
  font-size: 20px;
  line-height: 1.1;
}
.tl-date span {
  font-size: 11px;
}
.tl-card {
  flex: 1;
  min-width: 0;
  padding: 12px 16px 14px;
}
.tl-meta {
  display: flex;
  align-items: center;
  gap: 10px;
  margin: 0 0 6px;
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 11px;
}
.mood-chip {
  color: var(--brand-text);
}
.mine {
  padding: 1px 7px;
  border-radius: var(--radius-full);
  background: var(--surface-2);
  color: var(--brand-text);
}
.body {
  margin: 0;
  font-size: 15px;
  line-height: 1.75;
  white-space: pre-wrap;
  word-break: break-word;
}
.shots {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 6px;
  margin-top: 10px;
}
.shots img {
  width: 100%;
  aspect-ratio: 1;
  object-fit: cover;
  border-radius: 10px;
}
.tl-foot {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 10px;
  padding-top: 10px;
  border-top: 1px dashed var(--line);
}
.comments {
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 11px;
}
.del {
  margin-left: auto;
  padding: 2px 10px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: transparent;
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 11px;
  cursor: pointer;
}
.del:hover:not(:disabled) {
  border-color: #e0526f;
  color: #d1436b;
}
.del:disabled {
  opacity: 0.5;
  cursor: default;
}
.more {
  display: flex;
  justify-content: center;
  padding: 6px 0 4px;
}
.more button {
  padding: 5px 18px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: var(--surface);
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 12px;
  cursor: pointer;
}
.more button:disabled {
  opacity: 0.5;
  cursor: default;
}
@media (max-width: 600px) {
  .timeline::before {
    display: none;
  }
  .tl-date {
    flex-basis: 34px;
  }
}
</style>
