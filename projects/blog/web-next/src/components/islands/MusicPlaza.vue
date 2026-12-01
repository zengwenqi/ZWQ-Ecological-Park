<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { useRouter } from 'vue-router';
import { bootstrap, call, loggedIn, message } from '@/lib/auth';
import { MUSIC_CATEGORIES, musicCategoryLabel } from '@/lib/music';
import { current, playing, queueId, setQueue, toggle, type Track } from '@/stores/player';

/**
 * 音乐广场：栏目化的发现页，模仿音乐 App 的排版——
 * 头图横幅（旋转唱片）+ 分类导航 + 新歌速递 + 宝藏精选 + 广场榜单 + 全部曲目。
 */
const router = useRouter();
const tracks = ref<Track[]>([]);
const loading = ref(true);
const error = ref('');
const search = ref('');
const category = ref<string>('all');

const liked = ref<string[]>([]);
const likeBusy = ref('');

interface PlaylistLite {
  id: string;
  name: string;
  kind: 'liked' | 'custom';
}

const customList = ref<PlaylistLite[]>([]);
const addOpen = ref(false);
const addTarget = ref('');
const addTrackId = ref('');
const busy = ref('');
const toast = ref('');
let toastTimer: ReturnType<typeof setTimeout> | null = null;

const PLAZA_QUEUE = 'plaza';

const CATEGORY_TABS = [
  { key: 'all', label: '全部' },
  ...MUSIC_CATEGORIES.map((item) => ({ key: item.key as string, label: item.label }))
];

/* 当前分类下的可见曲目（再叠加搜索过滤） */
const visible = computed(() => {
  const term = search.value.trim().toLocaleLowerCase();
  return tracks.value.filter((track) => {
    if (category.value !== 'all' && track.category !== category.value) return false;
    if (!term) return true;
    return (
      track.title.toLocaleLowerCase().includes(term) ||
      track.artist.toLocaleLowerCase().includes(term)
    );
  });
});

/* 新歌速递：最新上架的 5 首 */
const newTracks = computed(() =>
  [...visible.value].sort((a, b) => (a.createdAt ?? '').localeCompare(b.createdAt ?? '')).slice(-5).reverse()
);

/* 宝藏精选：跨步取样，避开头部，给中段曲目曝光 */
const treasure = computed(() => {
  const pool = visible.value;
  if (pool.length <= 6) return pool;
  const picks: Track[] = [];
  const step = Math.max(2, Math.floor(pool.length / 4));
  for (let i = 1; i < pool.length && picks.length < 4; i += step) {
    picks.push(pool[i]);
  }
  return picks;
});

/* 广场榜单：按播放量排 TOP 8（点赞量并列参考） */
const chartTracks = computed(() =>
  [...visible.value]
    .sort((a, b) => (b.playCount ?? 0) - (a.playCount ?? 0) || (b.likeCount ?? 0) - (a.likeCount ?? 0))
    .slice(0, 8)
);

const artistCount = computed(() => new Set(tracks.value.map((track) => track.artist)).size);
const isPlazaPlaying = computed(() => queueId.value === PLAZA_QUEUE);

/* 头图背景与唱片：取曲库第一张可用封面 */
const heroCover = computed(() => {
  const withCover = tracks.value.find((track) => track.coverUrl);
  return withCover?.coverUrl ?? current.value?.coverUrl ?? '';
});
const heroStyle = computed(() => (heroCover.value ? { '--hero-img': `url("${heroCover.value}")` } : {}));

function notify(text: string) {
  toast.value = text;
  if (toastTimer) clearTimeout(toastTimer);
  toastTimer = setTimeout(() => {
    toast.value = '';
  }, 2600);
}

function goLogin() {
  router.push(`/login?next=${encodeURIComponent('/music')}`);
}

function isLiked(id: string) {
  return liked.value.includes(id);
}

function isCurrentTrack(track: Track) {
  return current.value?.id === track.id;
}

/** 播放曲目：队列取当前可见列表，贴合所选栏目 */
function playTrack(track: Track, list?: Track[]) {
  const pool = list ?? visible.value;
  const index = pool.findIndex((item) => item.id === track.id);
  if (index < 0) return;
  if (isPlazaPlaying.value && isCurrentTrack(track)) {
    toggle();
    return;
  }
  const name = category.value === 'all' ? '音乐广场' : musicCategoryLabel(category.value);
  setQueue({ name, kind: 'system', id: PLAZA_QUEUE, tracks: pool }, index, true);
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
      notify('已加入「我喜欢的音乐」');
    }
  } catch (e) {
    notify(message(e, '操作失败'));
  } finally {
    likeBusy.value = '';
  }
}

function openAdd(track: Track) {
  if (!loggedIn.value) {
    goLogin();
    return;
  }
  if (!customList.value.length) {
    notify('还没有自建歌单，先到「我的歌单」建一个');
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
    addOpen.value = false;
    notify('已加入歌单');
  } catch (e) {
    notify(message(e, '加入失败'));
  } finally {
    busy.value = '';
  }
}

async function refresh() {
  loading.value = true;
  error.value = '';
  try {
    await bootstrap();
    const list = await call<Track[]>('/blog/v1/music');
    tracks.value = list.filter((track) => track && track.url);
    if (loggedIn.value) {
      liked.value = await call<string[]>('/blog/v1/me/likes');
      const mine = await call<PlaylistLite[]>('/blog/v1/me/playlists');
      customList.value = mine.filter((item) => item.kind === 'custom');
    }
  } catch (e) {
    error.value = message(e, '曲库加载失败');
  } finally {
    loading.value = false;
  }
}

onMounted(refresh);
</script>

<template>
  <div class="plaza">
    <!-- 头图横幅：背景取曲库封面模糊铺底，右侧旋转唱片 -->
    <section class="hero" :style="heroStyle">
      <div class="hero-inner">
        <div class="hero-copy">
          <p class="eyebrow">MUSIC PLAZA</p>
          <h2>音乐广场</h2>
          <p class="sub">栏目化的发现页：新歌速递、宝藏精选与广场榜单，点封面即播。</p>
          <p class="hero-stats">
            <b>{{ tracks.length }}</b> 首在架
            <span class="dot">·</span>
            <b>{{ artistCount }}</b> 位音乐人
          </p>
        </div>
        <div class="vinyl" :class="{ spin: isPlazaPlaying && playing }" aria-hidden="true">
          <img v-if="heroCover" :src="heroCover" alt="" />
          <span v-else class="vinyl-fallback">♪</span>
        </div>
        <div class="hero-search">
          <span class="ico" aria-hidden="true">⌕</span>
          <input v-model="search" type="search" placeholder="搜歌名或歌手…" aria-label="搜索曲目" />
        </div>
      </div>
    </section>

    <!-- 分类导航 -->
    <nav class="cats" aria-label="栏目分类">
      <button
        v-for="item in CATEGORY_TABS"
        :key="item.key"
        type="button"
        :class="{ active: category === item.key }"
        @click="category = item.key"
      >{{ item.label }}</button>
    </nav>

    <div v-if="loading" class="state">正在铺开广场…</div>
    <div v-else-if="error" class="state">
      {{ error }}
      <button type="button" class="link" @click="refresh">重试</button>
    </div>

    <div v-else-if="!visible.length" class="empty">
      <p>{{ search || category !== 'all' ? '该栏目下还没有匹配的曲目。' : '站长还没有上架曲目。' }}</p>
    </div>

    <template v-else>
      <!-- 新歌速递 -->
      <section v-if="newTracks.length" class="zone">
        <header class="zone-head">
          <h3>新歌速递</h3>
          <span class="zone-note">最新上架 {{ newTracks.length }} 首</span>
        </header>
        <div class="new-grid">
          <article
            v-for="track in newTracks"
            :key="`new-${track.id}`"
            class="new-card"
            :class="{ current: isCurrentTrack(track) }"
          >
            <button type="button" class="disc" :aria-label="`播放 ${track.title}`" @click="playTrack(track)">
              <img v-if="track.coverUrl" :src="track.coverUrl" alt="" loading="lazy" />
              <span v-else class="disc-fallback" aria-hidden="true">♪</span>
              <span class="play-veil">
                <span class="play-icon" aria-hidden="true">{{ isCurrentTrack(track) && playing ? '❚❚' : '▶' }}</span>
              </span>
              <span v-if="isCurrentTrack(track)" class="eq" aria-hidden="true"><i></i><i></i><i></i></span>
            </button>
            <p class="title">{{ track.title }}</p>
            <p class="artist">{{ track.artist || '未知歌手' }}</p>
            <p class="heat">◐ {{ track.playCount ?? 0 }} · ♥ {{ track.likeCount ?? 0 }}</p>
          </article>
        </div>
      </section>

      <!-- 宝藏精选 + 广场榜单 双栏 -->
      <div class="split">
        <section v-if="treasure.length" class="zone">
          <header class="zone-head">
            <h3>宝藏精选</h3>
            <span class="zone-note">值得一听再听</span>
          </header>
          <div class="ts-list">
            <article
              v-for="track in treasure"
              :key="`ts-${track.id}`"
              class="ts-card"
              :class="{ current: isCurrentTrack(track) }"
            >
              <button type="button" class="disc" :aria-label="`播放 ${track.title}`" @click="playTrack(track)">
                <img v-if="track.coverUrl" :src="track.coverUrl" alt="" loading="lazy" />
                <span v-else class="disc-fallback" aria-hidden="true">♪</span>
                <span class="play-veil">
                  <span class="play-icon" aria-hidden="true">{{ isCurrentTrack(track) && playing ? '❚❚' : '▶' }}</span>
                </span>
              </button>
              <div class="ts-meta">
                <p class="title">{{ track.title }}</p>
                <p class="artist">
                  <span class="cat-tag">{{ musicCategoryLabel(track.category) }}</span>
                  {{ track.artist || '未知歌手' }}
                </p>
                <p class="heat">◐ {{ track.playCount ?? 0 }} · ♥ {{ track.likeCount ?? 0 }}</p>
              </div>
              <div class="acts">
                <button
                  type="button"
                  class="icon-btn"
                  :class="{ on: isLiked(track.id) }"
                  :aria-label="isLiked(track.id) ? '取消喜欢' : '喜欢'"
                  :disabled="likeBusy === track.id"
                  @click="toggleLike(track)"
                >{{ isLiked(track.id) ? '♥' : '♡' }}</button>
                <button v-if="loggedIn" type="button" class="icon-btn" aria-label="加入歌单" @click="openAdd(track)">＋</button>
              </div>
            </article>
          </div>
        </section>

        <section v-if="chartTracks.length" class="zone">
          <header class="zone-head">
            <h3>广场榜单</h3>
            <span class="zone-note">按播放量排 TOP {{ chartTracks.length }}</span>
          </header>
          <ol class="chart">
            <li
              v-for="(track, i) in chartTracks"
              :key="`chart-${track.id}`"
              :class="{ current: isCurrentTrack(track) }"
            >
              <span class="rank" :class="{ top: i < 3 }">{{ i + 1 }}</span>
              <button type="button" class="chart-main" :aria-label="`播放 ${track.title}`" @click="playTrack(track)">
                <span class="chart-thumb">
                  <img v-if="track.coverUrl" :src="track.coverUrl" alt="" loading="lazy" />
                  <span v-else aria-hidden="true">♪</span>
                </span>
                <span class="chart-meta">
                  <span class="title">{{ track.title }}</span>
                  <span class="artist">
                    {{ track.artist || '未知歌手' }}
                    <span class="chart-heat">◐ {{ track.playCount ?? 0 }} 播放 · ♥ {{ track.likeCount ?? 0 }}</span>
                  </span>
                </span>
              </button>
              <button
                type="button"
                class="icon-btn"
                :class="{ on: isLiked(track.id) }"
                :aria-label="isLiked(track.id) ? '取消喜欢' : '喜欢'"
                :disabled="likeBusy === track.id"
                @click="toggleLike(track)"
              >{{ isLiked(track.id) ? '♥' : '♡' }}</button>
            </li>
          </ol>
        </section>
      </div>

      <!-- 全部曲目 -->
      <section class="zone">
        <header class="zone-head">
          <h3>全部曲目</h3>
          <span class="zone-note">共 {{ visible.length }} 首</span>
        </header>
        <div class="grid">
          <article
            v-for="track in visible"
            :key="track.id"
            class="card"
            :class="{ current: isCurrentTrack(track) }"
          >
            <button type="button" class="disc" :aria-label="`播放 ${track.title}`" @click="playTrack(track)">
              <img v-if="track.coverUrl" :src="track.coverUrl" alt="" loading="lazy" />
              <span v-else class="disc-fallback" aria-hidden="true">♪</span>
              <span class="play-veil">
                <span class="play-icon" aria-hidden="true">{{ isCurrentTrack(track) && playing ? '❚❚' : '▶' }}</span>
              </span>
              <span v-if="isCurrentTrack(track)" class="eq" aria-hidden="true"><i></i><i></i><i></i></span>
            </button>
            <div class="meta">
              <p class="title">{{ track.title }}</p>
              <p class="artist">{{ track.artist || '未知歌手' }}</p>
              <p class="heat">◐ {{ track.playCount ?? 0 }} · ♥ {{ track.likeCount ?? 0 }}</p>
            </div>
            <div class="acts">
              <button
                type="button"
                class="icon-btn"
                :class="{ on: isLiked(track.id) }"
                :aria-label="isLiked(track.id) ? '取消喜欢' : '喜欢'"
                :disabled="likeBusy === track.id"
                @click="toggleLike(track)"
              >{{ isLiked(track.id) ? '♥' : '♡' }}</button>
              <button v-if="loggedIn" type="button" class="icon-btn" aria-label="加入歌单" @click="openAdd(track)">＋</button>
            </div>
          </article>
        </div>
      </section>
    </template>

    <div v-if="!loading && !loggedIn && tracks.length" class="guest-hint">
      <p>登录后可以 ♥ 收藏喜欢的音乐、创建自己的歌单。</p>
      <RouterLink class="btn main" :to="`/login?next=${encodeURIComponent('/music')}`">去登录</RouterLink>
    </div>

    <div v-if="addOpen" class="dialog" @click.self="addOpen = false">
      <div class="panel">
        <h3>加入歌单</h3>
        <label class="field">
          <span>目标歌单</span>
          <select v-model="addTarget">
            <option v-for="item in customList" :key="item.id" :value="item.id">{{ item.name }}</option>
          </select>
        </label>
        <div class="ops">
          <button type="button" class="btn ghost" @click="addOpen = false">取消</button>
          <button type="button" class="btn main" :disabled="busy === 'add'" @click="confirmAdd">
            {{ busy === 'add' ? '加入中…' : '确认加入' }}
          </button>
        </div>
      </div>
    </div>

    <div v-if="toast" class="toast">{{ toast }}</div>
  </div>
</template>

<style scoped>
.plaza {
  padding: var(--sp-2) 0 var(--sp-7);
}

/* ---------- 头图横幅 ---------- */
.hero {
  position: relative;
  overflow: hidden;
  border-radius: var(--radius-lg);
  background: var(--ink);
}
.hero::before {
  content: '';
  position: absolute;
  inset: -40px;
  background-image: var(--hero-img);
  background-size: cover;
  background-position: center;
  filter: blur(46px) saturate(1.1);
  opacity: 0.55;
}
.hero::after {
  content: '';
  position: absolute;
  inset: 0;
  background: linear-gradient(100deg, rgba(10, 10, 12, 0.88) 30%, rgba(10, 10, 12, 0.42));
}
.hero-inner {
  position: relative;
  z-index: 1;
  display: flex;
  align-items: center;
  gap: var(--sp-5);
  padding: var(--sp-6) var(--sp-6) var(--sp-5);
  flex-wrap: wrap;
}
.hero-copy {
  flex: 1 1 300px;
  min-width: 0;
  color: #f5f4f2;
}
.hero .eyebrow {
  margin: 0 0 8px;
  font-family: var(--font-ui);
  font-size: 10.5px;
  letter-spacing: 6px;
  color: rgba(245, 244, 242, 0.6);
}
.hero h2 {
  margin: 0;
  font-size: 34px;
  letter-spacing: 3px;
  color: #fff;
}
.hero .sub {
  margin: 10px 0 0;
  max-width: 460px;
  font-family: var(--font-ui);
  font-size: 12.5px;
  line-height: 1.8;
  color: rgba(245, 244, 242, 0.72);
}
.hero-stats {
  margin: 16px 0 0;
  font-family: var(--font-ui);
  font-size: 12px;
  color: rgba(245, 244, 242, 0.66);
}
.hero-stats b {
  font-family: var(--font-title);
  font-size: 17px;
  color: #fff;
  margin-right: 2px;
}
.hero-stats .dot {
  margin: 0 8px;
  opacity: 0.4;
}

/* 旋转黑胶唱片 */
.vinyl {
  position: relative;
  flex: 0 0 auto;
  width: 168px;
  height: 168px;
  border-radius: 50%;
  background:
    repeating-radial-gradient(circle at 50% 50%, rgba(255, 255, 255, 0.045) 0 1px, transparent 1px 4px),
    #101012;
  box-shadow: 0 18px 44px rgba(0, 0, 0, 0.45), inset 0 0 0 1px rgba(255, 255, 255, 0.08);
  display: grid;
  place-items: center;
  animation: vinyl-spin 24s linear infinite;
  animation-play-state: paused;
}
.vinyl.spin {
  animation-play-state: running;
}
.vinyl img {
  width: 62%;
  height: 62%;
  border-radius: 50%;
  object-fit: cover;
  box-shadow: 0 0 0 4px #101012;
}
.vinyl::after {
  content: '';
  position: absolute;
  width: 12px;
  height: 12px;
  border-radius: 50%;
  background: #f5f4f2;
}
.vinyl-fallback {
  display: grid;
  place-items: center;
  width: 62%;
  height: 62%;
  border-radius: 50%;
  background: var(--grad);
  color: #fff;
  font-size: 28px;
}
@keyframes vinyl-spin {
  to {
    transform: rotate(360deg);
  }
}

.hero-search {
  position: absolute;
  right: var(--sp-6);
  bottom: var(--sp-5);
}
.hero-search input {
  width: 240px;
  height: 36px;
  padding: 0 16px 0 34px;
  border: 1px solid rgba(255, 255, 255, 0.22);
  border-radius: var(--radius-full);
  background: rgba(255, 255, 255, 0.1);
  backdrop-filter: blur(8px);
  color: #f5f4f2;
  font-family: var(--font-ui);
  font-size: 12.5px;
  outline: none;
  transition: border-color 140ms linear, background 140ms linear;
}
.hero-search input::placeholder {
  color: rgba(245, 244, 242, 0.5);
}
.hero-search input:focus {
  border-color: rgba(255, 255, 255, 0.55);
  background: rgba(255, 255, 255, 0.16);
}
.hero-search .ico {
  position: absolute;
  left: 12px;
  top: 10px;
  color: rgba(245, 244, 242, 0.6);
  font-size: 13px;
}

/* ---------- 分类导航 ---------- */
.cats {
  display: flex;
  gap: 8px;
  margin: var(--sp-5) 0 var(--sp-5);
  flex-wrap: wrap;
}
.cats button {
  padding: 7px 18px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: var(--surface);
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 12.5px;
  cursor: pointer;
  transition: all 150ms var(--ease-out);
}
.cats button:hover {
  border-color: var(--ink);
  color: var(--ink);
  transform: translateY(-1px);
}
.cats button.active {
  background: var(--ink);
  border-color: var(--ink);
  color: var(--surface);
}

/* ---------- 分区通用 ---------- */
.zone {
  margin-bottom: var(--sp-6);
}
.zone-head {
  display: flex;
  align-items: baseline;
  gap: 12px;
  margin-bottom: var(--sp-3);
  padding-bottom: 10px;
  border-bottom: 1px solid var(--line);
}
.zone-head h3 {
  margin: 0;
  font-size: 19px;
  letter-spacing: 1.5px;
}
.zone-note {
  font-family: var(--font-ui);
  font-size: 11.5px;
  color: var(--ink-3);
}

/* ---------- 新歌速递 ---------- */
.new-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(148px, 1fr));
  gap: var(--sp-4);
}
.new-card .title,
.ts-card .title,
.card .title {
  margin: 10px 0 0;
  font-family: var(--font-ui);
  font-size: 13px;
  color: var(--ink);
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.new-card .artist,
.ts-card .artist,
.card .artist {
  margin: 3px 0 0;
  font-family: var(--font-ui);
  font-size: 11.5px;
  color: var(--ink-3);
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
/* 卡片外围的热度计数：播放 / 点赞 */
.new-card .heat,
.ts-card .heat,
.card .heat {
  margin: 4px 0 0;
  font-family: var(--font-mono);
  font-size: 10.5px;
  letter-spacing: 0.4px;
  color: var(--ink-3);
  opacity: 0.88;
}
.new-card.current .title {
  color: var(--brand-text);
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

/* ---------- 宝藏 + 榜单双栏 ---------- */
.split {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: var(--sp-6);
  margin-bottom: var(--sp-6);
  align-items: start;
}

.ts-list {
  display: grid;
  gap: 10px;
}
.ts-card {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 12px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
  transition: border-color 150ms var(--ease-out), transform 150ms var(--ease-out);
}
.ts-card:hover {
  border-color: var(--ink-3);
  transform: translateY(-2px);
}
.ts-card.current {
  border-color: var(--brand);
}
.ts-card .disc {
  flex: 0 0 auto;
  width: 52px;
  height: 52px;
  aspect-ratio: auto;
}
.ts-meta {
  flex: 1;
  min-width: 0;
}
.ts-meta .title {
  margin-top: 0;
}
.ts-card .acts {
  margin-top: 0;
}

/* ---------- 广场榜单 ---------- */
.chart {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: 2px;
}
.chart li {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 6px 8px;
  border-radius: var(--radius-md);
  transition: background 140ms linear;
}
.chart li:hover {
  background: var(--surface-2);
}
.chart li.current {
  background: var(--surface-2);
}
.rank {
  flex: 0 0 26px;
  text-align: center;
  font-family: var(--font-title);
  font-size: 15px;
  color: var(--ink-3);
  font-style: italic;
}
.rank.top {
  color: var(--brand-text);
  font-size: 17px;
}
.chart-main {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 0;
  border: 0;
  background: transparent;
  text-align: left;
  cursor: pointer;
}
.chart-thumb {
  flex: 0 0 auto;
  width: 40px;
  height: 40px;
  border-radius: var(--radius-sm);
  overflow: hidden;
  display: grid;
  place-items: center;
  background: var(--grad);
  color: #fff;
  font-size: 14px;
}
.chart-thumb img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.chart-meta {
  display: grid;
  gap: 2px;
  min-width: 0;
}
.chart-meta .title {
  font-family: var(--font-ui);
  font-size: 13px;
  color: var(--ink);
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.chart li.current .chart-meta .title {
  color: var(--brand-text);
}
.chart-meta .artist {
  font-family: var(--font-ui);
  font-size: 11px;
  color: var(--ink-3);
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.chart-heat {
  margin-left: 8px;
  color: var(--ink-3);
  font-family: var(--font-mono);
  font-size: 10px;
  letter-spacing: 0.4px;
  opacity: 0.85;
}
.chart .icon-btn {
  margin-left: auto;
}

/* ---------- 封面与播放按钮（各栏目共用） ---------- */
.disc {
  position: relative;
  aspect-ratio: 1;
  width: 100%;
  padding: 0;
  border: 0;
  border-radius: var(--radius-md);
  overflow: hidden;
  background: var(--grad);
  cursor: pointer;
}
.disc img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}
.disc-fallback {
  display: grid;
  place-items: center;
  width: 100%;
  height: 100%;
  color: #fff;
  font-size: 34px;
}
.play-veil {
  position: absolute;
  inset: 0;
  display: grid;
  place-items: center;
  background: rgba(0, 0, 0, 0.34);
  opacity: 0;
  transition: opacity 160ms ease;
}
.disc:hover .play-veil,
.current .play-veil {
  opacity: 1;
}
.play-icon {
  display: grid;
  place-items: center;
  width: 38px;
  height: 38px;
  border-radius: 50%;
  background: rgba(255, 255, 255, 0.92);
  color: #111;
  font-size: 14px;
}
.eq {
  position: absolute;
  right: 8px;
  bottom: 8px;
  display: flex;
  align-items: flex-end;
  gap: 2px;
  height: 14px;
}
.eq i {
  width: 3px;
  background: #fff;
  border-radius: 1px;
  animation: eq-bounce 900ms ease-in-out infinite;
}
.eq i:nth-child(2) { animation-delay: 180ms; }
.eq i:nth-child(3) { animation-delay: 360ms; }
@keyframes eq-bounce {
  0%, 100% { height: 30%; }
  40% { height: 100%; }
}

/* ---------- 全部曲目 ---------- */
.grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(168px, 1fr));
  gap: var(--sp-4);
}
.card {
  display: flex;
  flex-direction: column;
  padding: 14px;
  border: 1px solid var(--line);
  border-radius: var(--radius-lg);
  background: var(--surface);
  transition: border-color 160ms var(--ease-out), transform 160ms var(--ease-out), box-shadow 160ms var(--ease-out);
}
.card:hover {
  border-color: var(--ink-3);
  transform: translateY(-3px);
  box-shadow: var(--shadow-2);
}
.card.current {
  border-color: var(--brand);
}
.card .meta {
  flex: 1;
  min-width: 0;
  margin-top: 10px;
}
.card.current .title {
  color: var(--brand-text);
}
.card .acts {
  display: flex;
  gap: 2px;
  margin-top: 6px;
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
}

.state,
.empty {
  padding: var(--sp-6);
  font-family: var(--font-ui);
  font-size: 13px;
  color: var(--ink-2);
  text-align: center;
}
.link {
  margin-left: 6px;
  border: 0;
  background: transparent;
  color: var(--brand-text);
  cursor: pointer;
  text-decoration: underline;
}

.guest-hint {
  margin-top: var(--sp-5);
  padding: var(--sp-4) var(--sp-5);
  border: 1px dashed var(--line-dash);
  border-radius: var(--radius-lg);
  background: var(--surface);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-4);
  flex-wrap: wrap;
}
.guest-hint p {
  margin: 0;
  font-family: var(--font-ui);
  font-size: 12.5px;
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

.dialog {
  position: fixed;
  inset: 0;
  z-index: 70;
  display: grid;
  place-items: center;
  padding: 20px;
  background: rgba(0, 0, 0, 0.42);
}
.panel {
  width: 100%;
  max-width: 380px;
  padding: var(--sp-5);
  border-radius: var(--radius-lg);
  background: var(--surface);
  box-shadow: var(--shadow-2);
}
.panel h3 {
  margin: 0 0 14px;
  font-family: var(--font-title);
  font-size: 18px;
}
.field {
  display: grid;
  gap: 6px;
  margin-bottom: 14px;
  font-family: var(--font-ui);
  font-size: 12px;
  color: var(--ink-2);
}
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
.ops {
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

/* ---------- 响应式 ---------- */
@media (max-width: 880px) {
  .split {
    grid-template-columns: 1fr;
  }
  .hero-search {
    position: static;
    width: 100%;
    margin-top: var(--sp-3);
  }
  .hero-search input {
    width: 100%;
  }
  .vinyl {
    width: 128px;
    height: 128px;
  }
}
</style>
