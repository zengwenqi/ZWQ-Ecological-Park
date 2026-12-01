<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { useRouter } from 'vue-router';
import { bootstrap, call, loggedIn, message, user } from '@/lib/auth';
import { current, playing, queueId, setQueue } from '@/stores/player';

interface PlaylistView {
  id: string;
  name: string;
  description: string;
  coverUrl: string;
  kind: 'system' | 'liked' | 'custom';
  visibility: number;
  trackCount: number;
  editable: boolean;
  ownerUserId: number;
}

interface Track {
  id: string;
  title: string;
  artist: string;
  url: string;
  coverUrl: string;
  sizeBytes: number;
  status: number;
}

interface PlaylistDetail {
  playlist: PlaylistView;
  tracks: Track[];
}

const router = useRouter();
const publicList = ref<PlaylistView[]>([]);
const mineList = ref<PlaylistView[]>([]);
const liked = ref<string[]>([]);
const selectedId = ref('');
const detail = ref<PlaylistDetail | null>(null);
const loading = ref(true);
const detailLoading = ref(false);
const error = ref('');

const createOpen = ref(false);
const newName = ref('');
const newDesc = ref('');
const editOpen = ref(false);
const editName = ref('');
const editDesc = ref('');
const editPublic = ref(false);
const addOpen = ref(false);
const addTrackId = ref('');
const addTarget = ref('');
const confirmDelete = ref(false);

const busy = ref('');
const likeBusy = ref('');
const toast = ref('');
const toastKind = ref<'ok' | 'err'>('ok');
let toastTimer: ReturnType<typeof setTimeout> | null = null;

const likedPlaylistId = computed(
  () => mineList.value.find((item) => item.kind === 'liked')?.id ?? ''
);
const customList = computed(() => mineList.value.filter((item) => item.kind === 'custom'));
const currentPlaylist = computed(() => detail.value?.playlist ?? null);
const tracks = computed(() => detail.value?.tracks ?? []);
const isPlayingFrom = computed(() => Boolean(detail.value) && queueId.value === detail.value!.playlist.id);

function notify(kind: 'ok' | 'err', text: string) {
  toastKind.value = kind;
  toast.value = text;
  if (toastTimer) clearTimeout(toastTimer);
  toastTimer = setTimeout(() => {
    toast.value = '';
  }, 3000);
}

function goLogin() {
  router.push(`/login?next=${encodeURIComponent(location.pathname)}`);
}

function isLiked(id: string) {
  return liked.value.includes(id);
}

async function loadPublic() {
  publicList.value = await call<PlaylistView[]>('/blog/v1/playlists');
}

async function loadMine() {
  if (!loggedIn.value) {
    mineList.value = [];
    liked.value = [];
    return;
  }
  mineList.value = await call<PlaylistView[]>('/blog/v1/me/playlists');
  liked.value = await call<string[]>('/blog/v1/me/likes');
}

async function loadDetail(id: string) {
  if (!id) {
    detail.value = null;
    return;
  }
  detailLoading.value = true;
  selectedId.value = id;
  confirmDelete.value = false;
  try {
    detail.value = await call<PlaylistDetail>(`/blog/v1/playlists/${id}`);
  } catch (e) {
    detail.value = null;
    notify('err', message(e, '歌单加载失败'));
  } finally {
    detailLoading.value = false;
  }
}

async function refresh() {
  loading.value = true;
  error.value = '';
  try {
    await loadPublic();
    await loadMine();
    const first = publicList.value[0] ?? mineList.value[0];
    if (!selectedId.value && first) {
      await loadDetail(first.id);
    } else if (selectedId.value) {
      // 重新登录后私有歌单可能已失效，失败时回退到公开歌单
      try {
        await loadDetail(selectedId.value);
      } catch {
        if (publicList.value[0]) await loadDetail(publicList.value[0].id);
      }
    }
  } catch (e) {
    error.value = message(e, '音乐馆加载失败');
  } finally {
    loading.value = false;
  }
}

function playAll() {
  if (!detail.value || !tracks.value.length) return;
  setQueue(
    {
      name: detail.value.playlist.name,
      kind: detail.value.playlist.kind,
      id: detail.value.playlist.id,
      tracks: tracks.value
    },
    0,
    true
  );
}

function playAt(index: number) {
  if (!detail.value || !tracks.value.length) return;
  setQueue(
    {
      name: detail.value.playlist.name,
      kind: detail.value.playlist.kind,
      id: detail.value.playlist.id,
      tracks: tracks.value
    },
    index,
    true
  );
}

async function toggleLike(track: Track) {
  if (!loggedIn.value) {
    goLogin();
    return;
  }
  if (likeBusy.value) return;
  likeBusy.value = track.id;
  try {
    if (isLiked(track.id)) {
      await call(`/blog/v1/me/likes/${track.id}`, { method: 'DELETE' });
      liked.value = liked.value.filter((id) => id !== track.id);
    } else {
      await call(`/blog/v1/me/likes/${track.id}`, { method: 'PUT' });
      liked.value = [...liked.value, track.id];
    }
    mineList.value = await call<PlaylistView[]>('/blog/v1/me/playlists');
    if (selectedId.value === likedPlaylistId.value) {
      await loadDetail(selectedId.value);
    }
  } catch (e) {
    notify('err', message(e, '操作失败'));
  } finally {
    likeBusy.value = '';
  }
}

function openCreate() {
  if (!loggedIn.value) {
    goLogin();
    return;
  }
  newName.value = '';
  newDesc.value = '';
  createOpen.value = true;
}

async function createPlaylist() {
  const name = newName.value.trim();
  if (!name) {
    notify('err', '请填写歌单名');
    return;
  }
  busy.value = 'create';
  try {
    const created = await call<PlaylistView>('/blog/v1/me/playlists', {
      method: 'POST',
      body: JSON.stringify({ name, description: newDesc.value.trim() })
    });
    mineList.value = await call<PlaylistView[]>('/blog/v1/me/playlists');
    createOpen.value = false;
    await loadDetail(created.id);
    notify('ok', '歌单已创建');
  } catch (e) {
    notify('err', message(e, '创建失败'));
  } finally {
    busy.value = '';
  }
}

function openEdit() {
  const playlist = currentPlaylist.value;
  if (!playlist || !playlist.editable) return;
  editName.value = playlist.name;
  editDesc.value = playlist.description;
  editPublic.value = playlist.visibility === 1;
  editOpen.value = true;
}

async function saveEdit() {
  const playlist = currentPlaylist.value;
  if (!playlist) return;
  const name = editName.value.trim();
  if (!name) {
    notify('err', '请填写歌单名');
    return;
  }
  busy.value = 'edit';
  try {
    const updated = await call<PlaylistView>(`/blog/v1/me/playlists/${playlist.id}`, {
      method: 'PATCH',
      body: JSON.stringify({
        name,
        description: editDesc.value.trim(),
        visibility: editPublic.value
      })
    });
    detail.value = detail.value ? { ...detail.value, playlist: { ...updated, editable: true } } : null;
    mineList.value = await call<PlaylistView[]>('/blog/v1/me/playlists');
    editOpen.value = false;
    notify('ok', '歌单已更新');
  } catch (e) {
    notify('err', message(e, '保存失败'));
  } finally {
    busy.value = '';
  }
}

async function removePlaylist() {
  const playlist = currentPlaylist.value;
  if (!playlist || !playlist.editable) return;
  if (!confirmDelete.value) {
    confirmDelete.value = true;
    return;
  }
  busy.value = 'delete';
  try {
    await call(`/blog/v1/me/playlists/${playlist.id}`, { method: 'DELETE' });
    mineList.value = await call<PlaylistView[]>('/blog/v1/me/playlists');
    const fallback = publicList.value[0] ?? mineList.value[0];
    await loadDetail(fallback?.id ?? '');
    notify('ok', '歌单已删除');
  } catch (e) {
    notify('err', message(e, '删除失败'));
  } finally {
    busy.value = '';
    confirmDelete.value = false;
  }
}

function openAdd(track: Track) {
  if (!loggedIn.value) {
    goLogin();
    return;
  }
  if (!customList.value.length) {
    notify('err', '请先创建一个自建歌单');
    openCreate();
    return;
  }
  addTrackId.value = track.id;
  addTarget.value = customList.value[0].id;
  addOpen.value = true;
}

async function confirmAdd() {
  if (!addTrackId.value || !addTarget.value) return;
  busy.value = 'add';
  try {
    await call(`/blog/v1/me/playlists/${addTarget.value}/tracks`, {
      method: 'POST',
      body: JSON.stringify({ trackId: addTrackId.value })
    });
    mineList.value = await call<PlaylistView[]>('/blog/v1/me/playlists');
    if (selectedId.value === addTarget.value) {
      await loadDetail(addTarget.value);
    }
    addOpen.value = false;
    notify('ok', '已加入歌单');
  } catch (e) {
    notify('err', message(e, '加入失败'));
  } finally {
    busy.value = '';
  }
}

async function removeFromPlaylist(track: Track) {
  const playlist = currentPlaylist.value;
  if (!playlist || !playlist.editable) return;
  busy.value = track.id;
  try {
    await call(`/blog/v1/me/playlists/${playlist.id}/tracks/${track.id}`, { method: 'DELETE' });
    mineList.value = await call<PlaylistView[]>('/blog/v1/me/playlists');
    await loadDetail(playlist.id);
    notify('ok', '已从歌单移除');
  } catch (e) {
    notify('err', message(e, '移除失败'));
  } finally {
    busy.value = '';
  }
}

function kindLabel(kind: PlaylistView['kind']) {
  return kind === 'system' ? '公开' : kind === 'liked' ? '我的' : '自建';
}

onMounted(async () => {
  await bootstrap();
  await refresh();
});
</script>

<template>
  <div class="hub">
    <div v-if="loading" class="state">正在加载歌单…</div>
    <div v-else-if="error" class="state">
      {{ error }}
      <button type="button" class="link" @click="refresh">重试</button>
    </div>

    <div v-else class="body">
      <aside class="rail">
        <section class="rail-group">
          <h2>公开歌单</h2>
          <button
            v-for="item in publicList"
            :key="item.id"
            type="button"
            class="pitem"
            :class="{ active: selectedId === item.id }"
            @click="loadDetail(item.id)"
          >
            <span class="pcover">
              <img v-if="item.coverUrl" :src="item.coverUrl" alt="" />
              <span v-else>♪</span>
            </span>
            <span class="pmeta">
              <span class="pname">{{ item.name }}</span>
              <span class="pinfo">{{ item.trackCount }} 首 · {{ kindLabel(item.kind) }}</span>
            </span>
          </button>
          <p v-if="!publicList.length" class="rail-empty">站长还没有公开歌单。</p>
        </section>

        <section v-if="loggedIn" class="rail-group">
          <div class="rail-head">
            <h2>我的歌单</h2>
            <button type="button" class="mini-create" @click="openCreate">＋ 新建</button>
          </div>
          <button
            v-for="item in mineList"
            :key="item.id"
            type="button"
            class="pitem"
            :class="{ active: selectedId === item.id }"
            @click="loadDetail(item.id)"
          >
            <span class="pcover" :class="{ liked: item.kind === 'liked' }">
              <img v-if="item.coverUrl" :src="item.coverUrl" alt="" />
              <span v-else>{{ item.kind === 'liked' ? '♥' : '♪' }}</span>
            </span>
            <span class="pmeta">
              <span class="pname">{{ item.name }}</span>
              <span class="pinfo">{{ item.trackCount }} 首 · {{ kindLabel(item.kind) }}</span>
            </span>
          </button>
          <p v-if="!mineList.length" class="rail-empty">还没有歌单，点右上角新建一个。</p>
        </section>

        <section v-else class="guest-card">
          <p>未登录也可以收听公开歌单。登录后解锁：</p>
          <ul>
            <li>♥ 收藏喜欢的音乐</li>
            <li>♫ 创建自建歌单</li>
            <li>☁ 上传自己的音乐</li>
          </ul>
          <RouterLink class="btn main full" :to="`/login?next=${encodeURIComponent('/music')}`">去登录</RouterLink>
        </section>
      </aside>

      <main class="main">
        <div v-if="detailLoading" class="state small">切换歌单中…</div>

        <template v-else-if="currentPlaylist">
          <div class="pl-head">
            <div class="pl-cover">
              <img v-if="currentPlaylist.coverUrl" :src="currentPlaylist.coverUrl" alt="" />
              <span v-else>{{ currentPlaylist.kind === 'liked' ? '♥' : '♪' }}</span>
            </div>
            <div class="pl-info">
              <div class="pl-tags">
                <span class="tag">{{ kindLabel(currentPlaylist.kind) }}</span>
                <span class="tag">{{ currentPlaylist.visibility ? '公开' : '私密' }}</span>
                <span class="tag">{{ tracks.length }} 首</span>
              </div>
              <h2>{{ currentPlaylist.name }}</h2>
              <p class="pl-desc">{{ currentPlaylist.description || '这个歌单还没有简介。' }}</p>
              <div class="pl-actions">
                <button type="button" class="btn main" :disabled="!tracks.length" @click="playAll">
                  {{ isPlayingFrom && playing ? '继续播放' : '播放全部' }}
                </button>
                <template v-if="currentPlaylist.editable">
                  <button type="button" class="btn ghost" @click="openEdit">编辑</button>
                  <button
                    type="button"
                    class="btn danger"
                    :class="{ armed: confirmDelete }"
                    :disabled="busy === 'delete'"
                    @click="removePlaylist"
                  >{{ confirmDelete ? '确认删除?' : '删除' }}</button>
                </template>
              </div>
            </div>
          </div>

          <div v-if="!tracks.length" class="empty">
            <p>歌单里还没有曲目。</p>
            <p v-if="currentPlaylist.kind === 'liked'">在任意曲目右侧点亮 ♥，就会收进这里。</p>
            <p v-else-if="currentPlaylist.editable">在曲目右侧点「＋」把音乐加入这个歌单。</p>
            <p v-else>站长正在补歌，稍后再来听听。</p>
          </div>

          <ul v-else class="tracks">
            <li v-for="(track, i) in tracks" :key="track.id" class="trow" :class="{ active: current?.id === track.id }">
              <button type="button" class="tplay" :aria-label="`播放 ${track.title}`" @click="playAt(i)">
                <span class="tno">{{ String(i + 1).padStart(2, '0') }}</span>
                <span class="tcover">
                  <img v-if="track.coverUrl" :src="track.coverUrl" alt="" />
                  <span v-else>♪</span>
                </span>
              </button>
              <div class="tmeta" @click="playAt(i)">
                <p class="ttitle">{{ track.title }}</p>
                <p class="tartist">{{ track.artist }}</p>
              </div>
              <div class="tacts">
                <button
                  type="button"
                  class="icon-btn"
                  :class="{ on: isLiked(track.id) }"
                  :aria-label="isLiked(track.id) ? '取消喜欢' : '喜欢'"
                  :disabled="likeBusy === track.id"
                  @click="toggleLike(track)"
                >{{ isLiked(track.id) ? '♥' : '♡' }}</button>
                <button
                  v-if="loggedIn"
                  type="button"
                  class="icon-btn"
                  aria-label="加入歌单"
                  @click="openAdd(track)"
                >＋</button>
                <button
                  v-if="currentPlaylist.editable"
                  type="button"
                  class="icon-btn"
                  aria-label="移出歌单"
                  :disabled="busy === track.id"
                  @click="removeFromPlaylist(track)"
                >×</button>
              </div>
            </li>
          </ul>
        </template>

        <div v-else class="empty">
          <p>还没有可播放的歌单。</p>
          <p v-if="!loggedIn">登录后可以创建自己的歌单。</p>
        </div>
      </main>
    </div>

    <!-- 新建歌单 -->
    <div v-if="createOpen" class="dialog" @click.self="createOpen = false">
      <div class="card">
        <h3>新建歌单</h3>
        <label class="field">
          <span>歌单名</span>
          <input v-model="newName" type="text" maxlength="80" placeholder="例如：深夜写代码" />
        </label>
        <label class="field">
          <span>简介</span>
          <input v-model="newDesc" type="text" maxlength="255" placeholder="可选" />
        </label>
        <div class="dialog-ops">
          <button type="button" class="btn ghost" @click="createOpen = false">取消</button>
          <button type="button" class="btn main" :disabled="busy === 'create'" @click="createPlaylist">
            {{ busy === 'create' ? '创建中…' : '创建' }}
          </button>
        </div>
      </div>
    </div>

    <!-- 编辑歌单 -->
    <div v-if="editOpen" class="dialog" @click.self="editOpen = false">
      <div class="card">
        <h3>编辑歌单</h3>
        <label class="field">
          <span>歌单名</span>
          <input v-model="editName" type="text" maxlength="80" />
        </label>
        <label class="field">
          <span>简介</span>
          <input v-model="editDesc" type="text" maxlength="255" placeholder="可选" />
        </label>
        <label class="switch">
          <input v-model="editPublic" type="checkbox" />
          <span>公开歌单（其他人也能查看）</span>
        </label>
        <div class="dialog-ops">
          <button type="button" class="btn ghost" @click="editOpen = false">取消</button>
          <button type="button" class="btn main" :disabled="busy === 'edit'" @click="saveEdit">
            {{ busy === 'edit' ? '保存中…' : '保存' }}
          </button>
        </div>
      </div>
    </div>

    <!-- 加入歌单 -->
    <div v-if="addOpen" class="dialog" @click.self="addOpen = false">
      <div class="card">
        <h3>加入歌单</h3>
        <label class="field">
          <span>目标歌单</span>
          <select v-model="addTarget">
            <option v-for="item in customList" :key="item.id" :value="item.id">{{ item.name }}</option>
          </select>
        </label>
        <div class="dialog-ops">
          <button type="button" class="btn ghost" @click="addOpen = false">取消</button>
          <button type="button" class="btn main" :disabled="busy === 'add'" @click="confirmAdd">
            {{ busy === 'add' ? '加入中…' : '确认加入' }}
          </button>
        </div>
      </div>
    </div>

    <div v-if="toast" class="toast" :class="'toast-' + toastKind">{{ toast }}</div>
  </div>
</template>

<style scoped>
.hub {
  padding: var(--sp-2) 0 var(--sp-7);
}

.rail-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}

.rail-head h2 {
  margin: 0;
  font-family: var(--font-ui);
  font-size: 12px;
  font-weight: 500;
  letter-spacing: 1px;
  color: var(--ink-3);
}

.mini-create {
  padding: 3px 12px;
  border: 1px dashed var(--line-dash);
  border-radius: var(--radius-full);
  background: transparent;
  color: var(--brand-text);
  font-family: var(--font-ui);
  font-size: 11.5px;
  cursor: pointer;
  transition: border-color 140ms linear, background 140ms linear;
}

.mini-create:hover {
  border-color: var(--brand);
  background: var(--surface-2);
}

.hub-head {
  margin-bottom: var(--sp-5);
}

.eyebrow {
  margin: 0 0 8px;
  font-family: var(--font-ui);
  font-size: 11px;
  letter-spacing: 6px;
  color: var(--ink-3);
}

.head-row {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: var(--sp-4);
  flex-wrap: wrap;
}

.head-row h1 {
  font-size: 34px;
  letter-spacing: 2px;
}

.head-actions {
  display: flex;
  gap: 8px;
}

.sub {
  margin: 10px 0 0;
  max-width: 720px;
  font-family: var(--font-ui);
  font-size: 13px;
  line-height: 1.8;
  color: var(--ink-2);
}

.body {
  display: flex;
  align-items: flex-start;
  gap: var(--sp-5);
}

.rail {
  flex: 0 0 278px;
  position: sticky;
  top: calc(var(--header-h) + 16px);
  display: grid;
  gap: var(--sp-4);
}

.rail-group {
  padding: var(--sp-3);
  border: 1px solid var(--line);
  border-radius: var(--radius-lg);
  background: var(--surface);
}

.rail-group h2 {
  margin: 0 0 8px;
  font-family: var(--font-ui);
  font-size: 12px;
  font-weight: 500;
  letter-spacing: 1px;
  color: var(--ink-3);
}

.pitem {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  padding: 8px;
  border: 0;
  border-radius: var(--radius-md);
  background: transparent;
  text-align: left;
  cursor: pointer;
  transition: background 140ms linear;
}

.pitem:hover {
  background: var(--surface-2);
}

.pitem.active {
  background: var(--surface-2);
  box-shadow: inset 3px 0 0 var(--brand);
}

.pcover {
  width: 42px;
  height: 42px;
  flex: 0 0 auto;
  border-radius: var(--radius-sm);
  overflow: hidden;
  display: grid;
  place-items: center;
  background: var(--grad);
  color: #fff;
  font-size: 16px;
}

.pcover.liked {
  background: linear-gradient(135deg, #d64b6e, #8c2a44);
}

.pcover img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.pmeta {
  min-width: 0;
  display: grid;
  gap: 2px;
}

.pname {
  font-family: var(--font-ui);
  font-size: 13px;
  color: var(--ink);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.pinfo {
  font-family: var(--font-ui);
  font-size: 11px;
  color: var(--ink-3);
}

.rail-empty {
  margin: 6px 8px;
  font-family: var(--font-ui);
  font-size: 12px;
  color: var(--ink-3);
}

.guest-card {
  padding: var(--sp-4);
  border: 1px dashed var(--line-dash);
  border-radius: var(--radius-lg);
  background: var(--surface);
  font-family: var(--font-ui);
  font-size: 12.5px;
  color: var(--ink-2);
}

.guest-card p {
  margin: 0 0 8px;
  line-height: 1.7;
}

.guest-card ul {
  margin: 0 0 12px;
  padding-left: 18px;
  line-height: 1.9;
}

.main {
  flex: 1;
  min-width: 0;
}

.pl-head {
  display: flex;
  gap: var(--sp-4);
  align-items: flex-end;
  padding-bottom: var(--sp-4);
  border-bottom: 1px dashed var(--line-dash);
}

.pl-cover {
  width: 132px;
  height: 132px;
  flex: 0 0 auto;
  border-radius: var(--radius-lg);
  overflow: hidden;
  display: grid;
  place-items: center;
  background: var(--grad);
  color: #fff;
  font-size: 44px;
  box-shadow: var(--shadow-2);
}

.pl-cover img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.pl-info {
  min-width: 0;
  flex: 1;
}

.pl-tags {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
  margin-bottom: 8px;
}

.pl-info h2 {
  font-size: 24px;
  line-height: 1.3;
  margin-bottom: 6px;
}

.pl-desc {
  margin: 0 0 12px;
  font-family: var(--font-ui);
  font-size: 12.5px;
  line-height: 1.7;
  color: var(--ink-2);
}

.pl-actions {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}

.tracks {
  list-style: none;
  margin: var(--sp-3) 0 0;
  padding: 0;
}

.trow {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 7px 8px;
  border-radius: var(--radius-md);
  transition: background 140ms linear;
}

.trow:hover {
  background: var(--surface-2);
}

.trow.active {
  background: var(--surface-2);
}

.tplay {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 0;
  border: 0;
  background: transparent;
  cursor: pointer;
  flex: 0 0 auto;
}

.tno {
  width: 22px;
  text-align: right;
  font-family: var(--font-ui);
  font-size: 11px;
  color: var(--ink-3);
  font-variant-numeric: tabular-nums;
}

.tcover {
  width: 40px;
  height: 40px;
  border-radius: var(--radius-sm);
  overflow: hidden;
  display: grid;
  place-items: center;
  background: var(--grad);
  color: #fff;
  font-size: 15px;
}

.tcover img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.tmeta {
  flex: 1;
  min-width: 0;
  cursor: pointer;
}

.ttitle {
  margin: 0;
  font-family: var(--font-ui);
  font-size: 13.5px;
  color: var(--ink);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.trow.active .ttitle {
  font-weight: 600;
}

.tartist {
  margin: 2px 0 0;
  font-family: var(--font-ui);
  font-size: 11.5px;
  color: var(--ink-3);
}

.tacts {
  display: flex;
  align-items: center;
  gap: 2px;
  flex: 0 0 auto;
}

.icon-btn {
  width: 30px;
  height: 30px;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: var(--radius-full);
  background: transparent;
  color: var(--ink-3);
  font-size: 15px;
  cursor: pointer;
  transition: background 140ms linear, color 140ms linear;
}

.icon-btn:hover {
  background: var(--surface-2);
  color: var(--ink);
}

.icon-btn.on {
  color: #d64b6e;
}

.icon-btn:disabled {
  opacity: 0.4;
  cursor: default;
}

.empty {
  margin-top: var(--sp-5);
  padding: var(--sp-6);
  border: 1px dashed var(--line-dash);
  border-radius: var(--radius-lg);
  text-align: center;
  font-family: var(--font-ui);
  font-size: 13px;
  line-height: 1.9;
  color: var(--ink-2);
}

.empty p {
  margin: 0;
}

.state {
  padding: var(--sp-6) 0;
  font-family: var(--font-ui);
  font-size: 13px;
  color: var(--ink-2);
}

.state.small {
  padding: var(--sp-4) 0;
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
  line-height: 1.2;
  cursor: pointer;
  transition: opacity 140ms linear, background 140ms linear;
}

.btn:disabled {
  opacity: 0.45;
  cursor: default;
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

.btn.ghost:hover {
  background: var(--surface-2);
}

.btn.danger {
  background: transparent;
  border-color: var(--line);
  color: #d64b6e;
}

.btn.danger.armed {
  background: #d64b6e;
  border-color: #d64b6e;
  color: #fff;
}

.btn.full {
  width: 100%;
}

.link {
  margin-left: 6px;
  border: 0;
  background: transparent;
  color: var(--brand-text);
  cursor: pointer;
  text-decoration: underline;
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
  max-width: 420px;
  padding: var(--sp-5);
  border-radius: var(--radius-lg);
  background: var(--surface);
  box-shadow: var(--shadow-2);
}

.card h3 {
  margin: 0 0 14px;
  font-family: var(--font-title);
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

.field input,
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

.field input:focus,
.field select:focus {
  border-color: var(--brand);
  background: var(--surface);
}

.switch {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 14px;
  font-family: var(--font-ui);
  font-size: 12.5px;
  color: var(--ink-2);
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
  box-shadow: var(--shadow-2);
}

.toast-err {
  background: #d64b6e;
  color: #fff;
}

@media (max-width: 900px) {
  .body {
    flex-direction: column;
  }
  .rail {
    position: static;
    width: 100%;
    flex-basis: auto;
    grid-template-columns: 1fr 1fr;
    display: grid;
  }
}

@media (max-width: 640px) {
  .rail {
    grid-template-columns: 1fr;
  }
  .pl-head {
    flex-direction: column;
    align-items: flex-start;
  }
  .pl-cover {
    width: 96px;
    height: 96px;
    font-size: 32px;
  }
  .head-row h1 {
    font-size: 26px;
  }
  .tno {
    display: none;
  }
}
</style>
