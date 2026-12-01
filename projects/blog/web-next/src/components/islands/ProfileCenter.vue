<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useRouter } from 'vue-router';
import { bootstrap, call, loadSsoStatus, loggedIn, logoutSso, message, ssoIssuer, user } from '@/lib/auth';
import { fetchArticles } from '@/lib/posts';
import { MUSIC_CATEGORIES, musicCategoryLabel } from '@/lib/music';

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
  category: string;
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

interface ProfileStats {
  articles: number;
  moments: number;
  checkins: number;
  spots: number;
  tracks: number;
  followers: number;
}

interface ProfileView {
  id: number;
  username: string;
  nickname: string;
  avatarUrl: string;
  role: string;
  admin: boolean;
  email: string;
  ssoBound: boolean;
  joinedAt: string;
  lastLoginAt: string;
  stats: ProfileStats;
}

const router = useRouter();
const booting = ref(true);
const loading = ref(false);
const playlists = ref<PlaylistView[]>([]);
const tracks = ref<MusicTrack[]>([]);
const articles = ref<ArticleSummary[]>([]);
const profile = ref<ProfileView | null>(null);
const siteCount = ref(0);
const error = ref('');

const uploadOpen = ref(false);
const uploading = ref(false);
const uploadError = ref('');
const form = reactive({
  title: '',
  artist: '',
  category: 'other',
  file: null as File | null,
  cover: null as File | null
});
const fileInput = ref<HTMLInputElement | null>(null);
const coverInput = ref<HTMLInputElement | null>(null);
const audioName = ref('');
const coverName = ref('');
const coverPreview = ref('');

/* 编辑已上传曲目：曲名 / 艺人 / 分类 / 封面，音频本体不可替换 */
const editOpen = ref(false);
const editSaving = ref(false);
const editError = ref('');
const editTrack = ref<MusicTrack | null>(null);
const editForm = reactive({ title: '', artist: '', category: 'other' });
const editCover = ref<File | null>(null);
const editCoverName = ref('');
const editCoverPreview = ref('');
const editCoverInput = ref<HTMLInputElement | null>(null);

const busy = ref('');
const toast = ref('');
let toastTimer: ReturnType<typeof setTimeout> | null = null;

const likedCount = computed(() => playlists.value.find((item) => item.kind === 'liked')?.trackCount ?? 0);
const customCount = computed(() => playlists.value.filter((item) => item.kind === 'custom').length);
const displayName = computed(() => profile.value?.nickname || user.value?.nickname || user.value?.username || '访客');
const initial = computed(() => displayName.value.slice(0, 1).toUpperCase());
const isAdmin = computed(() => Boolean(profile.value?.admin ?? user.value?.admin));
const stats = computed<ProfileStats>(() => {
  const base = profile.value?.stats ?? {
    articles: articles.value.filter((item) => item.status === 'published').length,
    moments: 0,
    checkins: 0,
    spots: 0,
    tracks: tracks.value.filter((item) => item.status === 1).length,
    followers: 0
  };
  // 站点自带的示例文章只存在前端；站长是它们的作者，统计要和归档页对上
  return { ...base, articles: Math.max(base.articles, profile.value?.admin ? siteCount.value : 0) };
});

const statCards = computed(() => [
  { key: 'articles', label: '已发布文章', value: stats.value.articles, to: '/archive' },
  { key: 'moments', label: '动态', value: stats.value.moments, to: '/moments' },
  { key: 'checkins', label: '食记打卡', value: stats.value.checkins, to: '/food/mine' },
  { key: 'spots', label: '收藏店铺', value: stats.value.spots, to: '/food/mine' },
  { key: 'tracks', label: '音乐上传', value: stats.value.tracks, to: '/music' },
  { key: 'followers', label: '关注我的', value: stats.value.followers, to: '' }
]);

const statLinks = computed(() => statCards.value.filter((card) => card.to));
const statPlain = computed(() => statCards.value.filter((card) => !card.to));

function signOut() {
  logoutSso('/');
}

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
    const [me, lists, uploads, posts] = await Promise.all([
      call<ProfileView>('/blog/v1/me/profile'),
      call<PlaylistView[]>('/blog/v1/me/playlists'),
      call<MusicTrack[]>('/blog/v1/me/music'),
      call<ArticleSummary[]>('/blog/v1/me/articles')
    ]);
    profile.value = me;
    playlists.value = lists;
    tracks.value = uploads;
    articles.value = posts;
    if (me.admin) {
      try {
        siteCount.value = (await fetchArticles()).length;
      } catch {
        siteCount.value = 0;
      }
    }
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
  form.category = 'other';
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
  body.append('category', form.category);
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

function openEdit(track: MusicTrack) {
  editTrack.value = track;
  editForm.title = track.title;
  editForm.artist = track.artist;
  editForm.category = MUSIC_CATEGORIES.some((item) => item.key === track.category) ? track.category : 'other';
  editCover.value = null;
  editCoverName.value = '';
  if (editCoverPreview.value) URL.revokeObjectURL(editCoverPreview.value);
  editCoverPreview.value = '';
  editError.value = '';
  editOpen.value = true;
}

function pickEditCover(event: Event) {
  const el = event.target as HTMLInputElement;
  editCover.value = el.files?.[0] ?? null;
  editCoverName.value = editCover.value?.name ?? '';
  if (editCoverPreview.value) URL.revokeObjectURL(editCoverPreview.value);
  editCoverPreview.value = editCover.value ? URL.createObjectURL(editCover.value) : '';
}

async function submitEdit() {
  const target = editTrack.value;
  if (!target) return;
  if (!editForm.title.trim()) {
    editError.value = '请填写曲名';
    return;
  }
  if (editCover.value && editCover.value.size > 5 * 1024 * 1024) {
    editError.value = '封面不能超过 5MB';
    return;
  }
  editSaving.value = true;
  editError.value = '';
  const body = new FormData();
  body.append('title', editForm.title.trim());
  body.append('artist', editForm.artist.trim());
  body.append('category', editForm.category);
  if (editCover.value) body.append('cover', editCover.value);
  try {
    const updated = await call<MusicTrack>(`/blog/v1/me/music/${target.id}`, { method: 'PATCH', body });
    const index = tracks.value.findIndex((item) => item.id === target.id);
    if (index >= 0) tracks.value[index] = updated;
    editOpen.value = false;
    notify('已更新，重新进入审核队列');
  } catch (e) {
    editError.value = message(e, '保存失败');
  } finally {
    editSaving.value = false;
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
  router.push(`/login?next=${encodeURIComponent('/me')}`);
}

onMounted(async () => {
  await bootstrap();
  booting.value = false;
  if (loggedIn.value) {
    void loadSsoStatus();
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
          <img v-if="profile?.avatarUrl || user?.avatarUrl" :src="profile?.avatarUrl || user?.avatarUrl" alt="" />
          <span v-else>{{ initial }}</span>
        </div>
        <div class="who">
          <p class="eyebrow">MY SPACE</p>
          <h1>
            {{ displayName }}
            <span class="role" :class="{ admin: isAdmin }">{{ isAdmin ? '站长' : '成员' }}</span>
          </h1>
          <p class="meta">
            <span class="handle">@{{ profile?.username || user?.username }}</span>
            <span class="dot">·</span>
            <span>加入于 {{ when(profile?.joinedAt || '') || '—' }}</span>
            <span class="dot">·</span>
            <span>最近登录 {{ when(profile?.lastLoginAt || '') || '—' }}</span>
          </p>
          <p class="meta contact">
            <span>{{ profile?.email || '未填写邮箱' }}</span>
            <span class="chip" :class="{ bound: profile?.ssoBound }">
              {{ profile?.ssoBound ? '统一身份已绑定' : '本地账号' }}
            </span>
            <span class="chip">编号 {{ profile?.id ?? user?.id ?? '—' }}</span>
          </p>
        </div>
        <div class="ops">
          <a v-if="ssoIssuer" class="btn ghost" :href="`${ssoIssuer}/account`" target="_blank" rel="noreferrer">
            身份中心
          </a>
          <RouterLink class="btn ghost" to="/write">写文章</RouterLink>
          <button type="button" class="btn ghost signout" @click="signOut">退出登录</button>
        </div>
      </header>

      <section class="stats" aria-label="我的数据">
        <RouterLink v-for="card in statLinks" :key="card.key" class="stat" :to="card.to">
          <b>{{ card.value }}</b>
          <span>{{ card.label }}</span>
        </RouterLink>
        <div v-for="card in statPlain" :key="card.key" class="stat">
          <b>{{ card.value }}</b>
          <span>{{ card.label }}</span>
        </div>
      </section>

      <div v-if="loading" class="state">加载中…</div>
      <div v-else-if="error" class="state">
        {{ error }}
        <button type="button" class="link" @click="loadAll">重试</button>
      </div>

      <template v-else>
        <section class="block">
          <div class="block-head">
            <h2>我的歌单</h2>
            <span class="block-note">喜欢 {{ likedCount }} 首 · 自建 {{ customCount }} 个</span>
            <RouterLink class="link" to="/music">进入音乐馆 →</RouterLink>
          </div>
          <div v-if="!playlists.length" class="empty">还没有歌单，去音乐馆创建一个。</div>
          <div v-else class="pl-grid">
            <RouterLink v-for="item in playlists" :key="item.id" class="pl-card" to="/music">
              <span class="pl-name">{{ item.name }}</span>
              <span class="pl-info">
                {{ item.trackCount }} 首 · {{ item.kind === 'liked' ? '喜欢' : '自建' }}
              </span>
            </RouterLink>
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
                <span class="row-sub">
                  <span class="cat-tag">{{ musicCategoryLabel(track.category) }}</span>
                  {{ track.artist }} · {{ when(track.createdAt) }}
                </span>
                <span v-if="track.reviewNote" class="note">{{ track.reviewNote }}</span>
              </span>
              <span class="badge" :class="statusClass(track.status)">{{ statusText(track.status) }}</span>
              <span class="row-ops">
                <button type="button" class="link" @click="openEdit(track)">编辑</button>
              </span>
            </div>
          </div>
        </section>

        <section class="block">
          <div class="block-head">
            <h2>我的文章</h2>
            <RouterLink class="btn ghost" to="/write">写文章</RouterLink>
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
                <RouterLink v-if="item.status !== 'published'" class="link" :to="`/write?id=${item.id}`">编辑</RouterLink>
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
        <label class="field">
          <span>栏目分类</span>
          <select v-model="form.category">
            <option v-for="item in MUSIC_CATEGORIES" :key="item.key" :value="item.key">{{ item.label }}</option>
          </select>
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

    <div v-if="editOpen" class="dialog" @click.self="editOpen = false">
      <div class="card">
        <h3>编辑曲目</h3>
        <p class="edit-meta">音频本体不可替换，其余信息保存后将重新进入审核。</p>
        <label class="field">
          <span>曲名</span>
          <input v-model="editForm.title" type="text" maxlength="64" placeholder="必填" />
        </label>
        <label class="field">
          <span>艺人</span>
          <input v-model="editForm.artist" type="text" maxlength="64" placeholder="可留空，默认「未知」" />
        </label>
        <label class="field">
          <span>栏目分类</span>
          <select v-model="editForm.category">
            <option v-for="item in MUSIC_CATEGORIES" :key="item.key" :value="item.key">{{ item.label }}</option>
          </select>
        </label>
        <div class="field file">
          <span>封面</span>
          <input ref="editCoverInput" type="file" accept="image/*" hidden @change="pickEditCover" />
          <button type="button" class="btn ghost" @click="editCoverInput?.click()">替换图片</button>
          <img
            v-if="editCoverPreview"
            :src="editCoverPreview"
            class="cover-preview"
            alt="新封面预览"
          />
          <img
            v-else-if="editTrack?.coverUrl"
            :src="editTrack.coverUrl"
            class="cover-preview"
            alt="当前封面"
          />
          <span v-else class="file-name">{{ editCoverName || '未选择则保留当前封面' }}</span>
        </div>
        <p v-if="editError" class="err">{{ editError }}</p>
        <div class="dialog-ops">
          <button type="button" class="btn ghost" @click="editOpen = false">取消</button>
          <button type="button" class="btn main" :disabled="editSaving" @click="submitEdit">
            {{ editSaving ? '保存中…' : '保存修改' }}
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
  display: none;
}

.stats {
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: 8px;
  margin-top: var(--sp-4);
}

.stat {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 12px 14px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
  color: inherit;
  text-decoration: none;
  transition: border-color 0.2s ease, transform 0.2s ease;
}

a.stat:hover {
  border-color: var(--line-dash);
  transform: translateY(-1px);
}

.stat b {
  font-family: var(--font-title);
  font-size: 22px;
  line-height: 1.1;
  color: var(--ink);
}

.stat span {
  font-family: var(--font-ui);
  font-size: 11px;
  color: var(--ink-3);
}

.ops {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-left: auto;
  flex-wrap: wrap;
}

.ops .btn {
  font-size: 12px;
}

.btn.signout:hover {
  border-color: #d88484;
  color: #b95454;
}

.handle {
  font-family: var(--font-ui);
  color: var(--ink-2);
}

.dot {
  margin: 0 6px;
  color: var(--ink-4);
}

.contact {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.chip {
  padding: 2px 8px;
  border-radius: var(--radius-full);
  border: 1px solid var(--line);
  background: var(--surface-2);
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 11px;
}

.chip.bound {
  border-color: rgba(90, 150, 120, 0.4);
  color: #43795f;
  background: rgba(90, 150, 120, 0.1);
}

@media (max-width: 900px) {
  .stats {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
  .ops {
    margin-left: 0;
    width: 100%;
  }
}

@media (max-width: 520px) {
  .stats {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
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

.block-note {
  margin-left: auto;
  margin-right: 12px;
  font-family: var(--font-ui);
  font-size: 11px;
  color: var(--ink-3);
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

.field input[type='text'],
.field select {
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

.edit-meta {
  margin: -6px 0 12px;
  font-family: var(--font-ui);
  font-size: 11.5px;
  color: var(--ink-3);
}

.cat-tag {
  display: inline-block;
  padding: 0 7px;
  margin-right: 4px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  font-size: 10.5px;
  line-height: 17px;
  color: var(--ink-2);
  vertical-align: 1px;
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
