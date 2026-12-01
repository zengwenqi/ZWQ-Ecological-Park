<script setup lang="ts">
import TabPage from '@/shell/TabPage.vue'
import { routes, navigate, switchTab } from '@/core/routes'

const entries = [
  { key: 'blog', icon: '✎', title: '博客', desc: '文章、标签、归档与日常动态', path: routes.blog.index, tab: true },
  { key: 'agent', icon: '✦', title: 'Agent', desc: '与智能体对话、管理历史会话', path: routes.agent.conversations, tab: true },
  { key: 'sso', icon: '◉', title: '我的', desc: '统一身份登录与账号信息', path: routes.sso.profile, tab: true },
]

const highlights = [
  { title: '一个入口', desc: '博客、Agent、账号中心聚合在一个 App 内' },
  { title: '独立模块', desc: '各模块按需启用，互不依赖，可单独下线' },
  { title: '轻量客户端', desc: 'uni-app 单包发布，不打包门户与管理后台' },
]

function open(entry: (typeof entries)[number]) {
  if (entry.tab) {
    switchTab(entry.path)
    return
  }
  navigate(entry.path)
}
</script>

<template>
  <TabPage active="intro">
    <view class="ah-page intro">
      <view class="hero">
        <text class="hero__badge">AgentHub</text>
        <text class="hero__title">把写作、对话与身份统一到一个客户端</text>
        <text class="hero__desc">
          这是 AgentHub 的移动端聚合入口。博客记录与阅读，Agent 负责协作与问答，账号中心统一管理登录状态。
        </text>
      </view>

      <view class="entries">
        <view
          v-for="entry in entries"
          :key="entry.key"
          class="entry"
          hover-class="entry--active"
          :hover-stay-time="60"
          @tap="open(entry)"
        >
          <view class="entry__icon">
            <text>{{ entry.icon }}</text>
          </view>
          <view class="entry__main">
            <text class="entry__title">{{ entry.title }}</text>
            <text class="entry__desc">{{ entry.desc }}</text>
          </view>
          <text class="entry__arrow">›</text>
        </view>
      </view>

      <text class="ah-section-title">关于这个客户端</text>
      <view class="highlights">
        <view v-for="item in highlights" :key="item.title" class="highlight">
          <text class="highlight__title">{{ item.title }}</text>
          <text class="highlight__desc">{{ item.desc }}</text>
        </view>
      </view>

      <view class="footer">
        <text class="footer__text">版本 1.0.0 · uni-app 客户端</text>
        <text class="footer__text">仅包含介绍、博客、Agent、我的四个模块</text>
      </view>
    </view>
  </TabPage>
</template>

<style scoped lang="scss">
.intro {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.hero {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 22px 18px;
  border-radius: 18px;
  background: linear-gradient(135deg, #3b6ef5 0%, #6d5ef5 55%, #8b5cf6 100%);
  color: #fff;
}

.hero__badge {
  align-self: flex-start;
  padding: 2px 10px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.2);
  font-size: 12px;
  letter-spacing: 0.5px;
}

.hero__title {
  font-size: 21px;
  font-weight: 600;
  line-height: 1.4;
}

.hero__desc {
  font-size: 13px;
  line-height: 1.7;
  opacity: 0.88;
}

.entries {
  display: flex;
  flex-direction: column;
  gap: 10px;
  margin-top: 18px;
}

.entry {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 14px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  box-shadow: var(--ah-shadow);
}

.entry--active {
  background: #f0f3fb;
}

.entry__icon {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 42px;
  height: 42px;
  border-radius: 12px;
  background: var(--ah-brand-soft);
  color: var(--ah-brand);
  font-size: 18px;
}

.entry__main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.entry__title {
  font-size: 15px;
  font-weight: 600;
}

.entry__desc {
  font-size: 12px;
  color: var(--ah-ink-3);
}

.entry__arrow {
  color: var(--ah-ink-3);
  font-size: 20px;
}

.highlights {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.highlight {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 14px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
}

.highlight__title {
  font-size: 14px;
  font-weight: 600;
}

.highlight__desc {
  font-size: 12px;
  color: var(--ah-ink-2);
}

.footer {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin-top: 28px;
  padding-bottom: 8px;
  text-align: center;
}

.footer__text {
  font-size: 12px;
  color: var(--ah-ink-3);
}
</style>
