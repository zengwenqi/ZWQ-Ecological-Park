<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { useRoute } from 'vue-router';
import Sidebar from '@/components/Sidebar.vue';
import { call, message } from '@/lib/auth';
import { fetchArticles, day } from '@/lib/posts';

interface ProfileStats {
  articles: number;
  moments: number;
  checkins: number;
  spots: number;
  tracks: number;
  followers: number;
}

interface PublicProfile {
  id: number;
  username: string;
  nickname: string;
  avatarUrl: string;
  role: string;
  admin: boolean;
  joinedAt: string;
  self: boolean;
  stats: ProfileStats;
}

interface AuthorArticle {
  id: string;
  slug: string;
  title: string;
  description: string;
  cover: string;
  publishedAt: string;
}

const route = useRoute();
const profile = ref<PublicProfile | null>(null);
const works = ref<AuthorArticle[]>([]);
const loading = ref(true);
const error = ref('');
const postCount = ref(0);
const tags = ref<string[]>([]);
const recent = ref<Awaited<ReturnType<typeof fetchArticles>>>([]);

const displayName = computed(() => profile.value?.nickname || profile.value?.username || '作者');
const initial = computed(() => displayName.value.slice(0, 1).toUpperCase());
const isAdmin = computed(() => Boolean(profile.value?.admin));
const since = computed(() => (profile.value?.joinedAt ? day(profile.value.joinedAt) : ''));

const statCards = computed(() => {
  const stats = profile.value?.stats;
  return [
    { label: '公开文章', value: Math.max(stats?.articles ?? 0, works.value.length) },
    { label: '动态', value: stats?.moments ?? 0 },
    { label: '食记打卡', value: stats?.checkins ?? 0 },
    { label: '收藏店铺', value: stats?.spots ?? 0 },
    { label: '音乐', value: stats?.tracks ?? 0 },
    { label: '关注者', value: stats?.followers ?? 0 }
  ];
});

onMounted(async () => {
  const id = Number(route.params.id);
  if (!Number.isFinite(id) || id <= 0) {
    error.value = '作者编号无效';
    loading.value = false;
    return;
  }
  try {
    const [view, articles] = await Promise.all([
      call<PublicProfile>(`/blog/v1/users/${id}`),
      call<AuthorArticle[]>(`/blog/v1/users/${id}/articles`)
    ]);
    profile.value = view;
    works.value = articles;
    // 站点自带的示例文章只存在前端，站长主页在没有投稿时用它兜底，避免「首页有文章、主页却是空」的割裂
    if (!articles.length && view.admin) {
      const local = await fetchArticles();
      works.value = local.map((item) => ({
        id: item.id,
        slug: item.slug,
        title: item.title,
        description: item.description,
        cover: item.cover ?? '',
        publishedAt: item.publishedAt ?? item.createdAt ?? ''
      }));
    }
    document.title = `${view.nickname || view.username} · 小站`;
  } catch (e) {
    error.value = message(e, '没有找到这位作者');
  } finally {
    loading.value = false;
  }

  // 侧栏需要全站数据，失败不影响正文
  try {
    const all = await fetchArticles();
    recent.value = all.slice(0, 2);
    postCount.value = all.length;
    tags.value = [...new Set(all.flatMap((item) => item.tags ?? []))].slice(0, 12);
  } catch {
    /* 忽略 */
  }
});
</script>

<template>
  <div class="container layout page">
    <main class="main-col">
      <p v-if="loading" class="empty">正在读取作者档案…</p>
      <p v-else-if="error" class="empty">{{ error }}<RouterLink class="more" to="/"> 回首页 »</RouterLink></p>

      <template v-else-if="profile">
        <header class="hero card">
          <div class="avatar">
            <img v-if="profile.avatarUrl" :src="profile.avatarUrl" alt="" />
            <span v-else>{{ initial }}</span>
          </div>
          <div class="who">
            <p class="eyebrow">AUTHOR</p>
            <h1>
              {{ displayName }}
              <span class="role" :class="{ admin: isAdmin }">{{ isAdmin ? '站长' : '成员' }}</span>
            </h1>
            <p class="meta">
              <span class="handle">@{{ profile.username }}</span>
              <span class="dot">·</span>
              <span>{{ since ? `${since} 加入` : '小站成员' }}</span>
            </p>
            <p class="bio">
              {{ profile.admin ? '在这里记录技术与生活，也管着这间小站。' : '小站的常驻成员，留下过一些文字与脚印。' }}
            </p>
          </div>
          <div class="ops">
            <RouterLink v-if="profile.self" class="btn ghost" to="/me">编辑我的档案</RouterLink>
            <RouterLink class="btn ghost" to="/moments">看看动态</RouterLink>
          </div>
        </header>

        <section class="stats">
          <div v-for="card in statCards" :key="card.label" class="stat">
            <b>{{ card.value }}</b>
            <span>{{ card.label }}</span>
          </div>
        </section>

        <section class="works">
          <div class="block-head">
            <h2>公开文章</h2>
            <span class="count">{{ works.length }} 篇</span>
          </div>
          <p v-if="!works.length" class="empty">这位作者还没有公开文章。</p>
          <ul v-else class="work-list">
            <li v-for="item in works" :key="item.id" class="work card">
              <RouterLink class="work-main" :to="`/posts/${item.slug || item.id}`">
                <span class="work-title">{{ item.title }}</span>
                <span v-if="item.description" class="work-desc">{{ item.description }}</span>
              </RouterLink>
              <time v-if="item.publishedAt" class="work-date" :datetime="item.publishedAt">
                {{ day(item.publishedAt) }}
              </time>
            </li>
          </ul>
        </section>
      </template>
    </main>

    <Sidebar :post-count="postCount" :tags="tags" :since="since" :updated-at="''" :recent="recent" />
  </div>
</template>

<style scoped>
.page {
  padding-block: var(--sp-5) var(--sp-8);
}

.hero {
  display: flex;
  align-items: center;
  gap: var(--sp-4);
  padding: var(--sp-4);
  flex-wrap: wrap;
}

.avatar {
  width: 84px;
  height: 84px;
  flex: 0 0 auto;
  border-radius: var(--radius-full);
  overflow: hidden;
  display: grid;
  place-items: center;
  background: var(--grad);
  color: #fff;
  font-family: var(--font-title);
  font-size: 32px;
}

.avatar img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.who {
  min-width: 0;
  flex: 1;
}

.eyebrow {
  margin: 0 0 4px;
  font-family: var(--font-ui);
  font-size: 10px;
  letter-spacing: 5px;
  color: var(--ink-3);
}

.who h1 {
  margin: 0;
  font-size: 26px;
  letter-spacing: 1px;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.role {
  padding: 2px 9px;
  border-radius: var(--radius-full);
  background: var(--surface-2);
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 11px;
  font-weight: 400;
}

.role.admin {
  background: var(--brand);
  color: var(--surface);
}

.meta {
  margin: 6px 0 0;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  font-family: var(--font-ui);
  font-size: 12px;
  color: var(--ink-3);
}

.handle {
  color: var(--ink-2);
}

.dot {
  margin: 0 6px;
  color: var(--ink-4);
}

.bio {
  margin: 8px 0 0;
  font-size: 13px;
  color: var(--ink-2);
  line-height: 1.7;
}

.ops {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  margin-left: auto;
}

.ops .btn {
  font-size: 12px;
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
}

.stat b {
  font-family: var(--font-title);
  font-size: 22px;
  line-height: 1.1;
}

.stat span {
  font-family: var(--font-ui);
  font-size: 11px;
  color: var(--ink-3);
}

.works {
  margin-top: var(--sp-5);
}

.block-head {
  display: flex;
  align-items: baseline;
  gap: 10px;
  margin-bottom: var(--sp-3);
}

.block-head h2 {
  margin: 0;
  font-size: 18px;
  letter-spacing: 1px;
}

.count {
  font-family: var(--font-ui);
  font-size: 11px;
  color: var(--ink-3);
}

.work-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.work {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  padding: 14px 16px;
  transition: transform 0.2s ease, border-color 0.2s ease;
}

.work:hover {
  transform: translateY(-1px);
}

.work-main {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
  flex: 1;
  text-decoration: none;
  color: inherit;
}

.work-title {
  font-family: var(--font-title);
  font-size: 16px;
  color: var(--ink);
}

.work-desc {
  font-size: 12.5px;
  color: var(--ink-3);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.work-date {
  font-family: var(--font-ui);
  font-size: 11px;
  color: var(--ink-4);
  flex: none;
}

@media (max-width: 900px) {
  .stats {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
  .ops {
    margin-left: 0;
  }
}

@media (max-width: 520px) {
  .stats {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
