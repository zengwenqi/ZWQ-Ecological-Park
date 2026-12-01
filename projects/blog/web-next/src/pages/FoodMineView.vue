<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import FoodCard from '@/components/islands/food/FoodCard.vue';
import FoodComposer from '@/components/islands/food/FoodComposer.vue';
import FoodNav from '@/components/islands/food/FoodNav.vue';
import {
  deleteCheckin,
  fetchFoodStats,
  fetchMyCheckins,
  fetchWants,
  priceText,
  removeWant,
  timeAgo,
  type FoodCheckin,
  type FoodSpotInput,
  type FoodStats,
  type FoodVerdict,
  type FoodWant
} from '@/lib/food';
import { bootstrap, loggedIn, message, user } from '@/lib/auth';

/**
 * 我的空间：自己的推荐、踩雷与待打卡，私有记录只在这里出现。
 */
type Tab = 'good' | 'bad' | 'want';

const router = useRouter();
const tab = ref<Tab>('good');
const booting = ref(true);
const loading = ref(false);
const error = ref('');
const items = ref<FoodCheckin[]>([]);
const wants = ref<FoodWant[]>([]);
const stats = ref<FoodStats | null>(null);
const composerOpen = ref(false);
const editing = ref<FoodCheckin | null>(null);
const prefill = ref<{ spot: FoodSpotInput; note?: string } | null>(null);
const busyId = ref('');
const toast = ref('');
let toastTimer: ReturnType<typeof setTimeout> | null = null;

const displayName = computed(() => user.value?.nickname || user.value?.username || '我');
const initial = computed(() => displayName.value.slice(0, 1).toUpperCase());
const tabs = computed<{ key: Tab; label: string; count: number }[]>(() => [
  { key: 'good', label: '推荐', count: stats.value?.mineGood ?? 0 },
  { key: 'bad', label: '踩雷', count: stats.value?.mineBad ?? 0 },
  { key: 'want', label: '待打卡', count: stats.value?.mineWant ?? 0 }
]);

function notify(text: string) {
  toast.value = text;
  if (toastTimer) clearTimeout(toastTimer);
  toastTimer = setTimeout(() => (toast.value = ''), 2400);
}

async function load() {
  if (!loggedIn.value) return;
  loading.value = true;
  error.value = '';
  try {
    const summary = await fetchFoodStats().catch(() => null);
    if (summary) stats.value = summary;
    if (tab.value === 'want') {
      wants.value = await fetchWants();
    } else {
      items.value = (await fetchMyCheckins(tab.value, 1, 60)).items;
    }
  } catch (e) {
    error.value = message(e, '加载失败');
  } finally {
    loading.value = false;
  }
}

function openComposer() {
  editing.value = null;
  prefill.value = null;
  composerOpen.value = true;
}

function openEdit(item: FoodCheckin) {
  editing.value = item;
  prefill.value = null;
  composerOpen.value = true;
}

function fromWant(want: FoodWant) {
  editing.value = null;
  prefill.value = { spot: { ...want.spot }, note: want.note ?? '' };
  composerOpen.value = true;
}

function onSaved(saved: FoodCheckin) {
  composerOpen.value = false;
  const index = items.value.findIndex((item) => item.id === saved.id);
  if (index >= 0) {
    items.value.splice(index, 1, saved);
  } else if (tab.value === saved.verdict) {
    items.value = [saved, ...items.value];
  }
  // 打卡了待打卡里的店，后端会把这行清单删掉，这里同步内存并给出转正反馈
  if (saved.fromWant) {
    wants.value = wants.value.filter((want) => want.spot.id !== saved.spot.id);
  }
  editing.value = null;
  prefill.value = null;
  tab.value = saved.verdict;
  notify(saved.fromWant ? '打卡完成，已从待打卡转正' : '已保存');
  void fetchFoodStats().then((summary) => (stats.value = summary)).catch(() => undefined);
}

async function remove(item: FoodCheckin) {
  if (busyId.value !== item.id) {
    busyId.value = item.id;
    setTimeout(() => {
      if (busyId.value === item.id) busyId.value = '';
    }, 3000);
    return;
  }
  try {
    await deleteCheckin(item.id);
    items.value = items.value.filter((row) => row.id !== item.id);
    busyId.value = '';
    notify('已删除这条记录');
    void fetchFoodStats().then((summary) => (stats.value = summary)).catch(() => undefined);
  } catch (e) {
    notify(message(e, '删除失败'));
    busyId.value = '';
  }
}

async function dropWant(want: FoodWant) {
  try {
    await removeWant(want.id);
    wants.value = wants.value.filter((row) => row.id !== want.id);
    notify('已从待打卡移除');
    void fetchFoodStats().then((summary) => (stats.value = summary)).catch(() => undefined);
  } catch (e) {
    notify(message(e, '移除失败'));
  }
}

watch(tab, () => {
  items.value = [];
  wants.value = [];
  void load();
});

onMounted(async () => {
  await bootstrap();
  booting.value = false;
  if (loggedIn.value) await load();
});
</script>

<template>
  <div class="mine">
    <FoodNav />

    <div v-if="booting" class="state">正在确认登录状态…</div>

    <div v-else-if="!loggedIn" class="gate">
      <p>我的食记需要登录后查看。</p>
      <button type="button" class="btn main" @click="router.push('/login?next=' + encodeURIComponent('/food/mine'))">
        去登录
      </button>
    </div>

    <template v-else>
      <header class="profile">
        <span class="avatar">
          <img v-if="user?.avatarUrl" :src="user.avatarUrl" alt="" />
          <span v-else>{{ initial }}</span>
        </span>
        <div class="who">
          <p class="eyebrow">MY TASTE</p>
          <h1>{{ displayName }} 的味觉笔记</h1>
          <p class="meta">@{{ user?.username }} · 私有记录只有你能看到</p>
        </div>
        <div class="ops">
          <button type="button" class="btn main" @click="openComposer"><span aria-hidden="true">＋</span> 打卡一家</button>
          <RouterLink class="btn ghost" to="/food/album">打卡相册</RouterLink>
          <RouterLink class="btn ghost" to="/food">去公共广场</RouterLink>
        </div>
      </header>

      <div class="tally">
        <div class="tile good">
          <b>{{ stats?.mineGood ?? 0 }}</b>
          <span>推荐过</span>
        </div>
        <div class="tile bad">
          <b>{{ stats?.mineBad ?? 0 }}</b>
          <span>踩过雷</span>
        </div>
        <div class="tile want">
          <b>{{ stats?.mineWant ?? 0 }}</b>
          <span>待打卡</span>
        </div>
      </div>

      <div class="tabs" role="tablist" aria-label="我的记录">
        <button
          v-for="item in tabs"
          :key="item.key"
          type="button"
          class="tab"
          :class="{ on: tab === item.key }"
          role="tab"
          :aria-selected="tab === item.key"
          @click="tab = item.key"
        >
          {{ item.label }} <em>{{ item.count }}</em>
        </button>
      </div>

      <div v-if="loading" class="state">加载中…</div>
      <div v-else-if="error" class="state">
        {{ error }}
        <button type="button" class="retry" @click="load">重试</button>
      </div>

      <template v-else>
        <template v-if="tab === 'want'">
          <p v-if="wants.length" class="want-hint">
            给这家店打卡后，它会自动从清单里转正成正式记录。
          </p>
          <div v-if="!wants.length" class="state empty">
            <p>还没有待打卡的店。去公共广场逛逛，看到想吃的点「+ 待打卡」。</p>
            <RouterLink class="btn main" to="/food">去公共广场</RouterLink>
          </div>
          <ul v-else class="wants">
            <li v-for="want in wants" :key="want.id" class="want-row">
              <div class="want-main">
                <p class="want-title">
                  {{ want.spot.name }}
                  <span v-if="want.spot.category" class="chip">{{ want.spot.category }}</span>
                </p>
                <p class="want-meta">
                  <span v-if="want.spot.address">{{ want.spot.address }}</span>
                  <span v-if="priceText(want.spot.pricePerPerson)">{{ priceText(want.spot.pricePerPerson) }}</span>
                </p>
                <p v-if="want.note" class="want-note">{{ want.note }}</p>
                <p class="want-source">
                  <template v-if="want.sourceAuthor">来自 {{ want.sourceAuthor }} 的安利 · </template>
                  {{ timeAgo(want.createdAt) }}加入
                </p>
              </div>
              <div class="want-ops">
                <button type="button" class="act solid" @click="fromWant(want)">去打卡</button>
                <button type="button" class="act" @click="dropWant(want)">移除</button>
              </div>
            </li>
          </ul>
        </template>

        <template v-else>
          <div v-if="!items.length" class="state empty">
            <p>{{ tab === 'good' ? '还没有记录推荐，吃到好店记得写下。' : '还没有踩雷记录，运气不错。' }}</p>
            <button type="button" class="btn main" @click="openComposer">写第一条</button>
          </div>
          <div v-else class="grid">
            <FoodCard
              v-for="item in items"
              :key="item.id"
              :item="item"
              mine-view
              :pending="busyId === item.id"
              @edit="openEdit(item)"
              @remove="remove(item)"
            />
          </div>
        </template>
      </template>
    </template>

    <FoodComposer
      :open="composerOpen"
      :editing="editing"
      :prefill="prefill"
      @close="composerOpen = false; editing = null; prefill = null"
      @saved="onSaved"
    />

    <transition name="toast">
      <p v-if="toast" class="toast">{{ toast }}</p>
    </transition>
  </div>
</template>

<style scoped>
.mine {
  --food-accent: #d97757;
  padding-bottom: var(--sp-7);
}

.profile {
  display: flex;
  align-items: center;
  gap: var(--sp-4);
  flex-wrap: wrap;
  padding: var(--sp-4) 0 var(--sp-4);
  border-bottom: 1px dashed var(--line);
}

.avatar {
  width: 72px;
  height: 72px;
  flex: 0 0 auto;
  border-radius: 50%;
  overflow: hidden;
  display: grid;
  place-items: center;
  background: linear-gradient(135deg, #e8a184, #c56a48);
  color: #fff;
  font-family: var(--font-title);
  font-size: 28px;
}

.avatar img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.eyebrow {
  margin: 0 0 6px;
  font-family: var(--font-ui);
  font-size: 9.5px;
  letter-spacing: 4px;
  color: var(--ink-3);
}

.who h1 {
  margin: 0;
  font-size: 24px;
  letter-spacing: 0.6px;
}

.meta {
  margin: 5px 0 0;
  font-family: var(--font-ui);
  font-size: 11.5px;
  color: var(--ink-3);
}

.ops {
  display: flex;
  gap: 8px;
  margin-left: auto;
  flex-wrap: wrap;
}

.btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 8px 18px;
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

.tally {
  display: flex;
  gap: 8px;
  margin: 14px 0 6px;
}

.tile {
  flex: 1;
  padding: 12px 14px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
}

.tile b {
  display: block;
  font-family: var(--font-title);
  font-size: 22px;
  line-height: 1.2;
}

.tile span {
  font-family: var(--font-ui);
  font-size: 11px;
  color: var(--ink-3);
}

.tile.good b {
  color: #c25f36;
}

.tile.bad b {
  color: #52687c;
}

.tile.want b {
  color: #b0842f;
}

.tabs {
  display: flex;
  gap: 4px;
  margin: 16px 0 14px;
  padding-bottom: 10px;
  border-bottom: 1px solid var(--line);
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

.tab em {
  font-style: normal;
  font-size: 10.5px;
  color: var(--ink-3);
  opacity: 0.8;
}

.tab:hover {
  background: var(--surface-2);
  color: var(--ink-2);
}

.tab.on {
  border-color: var(--line);
  background: var(--surface);
  color: var(--ink);
  box-shadow: var(--shadow-1);
}

.tab.on em {
  color: #c05c36;
}

.grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(300px, 1fr));
  gap: 16px;
}

/* 待打卡列表 */
.want-hint {
  margin: 0 0 10px;
  font-family: var(--font-ui);
  font-size: 10.5px;
  color: var(--ink-3);
}

.wants {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: 8px;
}

.want-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  padding: 14px 16px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
  transition: border-color 160ms linear, box-shadow 200ms var(--ease-out);
}

.want-row:hover {
  border-color: var(--line-dash);
  box-shadow: var(--shadow-1);
}

.want-main {
  min-width: 0;
}

.want-title {
  margin: 0;
  font-size: 15px;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.chip {
  padding: 1px 8px;
  border-radius: var(--radius-full);
  background: var(--surface-2);
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 10.5px;
  font-weight: 400;
}

.want-meta {
  display: flex;
  gap: 10px;
  margin: 5px 0 0;
  font-family: var(--font-ui);
  font-size: 11.5px;
  color: var(--ink-3);
}

.want-note {
  margin: 6px 0 0;
  font-family: var(--font-body);
  font-size: 13px;
  line-height: 1.7;
  color: var(--ink-2);
}

.want-source {
  margin: 6px 0 0;
  font-family: var(--font-ui);
  font-size: 10.5px;
  color: var(--ink-3);
}

.want-ops {
  display: flex;
  gap: 6px;
  flex: 0 0 auto;
}

.act {
  padding: 6px 14px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: transparent;
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 11.5px;
  cursor: pointer;
  transition: border-color 140ms linear, color 140ms linear, background 140ms linear;
}

.act:hover {
  border-color: var(--line-dash);
  color: var(--ink);
}

.act.solid {
  border-color: rgba(210, 104, 63, 0.45);
  background: rgba(210, 104, 63, 0.1);
  color: #bd5c34;
}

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

@media (max-width: 640px) {
  .ops {
    margin-left: 0;
    width: 100%;
  }
  .tally {
    flex-wrap: wrap;
  }
  .grid {
    grid-template-columns: 1fr;
  }
  .want-row {
    flex-direction: column;
    align-items: flex-start;
  }
}
</style>
