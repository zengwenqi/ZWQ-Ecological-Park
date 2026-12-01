<script setup lang="ts">
import { computed } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import TabPage from '@/shell/TabPage.vue'
import AppButton from '@/core/ui/AppButton.vue'
import AppLoading from '@/core/ui/AppLoading.vue'
import { navigate, routes } from '@/core/routes'
import { formatDate } from '@/core/format'
import { logout, refreshSession, ssoState } from '../store'

const user = computed(() => ssoState.user)
const initial = computed(() => (user.value?.nickname || user.value?.username || 'A').slice(0, 1).toUpperCase())

onShow(() => {
  refreshSession()
})

function goLogin() {
  navigate(routes.sso.login)
}

async function onLogout() {
  const result = await uni.showModal({ title: '退出登录', content: '确定要退出当前账号吗？' })
  if (!result.confirm) return
  try {
    await logout()
    uni.showToast({ title: '已退出登录', icon: 'none' })
  } catch {
    uni.showToast({ title: '退出失败，请稍后重试', icon: 'none' })
  }
}
</script>

<template>
  <TabPage active="sso">
    <view class="ah-page profile">
      <text class="ah-title">我的</text>
      <text class="ah-subtitle">统一身份与账号信息</text>

      <AppLoading v-if="ssoState.checking && !user" text="正在检查登录状态…" />

      <template v-else-if="user">
        <view class="card">
          <view class="card__head">
            <image v-if="user.avatarUrl" class="avatar" :src="user.avatarUrl" mode="aspectFill" />
            <view v-else class="avatar avatar--text">
              <text>{{ initial }}</text>
            </view>
            <view class="card__main">
              <text class="card__name">{{ user.nickname || user.username }}</text>
              <text class="card__account">@{{ user.username }}</text>
            </view>
            <text class="card__role">{{ user.role === 'admin' ? '管理员' : '用户' }}</text>
          </view>

          <view class="rows">
            <view class="row">
              <text class="row__label">邮箱</text>
              <text class="row__value">{{ user.email || '未绑定' }}</text>
            </view>
            <view class="row">
              <text class="row__label">注册时间</text>
              <text class="row__value">{{ formatDate(user.createdAt) || '-' }}</text>
            </view>
            <view class="row">
              <text class="row__label">最近登录</text>
              <text class="row__value">{{ formatDate(user.lastLoginAt) || '-' }}</text>
            </view>
          </view>
        </view>

        <AppButton label="退出登录" type="ghost" block @tap="onLogout" />

        <text class="tip">Agent 会用当前统一身份会话自动换票，无需单独登录</text>
      </template>

      <view v-else class="guest">
        <view class="guest__card">
          <text class="guest__title">尚未登录</text>
          <text class="guest__desc">登录后可管理账号信息，并在 Agent 中保持会话</text>
          <AppButton label="去登录" block @tap="goLogin" />
        </view>
        <text v-if="ssoState.error" class="tip tip--error">{{ ssoState.error }}</text>
      </view>
    </view>
  </TabPage>
</template>

<style scoped lang="scss">
.profile {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.card {
  margin-top: 8px;
  padding: 16px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  box-shadow: var(--ah-shadow);
}

.card__head {
  display: flex;
  align-items: center;
  gap: 12px;
}

.avatar {
  width: 52px;
  height: 52px;
  border-radius: 50%;
  background: var(--ah-brand-soft);
}

.avatar--text {
  display: flex;
  align-items: center;
  justify-content: center;
  color: var(--ah-brand);
  font-size: 20px;
  font-weight: 600;
}

.card__main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.card__name {
  font-size: 16px;
  font-weight: 600;
}

.card__account {
  font-size: 12px;
  color: var(--ah-ink-3);
}

.card__role {
  padding: 3px 10px;
  border-radius: 999px;
  background: var(--ah-brand-soft);
  color: var(--ah-brand);
  font-size: 12px;
}

.rows {
  display: flex;
  flex-direction: column;
  gap: 10px;
  margin-top: 16px;
  padding-top: 14px;
  border-top: 1px solid var(--ah-line);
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

.guest__card {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 18px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  box-shadow: var(--ah-shadow);
}

.guest__title {
  font-size: 16px;
  font-weight: 600;
}

.guest__desc {
  font-size: 13px;
  color: var(--ah-ink-3);
}

.tip {
  font-size: 12px;
  color: var(--ah-ink-3);
  text-align: center;
  line-height: 1.6;
}

.tip--error {
  color: var(--ah-danger);
}
</style>
