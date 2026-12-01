<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { getSharedConversation, type SharedConversation } from '@/api/modules/shares'
import MarkdownRenderer from '@/components/markdown/MarkdownRenderer.vue'
import { formatDateTime } from '@/utils/time'
import { apiErrorMessage } from '@/utils/errorToast'

const route = useRoute()
const loading = ref(false)
const errorMessage = ref('')
const share = ref<SharedConversation | null>(null)

async function load(): Promise<void> {
  const token = typeof route.params.token === 'string' ? route.params.token : ''
  if (!token) {
    errorMessage.value = '分享链接不完整'
    return
  }
  loading.value = true
  errorMessage.value = ''
  try {
    share.value = await getSharedConversation(token)
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '分享内容加载失败')
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  void load()
})
</script>

<template>
  <div class="share">
    <header class="share__head">
      <span class="share__brand">枢栈跃迁 · 会话分享</span>
      <span class="share__badge">只读</span>
    </header>

    <main class="share__main">
      <p v-if="loading" class="share__hint">加载中…</p>
      <div v-else-if="errorMessage" class="share__error">
        <h1>无法打开该分享</h1>
        <p>{{ errorMessage }}</p>
        <router-link class="share__link" to="/login">前往登录</router-link>
      </div>

      <template v-else-if="share">
        <section class="share__intro">
          <h1 class="share__title">{{ share.title || '未命名会话' }}</h1>
          <p class="share__meta">
            {{ share.messageCount }} 条消息
            <template v-if="share.createdAt"> · 创建于 {{ formatDateTime(share.createdAt) }}</template>
            · 浏览 {{ share.viewCount }} 次
          </p>
        </section>

        <article
          v-for="message in share.messages"
          :key="message.id"
          class="share__msg"
          :class="message.role === 'user' ? 'share__msg--user' : 'share__msg--assistant'"
        >
          <div class="share__msg-head">
            <span class="share__role">{{ message.role === 'user' ? '用户' : '助手' }}</span>
            <span v-if="message.createdAt" class="share__time">
              {{ formatDateTime(message.createdAt) }}
            </span>
          </div>
          <MarkdownRenderer
            v-if="message.role === 'assistant'"
            :content="message.content || '（空消息）'"
          />
          <p v-else class="share__text">{{ message.content }}</p>

          <ol v-if="message.citations.length" class="share__cites">
            <li v-for="citation in message.citations" :key="`${citation.index}-${citation.chunkId}`">
              [{{ citation.index }}] {{ citation.title }}
              <span v-if="citation.page"> · 第 {{ citation.page }} 页</span>
            </li>
          </ol>
        </article>
      </template>
    </main>

    <footer class="share__foot">由枢栈跃迁生成的只读分享页，内容可能随时间变化，请以原始会话为准。</footer>
  </div>
</template>

<style scoped>
.share {
  min-height: 100vh;
  background: var(--ah-color-bg, #f5f6f8);
  display: flex;
  flex-direction: column;
}

.share__head {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2, 8px);
  padding: 14px 20px;
  background: var(--ah-color-card, #fff);
  border-bottom: 1px solid var(--ah-color-border, #e5e7eb);
}

.share__brand {
  font-weight: 600;
  color: var(--ah-color-text, #1f2329);
}

.share__badge {
  font-size: 12px;
  padding: 1px 8px;
  border-radius: 999px;
  background: var(--ah-color-brand-soft, #eef2ff);
  color: var(--ah-color-brand, #3b5bdb);
}

.share__main {
  width: 100%;
  max-width: 860px;
  margin: 0 auto;
  padding: 24px 16px 48px;
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.share__hint {
  text-align: center;
  color: var(--ah-color-text-secondary, #6b7280);
}

.share__error {
  text-align: center;
  padding: 60px 16px;
  color: var(--ah-color-text-secondary, #6b7280);
}

.share__error h1 {
  margin: 0 0 8px;
  font-size: 20px;
  color: var(--ah-color-text, #1f2329);
}

.share__link {
  color: var(--ah-color-brand, #3b5bdb);
}

.share__intro {
  padding: 20px;
  background: var(--ah-color-card, #fff);
  border: 1px solid var(--ah-color-border, #e5e7eb);
  border-radius: 12px;
}

.share__title {
  margin: 0 0 6px;
  font-size: 20px;
  color: var(--ah-color-text, #1f2329);
}

.share__meta {
  margin: 0;
  font-size: 13px;
  color: var(--ah-color-text-secondary, #6b7280);
}

.share__msg {
  padding: 16px 18px;
  background: var(--ah-color-card, #fff);
  border: 1px solid var(--ah-color-border, #e5e7eb);
  border-radius: 12px;
}

.share__msg--user {
  background: var(--ah-color-brand-soft, #f0f4ff);
}

.share__msg-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}

.share__role {
  font-size: 12px;
  font-weight: 600;
  color: var(--ah-color-text-secondary, #6b7280);
}

.share__time {
  font-size: 12px;
  color: var(--ah-color-text-muted, #9ca3af);
}

.share__text {
  margin: 0;
  white-space: pre-wrap;
  line-height: 1.7;
  color: var(--ah-color-text, #1f2329);
}

.share__cites {
  margin: 12px 0 0;
  padding-left: 18px;
  font-size: 12px;
  color: var(--ah-color-text-secondary, #6b7280);
}

.share__foot {
  text-align: center;
  padding: 16px;
  font-size: 12px;
  color: var(--ah-color-text-muted, #9ca3af);
}
</style>
