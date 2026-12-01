<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';

interface Reply {
  id: string;
  nickname: string;
  website: string | null;
  content: string;
  createdAt: string;
  likeCount: number;
  owner: boolean;
  replyTo: string | null;
  replies: Reply[];
}

const props = defineProps<{
  targetType: 'article' | 'moment';
  targetId: string;
  /** 去掉卡片外框，用于嵌进其它卡片内部 */
  bare?: boolean;
  /** 默认收起，点标题栏展开 */
  collapsible?: boolean;
}>();

const API_BASE = import.meta.env.PUBLIC_BLOG_API ?? 'http://localhost:8090';
const EMOJIS = ['😊', '🎉', '🌸', '☕', '👍', '🐱'];

const open = ref(!props.collapsible);

const list = ref<Reply[]>([]);
const total = ref(0);
const page = ref(1);
const size = 10;
const loading = ref(false);
const submitting = ref(false);
const error = ref('');
const notice = ref('');

const nickname = ref('');
const website = ref('');
const content = ref('');
const replyTo = ref<Reply | null>(null);
const replyContent = ref('');

const visitorId = ref('');
const remaining = computed(() => 1000 - content.value.length);
const hasMore = computed(() => list.value.length < total.value);

function ensureVisitor(): string {
  if (visitorId.value) return visitorId.value;
  let value = localStorage.getItem('blog_visitor_id');
  if (!value) {
    value = crypto.randomUUID();
    localStorage.setItem('blog_visitor_id', value);
  }
  visitorId.value = value;
  return value;
}

function initials(name: string) {
  return (name || '匿').trim().slice(0, 1).toUpperCase();
}

function hue(name: string) {
  let sum = 0;
  for (const ch of name || '匿') sum = (sum + ch.codePointAt(0)!) % 360;
  return sum;
}

function when(value: string) {
  const time = new Date(value).getTime();
  const diff = Date.now() - time;
  if (diff < 60_000) return '刚刚';
  if (diff < 3_600_000) return `${Math.floor(diff / 60_000)} 分钟前`;
  if (diff < 86_400_000) return `${Math.floor(diff / 3_600_000)} 小时前`;
  if (diff < 7 * 86_400_000) return `${Math.floor(diff / 86_400_000)} 天前`;
  return new Date(value).toISOString().slice(0, 10);
}

async function load(reset = true) {
  loading.value = true;
  error.value = '';
  try {
    const params = new URLSearchParams({
      targetType: props.targetType,
      targetId: props.targetId,
      page: String(page.value),
      size: String(size)
    });
    const res = await fetch(`${API_BASE}/blog/v1/comments?${params}`, {
      headers: { 'X-Visitor-Id': ensureVisitor() }
    });
    const body = await res.json();
    if (body.code !== 0) throw new Error(body.message || '评论加载失败');
    total.value = body.data.total;
    list.value = reset ? body.data.items : [...list.value, ...body.data.items];
  } catch (e) {
    error.value = e instanceof Error ? e.message : '评论加载失败';
  } finally {
    loading.value = false;
  }
}

async function more() {
  page.value += 1;
  await load(false);
}

async function submit() {
  if (!content.value.trim()) {
    error.value = '先写点什么吧';
    return;
  }
  submitting.value = true;
  error.value = '';
  notice.value = '';
  try {
    const res = await fetch(`${API_BASE}/blog/v1/comments`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Visitor-Id': ensureVisitor() },
      body: JSON.stringify({
        targetType: props.targetType,
        targetId: props.targetId,
        parentId: replyTo.value?.id ?? null,
        nickname: nickname.value,
        website: website.value,
        content: content.value
      })
    });
    const body = await res.json();
    if (body.code !== 0) throw new Error(body.message || '发布失败');
    localStorage.setItem('blog_nickname', nickname.value);
    localStorage.setItem('blog_website', website.value);
    if (replyTo.value) {
      const root = list.value.find((item) => item.id === (replyTo.value!.id ?? ''));
      if (root) root.replies.push(body.data);
      else {
        list.value.forEach((item) => {
          if (item.replies.some((reply) => reply.id === replyTo.value!.id)) item.replies.push(body.data);
        });
      }
      replyTo.value = null;
      replyContent.value = '';
    } else {
      list.value.unshift(body.data);
      total.value += 1;
      content.value = '';
    }
    notice.value = '发布成功，谢谢你的留言～';
  } catch (e) {
    error.value = e instanceof Error ? e.message : '发布失败';
  } finally {
    submitting.value = false;
  }
}

async function submitReply(parent: Reply) {
  if (!replyContent.value.trim()) return;
  submitting.value = true;
  error.value = '';
  notice.value = '';
  try {
    const res = await fetch(`${API_BASE}/blog/v1/comments`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Visitor-Id': ensureVisitor() },
      body: JSON.stringify({
        targetType: props.targetType,
        targetId: props.targetId,
        parentId: parent.id,
        nickname: nickname.value,
        website: website.value,
        content: replyContent.value
      })
    });
    const body = await res.json();
    if (body.code !== 0) throw new Error(body.message || '回复失败');
    localStorage.setItem('blog_nickname', nickname.value);
    const root = list.value.find(
      (item) => item.id === parent.id || item.replies.some((reply) => reply.id === parent.id)
    );
    if (root) root.replies.push(body.data);
    total.value += 1;
    replyContent.value = '';
    replyTo.value = null;
    notice.value = '回复成功，谢谢你的留言～';
  } catch (e) {
    error.value = e instanceof Error ? e.message : '回复失败';
  } finally {
    submitting.value = false;
  }
}

async function remove(comment: Reply) {
  if (!window.confirm('确定删除这条评论吗？')) return;
  try {
    const res = await fetch(`${API_BASE}/blog/v1/comments/${comment.id}`, {
      method: 'DELETE',
      headers: { 'X-Visitor-Id': ensureVisitor() }
    });
    const body = await res.json();
    if (body.code !== 0) throw new Error(body.message || '删除失败');
    list.value = list.value
      .filter((item) => item.id !== comment.id)
      .map((item) => ({ ...item, replies: item.replies.filter((reply) => reply.id !== comment.id) }));
    total.value = Math.max(0, total.value - 1);
  } catch (e) {
    error.value = e instanceof Error ? e.message : '删除失败';
  }
}

function startReply(comment: Reply) {
  replyTo.value = comment;
  replyContent.value = '';
  requestAnimationFrame(() => {
    document.getElementById(`reply-input-${comment.id}`)?.focus();
  });
}

function appendEmoji(emoji: string, target: 'root' | 'reply') {
  if (target === 'root') content.value += emoji;
  else replyContent.value += emoji;
}

onMounted(() => {
  nickname.value = localStorage.getItem('blog_nickname') ?? '';
  website.value = localStorage.getItem('blog_website') ?? '';
  ensureVisitor();
  load();
});
</script>

<template>
  <section :class="['comments', { card: !bare, bare }]">
    <button
      v-if="collapsible"
      type="button"
      class="head toggle"
      :aria-expanded="open"
      @click="open = !open"
    >
      <span class="caret" :class="{ open }" aria-hidden="true">▸</span>
      <span class="title">评论</span>
      <span class="count">{{ total }}</span>
      <span class="hint">{{ open ? '收起' : '展开' }}</span>
    </button>
    <div v-else class="head">
      <h2>评论</h2>
      <span class="count">{{ total }}</span>
      <span class="hint">文明发言，友善交流</span>
    </div>

    <div v-show="open" class="panel">
      <form class="form" @submit.prevent="submit">
      <div class="row">
        <input v-model="nickname" class="input" maxlength="20" placeholder="昵称（可留空）" />
        <input v-model="website" class="input" maxlength="120" placeholder="站点 https://（可选）" />
      </div>
      <textarea
        v-model="content"
        class="textarea"
        maxlength="1000"
        rows="3"
        placeholder="说点什么吧…（支持 Markdown 之外的纯文本）"
      ></textarea>
      <div class="tools">
        <div class="emojis">
          <button
            v-for="emoji in EMOJIS"
            :key="emoji"
            type="button"
            class="emoji"
            @click="appendEmoji(emoji, 'root')"
          >
            {{ emoji }}
          </button>
        </div>
        <span class="left" :class="{ warn: remaining < 50 }">{{ remaining }}</span>
        <button class="submit" type="submit" :disabled="submitting">
          {{ submitting ? '发布中…' : '发表评论' }}
        </button>
      </div>
    </form>

    <p v-if="error" class="msg err">{{ error }}</p>
    <p v-if="notice" class="msg ok">{{ notice }}</p>

    <p v-if="loading && !list.length" class="empty">评论加载中…</p>
    <p v-else-if="!list.length" class="empty">还没有评论，来做第一个留言的人吧。</p>

    <ul class="list">
      <li v-for="comment in list" :key="comment.id" class="item">
        <div class="avatar" :style="{ background: `hsl(${hue(comment.nickname)} 78% 88%)` }">
          {{ initials(comment.nickname) }}
        </div>
        <div class="main">
          <div class="meta">
            <a
              v-if="comment.website"
              class="name"
              :href="comment.website"
              target="_blank"
              rel="noopener nofollow"
            >
              {{ comment.nickname }}
            </a>
            <span v-else class="name">{{ comment.nickname }}</span>
            <time>{{ when(comment.createdAt) }}</time>
            <span v-if="comment.owner" class="badge">我</span>
          </div>
          <p class="text">{{ comment.content }}</p>
          <div class="acts">
            <button type="button" class="link" @click="startReply(comment)">回复</button>
            <button v-if="comment.owner" type="button" class="link" @click="remove(comment)">
              删除
            </button>
          </div>

          <form
            v-if="replyTo && replyTo.id === comment.id"
            class="reply-form"
            @submit.prevent="submitReply(comment)"
          >
            <textarea
              :id="`reply-input-${comment.id}`"
              v-model="replyContent"
              class="textarea"
              maxlength="500"
              rows="2"
              :placeholder="`回复 @${comment.nickname}`"
            ></textarea>
            <div class="reply-tools">
              <button type="button" class="ghost" @click="replyTo = null">取消</button>
              <button class="submit" type="submit" :disabled="submitting">发送</button>
            </div>
          </form>

          <ul v-if="comment.replies.length" class="replies">
            <li v-for="reply in comment.replies" :key="reply.id" class="reply">
              <div
                class="avatar sm"
                :style="{ background: `hsl(${hue(reply.nickname)} 78% 88%)` }"
              >
                {{ initials(reply.nickname) }}
              </div>
              <div class="main">
                <div class="meta">
                  <span class="name">{{ reply.nickname }}</span>
                  <span v-if="reply.replyTo" class="to">回复 @{{ reply.replyTo }}</span>
                  <time>{{ when(reply.createdAt) }}</time>
                  <span v-if="reply.owner" class="badge">我</span>
                </div>
                <p class="text">{{ reply.content }}</p>
                <div class="acts">
                  <button type="button" class="link" @click="startReply(reply)">回复</button>
                  <button v-if="reply.owner" type="button" class="link" @click="remove(reply)">
                    删除
                  </button>
                </div>
                <form
                  v-if="replyTo && replyTo.id === reply.id"
                  class="reply-form"
                  @submit.prevent="submitReply(reply)"
                >
                  <textarea
                    :id="`reply-input-${reply.id}`"
                    v-model="replyContent"
                    class="textarea"
                    maxlength="500"
                    rows="2"
                    :placeholder="`回复 @${reply.nickname}`"
                  ></textarea>
                  <div class="reply-tools">
                    <button type="button" class="ghost" @click="replyTo = null">取消</button>
                    <button class="submit" type="submit" :disabled="submitting">发送</button>
                  </div>
                </form>
              </div>
            </li>
          </ul>
        </div>
      </li>
    </ul>

    <button v-if="hasMore" type="button" class="more" :disabled="loading" @click="more">
      {{ loading ? '加载中…' : `加载更多（还有 ${total - list.length} 条）` }}
    </button>
    </div>
  </section>
</template>

<style scoped>
.comments {
  margin-top: var(--sp-6);
  padding: 18px 20px 20px;
}
.head {
  display: flex;
  align-items: baseline;
  gap: 8px;
  margin-bottom: 14px;
}
h2 {
  margin: 0;
  font-size: var(--fs-h3);
}
.count {
  color: var(--brand-text);
  font-family: var(--font-mono);
  font-size: 12px;
}
.hint {
  margin-left: auto;
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 11px;
}
.head.toggle {
  width: 100%;
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--ink);
  text-align: left;
  cursor: pointer;
}
.toggle .title {
  font-family: var(--font-title);
  font-size: var(--fs-h3);
  font-weight: 700;
}
.toggle:hover .title,
.toggle:hover .hint {
  color: var(--brand-text);
}
.caret {
  display: inline-block;
  color: var(--ink-3);
  font-size: 11px;
  transition: transform 160ms var(--ease-pop);
}
.caret.open {
  transform: rotate(90deg);
}
.comments.bare {
  margin-top: 12px;
  padding: 0;
  border: 0;
  border-radius: 0;
  background: transparent;
  box-shadow: none;
}
.comments.bare .head {
  margin-bottom: 0;
}
.comments.bare .panel {
  margin-top: 12px;
}
.form {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.row {
  display: flex;
  gap: 8px;
}
.input {
  flex: 1;
  min-width: 0;
  height: 34px;
  padding: 0 12px;
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  background: var(--surface-2);
  color: var(--ink);
  font-family: var(--font-ui);
  font-size: 13px;
  outline: none;
}
.input:focus,
.textarea:focus {
  border-color: var(--brand);
  background: var(--surface);
}
.textarea {
  width: 100%;
  padding: 10px 12px;
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  background: var(--surface-2);
  color: var(--ink);
  font-family: var(--font-ui);
  font-size: 13px;
  line-height: 1.7;
  resize: vertical;
  outline: none;
}
.tools {
  display: flex;
  align-items: center;
  gap: 8px;
}
.emojis {
  display: inline-flex;
  gap: 2px;
}
.emoji {
  border: 0;
  background: transparent;
  font-size: 15px;
  line-height: 1;
  padding: 3px;
  cursor: pointer;
  border-radius: var(--radius-sm);
}
.emoji:hover {
  background: var(--surface-2);
}
.left {
  margin-left: auto;
  color: var(--ink-3);
  font-family: var(--font-mono);
  font-size: 11px;
}
.left.warn {
  color: var(--brand-text);
}
.submit {
  padding: 7px 16px;
  border: 0;
  border-radius: var(--radius-full);
  background: var(--grad);
  color: #fff;
  font-family: var(--font-ui);
  font-size: 13px;
  cursor: pointer;
}
.submit:disabled {
  opacity: 0.6;
  cursor: default;
}
.msg {
  margin: 10px 0 0;
  font-family: var(--font-ui);
  font-size: 12px;
}
.msg.err {
  color: #d1436b;
}
.msg.ok {
  color: #2f9e8f;
}
.empty {
  margin: 18px 0 4px;
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 12px;
}
.list {
  list-style: none;
  margin: 16px 0 0;
  padding: 0;
}
.item,
.reply {
  display: flex;
  gap: 10px;
  padding: 12px 0;
  border-top: 1px dashed var(--line);
}
.avatar {
  flex: 0 0 34px;
  width: 34px;
  height: 34px;
  border-radius: var(--radius-full);
  display: grid;
  place-items: center;
  color: #6b4a58;
  font-family: var(--font-title);
  font-size: 15px;
  user-select: none;
}
.avatar.sm {
  flex-basis: 28px;
  width: 28px;
  height: 28px;
  font-size: 12px;
}
.main {
  flex: 1;
  min-width: 0;
}
.meta {
  display: flex;
  align-items: center;
  gap: 8px;
  font-family: var(--font-ui);
  font-size: 11px;
  color: var(--ink-3);
}
.name {
  color: var(--ink);
  font-size: 13px;
  text-decoration: none;
}
.to {
  color: var(--ink-3);
}
.badge {
  padding: 0 5px;
  border-radius: 3px;
  background: var(--surface-2);
  color: var(--brand-text);
  font-size: 10px;
}
.text {
  margin: 5px 0 0;
  color: var(--ink);
  font-size: 14px;
  line-height: 1.75;
  white-space: pre-wrap;
  word-break: break-word;
}
.acts {
  display: flex;
  gap: 12px;
  margin-top: 4px;
}
.link {
  border: 0;
  background: transparent;
  padding: 0;
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 11px;
  cursor: pointer;
}
.link:hover {
  color: var(--brand-text);
}
.replies {
  list-style: none;
  margin: 8px 0 0;
  padding: 6px 12px;
  border-radius: var(--radius-sm);
  background: var(--surface-2);
}
.replies .reply:first-child {
  border-top: 0;
}
.replies .reply {
  padding: 8px 0;
}
.reply-form {
  margin-top: 8px;
}
.reply-tools {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 6px;
}
.ghost {
  padding: 6px 12px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: transparent;
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 12px;
  cursor: pointer;
}
.more {
  display: block;
  width: 100%;
  margin-top: 12px;
  padding: 9px 0;
  border: 1px dashed var(--line-dash);
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 12px;
  cursor: pointer;
}
.more:hover {
  color: var(--brand-text);
  border-color: var(--brand);
}
</style>
