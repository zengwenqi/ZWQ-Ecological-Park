<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import FoodNav from '@/components/islands/food/FoodNav.vue';
import { fetchFoodAlbum, type FoodAlbumItem, type FoodMediaType } from '@/lib/food';
import { bootstrap, loggedIn, message } from '@/lib/auth';

/**
 * 打卡相册：把自己所有记录里的图片与视频摊成一条影像时间线，
 * 按月分组、瀑布流排布，点开是灯箱，支持键盘左右切换。
 */
type Filter = FoodMediaType | 'all';

const router = useRouter();
const booting = ref(true);
const loading = ref(false);
const items = ref<FoodAlbumItem[]>([]);
const total = ref(0);
const page = ref(1);
const filter = ref<Filter>('all');
const error = ref('');
const lightbox = ref(-1);

const filters: { key: Filter; label: string }[] = [
  { key: 'all', label: '全部' },
  { key: 'image', label: '照片' },
  { key: 'video', label: '视频' }
];

const photoCount = computed(() => items.value.filter((item) => item.type === 'image').length);
const videoCount = computed(() => items.value.filter((item) => item.type === 'video').length);
const spotCount = computed(() => new Set(items.value.map((item) => item.spotId)).size);
const hasMore = computed(() => items.value.length < total.value);

const groups = computed(() => {
  const map = new Map<string, FoodAlbumItem[]>();
  for (const item of items.value) {
    const date = new Date(item.createdAt);
    const key = Number.isNaN(date.getTime())
      ? '未知时间'
      : `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}`;
    const list = map.get(key) ?? [];
    list.push(item);
    map.set(key, list);
  }
  return [...map.entries()].map(([key, list]) => ({
    key,
    label: key === '未知时间' ? key : `${key.replace('-', ' 年 ')} 月`,
    list
  }));
});

const current = computed(() => (lightbox.value >= 0 ? items.value[lightbox.value] ?? null : null));

function dateText(value: string) {
  const date = new Date(value);
  return Number.isNaN(date.getTime())
    ? ''
    : date.toLocaleDateString('zh-CN', { year: 'numeric', month: 'long', day: 'numeric' });
}

async function load(reset = false) {
  if (!loggedIn.value) return;
  if (reset) {
    page.value = 1;
    items.value = [];
    total.value = 0;
  }
  loading.value = true;
  error.value = '';
  try {
    const result = await fetchFoodAlbum(filter.value, page.value, 60);
    items.value = page.value === 1 ? result.items : [...items.value, ...result.items];
    total.value = result.total;
  } catch (e) {
    error.value = message(e, '相册加载失败');
  } finally {
    loading.value = false;
  }
}

function more() {
  if (loading.value || !hasMore.value) return;
  page.value += 1;
  void load();
}

function open(index: number) {
  lightbox.value = index;
}

function close() {
  lightbox.value = -1;
}

function step(delta: number) {
  if (lightbox.value < 0 || !items.value.length) return;
  lightbox.value = (lightbox.value + delta + items.value.length) % items.value.length;
}

function onKey(event: KeyboardEvent) {
  if (lightbox.value < 0) return;
  if (event.key === 'Escape') close();
  if (event.key === 'ArrowRight') step(1);
  if (event.key === 'ArrowLeft') step(-1);
}

watch(filter, () => void load(true));

onMounted(async () => {
  await bootstrap();
  booting.value = false;
  if (loggedIn.value) await load(true);
  window.addEventListener('keydown', onKey);
});

onBeforeUnmount(() => window.removeEventListener('keydown', onKey));
</script>

<template>
  <div class="album-page">
    <FoodNav />

    <div v-if="booting" class="state">正在确认登录状态…</div>

    <div v-else-if="!loggedIn" class="gate">
      <p>打卡相册只收录你自己的影像，登录后查看。</p>
      <button type="button" class="btn main" @click="router.push('/login?next=' + encodeURIComponent('/food/album'))">
        去登录
      </button>
    </div>

    <template v-else>
      <header class="hero">
        <div>
          <p class="eyebrow">FOOD ALBUM · 打卡相册</p>
          <h1>吃过的，都留了影</h1>
          <p class="sub">
            每一张都是某顿饭的证据。公开与私有的记录都会收进来，只属于你自己的一份味觉存档。
          </p>
        </div>
        <div class="tally">
          <div class="tile">
            <b>{{ photoCount }}</b>
            <span>张照片</span>
          </div>
          <div class="tile">
            <b>{{ videoCount }}</b>
            <span>段视频</span>
          </div>
          <div class="tile">
            <b>{{ spotCount }}</b>
            <span>家店</span>
          </div>
        </div>
      </header>

      <div class="toolbar">
        <div class="filters">
          <button
            v-for="item in filters"
            :key="item.key"
            type="button"
            class="chip"
            :class="{ on: filter === item.key }"
            @click="filter = item.key"
          >{{ item.label }}</button>
        </div>
        <span class="count" v-if="!loading">共 {{ total }} 张 · 已加载 {{ items.length }}</span>
      </div>

      <div v-if="loading && !items.length" class="state">正在冲洗胶卷…</div>
      <div v-else-if="error" class="state">
        {{ error }}
        <button type="button" class="retry" @click="load(true)">重试</button>
      </div>
      <div v-else-if="!items.length" class="state empty">
        <p>{{ filter === 'video' ? '还没有拍过视频。' : '相册还是空的，打卡时加张照片吧。' }}</p>
        <RouterLink class="btn main" to="/food">去广场看看</RouterLink>
      </div>

      <template v-else>
        <section v-for="group in groups" :key="group.key" class="month">
          <header class="month-head">
            <h2>{{ group.label }}</h2>
            <span>{{ group.list.length }} 张</span>
          </header>
          <div class="masonry">
            <button
              v-for="item in group.list"
              :key="item.url"
              type="button"
              class="shot"
              :class="{ video: item.type === 'video' }"
              @click="open(items.indexOf(item))"
            >
              <video v-if="item.type === 'video'" :src="item.url" muted playsinline preload="metadata"></video>
              <img v-else :src="item.url" :alt="item.spotName" loading="lazy" />
              <span class="shade"></span>
              <span class="play" v-if="item.type === 'video'">
                <svg viewBox="0 0 24 24" width="14" height="14" aria-hidden="true">
                  <path d="M9 6.5v11l9-5.5z" fill="currentColor" />
                </svg>
              </span>
              <span v-if="item.visibility === 'private'" class="lock">私有</span>
              <span class="caption">
                <b>{{ item.spotName }}</b>
                <em>
                  <i class="dot" :class="item.verdict"></i>
                  {{ item.verdict === 'good' ? '值得再来' : '踩雷' }}
                  <template v-if="item.city"> · {{ item.city }}</template>
                </em>
              </span>
            </button>
          </div>
        </section>

        <div class="more-wrap">
          <button v-if="hasMore" type="button" class="more" :disabled="loading" @click="more">
            {{ loading ? '加载中…' : '再看一些' }}
          </button>
          <p v-else class="end">已经翻到底了 · 共 {{ items.length }} 张</p>
        </div>
      </template>
    </template>

    <transition name="lb">
      <div v-if="current" class="lightbox" @click.self="close">
        <button type="button" class="lb-close" aria-label="关闭" @click="close">✕</button>
        <button type="button" class="lb-nav prev" aria-label="上一张" @click="step(-1)">‹</button>
        <figure class="lb-stage">
          <video v-if="current.type === 'video'" :src="current.url" controls autoplay loop playsinline></video>
          <img v-else :src="current.url" :alt="current.spotName" />
          <figcaption>
            <span class="lb-title">
              {{ current.spotName }}
              <em v-if="current.category">{{ current.category }}</em>
            </span>
            <span class="lb-meta">
              <i class="dot" :class="current.verdict"></i>
              {{ current.verdict === 'good' ? '值得再来' : '踩雷' }}
              <template v-if="current.city"> · {{ current.city }}</template>
              · {{ dateText(current.createdAt) }}
              · {{ current.visibility === 'private' ? '仅自己可见' : '公开' }}
            </span>
          </figcaption>
        </figure>
        <button type="button" class="lb-nav next" aria-label="下一张" @click="step(1)">›</button>
        <span class="lb-index">{{ lightbox + 1 }} / {{ items.length }}</span>
      </div>
    </transition>
  </div>
</template>

<style scoped>
.album-page {
  --food-accent: #d97757;
  padding-bottom: var(--sp-7);
}

.hero {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 28px;
  flex-wrap: wrap;
  padding: var(--sp-3) 0 var(--sp-4);
}

.eyebrow {
  margin: 0 0 10px;
  font-family: var(--font-ui);
  font-size: 10px;
  letter-spacing: 4px;
  color: var(--ink-3);
}

.hero h1 {
  margin: 0;
  font-size: clamp(26px, 3vw, 38px);
  letter-spacing: 1px;
}

.sub {
  margin: 12px 0 0;
  max-width: 50ch;
  font-family: var(--font-body);
  font-size: 14px;
  line-height: 1.9;
  color: var(--ink-2);
}

.tally {
  display: flex;
  gap: 8px;
}

.tile {
  min-width: 84px;
  padding: 10px 14px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
}

.tile b {
  display: block;
  font-family: var(--font-title);
  font-size: 21px;
  line-height: 1.2;
}

.tile span {
  font-family: var(--font-ui);
  font-size: 10.5px;
  color: var(--ink-3);
}

.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding: 10px 0;
  border-top: 1px solid var(--line);
  border-bottom: 1px solid var(--line);
}

.filters {
  display: flex;
  gap: 6px;
}

.chip {
  padding: 5px 14px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: transparent;
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 11.5px;
  cursor: pointer;
  transition: all 140ms linear;
}

.chip:hover {
  border-color: var(--line-dash);
  color: var(--ink);
}

.chip.on {
  border-color: rgba(210, 104, 63, 0.5);
  background: rgba(210, 104, 63, 0.1);
  color: #bd5c34;
}

.count {
  font-family: var(--font-ui);
  font-size: 11px;
  color: var(--ink-3);
}

/* 月份分组 */
.month {
  margin-top: 26px;
}

.month-head {
  display: flex;
  align-items: baseline;
  gap: 10px;
  margin-bottom: 12px;
}

.month-head h2 {
  margin: 0;
  font-size: 16px;
  letter-spacing: 1.4px;
  font-weight: 500;
}

.month-head span {
  font-family: var(--font-ui);
  font-size: 10.5px;
  color: var(--ink-3);
}

.masonry {
  columns: 4;
  column-gap: 12px;
}

.shot {
  position: relative;
  display: block;
  width: 100%;
  margin: 0 0 12px;
  padding: 0;
  border: 1px solid var(--line);
  border-radius: 12px;
  overflow: hidden;
  background: var(--surface-2);
  break-inside: avoid;
  cursor: zoom-in;
  text-align: left;
  transition: border-color 180ms linear, box-shadow 220ms var(--ease-out), transform 220ms var(--ease-out);
}

.shot:hover {
  border-color: var(--line-dash);
  box-shadow: var(--shadow-2);
  transform: translateY(-2px);
}

.shot img,
.shot video {
  width: 100%;
  display: block;
  object-fit: cover;
}

.shot.video video {
  aspect-ratio: 4 / 3;
}

.shade {
  position: absolute;
  inset: 0;
  background: linear-gradient(180deg, rgba(0, 0, 0, 0) 45%, rgba(0, 0, 0, 0.62) 100%);
  opacity: 0.85;
  transition: opacity 200ms linear;
}

.shot:hover .shade {
  opacity: 1;
}

.caption {
  position: absolute;
  left: 10px;
  right: 10px;
  bottom: 9px;
  display: grid;
  gap: 2px;
  color: #fff;
}

.caption b {
  font-family: var(--font-title);
  font-size: 12.5px;
  font-weight: 500;
  letter-spacing: 0.3px;
  text-shadow: 0 1px 6px rgba(0, 0, 0, 0.5);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.caption em {
  display: flex;
  align-items: center;
  gap: 4px;
  font-family: var(--font-ui);
  font-size: 10px;
  font-style: normal;
  opacity: 0.86;
}

.dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #e5a98d;
  box-shadow: 0 0 0 2px rgba(255, 255, 255, 0.28);
}

.dot.bad {
  background: #9db0c2;
}

.play {
  position: absolute;
  top: 8px;
  left: 8px;
  display: grid;
  place-items: center;
  width: 22px;
  height: 22px;
  border-radius: 50%;
  background: rgba(0, 0, 0, 0.5);
  color: #fff;
  backdrop-filter: blur(4px);
}

.lock {
  position: absolute;
  top: 8px;
  right: 8px;
  padding: 1px 7px;
  border-radius: var(--radius-full);
  background: rgba(0, 0, 0, 0.5);
  color: rgba(255, 255, 255, 0.92);
  font-family: var(--font-ui);
  font-size: 9.5px;
  backdrop-filter: blur(4px);
}

/* 加载更多 */
.more-wrap {
  display: grid;
  place-items: center;
  margin-top: 22px;
}

.more {
  padding: 8px 28px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: var(--surface);
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 12px;
  cursor: pointer;
  transition: border-color 140ms linear, color 140ms linear;
}

.more:hover {
  border-color: rgba(210, 104, 63, 0.45);
  color: #bd5c34;
}

.end {
  margin: 0;
  font-family: var(--font-ui);
  font-size: 10.5px;
  color: var(--ink-3);
  letter-spacing: 0.4px;
}

/* 灯箱 */
.lightbox {
  position: fixed;
  inset: 0;
  z-index: 90;
  display: grid;
  grid-template-columns: 56px minmax(0, 1fr) 56px;
  align-items: center;
  padding: 40px 20px;
  background: rgba(10, 8, 6, 0.9);
  backdrop-filter: blur(6px);
}

.lb-stage {
  margin: 0;
  display: grid;
  justify-items: center;
  gap: 10px;
  max-height: 100%;
}

.lb-stage img,
.lb-stage video {
  max-width: 100%;
  max-height: 74vh;
  border-radius: 10px;
  display: block;
  box-shadow: 0 30px 80px -30px rgba(0, 0, 0, 0.9);
}

.lb-stage figcaption {
  display: grid;
  gap: 3px;
  justify-items: center;
  text-align: center;
}

.lb-title {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-family: var(--font-title);
  font-size: 15px;
  color: #fff;
  letter-spacing: 0.6px;
}

.lb-title em {
  padding: 1px 8px;
  border-radius: var(--radius-full);
  background: rgba(255, 255, 255, 0.12);
  font-family: var(--font-ui);
  font-size: 9.5px;
  font-style: normal;
  color: rgba(255, 255, 255, 0.78);
}

.lb-meta {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-family: var(--font-ui);
  font-size: 10.5px;
  color: rgba(255, 255, 255, 0.62);
}

.lb-close {
  position: absolute;
  top: 18px;
  right: 20px;
  width: 32px;
  height: 32px;
  border: 1px solid rgba(255, 255, 255, 0.2);
  border-radius: 50%;
  background: transparent;
  color: rgba(255, 255, 255, 0.75);
  font-size: 12px;
  cursor: pointer;
}

.lb-close:hover {
  color: #fff;
  border-color: rgba(255, 255, 255, 0.5);
}

.lb-nav {
  width: 40px;
  height: 40px;
  justify-self: center;
  border: 1px solid rgba(255, 255, 255, 0.18);
  border-radius: 50%;
  background: transparent;
  color: rgba(255, 255, 255, 0.75);
  font-size: 22px;
  line-height: 1;
  cursor: pointer;
  transition: background 160ms linear, color 160ms linear;
}

.lb-nav:hover {
  background: rgba(255, 255, 255, 0.1);
  color: #fff;
}

.lb-index {
  position: absolute;
  left: 50%;
  bottom: 16px;
  transform: translateX(-50%);
  font-family: var(--font-ui);
  font-size: 10.5px;
  color: rgba(255, 255, 255, 0.5);
  letter-spacing: 1px;
}

.lb-enter-active,
.lb-leave-active {
  transition: opacity 180ms linear;
}

.lb-enter-from,
.lb-leave-to {
  opacity: 0;
}

/* 状态 */
.state {
  padding: var(--sp-6);
  border: 1px dashed var(--line-dash);
  border-radius: var(--radius-lg);
  text-align: center;
  font-family: var(--font-ui);
  font-size: 13px;
  color: var(--ink-2);
}

.state.empty p {
  margin: 0 0 14px;
}

.gate {
  margin-top: var(--sp-6);
  padding: var(--sp-6);
  border: 1px dashed var(--line-dash);
  border-radius: var(--radius-lg);
  background: var(--surface);
  text-align: center;
  font-family: var(--font-ui);
  font-size: 13px;
  color: var(--ink-2);
}

.gate p {
  margin: 0 0 14px;
}

.retry {
  margin-left: 10px;
  border: 0;
  background: transparent;
  color: #c05c36;
  font-family: var(--font-ui);
  font-size: 12.5px;
  cursor: pointer;
  text-decoration: underline;
}

.btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 9px 20px;
  border: 1px solid transparent;
  border-radius: var(--radius-full);
  font-family: var(--font-ui);
  font-size: 12.5px;
  text-decoration: none;
  cursor: pointer;
}

.btn.main {
  background: linear-gradient(135deg, #dd8363, #c05c36);
  color: #fff;
  box-shadow: 0 10px 24px -12px rgba(192, 92, 54, 0.75);
}

@media (max-width: 1100px) {
  .masonry {
    columns: 3;
  }
}

@media (max-width: 760px) {
  .masonry {
    columns: 2;
    column-gap: 8px;
  }
  .shot {
    margin-bottom: 8px;
  }
  .lightbox {
    grid-template-columns: 36px minmax(0, 1fr) 36px;
    padding: 30px 8px;
  }
  .lb-nav {
    width: 32px;
    height: 32px;
    font-size: 18px;
  }
}
</style>
