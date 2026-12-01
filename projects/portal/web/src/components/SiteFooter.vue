<script setup lang="ts">
import { computed } from 'vue';
import { siteState } from '@/stores/site';
import { linksState } from '@/stores/links';

const year = new Date().getFullYear();
const site = computed(() => siteState.data?.site);
const contact = computed(() => siteState.data?.contact ?? []);

// 外链由后端运行时下发，未配置则不显示，避免跳到访客本机的 localhost
const ecosystem = computed(() => {
  const items = [
    { label: '小站博客', href: linksState.data.blogUrl, note: '文章与生活' },
    { label: 'Agent 工作台', href: linksState.data.agentUrl, note: '对话与知识库' },
    { label: '身份中心', href: linksState.data.ssoUrl, note: '统一账号' }
  ];
  return items.filter((item) => item.href);
});
</script>

<template>
  <footer class="site-footer">
    <div class="container">
      <div class="top">
        <div class="brand-col">
          <RouterLink to="/" class="brand">AgentHub</RouterLink>
          <p class="desc">
            {{ site?.description || '一个开发者把做过的项目摆出来的地方。' }}
          </p>
          <span class="mono">PERSONAL DEVELOPER ECOSYSTEM</span>
        </div>

        <nav class="col" aria-label="站点导航">
          <h2 class="col-title">站点</h2>
          <RouterLink to="/">首页</RouterLink>
          <RouterLink to="/projects">项目</RouterLink>
          <RouterLink to="/writing">文章</RouterLink>
          <RouterLink to="/about">关于</RouterLink>
        </nav>

        <nav v-if="ecosystem.length" class="col" aria-label="生态导航">
          <h2 class="col-title">生态</h2>
          <a
            v-for="item in ecosystem"
            :key="item.href"
            :href="item.href"
            target="_blank"
            rel="noopener noreferrer"
          >
            {{ item.label }}
            <span class="note">{{ item.note }}</span>
          </a>
        </nav>

        <div class="col">
          <h2 class="col-title">联系</h2>
          <a
            v-for="item in contact"
            :key="item.href"
            :href="item.href"
            :target="item.href.startsWith('mailto:') ? undefined : '_blank'"
            :rel="item.href.startsWith('mailto:') ? undefined : 'noopener noreferrer'"
          >
            {{ item.label }}
            <span class="note">{{ item.value }}</span>
          </a>
        </div>
      </div>

      <div class="bottom">
        <span class="mono">© {{ year }} AgentHub</span>
        <span class="mono">VUE 3 · SPRING BOOT · OIDC</span>
        <RouterLink to="/admin" class="top-link">管理后台</RouterLink>
        <a href="#main" class="top-link">回到顶部 ↑</a>
      </div>
    </div>
  </footer>
</template>

<style scoped>
.site-footer {
  border-top: 1px solid var(--line);
  background: var(--panel);
  padding-block: 56px 24px;
}

.top {
  display: grid;
  grid-template-columns: 1.6fr 0.7fr 0.9fr 0.9fr;
  gap: 32px;
}

.brand {
  font-family: var(--font-display);
  font-weight: 700;
  font-size: 22px;
  letter-spacing: -0.02em;
}

.desc {
  margin: 10px 0 14px;
  max-width: 32ch;
  color: var(--ink-2);
  font-size: 14px;
}

.col {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 10px;
}

.col-title {
  font-family: var(--font-mono);
  font-size: 10px;
  font-weight: 400;
  letter-spacing: 0.1em;
  text-transform: uppercase;
  color: var(--ink-3);
  margin-bottom: 2px;
}

.col a {
  color: var(--ink-2);
  font-size: 14px;
  transition: color 160ms ease;
}

.col a:hover {
  color: var(--ink);
}

.note {
  display: block;
  margin-top: 1px;
  color: var(--ink-3);
  font-size: 11px;
}

.bottom {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 48px;
  padding-top: 18px;
  border-top: 1px solid var(--line);
}

.top-link {
  color: var(--ink-2);
  font-size: 12px;
}

.top-link:hover {
  color: var(--ink);
}

@media (max-width: 900px) {
  .top {
    grid-template-columns: 1fr 1fr;
  }
}

@media (max-width: 560px) {
  .top {
    grid-template-columns: 1fr;
    gap: 28px;
  }
}
</style>
