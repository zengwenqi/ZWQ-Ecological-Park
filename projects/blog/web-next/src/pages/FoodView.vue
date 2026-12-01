<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import FoodCard from '@/components/islands/food/FoodCard.vue';
import FoodComposer from '@/components/islands/food/FoodComposer.vue';
import FoodNav from '@/components/islands/food/FoodNav.vue';
import {
  addWant,
  fetchCheckinDetail,
  fetchFoodCities,
  fetchFoodFeed,
  fetchFoodStats,
  likeCheckin,
  priceText,
  timeAgo,
  unlikeCheckin,
  verdictLabel,
  type FoodCheckin,
  type FoodCity,
  type FoodStats,
  type FoodVerdict
} from '@/lib/food';
import { bootstrap, loggedIn, message } from '@/lib/auth';

/**
 * 公共广场：大家公开的打卡。点赞、一键加入待打卡需要登录。
 */
type Tab = 'all' | FoodVerdict;

const router = useRouter();
const tab = ref<Tab>('all');
const city = ref('');
const sort = ref<'latest' | 'hot'>('latest');
const cities = ref<FoodCity[]>([]);
const items = ref<FoodCheckin[]>([]);
const stats = ref<FoodStats | null>(null);
const loading = ref(true);
const error = ref('');
const busyId = ref('');
const composerOpen = ref(false);
const toast = ref('');
let toastTimer: ReturnType<typeof setTimeout> | null = null;

const tabs: { key: Tab; label: string; count?: number }[] = [
  { key: 'all', label: '全部' },
  { key: 'good', label: '值得再来' },
  { key: 'bad', label: '踩雷记录' }
];

const emptyText = computed(() => {
  const scope = city.value ? `${city.value}的` : '';
  if (tab.value === 'all') return `还没有人公开${scope}打卡，来做第一个吧。`;
  return tab.value === 'good' ? `${scope}公开推荐还空着，等你来写。` : `${scope}暂时没有踩雷记录，大家都吃得很顺。`;
});

function notify(text: string) {
  toast.value = text;
  if (toastTimer) clearTimeout(toastTimer);
  toastTimer = setTimeout(() => (toast.value = ''), 2400);
}

async function load() {
  loading.value = true;
  error.value = '';
  try {
    const [page, summary, cityList] = await Promise.all([
      fetchFoodFeed(tab.value, 1, 24, city.value, sort.value),
      fetchFoodStats().catch(() => null),
      fetchFoodCities().catch(() => [] as FoodCity[])
    ]);
    items.value = page.items;
    if (summary) stats.value = summary;
    if (cityList.length) cities.value = cityList;
  } catch (e) {
    error.value = message(e, '食记加载失败');
  } finally {
    loading.value = false;
  }
}

function needLogin(action: () => void) {
  if (!loggedIn.value) {
    router.push(`/login?next=${encodeURIComponent('/food')}`);
    return;
  }
  action();
}

function openComposer() {
  needLogin(() => (composerOpen.value = true));
}

async function toggleLike(item: FoodCheckin) {
  needLogin(async () => {
    if (busyId.value) return;
    busyId.value = item.id;
    try {
      const state = item.liked ? await unlikeCheckin(item.id) : await likeCheckin(item.id);
      item.liked = state.liked;
      item.likeCount = state.likeCount;
    } catch (e) {
      notify(message(e, '操作失败'));
    } finally {
      busyId.value = '';
    }
  });
}

async function wantIt(item: FoodCheckin) {
  needLogin(async () => {
    if (busyId.value || item.wanted) return;
    busyId.value = item.id;
    try {
      await addWant({ checkinId: item.id });
      item.wanted = true;
      item.wantCount += 1;
      notify('已加入我的待打卡');
    } catch (e) {
      notify(message(e, '加入失败'));
    } finally {
      busyId.value = '';
    }
  });
}

function onSaved(saved: FoodCheckin) {
  composerOpen.value = false;
  const matchCity = !city.value || saved.spot.city === city.value;
  if (saved.visibility === 'public' && matchCity) {
    items.value = [saved, ...items.value];
    notify(saved.fromWant ? '已发布，这家店从待打卡转正了' : '已发布到公共广场');
  } else if (saved.visibility === 'public') {
    notify('已发布到公共广场');
  } else {
    notify('已存进你的私人记录');
  }
  void fetchFoodStats().then((summary) => (stats.value = summary)).catch(() => undefined);
  void fetchFoodCities().then((list) => (cities.value = list)).catch(() => undefined);
}

/* ---------- 详情浮层：点击卡片由中间撑开 ---------- */

const detail = ref<FoodCheckin | null>(null);
const detailOpen = ref(false);
const detailLoading = ref(false);
const detailMedia = ref(0);

function openDetail(item: FoodCheckin) {
  detail.value = item;
  detailMedia.value = 0;
  detailOpen.value = true;
  detailLoading.value = true;
  // 先用卡片数据撑住浮层，再拉详情刷新阅读量 / 点赞态
  void fetchCheckinDetail(item.id)
    .then((fresh) => {
      detail.value = fresh;
      const match = items.value.find((row) => row.id === fresh.id);
      if (match) {
        match.viewCount = fresh.viewCount;
        match.likeCount = fresh.likeCount;
        match.liked = fresh.liked;
      }
    })
    .catch(() => undefined)
    .finally(() => (detailLoading.value = false));
}

function closeDetail() {
  detailOpen.value = false;
}

async function detailLike() {
  const target = detail.value;
  if (!target) return;
  needLogin(async () => {
    if (busyId.value) return;
    busyId.value = target.id;
    try {
      const state = target.liked ? await unlikeCheckin(target.id) : await likeCheckin(target.id);
      target.liked = state.liked;
      target.likeCount = state.likeCount;
      const match = items.value.find((row) => row.id === target.id);
      if (match) {
        match.liked = state.liked;
        match.likeCount = state.likeCount;
      }
    } catch (e) {
      notify(message(e, '操作失败'));
    } finally {
      busyId.value = '';
    }
  });
}

async function detailWant() {
  const target = detail.value;
  if (!target) return;
  needLogin(async () => {
    if (busyId.value || target.wanted) return;
    busyId.value = target.id;
    try {
      await addWant({ checkinId: target.id });
      target.wanted = true;
      target.wantCount += 1;
      notify('已加入我的待打卡');
    } catch (e) {
      notify(message(e, '加入失败'));
    } finally {
      busyId.value = '';
    }
  });
}

watch(tab, () => void load());
watch(city, () => void load());
watch(sort, () => void load());

onMounted(async () => {
  await bootstrap();
  await load();
});
</script>

<template>
  <div class="food">
    <FoodNav />

    <header class="hero">
      <div class="hero-main">
        <p class="eyebrow">TASTE NOTES · 味觉记录</p>
        <h1>把吃过的店，<br />留在一条条记录里</h1>
        <p class="sub">好吃就大声夸，踩雷就留个证据，想吃的先攒着——下次该吃哪家，一眼就有答案。</p>
        <div class="hero-ops">
          <button type="button" class="btn main" @click="openComposer">
            <span aria-hidden="true">＋</span> 打卡一家店
          </button>
          <RouterLink class="btn ghost" to="/food/map">味觉地图</RouterLink>
          <RouterLink class="btn ghost" to="/food/mine">我的空间</RouterLink>
        </div>
      </div>

      <aside class="board" aria-label="食记统计">
        <div class="board-row">
          <span class="num">{{ stats?.spotCount ?? 0 }}</span>
          <span class="lbl">家店被记录</span>
        </div>
        <div class="board-grid">
          <div class="cell good">
            <b>{{ stats?.goodCount ?? 0 }}</b>
            <span>推荐</span>
          </div>
          <div class="cell bad">
            <b>{{ stats?.badCount ?? 0 }}</b>
            <span>踩雷</span>
          </div>
          <div class="cell want">
            <b>{{ stats?.wantCount ?? 0 }}</b>
            <span>被种草</span>
          </div>
        </div>
        <p class="board-tip">每条记录只标记坐标，不记录你的实时位置</p>
      </aside>
    </header>

    <div class="toolbar">
      <div class="tabs" role="tablist" aria-label="筛选">
        <button
          v-for="item in tabs"
          :key="item.key"
          type="button"
          class="tab"
          :class="{ on: tab === item.key }"
          role="tab"
          :aria-selected="tab === item.key"
          @click="tab = item.key"
        >{{ item.label }}</button>
      </div>
      <span class="count" v-if="!loading">{{ items.length }} 条记录</span>
      <div class="sort-switch" role="group" aria-label="排序">
        <button
          type="button"
          class="sort-btn"
          :class="{ on: sort === 'latest' }"
          @click="sort = 'latest'"
        >最新</button>
        <button
          type="button"
          class="sort-btn"
          :class="{ on: sort === 'hot' }"
          @click="sort = 'hot'"
        >最热</button>
      </div>
    </div>

    <div class="city-bar" v-if="cities.length">
      <span class="city-label">城市</span>
      <button type="button" class="city-chip" :class="{ on: city === '' }" @click="city = ''">全部</button>
      <button
        v-for="item in cities"
        :key="item.city"
        type="button"
        class="city-chip"
        :class="{ on: city === item.city }"
        @click="city = item.city"
      >
        {{ item.city }} <em>{{ item.count }}</em>
      </button>
    </div>

    <div v-if="loading" class="state">正在翻找好吃的…</div>
    <div v-else-if="error" class="state">
      {{ error }}
      <button type="button" class="retry" @click="load">重试</button>
    </div>
    <div v-else-if="!items.length" class="state empty">
      <p>{{ emptyText }}</p>
      <button type="button" class="btn main" @click="openComposer">写下第一家</button>
    </div>
    <div v-else class="grid">
      <FoodCard
        v-for="item in items"
        :key="item.id"
        :item="item"
        :pending="busyId === item.id"
        @open="openDetail(item)"
        @like="toggleLike(item)"
        @want="wantIt(item)"
      />
    </div>

    <!-- 详情浮层：由中间撑开 -->
    <Transition name="detail-expand">
      <div v-if="detailOpen && detail" class="detail-layer" role="dialog" aria-modal="true" @click.self="closeDetail">
        <div class="detail-card">
          <button type="button" class="detail-close" aria-label="关闭详情" @click="closeDetail">×</button>
          <div class="detail-grid">
            <div class="detail-media">
              <template v-if="detail.media.length">
                <video
                  v-if="detail.media[detailMedia]?.type === 'video'"
                  :key="detail.media[detailMedia]?.url"
                  :src="detail.media[detailMedia]?.url"
                  controls
                  playsinline
                  class="main"
                ></video>
                <img
                  v-else
                  :key="detail.media[detailMedia]?.url"
                  :src="detail.media[detailMedia]?.url"
                  :alt="detail.spot.name"
                  class="main"
                />
                <div v-if="detail.media.length > 1" class="thumbs">
                  <button
                    v-for="(m, i) in detail.media"
                    :key="m.url + i"
                    type="button"
                    :class="{ on: i === detailMedia }"
                    :aria-label="`查看第 ${i + 1} 张`"
                    @click="detailMedia = i"
                  >
                    <img v-if="m.type === 'image'" :src="m.url" alt="" loading="lazy" />
                    <span v-else class="v" aria-hidden="true">▶</span>
                  </button>
                </div>
              </template>
              <div v-else class="main empty" aria-hidden="true">
                <svg viewBox="0 0 24 24" width="34" height="34">
                  <path d="M6 3v8a3 3 0 0 0 3 3v7M6 3v6M9 3v6M17 3c-1.4 2-2 4-2 6 0 1.6.8 2.6 2 3v9"
                    fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" />
                </svg>
                <p>这家店还没拍照存证</p>
              </div>
            </div>

            <div class="detail-info">
              <div class="detail-badges">
                <span class="v-badge" :class="detail.verdict">{{ verdictLabel(detail.verdict) }}</span>
                <span v-if="detail.rating" class="stars" :aria-label="`${detail.rating} 星`">
                  <i v-for="n in 5" :key="n" :class="{ on: n <= (detail.rating ?? 0) }">★</i>
                </span>
                <span v-if="detail.visibility === 'private'" class="v-badge private">仅自己可见</span>
              </div>

              <h3 class="detail-title">
                {{ detail.spot.name }}
                <span v-if="detail.spot.category" class="chip">{{ detail.spot.category }}</span>
              </h3>

              <p class="detail-meta">
                <span v-if="detail.spot.address">{{ detail.spot.address }}</span>
                <span v-if="detail.spot.city">{{ detail.spot.city }}</span>
                <span v-if="priceText(detail.spot.pricePerPerson)">{{ priceText(detail.spot.pricePerPerson) }}</span>
              </p>

              <p v-if="detail.content" class="detail-text">{{ detail.content }}</p>

              <div class="detail-author">
                <span class="avatar">
                  <img v-if="detail.authorAvatar" :src="detail.authorAvatar" alt="" />
                  <span v-else>{{ (detail.authorName || '食').slice(0, 1) }}</span>
                </span>
                <b>{{ detail.authorName }}</b>
                <span class="when">{{ timeAgo(detail.createdAt) }}</span>
              </div>

              <div class="detail-counts">
                <span>◐ {{ detail.viewCount ?? 0 }} 阅读</span>
                <span>♥ {{ detail.likeCount ?? 0 }} 点赞</span>
                <span v-if="detail.wantCount > 0">{{ detail.wantCount }} 人想打卡</span>
              </div>

              <div class="detail-ops">
                <button type="button" class="op like" :class="{ on: detail.liked }" :disabled="busyId === detail.id" @click="detailLike">
                  {{ detail.liked ? '♥ 已点赞' : '♡ 点赞' }}
                </button>
                <button
                  v-if="!detail.mine"
                  type="button"
                  class="op want"
                  :class="{ on: detail.wanted }"
                  :disabled="busyId === detail.id || detail.wanted"
                  @click="detailWant"
                >{{ detail.wanted ? '已在待打卡' : '+ 待打卡' }}</button>
              </div>
              <p v-if="detailLoading" class="detail-sync">阅读量同步中…</p>
            </div>
          </div>
        </div>
      </div>
    </Transition>

    <FoodComposer :open="composerOpen" @close="composerOpen = false" @saved="onSaved" />
    <transition name="toast">
      <p v-if="toast" class="toast">{{ toast }}</p>
    </transition>
  </div>
</template>

<style scoped>
.food {
  --food-accent: #d97757;
  padding-bottom: var(--sp-7);
}

/* ---------- 头部 ---------- */
.hero {
  display: grid;
  grid-template-columns: minmax(0, 1.35fr) minmax(260px, 0.65fr);
  gap: clamp(20px, 4vw, 56px);
  align-items: end;
  padding: var(--sp-4) 0 var(--sp-5);
}

.eyebrow {
  margin: 0 0 12px;
  font-family: var(--font-ui);
  font-size: 10px;
  letter-spacing: 4px;
  color: var(--ink-3);
}

.hero h1 {
  margin: 0;
  font-size: clamp(28px, 3.4vw, 44px);
  line-height: 1.24;
  letter-spacing: 1px;
}

.sub {
  margin: 14px 0 0;
  max-width: 46ch;
  font-family: var(--font-body);
  font-size: 14.5px;
  line-height: 1.9;
  color: var(--ink-2);
}

.hero-ops {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  margin-top: 20px;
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
  transition: transform 160ms var(--ease-out), box-shadow 200ms var(--ease-out), border-color 140ms linear;
}

.btn.main {
  background: linear-gradient(135deg, #dd8363, #c05c36);
  color: #fff;
  box-shadow: 0 10px 24px -12px rgba(192, 92, 54, 0.75);
}

.btn.main:hover {
  transform: translateY(-1px);
  box-shadow: 0 14px 28px -12px rgba(192, 92, 54, 0.8);
}

.btn.ghost {
  border-color: var(--line);
  color: var(--ink-2);
}

.btn.ghost:hover {
  border-color: var(--line-dash);
  color: var(--ink);
}

/* 统计看板 */
.board {
  padding: 18px 20px;
  border: 1px solid var(--line);
  border-radius: 18px;
  background:
    radial-gradient(120% 120% at 100% 0%, rgba(217, 119, 87, 0.12), transparent 62%),
    var(--surface);
}

.board-row {
  display: flex;
  align-items: baseline;
  gap: 8px;
  padding-bottom: 12px;
  border-bottom: 1px dashed var(--line);
}

.num {
  font-family: var(--font-title);
  font-size: 36px;
  line-height: 1;
  letter-spacing: -1px;
}

.lbl {
  font-family: var(--font-ui);
  font-size: 11.5px;
  color: var(--ink-3);
}

.board-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 8px;
  margin-top: 12px;
}

.cell {
  display: grid;
  gap: 2px;
  padding: 8px 10px;
  border-radius: var(--radius-md);
  background: var(--surface-2);
}

.cell b {
  font-family: var(--font-title);
  font-size: 19px;
  line-height: 1.2;
}

.cell span {
  font-family: var(--font-ui);
  font-size: 10.5px;
  color: var(--ink-3);
}

.cell.good b {
  color: #c25f36;
}

.cell.bad b {
  color: #52687c;
}

.cell.want b {
  color: #b0842f;
}

.board-tip {
  margin: 12px 0 0;
  font-family: var(--font-ui);
  font-size: 10.5px;
  line-height: 1.7;
  color: var(--ink-3);
}

/* ---------- 工具条 ---------- */
.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 0;
  border-top: 1px solid var(--line);
  border-bottom: 1px solid var(--line);
}

/* 排序切换：最新/最热，胶囊二选一 */
.sort-switch {
  display: inline-flex;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  overflow: hidden;
  background: var(--surface);
}
.sort-btn {
  appearance: none;
  border: 0;
  padding: 5px 14px;
  background: transparent;
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 12px;
  letter-spacing: 1px;
  cursor: pointer;
  transition: background 140ms linear, color 140ms linear;
}
.sort-btn + .sort-btn {
  border-left: 1px solid var(--line);
}
.sort-btn.on {
  background: var(--ink);
  color: var(--surface);
}

.tabs {
  display: flex;
  gap: 4px;
}

.tab {
  padding: 6px 14px;
  border: 1px solid transparent;
  border-radius: var(--radius-full);
  background: transparent;
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 12.5px;
  cursor: pointer;
  transition: all 140ms linear;
}

.tab:hover {
  color: var(--ink-2);
  background: var(--surface-2);
}

.tab.on {
  border-color: var(--line);
  background: var(--surface);
  color: var(--ink);
  box-shadow: var(--shadow-1);
}

.count {
  font-family: var(--font-ui);
  font-size: 11.5px;
  color: var(--ink-3);
}

/* 城市筛选 */
.city-bar {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  padding: 10px 0;
  border-bottom: 1px solid var(--line);
}

.city-label {
  margin-right: 2px;
  font-family: var(--font-ui);
  font-size: 10px;
  letter-spacing: 2px;
  color: var(--ink-3);
}

.city-chip {
  padding: 4px 11px;
  border: 1px solid transparent;
  border-radius: var(--radius-full);
  background: transparent;
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 11.5px;
  cursor: pointer;
  transition: all 140ms linear;
}

.city-chip em {
  font-style: normal;
  margin-left: 2px;
  font-size: 9.5px;
  opacity: 0.7;
}

.city-chip:hover {
  background: var(--surface-2);
  color: var(--ink-2);
}

.city-chip.on {
  border-color: rgba(210, 104, 63, 0.45);
  background: rgba(210, 104, 63, 0.09);
  color: #bd5c34;
}

/* ---------- 列表 ---------- */
.grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(300px, 1fr));
  gap: 16px;
  margin-top: 18px;
}

.state {
  margin-top: 20px;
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

.toast {
  position: fixed;
  left: 50%;
  bottom: 96px;
  transform: translateX(-50%);
  z-index: 78;
  margin: 0;
  padding: 8px 18px;
  border-radius: var(--radius-full);
  background: rgba(24, 18, 14, 0.88);
  color: #fff;
  font-family: var(--font-ui);
  font-size: 12px;
}

.toast-enter-active,
.toast-leave-active {
  transition: opacity 180ms linear, transform 220ms var(--ease-out);
}

.toast-enter-from,
.toast-leave-to {
  opacity: 0;
  transform: translate(-50%, 8px);
}

/* ---------- 详情浮层：由中间撑开 ---------- */

.detail-layer {
  position: fixed;
  inset: 0;
  z-index: 90;
  display: grid;
  place-items: center;
  padding: 22px;
  background: rgba(16, 13, 10, 0.52);
  backdrop-filter: blur(5px);
}

.detail-card {
  position: relative;
  width: min(940px, 100%);
  max-height: min(86vh, 780px);
  overflow-y: auto;
  border: 1px solid var(--line);
  border-radius: var(--radius-lg);
  background: var(--surface);
  box-shadow: var(--shadow-2);
  scrollbar-width: thin;
}

.detail-close {
  position: absolute;
  top: 12px;
  right: 12px;
  z-index: 2;
  width: 34px;
  height: 34px;
  display: grid;
  place-items: center;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: var(--surface);
  color: var(--ink-2);
  font-size: 18px;
  line-height: 1;
  cursor: pointer;
  transition: border-color 140ms linear, color 140ms linear, transform 140ms var(--ease-out);
}

.detail-close:hover {
  border-color: var(--ink);
  color: var(--ink);
  transform: rotate(90deg);
}

.detail-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.08fr) minmax(0, 1fr);
  gap: 0;
}

/* 左侧媒体 */
.detail-media {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 16px;
  border-right: 1px solid var(--line);
  background: var(--surface-2);
}

.detail-media .main {
  width: 100%;
  aspect-ratio: 4 / 3;
  object-fit: cover;
  border-radius: var(--radius-md);
  background: var(--surface-2);
}

.detail-media .main.empty {
  display: grid;
  place-items: center;
  gap: 8px;
  color: rgba(217, 119, 87, 0.6);
  font-family: var(--font-ui);
  font-size: 12px;
}

.detail-media .main.empty p {
  margin: 8px 0 0;
}

.thumbs {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}

.thumbs button {
  width: 56px;
  height: 56px;
  padding: 0;
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  background: var(--surface);
  overflow: hidden;
  cursor: pointer;
  opacity: 0.72;
  transition: opacity 140ms linear, border-color 140ms linear;
}

.thumbs button img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.thumbs button .v {
  display: grid;
  place-items: center;
  width: 100%;
  height: 100%;
  color: var(--ink-3);
  font-size: 13px;
}

.thumbs button:hover {
  opacity: 1;
}

.thumbs button.on {
  opacity: 1;
  border-color: var(--ink);
  box-shadow: 0 0 0 1px var(--ink);
}

/* 右侧信息 */
.detail-info {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 22px 22px 20px;
  min-width: 0;
}

.detail-badges {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.v-badge {
  padding: 3px 11px;
  border-radius: var(--radius-full);
  color: #fff;
  font-family: var(--font-ui);
  font-size: 11.5px;
  letter-spacing: 0.5px;
}

.v-badge.good {
  background: #c25f36;
}

.v-badge.bad {
  background: #546876;
}

.v-badge.private {
  background: var(--ink-3);
}

.stars {
  display: inline-flex;
  gap: 1px;
}

.stars i {
  font-style: normal;
  font-size: 13px;
  color: var(--line-dash);
}

.stars i.on {
  color: #d9a44a;
}

.detail-title {
  margin: 0;
  font-size: 22px;
  letter-spacing: 0.5px;
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.detail-title .chip {
  padding: 1px 9px;
  border-radius: var(--radius-full);
  background: var(--surface-2);
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 11px;
  font-weight: 400;
}

.detail-meta {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  margin: 0;
  font-family: var(--font-ui);
  font-size: 12px;
  color: var(--ink-3);
}

.detail-text {
  margin: 0;
  padding: 12px 14px;
  border-left: 3px solid var(--line-dash);
  border-radius: 0 var(--radius-md) var(--radius-md) 0;
  background: var(--surface-2);
  font-family: var(--font-body);
  font-size: 13.5px;
  line-height: 1.9;
  color: var(--ink-2);
  white-space: pre-wrap;
  word-break: break-word;
}

.detail-author {
  display: flex;
  align-items: center;
  gap: 9px;
  font-family: var(--font-ui);
  font-size: 12.5px;
  color: var(--ink-2);
}

.detail-author .avatar {
  width: 30px;
  height: 30px;
  border-radius: 50%;
  overflow: hidden;
  display: grid;
  place-items: center;
  background: linear-gradient(135deg, #e8a184, #c56a48);
  color: #fff;
  font-size: 13px;
}

.detail-author .avatar img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.detail-author .when {
  color: var(--ink-3);
  font-size: 11.5px;
}

.detail-counts {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
  padding-bottom: 12px;
  border-bottom: 1px dashed var(--line);
  font-family: var(--font-mono);
  font-size: 12px;
  color: var(--ink-3);
}

.detail-ops {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-top: 2px;
}

.op {
  padding: 8px 20px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: transparent;
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 12.5px;
  cursor: pointer;
  transition: all 140ms linear;
}

.op:hover:not(:disabled) {
  border-color: var(--ink);
  color: var(--ink);
}

.op.like.on {
  border-color: rgba(210, 104, 63, 0.5);
  background: rgba(210, 104, 63, 0.1);
  color: #c05c36;
}

.op.want.on {
  border-color: rgba(210, 104, 63, 0.45);
  background: rgba(210, 104, 63, 0.09);
  color: #c05c36;
  cursor: default;
}

.op:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.detail-sync {
  margin: 0;
  font-family: var(--font-ui);
  font-size: 10.5px;
  color: var(--ink-3);
}

/* 浮层动画：整体淡入，卡片由中间撑开 */
.detail-expand-enter-active {
  transition: opacity 200ms ease;
}

.detail-expand-enter-active .detail-card {
  transition: transform 360ms var(--ease-out);
}

.detail-expand-enter-from {
  opacity: 0;
}

.detail-expand-enter-from .detail-card {
  transform: scale(0.8);
}

.detail-expand-leave-active {
  transition: opacity 160ms ease;
}

.detail-expand-leave-active .detail-card {
  transition: transform 180ms ease-in;
}

.detail-expand-leave-to {
  opacity: 0;
}

.detail-expand-leave-to .detail-card {
  transform: scale(0.88);
}

@media (prefers-reduced-motion: reduce) {
  .detail-expand-enter-active,
  .detail-expand-enter-active .detail-card,
  .detail-expand-leave-active,
  .detail-expand-leave-active .detail-card {
    transition: none;
  }
}

@media (max-width: 820px) {
  .detail-grid {
    grid-template-columns: 1fr;
  }
  .detail-media {
    border-right: 0;
    border-bottom: 1px solid var(--line);
  }
  .detail-media .main {
    aspect-ratio: 16 / 10;
  }
}

@media (max-width: 900px) {
  .hero {
    grid-template-columns: 1fr;
    align-items: start;
  }
  .board {
    max-width: 420px;
  }
}

@media (max-width: 640px) {
  .grid {
    grid-template-columns: 1fr;
  }
  .toolbar {
    flex-wrap: wrap;
  }
}
</style>
