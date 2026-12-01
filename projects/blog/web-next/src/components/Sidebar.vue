<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { AVATAR_IMAGE } from '@/data/media';
import { day, type ArticleSummary } from '@/lib/posts';
import { bootstrap, call, loggedIn, message, user } from '@/lib/auth';
import { openSearch } from '@/lib/headerSearch';
import CheckinCard from '@/components/islands/CheckinCard.vue';
import BarrageWall from '@/components/islands/BarrageWall.vue';
import MomentStat from '@/components/islands/MomentStat.vue';

defineProps<{
  postCount: number;
  tags: string[];
  recent: ArticleSummary[];
  hot?: ArticleSummary[];
  since?: string;
  updatedAt?: string;
}>();

interface SelfProfile {
  id: number;
  username: string;
  nickname: string;
  avatarUrl: string;
  role: string;
  admin: boolean;
  joinedAt: string;
  stats: { articles: number; moments: number; checkins: number; spots: number; tracks: number; followers: number };
}

const me = ref<SelfProfile | null>(null);
const profileError = ref('');

/** 侧栏身份区：登录后跟随统一身份（头像、昵称、数据），未登录则展示站点自述 */
const name = computed(() => me.value?.nickname || user.value?.nickname || user.value?.username || '小站');
const avatar = computed(() => me.value?.avatarUrl || user.value?.avatarUrl || AVATAR_IMAGE);
const roleText = computed(() => (me.value?.admin || user.value?.admin ? '站长' : '成员'));

onMounted(async () => {
  await bootstrap();
  if (!loggedIn.value) return;
  try {
    me.value = await call<SelfProfile>('/blog/v1/me/profile');
  } catch (e) {
    profileError.value = message(e, '');
  }
});
</script>

<template>
  <aside class="sidebar">
    <section class="profile card" :class="{ mine: loggedIn }">
      <RouterLink v-if="loggedIn && me" class="avatar-link" :to="`/u/${me.id}`">
        <img class="avatar" :src="avatar" :alt="name" width="120" height="120" loading="lazy" />
      </RouterLink>
      <img v-else class="avatar" :src="avatar" alt="站点头像" width="120" height="120" loading="lazy" />

      <p class="name">
        {{ loggedIn ? name : '小站' }}
        <span v-if="loggedIn" class="role-badge">{{ roleText }}</span>
      </p>
      <p class="bio">{{ loggedIn ? `@${user?.username}` : '写技术，也写生活' }}</p>

      <div v-if="loggedIn" class="stats">
        <RouterLink to="/archive">
          <strong>{{ me?.stats.articles ?? 0 }}</strong>
          <span>文章</span>
        </RouterLink>
        <RouterLink to="/moments">
          <strong>{{ me?.stats.moments ?? 0 }}</strong>
          <span>动态</span>
        </RouterLink>
        <RouterLink to="/food/mine">
          <strong>{{ me?.stats.checkins ?? 0 }}</strong>
          <span>打卡</span>
        </RouterLink>
      </div>
      <div v-else class="stats">
        <RouterLink to="/">
          <strong>{{ postCount }}</strong>
          <span>文章</span>
        </RouterLink>
        <RouterLink to="/moments">
          <strong><MomentStat /></strong>
          <span>动态</span>
        </RouterLink>
        <RouterLink to="/tags">
          <strong>{{ tags.length }}</strong>
          <span>标签</span>
        </RouterLink>
      </div>

      <div v-if="loggedIn" class="profile-ops">
        <RouterLink class="side-btn" to="/me">个人中心</RouterLink>
        <RouterLink class="side-btn ghost" to="/write">写文章</RouterLink>
      </div>
      <RouterLink v-else class="side-btn" to="/login">登录同步我的档案</RouterLink>
      <p v-if="profileError" class="profile-error">{{ profileError }}</p>
    </section>

    <section class="card widget search-widget">
      <h3 class="widget-title">搜索</h3>
      <button type="button" class="search" aria-label="搜索文章" @click="openSearch()">
        <span class="search-ico" aria-hidden="true">⌕</span>
        <span class="search-placeholder">搜索文章…</span>
      </button>
    </section>

    <section v-if="hot && hot.length" class="card widget">
      <h3 class="widget-title">热榜 TOP {{ hot.length }}</h3>
      <ol class="hot-list">
        <li v-for="(item, i) in hot" :key="item.id || item.slug">
          <RouterLink class="hot-item" :to="`/posts/${item.slug || item.id}`">
            <span class="hot-rank" :class="{ top: i < 3 }">{{ i + 1 }}</span>
            <span class="hot-text">
              <span class="hot-title">{{ item.title }}</span>
              <span class="hot-heat">
                <span>◐ {{ item.viewCount ?? 0 }} 阅读</span>
                <span>♥ {{ item.likeCount ?? 0 }}</span>
              </span>
            </span>
          </RouterLink>
        </li>
      </ol>
    </section>

    <section class="card widget">
      <h3 class="widget-title">今日打卡</h3>
      <CheckinCard />
    </section>

    <section class="card widget">
      <h3 class="widget-title">推荐</h3>
      <div class="recent">
        <RouterLink v-for="item in recent" :key="item.id || item.slug" class="recent-item" :to="`/posts/${item.slug || item.id}`">
          <img v-if="item.cover" :src="item.cover" alt="" width="60" height="60" loading="lazy" />
          <span v-else class="thumb-fallback" aria-hidden="true">{{ (item.title || '未命名').trim().slice(0, 2) }}</span>
          <span class="recent-text">
            <span class="recent-title">{{ item.title }}</span>
            <span class="recent-date">{{ day(item.publishedAt ?? item.createdAt) }}</span>
          </span>
        </RouterLink>
      </div>
    </section>

    <section class="card widget">
      <h3 class="widget-title">标签云</h3>
      <div class="tags">
        <RouterLink
          v-for="(tag, index) in tags"
          :key="tag"
          class="cloud"
          :class="`t${index % 3}`"
          :to="`/tags/${encodeURIComponent(tag)}`"
        >{{ tag }}</RouterLink>
      </div>
    </section>

    <section class="card widget">
      <h3 class="widget-title">最新弹幕</h3>
      <BarrageWall />
    </section>

    <section class="card widget">
      <h3 class="widget-title">站点信息</h3>
      <ul class="info">
        <li><span>建站</span><strong>{{ since || '—' }}</strong></li>
        <li><span>最后更新</span><strong>{{ updatedAt || '—' }}</strong></li>
        <li><span>文章 / 动态</span><strong>{{ postCount }} / <MomentStat /></strong></li>
        <li><span>构建</span><strong>Vue · SPA</strong></li>
      </ul>
    </section>
  </aside>
</template>

<style scoped>
.sidebar {
  display: flex;
  flex-direction: column;
  gap: 20px;
}
.profile {
  padding: 30px 16px 20px;
  text-align: center;
  background: var(--surface);
}
.avatar {
  width: 88px;
  height: 88px;
  margin: 0 auto 14px;
  border-radius: 50%;
  object-fit: cover;
  filter: grayscale(0.25);
  display: block;
  background: var(--surface-2);
}
.profile.mine .avatar {
  filter: none;
  border: 1px solid var(--line);
}
.avatar-link {
  display: block;
  width: 88px;
  margin: 0 auto;
}
.role-badge {
  display: inline-block;
  margin-left: 6px;
  padding: 1px 8px;
  border-radius: var(--radius-full);
  border: 1px solid var(--line);
  background: var(--surface-2);
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 11px;
  letter-spacing: 0;
  vertical-align: middle;
}
.profile-ops {
  display: flex;
  gap: 8px;
  margin-top: 16px;
}
.side-btn {
  flex: 1;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  height: 32px;
  border-radius: var(--radius-full);
  border: 1px solid var(--ink);
  background: var(--ink);
  color: var(--surface);
  font-family: var(--font-ui);
  font-size: 12px;
  text-decoration: none;
  transition: opacity 0.2s ease;
}
.side-btn.ghost {
  background: transparent;
  color: var(--ink);
  border-color: var(--line);
}
.side-btn:hover {
  opacity: 0.78;
}
.profile > .side-btn {
  margin-top: 16px;
  display: flex;
}
.profile-error {
  margin: 10px 0 0;
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 11px;
}
.name {
  margin: 0;
  font-family: var(--font-title);
  font-size: 22px;
  letter-spacing: 2px;
}
.bio {
  margin: 4px 0 18px;
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: var(--fs-caption);
}
.stats {
  display: flex;
  justify-content: space-around;
  border-top: 1px solid var(--line);
  padding-top: 12px;
}
.stats a {
  display: flex;
  flex-direction: column;
  gap: 2px;
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 12px;
  text-decoration: none;
}
.stats strong {
  color: var(--brand-text);
  font-size: 16px;
}
.widget {
  padding: 0 0 14px;
  overflow: hidden;
}
.widget-title {
  display: flex;
  align-items: center;
  font-family: var(--font-ui);
  font-size: 13px;
  font-weight: 600;
  letter-spacing: 2px;
  color: var(--ink);
  margin: 0;
  padding: 0 20px;
  height: 46px;
  line-height: 46px;
  border-bottom: 1px solid var(--line);
}
.widget-title::before {
  content: '';
  width: 3px;
  height: 13px;
  margin-right: 10px;
  background: var(--brand);
}
.search-widget {
  overflow: visible;
}
.search {
  display: flex;
  align-items: center;
  gap: 10px;
  width: calc(100% - 30px);
  margin: 14px 15px 16px;
  padding: 9px 14px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: var(--surface-2);
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 12.5px;
  cursor: pointer;
  transition: border-color 140ms linear, color 140ms linear;
}
.search:hover {
  border-color: var(--brand);
  color: var(--ink-2);
}
.search-ico {
  font-size: 15px;
}
/* 热榜：按阅读量排 TOP，前三位徽标加重 */
.hot-list {
  list-style: none;
  margin: 0;
  padding: 6px 0 2px;
}
.hot-item {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  padding: 9px 15px;
  color: var(--ink);
  text-decoration: none;
  border-bottom: 1px dashed var(--line);
}
.hot-list li:last-child .hot-item {
  border-bottom: 0;
}
.hot-item:hover .hot-title {
  color: var(--brand);
}
.hot-rank {
  flex: 0 0 22px;
  height: 22px;
  display: grid;
  place-items: center;
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  font-family: var(--font-mono);
  font-size: 11px;
  color: var(--ink-3);
  background: var(--surface-2);
}
.hot-rank.top {
  background: var(--ink);
  border-color: var(--ink);
  color: var(--surface);
}
.hot-text {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.hot-title {
  font-size: 13.5px;
  line-height: 1.45;
  display: -webkit-box;
  -webkit-line-clamp: 1;
  -webkit-box-orient: vertical;
  overflow: hidden;
  transition: color 140ms linear;
}
.hot-heat {
  display: flex;
  gap: 12px;
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 11px;
}
.recent {
  display: flex;
  flex-direction: column;
}
.recent-item {
  display: flex;
  gap: 10px;
  padding: 10px 15px;
  color: var(--ink);
  text-decoration: none;
  border-bottom: 1px dashed var(--line);
}
.recent-item:last-child {
  border-bottom: 0;
}
.recent-item img {
  width: 60px;
  height: 60px;
  flex: 0 0 60px;
  border-radius: var(--radius-sm);
  object-fit: cover;
}
/* 无封面时的文字缩略图：浅纸底 + 标题首两字，避免黑块看不清 */
.thumb-fallback {
  width: 60px;
  height: 60px;
  flex: 0 0 60px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-sm);
  border: 1px solid var(--line);
  background: linear-gradient(140deg, var(--surface-2) 0%, var(--surface) 100%);
  color: var(--ink-2);
  font-family: var(--font-title);
  font-size: 17px;
  line-height: 1;
  letter-spacing: 1px;
}
.recent-text {
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  min-width: 0;
}
.recent-title {
  font-size: 14px;
  line-height: 1.4;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.recent-date {
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 11px;
}
.tags {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  padding: 12px 15px 2px;
}
.cloud {
  display: inline-block;
  border-radius: var(--radius-full);
  border: 1px solid var(--brand);
  color: var(--brand-text);
  font-family: var(--font-ui);
  font-size: 12px;
  padding: 2px 10px;
  text-decoration: none;
  transition: background 120ms linear, color 120ms linear, border-color 120ms linear;
}
.cloud:hover {
  background: var(--surface-2);
}
.cloud.t1 {
  border-color: var(--line-dash);
  color: var(--ink-2);
}
.cloud.t2 {
  border-color: var(--line);
  color: var(--ink-3);
}
.info {
  list-style: none;
  margin: 0;
  padding: 8px 15px 0;
  font-family: var(--font-ui);
  font-size: 12px;
}
.info li {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  padding: 4px 0;
  color: var(--ink-3);
  border-bottom: 1px dashed var(--line);
}
.info li:last-child {
  border-bottom: 0;
}
.info strong {
  color: var(--ink-2);
  font-weight: 500;
}
</style>
