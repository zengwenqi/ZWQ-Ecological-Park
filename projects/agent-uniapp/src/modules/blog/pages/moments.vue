<script setup lang="ts">
import { reactive, ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import AppLoading from '@/core/ui/AppLoading.vue'
import AppEmpty from '@/core/ui/AppEmpty.vue'
import AppError from '@/core/ui/AppError.vue'
import AppButton from '@/core/ui/AppButton.vue'
import { errorText } from '@/core/http/client'
import { formatRelative } from '@/core/format'
import { createStorage } from '@/core/storage'
import {
  createComment,
  createMoment,
  deleteComment,
  deleteMoment,
  likeStats,
  listComments,
  listMoments,
  toggleLike,
  uploadImage,
  type Comment,
  type LikeState,
  type Moment,
} from '../api'

const moments = ref<Moment[]>([])
const loading = ref(true)
const error = ref('')
const page = ref(1)
const total = ref(0)
const loadingMore = ref(false)

const likes = reactive<Record<string, LikeState>>({})
const likeBusy = reactive<Record<string, boolean>>({})
const comments = reactive<Record<string, Comment[]>>({})
const commentTotals = reactive<Record<string, number>>({})
const commentOpen = reactive<Record<string, boolean>>({})
const commentLoading = reactive<Record<string, boolean>>({})
const commentText = reactive<Record<string, string>>({})
const commentSending = reactive<Record<string, boolean>>({})

const composerOpen = ref(false)
const draft = ref('')
const mood = ref('')
const draftImages = ref<string[]>([])
const uploading = ref(false)
const publishing = ref(false)
const moods = ['开心', '平静', '期待', 'emo']

const profile = createStorage('blog-comment')
const nickname = ref(profile.get<string>('nickname') || '')

async function load(target = 1) {
  if (target === 1) {
    loading.value = true
    error.value = ''
  } else {
    loadingMore.value = true
  }
  try {
    const result = await listMoments(target, 20)
    total.value = result.total || 0
    moments.value = target === 1 ? result.items || [] : [...moments.value, ...(result.items || [])]
    page.value = target
    syncLikes()
  } catch (err) {
    if (target === 1) error.value = errorText(err)
  } finally {
    loading.value = false
    loadingMore.value = false
  }
}

async function syncLikes() {
  await Promise.all(
    moments.value.map(async (item) => {
      if (likes[item.id]) return
      try {
        likes[item.id] = await likeStats('moment', item.id)
      } catch {
        likes[item.id] = { count: item.likeCount, liked: false }
      }
    }),
  )
}

async function toggleMomentLike(item: Moment) {
  if (likeBusy[item.id]) return
  likeBusy[item.id] = true
  try {
    const state = likes[item.id] || { count: item.likeCount, liked: false }
    const result = await toggleLike(state.liked, 'moment', item.id)
    likes[item.id] = result
    item.likeCount = result.count
  } catch (err) {
    uni.showToast({ title: errorText(err), icon: 'none' })
  } finally {
    likeBusy[item.id] = false
  }
}

async function toggleComments(item: Moment) {
  commentOpen[item.id] = !commentOpen[item.id]
  if (!commentOpen[item.id] || comments[item.id]) return
  commentLoading[item.id] = true
  try {
    const result = await listComments('moment', item.id, 1, 50)
    comments[item.id] = result.items || []
    commentTotals[item.id] = result.total || 0
  } catch (err) {
    uni.showToast({ title: errorText(err), icon: 'none' })
  } finally {
    commentLoading[item.id] = false
  }
}

async function sendComment(item: Moment) {
  const text = (commentText[item.id] || '').trim()
  if (!text || commentSending[item.id]) return
  commentSending[item.id] = true
  try {
    await createComment({
      targetType: 'moment',
      targetId: item.id,
      nickname: nickname.value.trim() || undefined,
      content: text,
    })
    profile.set('nickname', nickname.value.trim())
    commentText[item.id] = ''
    const result = await listComments('moment', item.id, 1, 50)
    comments[item.id] = result.items || []
    commentTotals[item.id] = result.total || 0
    item.commentCount = result.total || 0
  } catch (err) {
    uni.showToast({ title: errorText(err), icon: 'none' })
  } finally {
    commentSending[item.id] = false
  }
}

function removeCommit(item: Moment, comment: Comment) {
  uni.showModal({
    title: '删除评论',
    content: '确定删除这条评论吗？',
    success: async (res) => {
      if (!res.confirm) return
      try {
        await deleteComment(comment.id)
        const result = await listComments('moment', item.id, 1, 50)
        comments[item.id] = result.items || []
        commentTotals[item.id] = result.total || 0
        item.commentCount = result.total || 0
      } catch (err) {
        uni.showToast({ title: errorText(err), icon: 'none' })
      }
    },
  })
}

function removeMoment(item: Moment) {
  uni.showModal({
    title: '删除动态',
    content: '删除后不可恢复，确定删除吗？',
    success: async (res) => {
      if (!res.confirm) return
      try {
        await deleteMoment(item.id)
        moments.value = moments.value.filter((row) => row.id !== item.id)
      } catch (err) {
        uni.showToast({ title: errorText(err), icon: 'none' })
      }
    },
  })
}

function openComposer() {
  composerOpen.value = true
  draft.value = ''
  mood.value = ''
  draftImages.value = []
}

function closeComposer() {
  composerOpen.value = false
}

async function pickImages() {
  const remain = 9 - draftImages.value.length
  if (remain <= 0) return
  uni.chooseImage({
    count: remain,
    sizeType: ['compressed'],
    success: async (res) => {
      const paths = (res.tempFilePaths || []) as string[]
      if (!paths.length) return
      uploading.value = true
      try {
        for (const path of paths) {
          const uploaded = await uploadImage(path)
          draftImages.value = [...draftImages.value, uploaded.url]
        }
      } catch (err) {
        uni.showToast({ title: errorText(err), icon: 'none' })
      } finally {
        uploading.value = false
      }
    },
  })
}

function removeDraftImage(index: number) {
  draftImages.value = draftImages.value.filter((_, i) => i !== index)
}

async function publish() {
  const text = draft.value.trim()
  if (!text && !draftImages.value.length) {
    uni.showToast({ title: '写点内容或选张图片吧', icon: 'none' })
    return
  }
  if (publishing.value) return
  publishing.value = true
  try {
    await createMoment({
      content: text,
      images: draftImages.value,
      mood: mood.value || undefined,
    })
    composerOpen.value = false
    uni.showToast({ title: '动态已发布', icon: 'none' })
    await load(1)
  } catch (err) {
    uni.showToast({ title: errorText(err), icon: 'none' })
  } finally {
    publishing.value = false
  }
}

onShow(() => {
  load(1)
})

function loadMore() {
  load(page.value + 1)
}
</script>

<template>
  <view class="ah-page">
    <view class="ah-between moments__head">
      <view class="moments__title">
        <text class="ah-title">动态</text>
        <text class="ah-subtitle">随手记录此刻</text>
      </view>
      <AppButton label="发动态" size="small" @tap="openComposer" />
    </view>

    <view v-if="composerOpen" class="composer">
      <textarea
        v-model="draft"
        class="composer__text"
        maxlength="500"
        placeholder="此刻的想法…"
        placeholder-class="composer__placeholder"
        :show-confirm-bar="false"
      />
      <view class="composer__moods">
        <text
          v-for="item in moods"
          :key="item"
          class="chip"
          :class="{ 'chip--on': mood === item }"
          @tap="mood = mood === item ? '' : item"
        >
          {{ item }}
        </text>
      </view>
      <view v-if="draftImages.length" class="composer__images">
        <view v-for="(image, index) in draftImages" :key="image" class="composer__image-wrap">
          <image class="composer__image" :src="image" mode="aspectFill" />
          <text class="composer__remove" @tap="removeDraftImage(index)">×</text>
        </view>
      </view>
      <view class="composer__foot">
        <text class="composer__pick" @tap="pickImages">{{ uploading ? '上传中…' : '添加图片' }}</text>
        <view class="composer__actions">
          <AppButton label="取消" type="ghost" size="small" @tap="closeComposer" />
          <AppButton label="发布" size="small" :loading="publishing || uploading" @tap="publish" />
        </view>
      </view>
    </view>

    <AppLoading v-if="loading" />
    <AppError v-else-if="error" :message="error" @retry="load(1)" />
    <AppEmpty v-else-if="!moments.length" text="还没有动态，发布第一条吧" />

    <view v-else class="list">
      <view v-for="item in moments" :key="item.id" class="moment">
        <text class="moment__content">{{ item.content }}</text>
        <view v-if="item.images && item.images.length" class="moment__images">
          <image
            v-for="(image, index) in item.images"
            :key="index"
            class="moment__image"
            :src="image"
            mode="aspectFill"
          />
        </view>
        <view class="moment__meta">
          <text>{{ formatRelative(item.createdAt) }}</text>
          <text v-if="item.mood">· {{ item.mood }}</text>
          <text v-if="item.mine" class="moment__delete" @tap="removeMoment(item)">删除</text>
        </view>
        <view class="moment__actions">
          <text class="moment__action" :class="{ 'moment__action--on': likes[item.id]?.liked }" @tap="toggleMomentLike(item)">
            {{ likes[item.id]?.liked ? '♥' : '♡' }} {{ likes[item.id]?.count ?? item.likeCount }}
          </text>
          <text class="moment__action" @tap="toggleComments(item)">✎ {{ commentTotals[item.id] ?? item.commentCount }}</text>
        </view>

        <view v-if="commentOpen[item.id]" class="inline-comments">
          <AppLoading v-if="commentLoading[item.id]" text="评论加载中…" />
          <template v-else>
            <view v-for="comment in comments[item.id] || []" :key="comment.id" class="inline-comment">
              <view class="inline-comment__head">
                <text class="inline-comment__name">{{ comment.nickname }}</text>
                <text class="inline-comment__time">{{ formatRelative(comment.createdAt) }}</text>
                <text v-if="comment.owner" class="inline-comment__delete" @tap="removeCommit(item, comment)">删除</text>
              </view>
              <text class="inline-comment__content">{{ comment.content }}</text>
              <view v-for="reply in comment.replies || []" :key="reply.id" class="inline-reply">
                <text class="inline-reply__name">{{ reply.nickname }}</text>
                <text class="inline-reply__content">{{ reply.content }}</text>
              </view>
            </view>
            <view v-if="!(comments[item.id] || []).length" class="inline-comments__empty">
              <text>还没有评论</text>
            </view>
            <view class="inline-editor">
              <input
                v-model="commentText[item.id]"
                class="inline-editor__input"
                type="text"
                maxlength="1000"
                placeholder="说点什么…"
                placeholder-class="inline-editor__placeholder"
                confirm-type="send"
                @confirm="sendComment(item)"
              />
              <AppButton label="发送" size="small" :loading="commentSending[item.id]" @tap="sendComment(item)" />
            </view>
          </template>
        </view>
      </view>

      <AppButton
        v-if="moments.length < total"
        label="加载更多"
        type="ghost"
        block
        :loading="loadingMore"
        @tap="loadMore"
      />
    </view>
  </view>
</template>

<style scoped lang="scss">
.moments__head {
  align-items: flex-end;
  margin-bottom: 14px;
}

.moments__title {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.composer {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 14px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
  margin-bottom: 14px;
}

.composer__text {
  width: 100%;
  height: 96px;
  font-size: 14px;
  line-height: 1.6;
}

.composer__placeholder {
  color: var(--ah-ink-3);
}

.composer__moods {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.chip {
  padding: 4px 12px;
  border-radius: 999px;
  background: var(--ah-fill);
  color: var(--ah-ink-2);
  font-size: 12px;
}

.chip--on {
  background: var(--ah-brand-soft);
  color: var(--ah-brand);
}

.composer__images {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 6px;
}

.composer__image-wrap {
  position: relative;
}

.composer__image {
  width: 100%;
  height: 90px;
  border-radius: 8px;
}

.composer__remove {
  position: absolute;
  top: 4px;
  right: 6px;
  width: 20px;
  height: 20px;
  border-radius: 50%;
  background: rgba(0, 0, 0, 0.55);
  color: #fff;
  font-size: 13px;
  line-height: 20px;
  text-align: center;
}

.composer__foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.composer__pick {
  font-size: 13px;
  color: var(--ah-brand);
}

.composer__actions {
  display: flex;
  gap: 8px;
}

.list {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.moment {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 14px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  box-shadow: var(--ah-shadow);
}

.moment__content {
  font-size: 14px;
  line-height: 1.7;
  white-space: pre-wrap;
  word-break: break-word;
}

.moment__images {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 6px;
}

.moment__image {
  width: 100%;
  height: 100px;
  border-radius: 8px;
}

.moment__meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--ah-ink-3);
}

.moment__delete {
  color: var(--ah-danger);
}

.moment__actions {
  display: flex;
  gap: 16px;
  font-size: 13px;
  color: var(--ah-ink-3);
}

.moment__action--on {
  color: var(--ah-brand);
}

.inline-comments {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding-top: 10px;
  border-top: 1px solid var(--ah-line);
}

.inline-comment {
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.inline-comment__head {
  display: flex;
  align-items: center;
  gap: 8px;
}

.inline-comment__name {
  font-size: 12px;
  font-weight: 600;
}

.inline-comment__time {
  font-size: 11px;
  color: var(--ah-ink-3);
}

.inline-comment__delete {
  font-size: 11px;
  color: var(--ah-danger);
}

.inline-comment__content {
  font-size: 13px;
  line-height: 1.6;
  word-break: break-word;
}

.inline-reply {
  display: flex;
  gap: 4px;
  padding: 6px 8px;
  border-radius: 6px;
  background: var(--ah-fill);
  font-size: 12px;
}

.inline-reply__name {
  color: var(--ah-brand);
}

.inline-reply__content {
  flex: 1;
  color: var(--ah-ink-2);
  word-break: break-word;
}

.inline-comments__empty {
  font-size: 12px;
  color: var(--ah-ink-3);
  text-align: center;
  padding: 6px 0;
}

.inline-editor {
  display: flex;
  align-items: center;
  gap: 8px;
}

.inline-editor__input {
  flex: 1;
  height: 36px;
  padding: 0 10px;
  border-radius: 8px;
  background: var(--ah-fill);
  font-size: 13px;
}

.inline-editor__placeholder {
  color: var(--ah-ink-3);
}
</style>
