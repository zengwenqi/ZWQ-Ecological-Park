<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import FoodNav from '@/components/islands/food/FoodNav.vue';
import FoodComposer from '@/components/islands/food/FoodComposer.vue';
import SpotMap from '@/components/islands/food/SpotMap.vue';
import {
  fetchFoodCities,
  fetchSpotCheckins,
  fetchSpotOverview,
  likeCheckin,
  priceText,
  timeAgo,
  unlikeCheckin,
  type FoodCheckin,
  type FoodCity,
  type FoodSpotSummary
} from '@/lib/food';
import { bootstrap, loggedIn, message } from '@/lib/auth';

/**
 * 店铺地图总览：左边地图（有 key 走腾讯底图，没 key 走坐标星座图），
 * 右边店铺榜。点地图上的点或右边条目都会互相高亮，并展开这家店的公开记录。
 */
const router = useRouter();

const cities = ref<FoodCity[]>([]);
const spots = ref<FoodSpotSummary[]>([]);
const city = ref('');
const keyword = ref('');
const loading = ref(true);
const error = ref('');
const selectedId = ref('');
const expandedId = ref('');
const records = ref<Record<string, FoodCheckin[]>>({});
const recordsLoading = ref('');
const composerOpen = ref(false);
const toast = ref('');
const likeBusy = ref('');
let toastTimer: ReturnType<typeof setTimeout> | null = null;
let searchTimer: ReturnType<typeof setTimeout> | null = null;

const located = computed(() => spots.value.filter((s) => s.latitude != null && s.longitude != null));
const unlocated = computed(() => spots.value.filter((s) => s.latitude == null || s.longitude == null));
const totalRecords = computed(() => spots.value.reduce((sum, s) => sum + s.checkinCount, 0));
const totalGood = computed(() => spots.value.reduce((sum, s) => sum + s.goodCount, 0));
const totalBad = computed(() => spots.value.reduce((sum, s) => sum + s.badCount, 0));

function notify(text: string) {
  toast.value = text;
  if (toastTimer) clearTimeout(toastTimer);
  toastTimer = setTimeout(() => (toast.value = ''), 2400);
}

async function load() {
  loading.value = true;
  error.value = '';
  try {
    const [list, cityList] = await Promise.all([
      fetchSpotOverview(city.value, keyword.value.trim()),
      fetchFoodCities().catch(() => [] as FoodCity[])
    ]);
    spots.value = list;
    if (cityList.length) cities.value = cityList;
    if (selectedId.value && !list.some((s) => s.id === selectedId.value)) {
      selectedId.value = '';
      expandedId.value = '';
    }
  } catch (e) {
    error.value = message(e, '店铺总览加载失败');
  } finally {
    loading.value = false;
  }
}

function pickCity(value: string) {
  city.value = value;
  selectedId.value = '';
  expandedId.value = '';
  void load();
}

watch(keyword, () => {
  if (searchTimer) clearTimeout(searchTimer);
  searchTimer = setTimeout(() => void load(), 280);
});

async function toggleRecords(spot: FoodSpotSummary) {
  selectedId.value = spot.id;
  if (expandedId.value === spot.id) {
    expandedId.value = '';
    return;
  }
  expandedId.value = spot.id;
  if (!records.value[spot.id]) {
    recordsLoading.value = spot.id;
    try {
      records.value = { ...records.value, [spot.id]: await fetchSpotCheckins(spot.id) };
    } catch (e) {
      notify(message(e, '记录加载失败'));
    } finally {
      recordsLoading.value = '';
    }
  }
}

function selectFromMap(id: string) {
  const spot = spots.value.find((item) => item.id === id);
  if (!spot) return;
  selectedId.value = id;
  if (expandedId.value !== id) void toggleRecords(spot);
  requestAnimationFrame(() => {
    document.querySelector(`[data-spot="${id}"]`)?.scrollIntoView({ behavior: 'smooth', block: 'center' });
  });
}

function requireLogin(action: () => void) {
  if (!loggedIn.value) {
    router.push(`/login?next=${encodeURIComponent('/food/map')}`);
    return;
  }
  action();
}

function toggleLike(record: FoodCheckin) {
  requireLogin(async () => {
    if (likeBusy.value) return;
    likeBusy.value = record.id;
    try {
      const state = record.liked ? await unlikeCheckin(record.id) : await likeCheckin(record.id);
      record.liked = state.liked;
      record.likeCount = state.likeCount;
    } catch (e) {
      notify(message(e, '操作失败'));
    } finally {
      likeBusy.value = '';
    }
  });
}

function onSaved() {
  composerOpen.value = false;
  notify('已发布，店铺分布已更新');
  records.value = {};
  void load();
}

onMounted(async () => {
  await bootstrap();
  await load();
});
</script>

<template>
  <div class="map-page">
    <FoodNav />

    <header class="hero">
      <div>
        <p class="eyebrow">TASTE MAP · 味觉地图</p>
        <h1>把吃过的店，钉在一张图上</h1>
        <p class="sub">
          推荐和踩雷都会留下坐标。顺着地图看，哪条街值得再走一趟、哪家店要绕开，一目了然。
        </p>
      </div>
      <div class="hero-ops">
        <button type="button" class="btn main" @click="requireLogin(() => (composerOpen = true))">
          <span aria-hidden="true">＋</span> 打卡一家店
        </button>
        <RouterLink class="btn ghost" to="/food">回广场</RouterLink>
      </div>
    </header>

    <div class="summary">
      <div class="stat">
        <b>{{ spots.length }}</b>
        <span>家店</span>
      </div>
      <div class="stat">
        <b>{{ totalRecords }}</b>
        <span>条公开记录</span>
      </div>
      <div class="stat good">
        <b>{{ totalGood }}</b>
        <span>推荐</span>
      </div>
      <div class="stat bad">
        <b>{{ totalBad }}</b>
        <span>踩雷</span>
      </div>
    </div>

    <div class="filter">
      <div class="cities">
        <button type="button" class="chip" :class="{ on: city === '' }" @click="pickCity('')">全部城市</button>
        <button
          v-for="item in cities"
          :key="item.city"
          type="button"
          class="chip"
          :class="{ on: city === item.city }"
          @click="pickCity(item.city)"
        >
          {{ item.city }} <em>{{ item.count }}</em>
        </button>
      </div>
      <label class="search">
        <svg viewBox="0 0 24 24" width="14" height="14" aria-hidden="true">
          <circle cx="11" cy="11" r="6.4" fill="none" stroke="currentColor" stroke-width="1.7" />
          <path d="m16 16 4.2 4.2" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" />
        </svg>
        <input v-model="keyword" type="search" placeholder="搜店名 / 地址 / 品类" aria-label="搜索店铺" />
      </label>
    </div>

    <div v-if="loading" class="state">正在把坐标摆上桌…</div>
    <div v-else-if="error" class="state">
      {{ error }}
      <button type="button" class="retry" @click="load">重试</button>
    </div>

    <div v-else class="body">
      <div class="map-pane">
        <SpotMap :spots="spots" :selected-id="selectedId" @select="selectFromMap" />
        <p class="map-tip">
          <template v-if="located.length === 0">还没有店铺标了坐标，打卡时在地图上点一下位置即可出现在这里。</template>
          <template v-else>
            已定位 {{ located.length }} 家<span v-if="unlocated.length"> · {{ unlocated.length }} 家待补坐标</span>
          </template>
        </p>
      </div>

      <div class="list-pane">
        <div v-if="!spots.length" class="state empty">
          <p>{{ keyword || city ? '这个条件下还没有店铺，换个筛选试试。' : '还没有公开的店铺记录。' }}</p>
          <button type="button" class="btn main" @click="requireLogin(() => (composerOpen = true))">写下第一家</button>
        </div>

        <ul v-else class="spots">
          <li
            v-for="spot in spots"
            :key="spot.id"
            class="spot"
            :class="{ on: selectedId === spot.id, open: expandedId === spot.id }"
            :data-spot="spot.id"
          >
            <button type="button" class="spot-head" @click="toggleRecords(spot)">
              <span class="thumb" :class="{ empty: !spot.coverUrl }">
                <img v-if="spot.coverUrl && spot.coverType !== 'video'" :src="spot.coverUrl" alt="" loading="lazy" />
                <video v-else-if="spot.coverUrl" :src="spot.coverUrl" muted playsinline preload="metadata"></video>
                <svg v-else viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
                  <path d="M12 21s7-6.1 7-11a7 7 0 1 0-14 0c0 4.9 7 11 7 11z" fill="none" stroke="currentColor" stroke-width="1.5" />
                </svg>
                <span v-if="spot.coverType === 'video'" class="video-tag">▶</span>
              </span>

              <span class="main">
                <span class="line-1">
                  <b>{{ spot.name }}</b>
                  <em v-if="spot.category" class="chip-tag">{{ spot.category }}</em>
                  <em v-if="!spot.latitude" class="chip-tag warn">未定位</em>
                </span>
                <span class="line-2">
                  <template v-if="spot.address">{{ spot.address }}</template>
                  <template v-else-if="spot.city">{{ spot.city }}</template>
                  <template v-else>地址未填</template>
                  <template v-if="priceText(spot.pricePerPerson)"> · {{ priceText(spot.pricePerPerson) }}</template>
                </span>
                <span class="line-3">
                  <em class="pill good">推荐 {{ spot.goodCount }}</em>
                  <em class="pill bad">踩雷 {{ spot.badCount }}</em>
                  <em v-if="spot.avgRating" class="pill score">{{ spot.avgRating }} 分</em>
                  <em v-if="spot.lastAt" class="ago">{{ timeAgo(spot.lastAt) }}更新</em>
                </span>
              </span>

              <span class="chev" :class="{ open: expandedId === spot.id }" aria-hidden="true">⌄</span>
            </button>

            <transition name="expand">
              <div v-if="expandedId === spot.id" class="records">
                <p v-if="recordsLoading === spot.id" class="rec-state">正在翻记录…</p>
                <p v-else-if="!(records[spot.id] || []).length" class="rec-state">这家店还没有公开记录。</p>
                <ul v-else class="rec-list">
                  <li v-for="rec in records[spot.id]" :key="rec.id" class="rec">
                    <div class="rec-top">
                      <span class="verdict" :class="rec.verdict">{{ rec.verdict === 'good' ? '推荐' : '踩雷' }}</span>
                      <span class="rec-who">{{ rec.authorName }}</span>
                      <span class="rec-time">{{ timeAgo(rec.createdAt) }}</span>
                      <button
                        type="button"
                        class="like"
                        :class="{ on: rec.liked }"
                        :disabled="likeBusy === rec.id"
                        @click.stop="toggleLike(rec)"
                      >
                        <svg viewBox="0 0 24 24" width="13" height="13" aria-hidden="true">
                          <path d="M12 20s-7.2-4.4-9-9a5 5 0 0 1 9-3 5 5 0 0 1 9 3c-1.8 4.6-9 9-9 9z"
                            :fill="rec.liked ? 'currentColor' : 'none'" stroke="currentColor" stroke-width="1.6" />
                        </svg>
                        {{ rec.likeCount || '' }}
                      </button>
                    </div>
                    <p v-if="rec.content" class="rec-text">{{ rec.content }}</p>
                    <div v-if="rec.media.length" class="rec-media">
                      <template v-for="(media, index) in rec.media.slice(0, 3)" :key="media.url">
                        <video v-if="media.type === 'video'" :src="media.url" muted playsinline preload="metadata"></video>
                        <img v-else :src="media.url" alt="" loading="lazy" />
                        <span v-if="index === 2 && rec.media.length > 3" class="more">+{{ rec.media.length - 3 }}</span>
                      </template>
                    </div>
                  </li>
                </ul>
              </div>
            </transition>
          </li>
        </ul>
      </div>
    </div>

    <FoodComposer :open="composerOpen" @close="composerOpen = false" @saved="onSaved" />

    <transition name="toast">
      <p v-if="toast" class="toast">{{ toast }}</p>
    </transition>
  </div>
</template>

<style scoped>
.map-page {
  --food-accent: #d97757;
  padding-bottom: var(--sp-7);
}

.hero {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 24px;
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
  line-height: 1.3;
  letter-spacing: 1px;
}

.sub {
  margin: 12px 0 0;
  max-width: 52ch;
  font-family: var(--font-body);
  font-size: 14px;
  line-height: 1.9;
  color: var(--ink-2);
}

.hero-ops {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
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
}

.btn.ghost {
  border-color: var(--line);
  color: var(--ink-2);
}

.btn.ghost:hover {
  border-color: var(--line-dash);
  color: var(--ink);
}

/* 概览数字 */
.summary {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}

.stat {
  display: flex;
  align-items: baseline;
  gap: 6px;
  padding: 8px 14px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: var(--surface);
}

.stat b {
  font-family: var(--font-title);
  font-size: 18px;
  line-height: 1;
}

.stat span {
  font-family: var(--font-ui);
  font-size: 11px;
  color: var(--ink-3);
}

.stat.good b {
  color: #c25f36;
}

.stat.bad b {
  color: #52687c;
}

/* 筛选 */
.filter {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  flex-wrap: wrap;
  padding: 10px 0;
  border-top: 1px solid var(--line);
  border-bottom: 1px solid var(--line);
}

.cities {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}

.chip {
  padding: 5px 12px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: transparent;
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 11.5px;
  cursor: pointer;
  transition: all 140ms linear;
}

.chip em {
  font-style: normal;
  margin-left: 3px;
  font-size: 10px;
  color: var(--ink-3);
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

.chip.on em {
  color: #c05c36;
}

.search {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 6px 12px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: var(--surface);
  color: var(--ink-3);
}

.search input {
  width: 190px;
  border: 0;
  background: transparent;
  color: var(--ink);
  font-family: var(--font-ui);
  font-size: 12px;
  outline: none;
}

/* 主体 */
.body {
  display: grid;
  grid-template-columns: minmax(0, 1.05fr) minmax(0, 0.95fr);
  gap: 20px;
  margin-top: 18px;
  align-items: start;
}

.map-pane {
  position: sticky;
  top: calc(var(--header-h) + 62px);
}

.map-tip {
  margin: 8px 2px 0;
  font-family: var(--font-ui);
  font-size: 10.5px;
  line-height: 1.7;
  color: var(--ink-3);
}

.list-pane {
  min-width: 0;
}

.spots {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: 8px;
}

.spot {
  border: 1px solid var(--line);
  border-radius: 14px;
  background: var(--surface);
  overflow: hidden;
  transition: border-color 160ms linear, box-shadow 220ms var(--ease-out);
}

.spot:hover {
  border-color: var(--line-dash);
}

.spot.on {
  border-color: rgba(210, 104, 63, 0.5);
  box-shadow: 0 10px 26px -18px rgba(192, 92, 54, 0.9);
}

.spot-head {
  display: flex;
  align-items: center;
  gap: 12px;
  width: 100%;
  padding: 11px 13px;
  border: 0;
  background: transparent;
  text-align: left;
  cursor: pointer;
}

.thumb {
  position: relative;
  width: 54px;
  height: 54px;
  flex: 0 0 auto;
  border-radius: 10px;
  overflow: hidden;
  display: grid;
  place-items: center;
  background: linear-gradient(135deg, rgba(217, 119, 87, 0.14), rgba(217, 119, 87, 0.04));
  color: rgba(217, 119, 87, 0.74);
}

.thumb img,
.thumb video {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}

.video-tag {
  position: absolute;
  right: 3px;
  bottom: 3px;
  padding: 0 4px;
  border-radius: 4px;
  background: rgba(0, 0, 0, 0.55);
  color: #fff;
  font-size: 8px;
}

.main {
  display: grid;
  gap: 3px;
  min-width: 0;
  flex: 1;
}

.line-1 {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.line-1 b {
  font-family: var(--font-title);
  font-size: 15px;
  font-weight: 500;
  letter-spacing: 0.3px;
}

.chip-tag {
  padding: 1px 7px;
  border-radius: var(--radius-full);
  background: var(--surface-2);
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 9.5px;
  font-style: normal;
}

.chip-tag.warn {
  background: rgba(176, 132, 47, 0.12);
  color: #a2792f;
}

.line-2 {
  font-family: var(--font-ui);
  font-size: 11px;
  color: var(--ink-3);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.line-3 {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  font-family: var(--font-ui);
  font-size: 10px;
}

.pill {
  padding: 1px 7px;
  border-radius: var(--radius-full);
  font-style: normal;
  background: var(--surface-2);
  color: var(--ink-3);
}

.pill.good {
  background: rgba(203, 96, 60, 0.1);
  color: #bd5c34;
}

.pill.bad {
  background: rgba(82, 104, 124, 0.12);
  color: #52687c;
}

.pill.score {
  background: rgba(176, 132, 47, 0.12);
  color: #a2792f;
}

.ago {
  font-style: normal;
  color: var(--ink-3);
}

.chev {
  flex: 0 0 auto;
  color: var(--ink-3);
  font-size: 12px;
  transition: transform 200ms var(--ease-out);
}

.chev.open {
  transform: rotate(180deg);
}

/* 展开的记录 */
.records {
  padding: 2px 13px 12px;
  border-top: 1px dashed var(--line);
}

.rec-state {
  margin: 10px 0 2px;
  font-family: var(--font-ui);
  font-size: 11.5px;
  color: var(--ink-3);
}

.rec-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: 9px;
  max-height: 340px;
  overflow-y: auto;
  scrollbar-width: thin;
}

.rec {
  padding: 9px 0 0;
}

.rec + .rec {
  border-top: 1px dashed var(--line);
}

.rec-top {
  display: flex;
  align-items: center;
  gap: 7px;
  font-family: var(--font-ui);
  font-size: 10.5px;
  color: var(--ink-3);
}

.verdict {
  padding: 1px 7px;
  border-radius: var(--radius-full);
  font-size: 9.5px;
  color: #fff;
  background: #c05c36;
}

.verdict.bad {
  background: #52687c;
}

.rec-who {
  color: var(--ink-2);
}

.rec-time {
  margin-left: auto;
}

.like {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 2px 8px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: transparent;
  color: var(--ink-3);
  font-size: 10px;
  cursor: pointer;
}

.like.on {
  color: #d2683f;
  border-color: rgba(210, 104, 63, 0.4);
}

.rec-text {
  margin: 5px 0 0;
  font-family: var(--font-body);
  font-size: 12.5px;
  line-height: 1.75;
  color: var(--ink-2);
  display: -webkit-box;
  -webkit-line-clamp: 3;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.rec-media {
  position: relative;
  display: flex;
  gap: 5px;
  margin-top: 6px;
}

.rec-media img,
.rec-media video {
  width: 58px;
  height: 58px;
  border-radius: 8px;
  object-fit: cover;
  display: block;
  border: 1px solid var(--line);
}

.more {
  position: absolute;
  right: 4px;
  bottom: 4px;
  padding: 0 5px;
  border-radius: 4px;
  background: rgba(0, 0, 0, 0.55);
  color: #fff;
  font-family: var(--font-ui);
  font-size: 9px;
}

.expand-enter-active,
.expand-leave-active {
  transition: opacity 180ms linear;
}

.expand-enter-from,
.expand-leave-to {
  opacity: 0;
}

/* 状态 */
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

@media (max-width: 1000px) {
  .body {
    grid-template-columns: 1fr;
  }
  .map-pane {
    position: static;
  }
}

@media (max-width: 640px) {
  .search input {
    width: 140px;
  }
  .rec-media img,
  .rec-media video {
    width: 48px;
    height: 48px;
  }
}
</style>
