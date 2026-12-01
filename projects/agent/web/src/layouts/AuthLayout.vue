<template>
  <div class="auth">
    <!-- 左侧品牌面板：窄屏隐藏，仅保留右侧表单 -->
    <aside class="auth__aside">
      <div class="auth__aside-inner">
        <div class="auth__brand">
          <img class="auth__logo" src="/logo-icon.png" alt="枢栈跃迁" />
          <span class="auth__brand-name">枢栈跃迁</span>
        </div>

        <div class="auth__pitch">
          <h2 class="auth__pitch-title">企业级智能体工作台</h2>
          <p class="auth__pitch-desc">
            编排模型、知识与工具，让智能体在可控边界内完成真实业务任务。
          </p>
          <ul class="auth__points">
            <li>多模型统一接入，按场景路由</li>
            <li>知识库与工具权限精细可控</li>
            <li>全链路审计与设备级安全防护</li>
          </ul>
        </div>

        <p class="auth__aside-foot">© {{ year }} 枢栈跃迁</p>
      </div>
    </aside>

    <main class="auth__main">
      <div class="auth__topbar">
        <div class="auth__topbar-brand">
          <img class="auth__logo" src="/logo-icon.png" alt="枢栈跃迁" />
          <span class="auth__brand-name">枢栈跃迁</span>
        </div>
        <DayNightSwitch v-model="isDark" />
      </div>

      <div class="auth__body">
        <div class="auth__form">
          <router-view />
        </div>
        <p class="auth__copyright">© {{ year }} 枢栈跃迁 · 企业智能体工作台</p>
      </div>
    </main>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import DayNightSwitch from '@/components/layout/DayNightSwitch.vue'
import { useAppStore } from '@/stores/app'

const appStore = useAppStore()
const year = new Date().getFullYear()

const isDark = computed({
  get: () => appStore.theme === 'dark',
  set: (value: boolean) => appStore.setTheme(value ? 'dark' : 'light'),
})
</script>

<style scoped>
.auth {
  display: flex;
  min-height: 100%;
  background: var(--ah-color-bg);
}

/* ---------- 左侧品牌面板 ---------- */

.auth__aside {
  position: relative;
  flex: 0 0 46%;
  max-width: 620px;
  display: flex;
  overflow: hidden;
  background:
    radial-gradient(circle at 18% 12%, rgba(34, 211, 238, 0.18), transparent 46%),
    radial-gradient(circle at 82% 88%, rgba(59, 130, 246, 0.16), transparent 52%),
    linear-gradient(158deg, #0b1524 0%, #0c1b2b 52%, #091320 100%);
}

/* 细网格纹理，避免大面积纯色发闷 */
.auth__aside::after {
  content: '';
  position: absolute;
  inset: 0;
  background-image:
    linear-gradient(rgba(255, 255, 255, 0.028) 1px, transparent 1px),
    linear-gradient(90deg, rgba(255, 255, 255, 0.028) 1px, transparent 1px);
  background-size: 56px 56px;
  pointer-events: none;
}

.auth__aside-inner {
  position: relative;
  z-index: 1;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  width: 100%;
  padding: 48px 56px;
}

.auth__brand {
  display: flex;
  align-items: center;
  gap: 12px;
}

.auth__logo {
  width: 30px;
  height: 30px;
  object-fit: contain;
}

.auth__brand-name {
  font-size: 17px;
  font-weight: 600;
  letter-spacing: 0.06em;
  color: #f8fafc;
}

.auth__pitch {
  max-width: 380px;
  color: #cbd5e1;
}

.auth__pitch-title {
  font-size: 30px;
  line-height: 42px;
  font-weight: 600;
  letter-spacing: 0.01em;
  color: #f8fafc;
}

.auth__pitch-desc {
  margin-top: 14px;
  font-size: 14px;
  line-height: 24px;
  color: rgba(203, 213, 225, 0.86);
}

.auth__points {
  margin: 30px 0 0;
  padding: 0;
  list-style: none;
}

.auth__points li {
  position: relative;
  padding-left: 18px;
  margin-bottom: 12px;
  font-size: 13px;
  line-height: 22px;
  color: rgba(203, 213, 225, 0.78);
}

.auth__points li::before {
  content: '';
  position: absolute;
  left: 0;
  top: 8px;
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #22d3ee;
  box-shadow: 0 0 0 4px rgba(34, 211, 238, 0.14);
}

.auth__aside-foot {
  font-size: 12px;
  color: rgba(148, 163, 184, 0.7);
}

/* ---------- 右侧表单区 ---------- */

.auth__main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
}

.auth__topbar {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  height: 64px;
  padding: 0 32px;
}

.auth__topbar-brand {
  display: none;
  align-items: center;
  gap: 10px;
}

.auth__body {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  justify-content: safe center;
  padding: 8px 24px 56px;
}

.auth__form {
  width: 100%;
  max-width: 368px;
  animation: auth-rise 300ms cubic-bezier(0.22, 1, 0.36, 1) both;
}

.auth__copyright {
  margin-top: 40px;
  font-size: 12px;
  color: var(--ah-color-text-muted);
}

/* 统一极简表单：去 label、44px 输入、整宽主按钮 */
.auth__form :deep(.el-form-item) {
  margin-bottom: 18px;
}

.auth__form :deep(.el-form-item__label) {
  display: none;
}

.auth__form :deep(.el-input__wrapper) {
  height: 44px;
  padding: 0 14px;
  border-radius: 8px;
  background: var(--ah-color-card);
  box-shadow: inset 0 0 0 1px var(--ah-color-border);
  transition:
    box-shadow 160ms ease,
    background-color 160ms ease;
}

.auth__form :deep(.el-input__wrapper:hover) {
  box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--ah-color-border) 55%, var(--ah-color-text-muted));
}

.auth__form :deep(.el-input__wrapper.is-focus) {
  box-shadow:
    inset 0 0 0 1px var(--ah-color-brand),
    0 0 0 3px color-mix(in srgb, var(--ah-color-brand) 14%, transparent);
}

.auth__form :deep(.el-input__inner) {
  font-size: 14px;
}

.auth__form :deep(.el-input__inner::placeholder) {
  color: var(--ah-color-text-muted);
}

.auth__form :deep(.el-form-item__error) {
  padding-top: 4px;
  font-size: 12px;
}

.auth__form :deep(.el-button) {
  height: 44px;
  border-radius: 8px;
  font-size: 14px;
  font-weight: 500;
}

.auth__form :deep(.el-button--primary) {
  --el-button-bg-color: var(--ah-color-brand);
  --el-button-border-color: var(--ah-color-brand);
  --el-button-hover-bg-color: color-mix(in srgb, var(--ah-color-brand) 88%, #ffffff);
  --el-button-hover-border-color: color-mix(in srgb, var(--ah-color-brand) 88%, #ffffff);
  --el-button-active-bg-color: color-mix(in srgb, var(--ah-color-brand) 82%, #000000);
  --el-button-active-border-color: color-mix(in srgb, var(--ah-color-brand) 82%, #000000);
}

.auth__form :deep(.el-button.is-text) {
  height: auto;
  padding: 4px 0;
  font-weight: 400;
}

.auth__form :deep(.el-alert) {
  border-radius: 8px;
}

@keyframes auth-rise {
  from {
    opacity: 0;
    transform: translateY(10px);
  }
  to {
    opacity: 1;
    transform: none;
  }
}

/* 深色主题下右区底色与左侧面板接近，补一条细分隔线明确分栏边界 */
:global(html.theme-dark) .auth__aside {
  box-shadow: inset -1px 0 0 rgba(255, 255, 255, 0.07);
}

/* 中等宽度收紧左面板内边距，避免文案区被挤窄 */
@media (max-width: 1180px) {
  .auth__aside-inner {
    padding: 40px 36px;
  }

  .auth__pitch-title {
    font-size: 26px;
    line-height: 36px;
  }
}

/* 窄屏收起品牌面板，仅保留表单，避免左右分栏被压成两栏都很窄 */
@media (max-width: 880px) {
  .auth__aside {
    display: none;
  }

  .auth__topbar {
    justify-content: space-between;
    padding: 0 20px;
  }

  .auth__topbar-brand {
    display: flex;
  }

  .auth__body {
    padding: 8px 20px 40px;
  }

  .auth__form {
    max-width: 400px;
  }
}
</style>
