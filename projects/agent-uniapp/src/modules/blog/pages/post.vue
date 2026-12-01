<script setup lang="ts">
import MiniPlayer from '../MiniPlayer.vue'
import { syncScroll } from '../player'
import { computed, nextTick, ref } from 'vue'
import { onLoad, onPageScroll } from '@dcloudio/uni-app'
import { marked } from 'marked'
import AppLoading from '@/core/ui/AppLoading.vue'
import AppError from '@/core/ui/AppError.vue'
import AppButton from '@/core/ui/AppButton.vue'
import { errorText } from '@/core/http/client'
import { formatDate, formatCount, formatRelative } from '@/core/format'
import { createStorage } from '@/core/storage'
import { navigate, routes } from '@/core/routes'
import {
  createComment,
  deleteComment,
  getArticle,
  likeStats,
  listComments,
  toggleLike,
  typeLabel,
  type ArticleDetail,
  type Comment,
  type LikeState,
} from '../api'

interface TocItem {
  id: string
  text: string
  level: number
}

const detail = ref<ArticleDetail | null>(null)
const html = ref('')
const toc = ref<TocItem[]>([])
const tocOpen = ref(false)
const loading = ref(true)
const error = ref('')
const slug = ref('')

const like = ref<LikeState>({ count: 0, liked: false })
const likeBusy = ref(false)

const comments = ref<Comment[]>([])
const commentTotal = ref(0)
const commentPage = ref(1)
const commentsLoading = ref(false)
const commentsLoaded = ref(false)
const replyTo = ref<Comment | null>(null)
const nickname = ref('')
const website = ref('')
const content = ref('')
const submitting = ref(false)
const progress = ref(0)
const pageHeight = ref(0)

const EMOJIS = ['😀', '😂', '🥰', '😭', '🤔', '👍', '🎉', '🔥', '🌙', '✨']

const profile = createStorage('blog-comment')
nickname.value = profile.get<string>('nickname') || ''
website.value = profile.get<string>('website') || ''

onPageScroll((event) => {
  const viewport = uni.getSystemInfoSync().windowHeight
  const scrollable = pageHeight.value - viewport
  progress.value = scrollable > 0 ? Math.min(100, Math.max(0, (event.scrollTop / scrollable) * 100)) : 0
  syncScroll(event.scrollTop)
})

function measurePage() {
  const query = uni.createSelectorQuery()
  query.select('.post-page').boundingClientRect()
  query.exec((res) => {
    const rect = res?.[0] as { height: number } | null
    if (rect) pageHeight.value = rect.height
  })
}

function appendEmoji(emoji: string) {
  content.value += emoji
}

const article = computed(() => detail.value?.article || null)

function renderMarkdown(markdown: string) {
  const raw = marked.parse(markdown || '', { async: false }) as string
  let seq = 0
  const items: TocItem[] = []
  const withIds = raw.replace(/<h([23])>([\s\S]*?)<\/h\1>/g, (whole, level, inner) => {
    seq += 1
    const text = inner.replace(/<[^>]+>/g, '').trim()
    if (!text) return whole
    const id = `heading-${seq}`
    items.push({ id, text, level: Number(level) })
    return `<h${level} id="${id}">${inner}</h${level}>`
  })
  toc.value = items
  return withIds.replace(/<img /g, '<img style="max-width:100%;height:auto;border-radius:8px;" ')
}

async function load() {
  if (!slug.value) return
  loading.value = true
  error.value = ''
  try {
    const result = await getArticle(slug.value)
    detail.value = result
    html.value = renderMarkdown(result.contentMd || '')
    loadLike(result.article.id)
    loadComments(1)
    nextTick(() => setTimeout(measurePage, 300))
  } catch (err) {
    error.value = errorText(err)
  } finally {
    loading.value = false
  }
}

async function loadLike(articleId: string) {
  try {
    like.value = await likeStats('article', articleId)
  } catch {
    like.value = { count: article.value?.likeCount || 0, liked: false }
  }
}

async function toggleArticleLike() {
  if (!article.value || likeBusy.value) return
  likeBusy.value = true
  try {
    like.value = await toggleLike(like.value.liked, 'article', article.value.id)
  } catch (err) {
    uni.showToast({ title: errorText(err), icon: 'none' })
  } finally {
    likeBusy.value = false
  }
}

async function loadComments(page = 1) {
  if (!article.value) return
  if (page > 1 && comments.value.length >= commentTotal.value) return
  commentsLoading.value = true
  try {
    const result = await listComments('article', article.value.id, page, 20)
    commentTotal.value = result.total || 0
    comments.value = page === 1 ? result.items || [] : [...comments.value, ...(result.items || [])]
    commentPage.value = page
    commentsLoaded.value = true
  } catch (err) {
    if (page === 1) commentsLoaded.value = true
    uni.showToast({ title: errorText(err), icon: 'none' })
  } finally {
    commentsLoading.value = false
  }
}

function startReply(comment: Comment) {
  replyTo.value = comment
  content.value = ''
  focusEditor()
}

function focusEditor() {
  uni.pageScrollTo({ scrollTop: 100000, duration: 200 })
}

function cancelReply() {
  replyTo.value = null
}

async function submitComment() {
  if (!article.value || submitting.value) return
  const text = content.value.trim()
  if (!text) {
    uni.showToast({ title: '写点内容再发吧', icon: 'none' })
    return
  }
  submitting.value = true
  try {
    await createComment({
      targetType: 'article',
      targetId: article.value.id,
      parentId: replyTo.value?.id,
      nickname: nickname.value.trim() || undefined,
      website: website.value.trim() || undefined,
      content: text,
    })
    profile.set('nickname', nickname.value.trim())
    profile.set('website', website.value.trim())
    content.value = ''
    replyTo.value = null
    uni.showToast({ title: '评论已发布', icon: 'none' })
    await loadComments(1)
  } catch (err) {
    uni.showToast({ title: errorText(err), icon: 'none' })
  } finally {
    submitting.value = false
  }
}

function removeComment(comment: Comment) {
  uni.showModal({
    title: '删除评论',
    content: '删除后不可恢复，确定删除这条评论吗？',
    success: async (res) => {
      if (!res.confirm) return
      try {
        await deleteComment(comment.id)
        await loadComments(1)
      } catch (err) {
        uni.showToast({ title: errorText(err), icon: 'none' })
      }
    },
  })
}

function openAuthor() {
  const id = article.value?.authorUserId
  if (!id) return
  navigate(`${routes.blog.author}?id=${id}`)
}

function openSite(url: string) {
  if (!url) return
  const target = /^https?:\/\//i.test(url) ? url : `https://${url}`
  navigate(`${routes.common.webview}?url=${encodeURIComponent(target)}`)
}

function scrollToHeading(item: TocItem) {
  tocOpen.value = false
  const query = uni.createSelectorQuery()
  query.select(`#${item.id}`).boundingClientRect()
  query.selectViewport().scrollOffset()
  query.exec((res) => {
    const rect = res?.[0] as { top: number } | null
    const offset = res?.[1] as { scrollTop: number } | null
    if (!rect) return
    uni.pageScrollTo({ scrollTop: rect.top + (offset?.scrollTop || 0) - 16, duration: 200 })
  })
}

onLoad((query) => {
  slug.value = (query?.slug as string) || ''
  if (!slug.value) {
    error.value = '缺少文章标识'
    loading.value = false
    return
  }
  load()
})
</script>

<template>
  <view class="ah-page post-page">
    <view v-if="!loading && detail" class="progress">
      <view class="progress__bar" :style="{ width: progress + '%' }" />
    </view>
    <AppLoading v-if="loading" text="文章加载中…" />
    <AppError v-else-if="error" :message="error" @retry="load" />

    <template v-else-if="detail">
      <view class="head">
        <text class="head__title">{{ detail.article.title }}</text>
        <view class="head__meta">
          <text>{{ typeLabel(detail.article.type) }}</text>
          <text>· {{ formatDate(detail.article.publishedAt || detail.article.createdAt) }}</text>
          <text v-if="detail.article.authorName" class="head__author" @tap="openAuthor">
            · {{ detail.article.authorName }}
          </text>
          <text v-if="detail.article.viewCount">· {{ formatCount(detail.article.viewCount) }} 阅读</text>
        </view>
        <view v-if="detail.article.tags && detail.article.tags.length" class="head__tags">
          <text v-for="tag in detail.article.tags" :key="tag" class="head__tag">#{{ tag }}</text>
        </view>
      </view>

      <view class="actions">
        <view class="action" :class="{ 'action--on': like.liked }" @tap="toggleArticleLike">
          <text class="action__icon">{{ like.liked ? '♥' : '♡' }}</text>
          <text>{{ like.count || '点赞' }}</text>
        </view>
        <view class="action" @tap="focusEditor">
          <text class="action__icon">✎</text>
          <text>{{ commentTotal || '评论' }}</text>
        </view>
        <view v-if="toc.length" class="action" @tap="tocOpen = !tocOpen">
          <text class="action__icon">☰</text>
          <text>目录</text>
        </view>
      </view>

      <view v-if="tocOpen && toc.length" class="toc">
        <view v-for="item in toc" :key="item.id" class="toc__item" :class="{ 'toc__item--sub': item.level === 3 }" @tap="scrollToHeading(item)">
          <text>{{ item.text }}</text>
        </view>
      </view>

      <view class="content">
        <rich-text class="content__rich" :nodes="html" />
      </view>

      <view class="comments">
        <view class="ah-between">
          <text class="ah-section-title">评论 {{ commentTotal ? `(${commentTotal})` : '' }}</text>
        </view>

        <view v-if="replyTo" class="reply-tip">
          <text>回复 {{ replyTo.nickname }}</text>
          <text class="reply-tip__cancel" @tap="cancelReply">取消</text>
        </view>

        <view class="editor">
          <input
            v-model="nickname"
            class="editor__nickname"
            type="text"
            maxlength="20"
            placeholder="昵称（选填）"
            placeholder-class="editor__placeholder"
          />
          <input
            v-model="website"
            class="editor__nickname"
            type="text"
            maxlength="120"
            placeholder="站点网址（选填）"
            placeholder-class="editor__placeholder"
          />
          <textarea
            v-model="content"
            class="editor__content"
            maxlength="1000"
            :placeholder="replyTo ? `回复 @${replyTo.nickname}` : '留下你的想法…'"
            placeholder-class="editor__placeholder"
            :show-confirm-bar="false"
          />
          <view class="editor__emojis">
            <text v-for="emoji in EMOJIS" :key="emoji" class="editor__emoji" @tap="appendEmoji(emoji)">{{ emoji }}</text>
          </view>
          <view class="editor__foot">
            <AppButton label="发布评论" size="small" :loading="submitting" @tap="submitComment" />
          </view>
        </view>

        <AppLoading v-if="commentsLoading && !comments.length" text="评论加载中…" />
        <view v-else-if="!comments.length" class="comments__empty">
          <text>还没有评论，来抢沙发吧</text>
        </view>

        <view v-else class="comment-list">
          <view v-for="item in comments" :key="item.id" class="comment">
            <view class="comment__head">
              <text class="comment__name">{{ item.nickname }}</text>
              <text v-if="item.website" class="comment__site" @tap="openSite(item.website)">🔗 站点</text>
              <text class="comment__time">{{ formatRelative(item.createdAt) }}</text>
            </view>
            <text class="comment__content">{{ item.content }}</text>
            <view class="comment__foot">
              <text class="comment__btn" @tap="startReply(item)">回复</text>
              <text v-if="item.owner" class="comment__btn comment__btn--danger" @tap="removeComment(item)">删除</text>
            </view>

            <view v-if="item.replies && item.replies.length" class="replies">
              <view v-for="reply in item.replies" :key="reply.id" class="reply">
                <view class="reply__head">
                  <text class="comment__name">{{ reply.nickname }}</text>
                  <text v-if="reply.replyTo" class="reply__to">回复 @{{ reply.replyTo }}</text>
                  <text class="comment__time">{{ formatRelative(reply.createdAt) }}</text>
                </view>
                <text class="comment__content">{{ reply.content }}</text>
                <view class="comment__foot">
                  <text class="comment__btn" @tap="startReply(reply)">回复</text>
                  <text v-if="reply.owner" class="comment__btn comment__btn--danger" @tap="removeComment(reply)">删除</text>
                </view>
              </view>
            </view>
          </view>

          <AppButton
            v-if="comments.length < commentTotal"
            label="加载更多评论"
            type="ghost"
            block
            :loading="commentsLoading"
            @tap="loadComments(commentPage + 1)"
          />
        </view>
      </view>
    </template>
    <MiniPlayer />
  </view>
</template>

<style scoped lang="scss">
.post-page {
  padding-bottom: calc(32px + var(--ah-safe-bottom));
}

.progress {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  height: 2px;
  z-index: 20;
  background: transparent;
}

.progress__bar {
  height: 100%;
  background: var(--ah-brand);
  transition: width 120ms linear;
}

.head {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding-bottom: 14px;
  border-bottom: 1px solid var(--ah-line);
  margin-bottom: 12px;
}

.head__title {
  font-size: 21px;
  font-weight: 600;
  line-height: 1.45;
}

.head__meta {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  font-size: 12px;
  color: var(--ah-ink-3);
}

.head__author {
  color: var(--ah-brand);
}

.head__tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.head__tag {
  font-size: 12px;
  color: var(--ah-brand);
}

.actions {
  display: flex;
  gap: 10px;
  margin-bottom: 12px;
}

.action {
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 8px 12px;
  border-radius: 999px;
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
  font-size: 13px;
  color: var(--ah-ink-2);
}

.action--on {
  border-color: var(--ah-brand);
  color: var(--ah-brand);
  background: var(--ah-brand-soft);
}

.action__icon {
  font-size: 15px;
}

.toc {
  margin-bottom: 14px;
  padding: 10px 14px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.toc__item {
  font-size: 13px;
  color: var(--ah-ink-2);
}

.toc__item--sub {
  padding-left: 14px;
  font-size: 12px;
  color: var(--ah-ink-3);
}

.content {
  overflow-x: clip;
}

.content__rich {
  font-size: 15px;
  line-height: 1.75;
  color: var(--ah-ink);
  word-break: break-word;
}

.comments {
  margin-top: 24px;
  padding-top: 8px;
  border-top: 1px solid var(--ah-line);
}

.editor {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 12px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
  margin-bottom: 16px;
}

.editor__nickname {
  height: 36px;
  font-size: 13px;
  border-bottom: 1px solid var(--ah-line);
}

.editor__content {
  width: 100%;
  height: 88px;
  font-size: 14px;
  line-height: 1.6;
}

.editor__placeholder {
  color: var(--ah-ink-3);
}

.editor__foot {
  display: flex;
  justify-content: flex-end;
}

.editor__emojis {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.editor__emoji {
  padding: 2px 6px;
  border-radius: 6px;
  background: var(--ah-fill);
  font-size: 16px;
  line-height: 1.4;
}

.reply-tip {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 8px 12px;
  margin-bottom: 10px;
  border-radius: 8px;
  background: var(--ah-brand-soft);
  font-size: 12px;
  color: var(--ah-brand);
}

.reply-tip__cancel {
  color: var(--ah-ink-3);
}

.comments__empty {
  padding: 20px 0;
  text-align: center;
  font-size: 13px;
  color: var(--ah-ink-3);
}

.comment-list {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.comment {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 12px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
}

.comment__head {
  display: flex;
  align-items: center;
  gap: 8px;
}

.comment__name {
  font-size: 13px;
  font-weight: 600;
  color: var(--ah-ink);
}

.comment__time {
  font-size: 11px;
  color: var(--ah-ink-3);
}

.comment__site {
  font-size: 11px;
  color: var(--ah-brand);
}

.comment__content {
  font-size: 14px;
  line-height: 1.7;
  white-space: pre-wrap;
  word-break: break-word;
}

.comment__foot {
  display: flex;
  gap: 12px;
}

.comment__btn {
  font-size: 12px;
  color: var(--ah-ink-3);
}

.comment__btn--danger {
  color: var(--ah-danger);
}

.replies {
  display: flex;
  flex-direction: column;
  gap: 10px;
  margin-top: 4px;
  padding-left: 10px;
  border-left: 2px solid var(--ah-line);
}

.reply {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.reply__head {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.reply__to {
  font-size: 11px;
  color: var(--ah-brand);
}
</style>
