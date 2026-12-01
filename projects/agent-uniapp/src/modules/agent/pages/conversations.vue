<script setup lang="ts">
import { computed } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import TabPage from '@/shell/TabPage.vue'
import AppLoading from '@/core/ui/AppLoading.vue'
import AppEmpty from '@/core/ui/AppEmpty.vue'
import AppError from '@/core/ui/AppError.vue'
import AppButton from '@/core/ui/AppButton.vue'
import { navigate, routes } from '@/core/routes'
import { formatRelative } from '@/core/format'
import { agentState, loadConversations, removeConversation, syncAuth } from '../store'
import { createConversation, deleteConversation } from '../api'

const conversations = computed(() => agentState.conversations)

onShow(() => {
  syncAuth()
  loadConversations(true)
})

function goLogin() {
  navigate(routes.sso.login)
}

function goSettings() {
  navigate(routes.agent.settings)
}

function openChat(id: string) {
  navigate(`${routes.agent.chat}?id=${encodeURIComponent(id)}`)
}

async function onCreate() {
  try {
    const conversation = await createConversation('新的对话')
    openChat(conversation.id)
  } catch {
    uni.showToast({ title: '创建会话失败', icon: 'none' })
  }
}

async function onLongPress(conversationId: string) {
  const result = await uni.showModal({ title: '删除会话', content: '删除后不可恢复，确定继续吗？' })
  if (!result.confirm) return
  try {
    await deleteConversation(conversationId)
    removeConversation(conversationId)
    uni.showToast({ title: '已删除', icon: 'none' })
  } catch {
    uni.showToast({ title: '删除失败，请稍后重试', icon: 'none' })
  }
}
</script>

<template>
  <TabPage active="agent">
    <view class="ah-page agent">
      <view class="agent__head">
        <view>
          <text class="ah-title">Agent</text>
          <text class="ah-subtitle">与智能体对话</text>
        </view>
        <view class="agent__actions">
          <text v-if="agentState.loggedIn" class="agent__link" @tap="goSettings">设置</text>
          <text v-if="!agentState.loggedIn" class="agent__link" @tap="goLogin">登录</text>
        </view>
      </view>

      <view v-if="!agentState.loggedIn" class="guest">
        <text class="guest__title">请先登录统一身份</text>
        <text class="guest__desc">Agent 用统一身份会话自动换票，无需单独登录；登录一次即可使用全部模块</text>
        <AppButton label="去登录" block @tap="goLogin" />
      </view>

      <template v-else>
        <AppButton label="新建对话" block @tap="onCreate" />

        <AppLoading v-if="agentState.loading && !conversations.length" />
        <AppError v-else-if="agentState.error && !conversations.length" :message="agentState.error" @retry="loadConversations(true)" />
        <AppEmpty v-else-if="!conversations.length" text="还没有会话，先新建一个试试" />

        <view v-else class="list">
          <view
            v-for="item in conversations"
            :key="item.id"
            class="item"
            hover-class="item--active"
            :hover-stay-time="60"
            @tap="openChat(item.id)"
            @longpress="onLongPress(item.id)"
          >
            <view class="item__main">
              <text class="item__title ah-ellipsis">{{ item.title || '未命名会话' }}</text>
              <text class="item__meta">
                {{ item.messageCount }} 条消息 · {{ formatRelative(item.lastMessageAt || item.updatedAt) }}
              </text>
            </view>
            <text v-if="item.pinned" class="item__pin">置顶</text>
            <text class="item__arrow">›</text>
          </view>

          <view v-if="agentState.hasMore" class="more" @tap="loadConversations(false)">
            <text>{{ agentState.loadingMore ? '加载中…' : '加载更多' }}</text>
          </view>
        </view>
      </template>
    </view>
  </TabPage>
</template>

<style scoped lang="scss">
.agent {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.agent__head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  margin-bottom: 4px;
}

.agent__actions {
  display: flex;
  gap: 12px;
}

.agent__link {
  padding: 8px 4px;
  color: var(--ah-brand);
  font-size: 13px;
}

.guest {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 20px 16px;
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
  line-height: 1.7;
}

.list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.item {
  display: flex;
  align-items: center;
  gap: 10px;
  min-height: 64px;
  padding: 14px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  box-shadow: var(--ah-shadow);
}

.item--active {
  background: #f0f3fb;
}

.item__main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.item__title {
  font-size: 15px;
  font-weight: 600;
}

.item__meta {
  font-size: 12px;
  color: var(--ah-ink-3);
}

.item__pin {
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--ah-brand-soft);
  color: var(--ah-brand);
  font-size: 11px;
}

.item__arrow {
  color: var(--ah-ink-3);
  font-size: 20px;
}

.more {
  padding: 14px;
  text-align: center;
  color: var(--ah-ink-3);
  font-size: 13px;
}
</style>
