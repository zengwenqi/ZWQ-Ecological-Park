<script setup lang="ts">
import { computed } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import AppButton from '@/core/ui/AppButton.vue'
import AppEmpty from '@/core/ui/AppEmpty.vue'
import { formatDate } from '@/core/format'
import { back, navigate, routes, switchTab } from '@/core/routes'
import { syncAuth, agentState, ensureSession } from '../store'

const user = computed(() => agentState.user)

onShow(() => {
  syncAuth()
  ensureSession()
})

function goLogin() {
  navigate(routes.sso.login)
}

function goProfile() {
  switchTab(routes.sso.profile)
}

function goBack() {
  back()
}
</script>

<template>
  <view class="ah-page settings">
    <view class="settings__head">
      <text class="ah-title">设置</text>
      <text class="ah-subtitle">Agent 账号与客户端信息</text>
    </view>

    <template v-if="agentState.loggedIn && user">
      <view class="card">
        <view class="row">
          <text class="row__label">昵称</text>
          <text class="row__value">{{ user.nickname || user.username }}</text>
        </view>
        <view class="row">
          <text class="row__label">账号</text>
          <text class="row__value">@{{ user.username }}</text>
        </view>
        <view class="row">
          <text class="row__label">邮箱</text>
          <text class="row__value">{{ user.email || '未绑定' }}</text>
        </view>
        <view class="row">
          <text class="row__label">最近登录</text>
          <text class="row__value">{{ formatDate(user.lastLoginAt) || '-' }}</text>
        </view>
      </view>

      <AppButton label="去统一身份管理" type="ghost" block @tap="goProfile" />
    </template>

    <template v-else>
      <AppEmpty text="尚未登录统一身份" />
      <AppButton label="去登录" block @tap="goLogin" />
    </template>

    <view class="about">
      <text class="about__title">关于</text>
      <view class="row">
        <text class="row__label">客户端版本</text>
        <text class="row__value">1.0.0</text>
      </view>
      <view class="row">
        <text class="row__label">已启用模块</text>
        <text class="row__value">介绍 · 博客 · Agent · 我的</text>
      </view>
    </view>

    <AppButton label="返回" type="text" block @tap="goBack" />
  </view>
</template>

<style scoped lang="scss">
.settings {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.settings__head {
  display: flex;
  flex-direction: column;
  gap: 2px;
  margin-bottom: 4px;
}

.card {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 16px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  box-shadow: var(--ah-shadow);
}

.row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  font-size: 13px;
}

.row__label {
  color: var(--ah-ink-3);
}

.row__value {
  color: var(--ah-ink);
  text-align: right;
  word-break: break-all;
}

.about {
  display: flex;
  flex-direction: column;
  gap: 12px;
  margin-top: 8px;
  padding: 16px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
}

.about__title {
  font-size: 14px;
  font-weight: 600;
}
</style>
