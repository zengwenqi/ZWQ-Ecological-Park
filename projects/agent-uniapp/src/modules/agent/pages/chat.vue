<script setup lang="ts">
import { nextTick, ref } from 'vue'
import { onLoad, onUnload } from '@dcloudio/uni-app'
import AppLoading from '@/core/ui/AppLoading.vue'
import AppError from '@/core/ui/AppError.vue'
import { errorText } from '@/core/http/client'
import { navigate, routes } from '@/core/routes'
import { accessToken, getConversation, listMessages, stopMessage, streamUrl, requestId } from '../api'
import { ensureSession } from '../store'
import { streamChat } from '../sse'

interface ChatMessage {
  id: string
  role: string
  content: string
  status: string
  streaming?: boolean
  error?: string
  createdAt: number
}

const conversationId = ref('')
const title = ref('对话')
const messages = ref<ChatMessage[]>([])
const input = ref('')
const loading = ref(true)
const error = ref('')
const streaming = ref(false)
const scrollTopValue = ref(0)
const winHeight = ref(uni.getSystemInfoSync().windowHeight)

let controller: AbortController | null = null
let assistantMessageId = ''
let stopped = false
let lastScrollAt = 0

function scrollToBottom(force = false) {
  const now = Date.now()
  if (!force && now - lastScrollAt < 200) return
  lastScrollAt = now
  scrollTopValue.value += 100000
}

function safeParse(text: string): Record<string, any> | null {
  try {
    return JSON.parse(text)
  } catch {
    return null
  }
}

async function load() {
  if (!conversationId.value) {
    error.value = '缺少会话标识'
    loading.value = false
    return
  }
  loading.value = true
  error.value = ''
  try {
    const [conversation, page] = await Promise.all([
      getConversation(conversationId.value),
      listMessages(conversationId.value, { limit: 50 }),
    ])
    title.value = conversation.title || '对话'
    uni.setNavigationBarTitle({ title: title.value })
    messages.value = (page.items || [])
      .map((item) => ({
        id: item.id,
        role: item.role,
        content: item.content || '',
        status: item.status,
        createdAt: item.createdAt || 0,
      }))
      .sort((a, b) => a.createdAt - b.createdAt)
  } catch (err) {
    error.value = errorText(err)
  } finally {
    loading.value = false
    nextTick(() => scrollToBottom(true))
  }
}

async function send() {
  const text = input.value.trim()
  if (!text || streaming.value) return
  if (!accessToken()) {
    const ready = await ensureSession(true)
    if (!ready) {
      navigate(routes.sso.login)
      return
    }
  }

  input.value = ''
  messages.value.push({
    id: `local-${Date.now()}`,
    role: 'user',
    content: text,
    status: 'sent',
    createdAt: Date.now(),
  })
  const assistant: ChatMessage = {
    id: `pending-${Date.now()}`,
    role: 'assistant',
    content: '',
    status: 'streaming',
    streaming: true,
    createdAt: Date.now(),
  }
  messages.value.push(assistant)

  streaming.value = true
  stopped = false
  assistantMessageId = ''
  scrollToBottom(true)

  controller = typeof AbortController !== 'undefined' ? new AbortController() : null

  try {
    await streamChat({
      url: streamUrl(conversationId.value),
      token: accessToken(),
      body: { content: text },
      requestId: requestId(),
      signal: controller?.signal,
      onFrame: (frame) => {
        const data = safeParse(frame.data)
        if (frame.event === 'start' && data?.messageId) {
          assistantMessageId = String(data.messageId)
          assistant.id = assistantMessageId
        } else if (frame.event === 'token') {
          if (!data?.reasoning && typeof data?.delta === 'string') {
            assistant.content += data.delta
          }
        } else if (frame.event === 'error') {
          assistant.status = 'error'
          assistant.error = data?.message || '生成失败'
        } else if (frame.event === 'done') {
          assistant.status = 'done'
        }
        scrollToBottom()
      },
    })
    if (assistant.status === 'streaming') assistant.status = 'done'
  } catch (err) {
    if (stopped) {
      assistant.status = 'stopped'
      if (!assistant.content) assistant.content = '（已停止生成）'
    } else {
      assistant.status = 'error'
      assistant.error = errorText(err)
      if (!assistant.content) assistant.content = '回复失败，请重试'
    }
  } finally {
    assistant.streaming = false
    streaming.value = false
    controller = null
    scrollToBottom(true)
  }
}

async function stop() {
  if (!streaming.value) return
  stopped = true
  controller?.abort()
  if (assistantMessageId) {
    stopMessage(assistantMessageId).catch(() => {
      /* 停止失败不打断界面 */
    })
  }
}

onLoad(async (query) => {
  conversationId.value = (query?.id as string) || ''
  const ready = await ensureSession()
  if (!ready) {
    loading.value = false
    uni.showToast({ title: '请先登录统一身份', icon: 'none' })
    navigate(routes.sso.login)
    return
  }
  load()
})

onUnload(() => {
  controller?.abort()
})
</script>

<template>
  <view class="chat" :style="{ height: `${winHeight}px` }">
    <view class="chat__head">
      <text class="chat__title ah-ellipsis">{{ title }}</text>
      <text class="chat__hint">{{ streaming ? '正在生成…' : 'Agent' }}</text>
    </view>

    <AppLoading v-if="loading" text="加载会话…" />
    <AppError v-else-if="error" :message="error" @retry="load" />

    <scroll-view v-else class="chat__scroll" scroll-y :scroll-top="scrollTopValue" :scroll-with-animation="false">
      <view class="chat__list">
        <view v-if="!messages.length" class="chat__empty">
          <text>开始你的第一条消息吧</text>
        </view>

        <view v-for="message in messages" :key="message.id" class="msg" :class="`msg--${message.role}`">
          <view class="msg__bubble" :class="{ 'msg__bubble--error': message.status === 'error' }">
            <text class="msg__content">{{ message.content || (message.streaming ? '思考中…' : '') }}</text>
            <text v-if="message.error" class="msg__error">{{ message.error }}</text>
          </view>
          <text v-if="message.role === 'assistant' && message.status === 'stopped'" class="msg__meta">已停止</text>
        </view>
      </view>
    </scroll-view>

    <view class="chat__composer">
      <textarea
        v-model="input"
        class="chat__input"
        auto-height
        :maxlength="-1"
        placeholder="输入消息，Enter 换行请用发送按钮"
        placeholder-class="chat__placeholder"
        :show-confirm-bar="false"
        :adjust-position="true"
      />
      <view v-if="streaming" class="chat__stop" @tap="stop">
        <text>停止</text>
      </view>
      <view v-else class="chat__send" :class="{ 'chat__send--disabled': !input.trim() }" @tap="send">
        <text>发送</text>
      </view>
    </view>
  </view>
</template>

<style scoped lang="scss">
.chat {
  display: flex;
  flex-direction: column;
  background: var(--ah-bg);
  overflow: hidden;
}

.chat__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 16px;
  background: var(--ah-card);
  border-bottom: 1px solid var(--ah-line);
}

.chat__title {
  flex: 1;
  min-width: 0;
  font-size: 15px;
  font-weight: 600;
}

.chat__hint {
  flex: 0 0 auto;
  font-size: 12px;
  color: var(--ah-ink-3);
}

.chat__scroll {
  flex: 1;
  min-height: 0;
}

.chat__list {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 14px 14px 8px;
}

.chat__empty {
  padding: 48px 12px;
  text-align: center;
  color: var(--ah-ink-3);
  font-size: 13px;
}

.msg {
  display: flex;
  flex-direction: column;
  gap: 4px;
  max-width: 100%;
}

.msg--user {
  align-items: flex-end;
}

.msg--assistant {
  align-items: flex-start;
}

.msg__bubble {
  max-width: 82%;
  padding: 10px 12px;
  border-radius: 14px;
  background: var(--ah-card);
  box-shadow: var(--ah-shadow);
}

.msg--user .msg__bubble {
  background: var(--ah-brand);
  color: #fff;
}

.msg__bubble--error {
  border: 1px solid rgba(229, 72, 77, 0.35);
}

.msg__content {
  font-size: 14px;
  line-height: 1.7;
  white-space: pre-wrap;
  word-break: break-word;
}

.msg__error {
  display: block;
  margin-top: 6px;
  font-size: 12px;
  color: var(--ah-danger);
}

.msg__meta {
  font-size: 11px;
  color: var(--ah-ink-3);
}

.chat__composer {
  display: flex;
  align-items: flex-end;
  gap: 8px;
  padding: 10px 12px calc(10px + var(--ah-safe-bottom));
  background: var(--ah-card);
  border-top: 1px solid var(--ah-line);
}

.chat__input {
  flex: 1;
  min-height: 40px;
  max-height: 120px;
  padding: 9px 12px;
  border-radius: 12px;
  background: var(--ah-bg);
  font-size: 16px;
  line-height: 1.5;
}

.chat__placeholder {
  color: #b3bac7;
  font-size: 13px;
}

.chat__send,
.chat__stop {
  display: flex;
  align-items: center;
  justify-content: center;
  min-width: 64px;
  height: 40px;
  border-radius: 12px;
  background: var(--ah-brand);
  color: #fff;
  font-size: 14px;
}

.chat__stop {
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
  color: var(--ah-danger);
}

.chat__send--disabled {
  opacity: 0.5;
}
</style>
