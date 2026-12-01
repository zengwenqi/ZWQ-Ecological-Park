<script setup lang="ts">
import { onLaunch } from '@dcloudio/uni-app'
import { initAppTheme } from './core/theme/theme'
import './modules/sso/store'
import './modules/agent/store'
import './modules/blog/store'

onLaunch(() => {
  // App 端每个页面是独立 webview，启动时注册主题注入
  initAppTheme()
})
</script>

<style lang="scss">
@use '@/core/theme/tokens.scss';

page {
  background: var(--ah-bg);
  color: var(--ah-ink);
  font-size: 15px;
  line-height: 1.6;
  -webkit-font-smoothing: antialiased;
}

/* #ifdef H5 */
html,
body {
  background: var(--ah-bg);
  color: var(--ah-ink);
}

/* H5 原生导航栏跟随主题（uni 会写内联背景色，需 !important 覆盖） */
uni-page-head .uni-page-head {
  background-color: var(--ah-bg) !important;
  color: var(--ah-ink) !important;
  box-shadow: inset 0 -1px 0 var(--ah-line);
}

uni-page-head .uni-page-head svg path {
  fill: currentColor;
}

uni-page-head .uni-page-head__title {
  color: var(--ah-ink) !important;
}
/* #endif */

view,
text,
image,
scroll-view {
  box-sizing: border-box;
}

.ah-page {
  min-height: 100vh;
  padding: 16px var(--ah-gutter) 24px;
  overflow-x: clip;
}

.ah-title {
  font-size: 20px;
  font-weight: 600;
  color: var(--ah-ink);
}

.ah-subtitle {
  font-size: 13px;
  color: var(--ah-ink-3);
}

.ah-section-title {
  margin: 20px 0 10px;
  font-size: 15px;
  font-weight: 600;
  color: var(--ah-ink);
}

.ah-row {
  display: flex;
  align-items: center;
}

.ah-between {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.ah-ellipsis {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ah-clamp-2 {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

/* 自定义 tabBar 占位，避免内容被吸底栏盖住 */
.ah-tabbar-space {
  height: calc(56px + var(--ah-safe-bottom));
}
</style>
