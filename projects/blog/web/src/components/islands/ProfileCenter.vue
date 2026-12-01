<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { bootstrap, call, loggedIn, message, user } from '@/lib/auth';

interface PlaylistView {
  id: string;
  name: string;
  kind: 'system' | 'liked' | 'custom';
  trackCount: number;
  visibility: number;
}

interface MusicTrack {
  id: string;
  title: string;
  artist: string;
  coverUrl: string;
  url: string;
  status: number;
  reviewNote: string;
  createdAt: string;
}

interface ArticleSummary {
  id: string;
  slug: string;
  title: string;
  status: string;
  rejectReason: string;
  type: string;
  updatedAt: string;
}

const booting = ref(true);
const loading = ref(false);
const playlists = ref<PlaylistView[]>([]);
const tracks = ref<MusicTrack[]>([]);
const articles = ref<ArticleSummary[]>([]);
const error = ref('');

const uploadOpen = ref(false);
const uploading = ref(false);
const uploadError = ref('');
const form = reactive({ title: '', artist: '', file: null as File | null, cover: null as File | null });
const fileInput = ref<HTMLInputElement | null>(null);
const coverInput = ref<HTMLInputElement | null>(null);
const audioName = ref('');
const coverName = ref('');
const coverPreview = ref('');
const busy = ref('');
const toast = ref('');
let toastTimer: ReturnType<typeof setTimeout> | null = null;

const likedCount = computed(() => playlists.value.find((item) => item.kind === 'liked')?.trackCount ?? 0);
const customCount = computed(() => playlists.value.filter((item) => item.kind === 'custom').length);
const displayName = computed(() => user.value?.nickname || user.value?.username || '访客');
const initial = computed(() => displayName.value.slice(0, 1).toUpperCase());

function notify(text: string) {
  toast.value = text;
  if (toastTimer) clearTimeout(toastTimer);
  toastTimer = setTimeout(() => {
    toast.value = '';
  }, 2800);
}

function statusText(status: number) {
  return status === 1 ? '已发布' : status === 2 ? '已驳回' : status === 3 ? '已下架' : '审核中';
}

function statusClass(status: number) {
  return status === 1 ? 'ok' : status === 2 ? 'bad' : status === 3 ? 'muted' : 'wait';
}

function articleStatus(status: string) {
  return status === 'published'
    ? '已发布'
    : status === 'rejected'
      ? '已驳回'
      : status === 'draft'
        ? '草稿'
        : '审核中';
}

function articleClass(status: string) {
  return status === 'published' ? 'ok' : status === 'rejected' ? 'bad' : status === 'draft' ? 'muted' : 'wait';
}

function when(value: string) {
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return '';
  return date.toLocaleDateString('zh-CN');
}

async function loadAll() {
  loading.value = true;
  error.value = '';
  try {
    const [lists, uploads, posts] = await Promise.all([
      call<PlaylistView[]>('/blog/v1/me/playlists'),
      call<MusicTrack[]>('/blog/v1/me/music'),
      call<ArticleSummary[]>('/blog/v1/me/articles')
    ]);
    playlists.value = lists;
    tracks.value = uploads;
    articles.value = posts;
  } catch (e) {
    error.value = message(e, '个人中心加载失败');
  } finally {
    loading.value = false;
  }
}

function pickAudio(event: Event) {
  const el = event.target as HTMLInputElement;
  form.file = el.files?.[0] ?? null;
  audioName.value = form.file?.name ?? '';
}

function pickCover(event: Event) {
  const el = event.target as HTMLInputElement;
  form.cover = el.files?.[0] ?? null;
  coverName.value = form.cover?.name ?? '';
  if (coverPreview.value) URL.revokeObjectURL(coverPreview.value);
  coverPreview.value = form.cover ? URL.createObjectURL(form.cover) : '';
}

function openUpload() {
  form.title = '';
  form.artist = '';
  form.file = null;
  form.cover = null;
  audioName.value = '';
  coverName.value = '';
  if (coverPreview.value) URL.revokeObjectURL(coverPreview.value);
  coverPreview.value = '';
  uploadError.value = '';
  uploadOpen.value = true;
}

async function submitUpload() {
  if (!form.file) {
    uploadError.value = '请选择音频文件';
    return;
  }
  if (!form.cover) {
    uploadError.value = '请选择封面图片（必填）';
    return;
  }
  if (!form.title.trim()) {
    uploadError.value = '请填写曲名';
    return;
  }
  if (form.file.size > 20 * 1024 * 1024) {
    uploadError.value = '音频不能超过 20MB';
    return;
  }
  uploading.value = true;
  uploadError.value = '';
  const body = new FormData();
  body.append('file', form.file);
  body.append('cover', form.cover);
  body.append('title', form.title.trim());
  body.append('artist', form.artist.trim());
  try {
    const created = await call<MusicTrack>('/blog/v1/music', { method: 'POST', body });
    tracks.value = [created, ...tracks.value];
    uploadOpen.value = false;
    notify('已提交审核，站长通过后即可在音乐馆看到');
  } catch (e) {
    uploadError.value = message(e, '上传失败');
  } finally {
    uploading.value = false;
  }
}

async function removeArticle(item: ArticleSummary) {
  if (item.status === 'published') return;
  if (busy.value !== item.id) {
    busy.value = item.id;
    setTimeout(() => {
      if (busy.value === item.id) busy.value = '';
    }, 3000);
    return;
  }
  try {
    await call(`/blog/v1/me/articles/${item.id}`, { method: 'DELETE' });
    articles.value = articles.value.filter((row) => row.id !== item.id);
    notify('文章已删除');
  } catch (e) {
    notify(message(e, '删除失败'));
  } finally {
    busy.value = '';
  }
}

function goLogin() {
  location.href = `/login?next=${encodeURIComponent('/me')}`;
}

onMounted(async () => {
  await bootstrap();
  booting.value = false;
  if (loggedIn.value) {
    await loadAll();
  }
});
</script>

<template>
  <div class="me">
    <div v-if="booting" class="state">正在确认登录状态…</div>

    <div v-else-if="!loggedIn" class="gate">
      <p>个人中心需要登录后访问。</p>
      <button type="button" class="btn main" @click="goLogin">去登录</button>
    </div>

    <template v-else>
      <header class="profile">
        <div class="avatar">
          <img v-if="user?.avatarUrl" :src="user.avatarUrl" alt="" />
          <span v-else>{{ initial }}</span>
        </div>
        <div class="who">
          <p class="eyebrow">MY SPACE</p>
          <h1>{{ displayName }}</h1>
          <p class="meta">
            @{{ user?.username }}
            <span class="role" :class="{ admin: user?.admin }">{{ user?.admin ? '站长' : '用户' }}</span>
          </p>
        </div>
        <div class="tiles">
          <div class="tile"><b>{{ likedCount }}</b><span>我喜欢</span></div>
          <div class="tile"><b>{{ customCount }}</b><span>自建歌单</span></div>
          <div class="tile"><b>{{ tracks.length }}</b><span>我的上传</span></div>
          <div class="tile"><b>{{ articles.length }}</b><span>我的文章</span></div>
        </div>
      </header>

      <div v-if="loading" class="state">加载中…</div>
      <div v-else-if="error" class="state">
        {{ error }}
        <button type="button" class="link" @click="loadAll">重试</button>
      </div>

      <template v-else>
        <section class="block">
          <div class="block-head">
            <h2>我的歌单</h2>
            <a class="link" href="/music">进入音乐馆 →</a>
          </div>
          <div v-if="!playlists.length" class="empty">还没有歌单，去音乐馆创建一个。</div>
          <div v-else class="pl-grid">
            <a v-for="item in playlists" :key="item.id" class="pl-card" href="/music">
              <span class="pl-name">{{ item.name }}</span>
              <span class="pl-info">
                {{ item.trackCount }} 首 · {{ item.kind === 'liked' ? '喜欢' : '自建' }}
              </span>
            </a>
          </div>
        </section>

        <section class="block">
          <div class="block-head">
            <h2>我的上传</h2>
            <button type="button" class="btn ghost" @click="openUpload">上传音乐</button>
          </div>
          <div v-if="!tracks.length" class="empty">还没有上传过音乐，封面与音频都准备好后点右上角上传。</div>
          <div v-else class="rows">
            <div v-for="track in tracks" :key="track.id" class="row">
              <span class="thumb">
                <img v-if="track.coverUrl" :src="track.coverUrl" alt="" />
                <span v-else>♪</span>
              </span>
              <span class="row-main">
                <span class="row-title">{{ track.title }}</span>
                <span class="row-sub">{{ track.artist }} · {{ when(track.createdAt) }}</span>
              </span>
              <span class="badge" :class="statusClass(track.status)">{{ statusText(track.status) }}</span>
              <span v-if="track.reviewNote" class="note">{{ track.reviewNote }}</span>
            </div>
          </div>
        </section>

        <section class="block">
          <div class="block-head">
            <h2>我的文章</h2>
            <a class="btn ghost" href="/write">写文章</a>
          </div>
          <div v-if="!articles.length" class="empty">还没有投稿，写一篇试试。</div>
          <div v-else class="rows">
            <div v-for="item in articles" :key="item.id" class="row">
              <span class="row-main">
                <span class="row-title">{{ item.title }}</span>
                <span class="row-sub">{{ item.type }} · 更新于 {{ when(item.updatedAt) }}</span>
                <span v-if="item.rejectReason" class="note">驳回原因：{{ item.rejectReason }}</span>
              </span>
              <span class="badge" :class="articleClass(item.status)">{{ articleStatus(item.status) }}</span>
              <span class="row-ops">
                <a v-if="item.status !== 'published'" class="link" :href="`/write?id=${item.id}`">编辑</a>
                <button
                  v-if="item.status !== 'published'"
                  type="button"
                  class="link danger"
                  @click="removeArticle(item)"
                >{{ busy === item.id ? '确认删除?' : '删除' }}</button>
              </span>
            </div>
          </div>
        </section>
      </template>
    </template>

    <div v-if="uploadOpen" class="dialog" @click.self="uploadOpen = false">
      <div class="card">
        <h3>上传音乐</h3>
        <label class="field">
          <span>曲名</span>
          <input v-model="form.title" type="text" maxlength="64" placeholder="必填" />
        </label>
        <label class="field">
          <span>艺人</span>
          <input v-model="form.artist" type="text" maxlength="64" placeholder="可留空，默认「未知」" />
        </label>
        <div class="field file">
          <span>封面（必填）</span>
          <input ref="coverInput" type="file" accept="image/*" hidden @change="pickCover" />
          <button type="button" class="btn ghost" @click="coverInput?.click()">选择图片</button>
          <img v-if="coverPreview" :src="coverPreview" class="cover-preview" alt="封面预览" />
          <span v-else class="file-name">{{ coverName || 'JPG / PNG / WebP / GIF，≤5MB' }}</span>
        </div>
        <div class="field file">
          <span>音频</span>
          <input ref="fileInput" type="file" accept="audio/*" hidden @change="pickAudio" />
          <button type="button" class="btn ghost" @click="fileInput?.click()">选择文件</button>
          <span class="file-name">{{ audioName || 'MP3 / M4A / AAC / OGG / WAV / FLAC，≤20MB' }}</span>
        </div>
        <p v-if="uploadError" class="err">{{ uploadError }}</p>
        <p class="tip">上传后进入审核，站长通过后自动进入曲库与公开歌单可添加范围。</p>
        <div class="dialog-ops">
          <button type="button" class="btn ghost" @click="uploadOpen = false">取消</button>
          <button type="button" class="btn main" :disabled="uploading" @click="submitUpload">
            {{ uploading ? '上传中…' : '提交审核' }}
          </button>
        </div>
      </div>
    </div>

    <div v-if="toast" class="toast">{{ toast }}</div>
  </div>
</template>

<style scoped>
.me {
  max-width: 980px;
  margin-inline: auto;
  padding: var(--sp-2) 0 var(--sp-7);
}

.profile {
  display: flex;
  align-items: center;
  gap: var(--sp-4);
  flex-wrap: wrap;
  padding-bottom: var(--sp-4);
  border-bottom: 1px dashed var(--line-dash);
}

.avatar {
  width: 76px;
  height: 76px;
  flex: 0 0 auto;
  border-radius: var(--radius-full);
  overflow: hidden;
  display: grid;
  place-items: center;
  background: var(--grad);
  color: #fff;
  font-family: var(--font-title);
  font-size: 30px;
}

.avatar img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.eyebrow {
  margin: 0 0 6px;
  font-family: var(--font-ui);
  font-size: 10px;
  letter-spacing: 5px;
  color: var(--ink-3);
}

.who h1 {
  font-size: 26px;
  letter-spacing: 1px;
}

.meta {
  margin: 4px 0 0;
  font-family: var(--font-ui);
  font-size: 12px;
  color: var(--ink-3);
}

.role {
  margin-left: 8px;
  padding: 2px 8px;
  border-radius: var(--radius-full);
  background: var(--surface-2);
  color: var(--ink-2);
}

.role.admin {
  background: var(--brand);
  color: var(--surface);
}

.tiles {
  display: flex;
  gap: 8px;
  margin-left: auto;
}

.tile {
  min-width: 78px;
  padding: 10px 14px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  text-align: center;
  font-family: var(--font-ui);
}

.tile b {
  display: block;
  font-family: var(--font-title);
  font-size: 20px;
  color: var(--ink);
}

.tile span {
  font-size: 11px;
  color: var(--ink-3);
}

.block {
  margin-top: var(--sp-5);
}

.block-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: var(--sp-3);
}

.block-head h2 {
  font-size: 18px;
  letter-spacing: 1px;
}

.pl-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(190px, 1fr));
  gap: 10px;
}

.pl-card {
  display: grid;
  gap: 4px;
  padding: 14px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
  text-decoration: none;
  transition: border-color 140ms linear, transform 180ms var(--ease-out);
}

.pl-card:hover {
  border-color: var(--brand);
  transform: translateY(-2px);
}

.pl-name {
  font-family: var(--font-ui);
  font-size: 13.5px;
  color: var(--ink);
}

.pl-info {
  font-family: var(--font-ui);
  font-size: 11.5px;
  color: var(--ink-3);
}

.rows {
  display: grid;
  gap: 2px;
}

.row {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 9px 10px;
  border-radius: var(--radius-md);
}

.row:hover {
  background: var(--surface-2);
}

.thumb {
  width: 42px;
  height: 42px;
  flex: 0 0 auto;
  border-radius: var(--radius-sm);
  overflow: hidden;
  display: grid;
  place-items: center;
  background: var(--grad);
  color: #fff;
  font-size: 15px;
}

.thumb img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.row-main {
  flex: 1;
  min-width: 0;
  display: grid;
  gap: 2px;
}

.row-title {
  font-family: var(--font-ui);
  font-size: 13.5px;
  color: var(--ink);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.row-sub {
  font-family: var(--font-ui);
  font-size: 11.5px;
  color: var(--ink-3);
}

.note {
  font-family: var(--font-ui);
  font-size: 11.5px;
  color: #d64b6e;
}

.badge {
  flex: 0 0 auto;
  padding: 2px 10px;
  border-radius: var(--radius-full);
  font-family: var(--font-ui);
  font-size: 11px;
}

.badge.ok {
  background: rgba(67, 160, 110, 0.14);
  color: #2f8a5b;
}

.badge.wait {
  background: rgba(214, 158, 46, 0.16);
  color: #a5771a;
}

.badge.bad {
  background: rgba(214, 75, 110, 0.14);
  color: #c0365b;
}

.badge.muted {
  background: var(--surface-2);
  color: var(--ink-3);
}

.row-ops {
  display: flex;
  align-items: center;
  gap: 10px;
  flex: 0 0 auto;
}

.link {
  border: 0;
  background: transparent;
  padding: 0;
  font-family: var(--font-ui);
  font-size: 12px;
  color: var(--brand-text);
  text-decoration: none;
  cursor: pointer;
}

.link:hover {
  text-decoration: underline;
}

.link.danger {
  color: #d64b6e;
}

.empty {
  padding: var(--sp-5);
  border: 1px dashed var(--line-dash);
  border-radius: var(--radius-md);
  font-family: var(--font-ui);
  font-size: 12.5px;
  color: var(--ink-3);
}

.state,
.gate {
  margin-top: var(--sp-5);
  padding: var(--sp-6);
  border: 1px dashed var(--line-dash);
  border-radius: var(--radius-lg);
  background: var(--surface);
  text-align: center;
  font-family: var(--font-ui);
  font-size: 13px;
  color: var(--ink-2);
}

.btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  padding: 8px 18px;
  border-radius: var(--radius-full);
  border: 1px solid transparent;
  font-family: var(--font-ui);
  font-size: 12.5px;
  text-decoration: none;
  cursor: pointer;
}

.btn.main {
  background: var(--brand);
  border-color: var(--brand);
  color: var(--surface);
}

.btn.ghost {
  background: transparent;
  border-color: var(--line);
  color: var(--ink-2);
}

.btn:disabled {
  opacity: 0.45;
  cursor: default;
}

.dialog {
  position: fixed;
  inset: 0;
  z-index: 70;
  display: grid;
  place-items: center;
  padding: 20px;
  background: rgba(0, 0, 0, 0.42);
}

.card {
  width: 100%;
  max-width: 430px;
  padding: var(--sp-5);
  border-radius: var(--radius-lg);
  background: var(--surface);
  box-shadow: var(--shadow-2);
}

.card h3 {
  margin: 0 0 14px;
  font-size: 18px;
}

.field {
  display: grid;
  gap: 6px;
  margin-bottom: 12px;
  font-family: var(--font-ui);
  font-size: 12px;
  color: var(--ink-2);
}

.field input[type='text'] {
  width: 100%;
  padding: 9px 12px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface-2);
  color: var(--ink);
  font-family: var(--font-ui);
  font-size: 13px;
  outline: none;
}

.field.file {
  grid-template-columns: 84px auto 1fr;
  align-items: center;
  gap: 10px;
}

.file-name {
  font-size: 11.5px;
  color: var(--ink-3);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.cover-preview {
  width: 44px;
  height: 44px;
  border-radius: var(--radius-sm);
  object-fit: cover;
}

.err {
  margin: 0 0 8px;
  font-family: var(--font-ui);
  font-size: 12px;
  color: #d64b6e;
}

.tip {
  margin: 0 0 14px;
  font-family: var(--font-ui);
  font-size: 11.5px;
  line-height: 1.7;
  color: var(--ink-3);
}

.dialog-ops {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}

.toast {
  position: fixed;
  top: calc(var(--header-h) + 16px);
  left: 50%;
  transform: translateX(-50%);
  z-index: 80;
  padding: 8px 18px;
  border-radius: var(--radius-full);
  background: var(--ink);
  color: var(--surface);
  font-family: var(--font-ui);
  font-size: 12.5px;
}

@media (max-width: 640px) {
  .tiles {
    margin-left: 0;
    width: 100%;
  }
  .tile {
    flex: 1;
    min-width: 0;
  }
  .field.file {
    grid-template-columns: 1fr;
  }
}
</style>
