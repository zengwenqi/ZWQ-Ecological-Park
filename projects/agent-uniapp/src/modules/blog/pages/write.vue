<script setup lang="ts">
import { computed, ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import { marked } from 'marked'
import AppButton from '@/core/ui/AppButton.vue'
import AppLoading from '@/core/ui/AppLoading.vue'
import { errorText } from '@/core/http/client'
import { redirect, routes } from '@/core/routes'
import { ARTICLE_TYPES, createArticle, myArticleDetail, updateArticle, uploadArticleMedia } from '../api'
import { ensureSession, hasSession, requireLogin } from '../store'

const ready = ref(false)
const loading = ref(false)
const saving = ref(false)
const error = ref('')

const articleId = ref('')
const title = ref('')
const slug = ref('')
const description = ref('')
const type = ref('article')
const tags = ref('')
const cover = ref('')
const contentMd = ref('')
const uploading = ref(false)
const preview = ref(false)
const previewHtml = ref('')

const TOOLBAR = [
  { label: 'H2', snippet: '\n## 小标题\n' },
  { label: 'H3', snippet: '\n### 小标题\n' },
  { label: 'B', snippet: '**加粗文字**' },
  { label: 'I', snippet: '*斜体文字*' },
  { label: '引用', snippet: '\n> 引用内容\n' },
  { label: '列表', snippet: '\n- 条目\n' },
  { label: '链接', snippet: '[链接文字](https://)' },
  { label: '代码', snippet: '\n```\ncode\n```\n' },
]

const wordCount = computed(() => contentMd.value.replace(/\s/g, '').length)

function insertSnippet(snippet: string) {
  contentMd.value += snippet
}

/** 正文插图：上传后自动插入 Markdown，没有封面时顺手拿第一张图当封面 */
function insertImage() {
  uni.chooseImage({
    count: 1,
    sizeType: ['compressed'],
    success: async (res) => {
      const path = (res.tempFilePaths || [])[0]
      if (!path) return
      if (!(await ensureSession())) {
        goLogin()
        return
      }
      uploading.value = true
      try {
        const uploaded = await uploadArticleMedia(path)
        contentMd.value += `\n![图片](${uploaded.url})\n`
        if (!cover.value) cover.value = uploaded.url
      } catch (err) {
        uni.showToast({ title: errorText(err), icon: 'none' })
      } finally {
        uploading.value = false
      }
    },
  })
}

async function init() {
  const ok = await ensureSession()
  if (!ok) {
    ready.value = true
    return
  }
  ready.value = true
  if (articleId.value) {
    loading.value = true
    try {
      const detail = await myArticleDetail(articleId.value)
      title.value = detail.article.title
      slug.value = detail.article.slug
      description.value = detail.article.description
      type.value = detail.article.type
      tags.value = (detail.article.tags || []).join(', ')
      cover.value = detail.article.cover || ''
      contentMd.value = detail.contentMd
    } catch (err) {
      error.value = errorText(err)
    } finally {
      loading.value = false
    }
  }
}

function goLogin() {
  requireLogin('请先登录后投稿')
}

function chooseCover() {
  uni.chooseImage({
    count: 1,
    sizeType: ['compressed'],
    success: async (res) => {
      const path = (res.tempFilePaths || [])[0]
      if (!path) return
      if (!(await ensureSession())) {
        goLogin()
        return
      }
      uploading.value = true
      try {
        const uploaded = await uploadArticleMedia(path)
        cover.value = uploaded.url
      } catch (err) {
        uni.showToast({ title: errorText(err), icon: 'none' })
      } finally {
        uploading.value = false
      }
    },
  })
}

function togglePreview() {
  if (!preview.value) {
    previewHtml.value = (marked.parse(contentMd.value || '', { async: false }) as string).replace(
      /<img /g,
      '<img style="max-width:100%;height:auto;border-radius:8px;" ',
    )
  }
  preview.value = !preview.value
}

function parseTags() {
  return tags.value
    .split(/[,，\s]+/)
    .map((item) => item.trim().replace(/^#/, ''))
    .filter(Boolean)
    .slice(0, 10)
}

async function submit() {
  if (!title.value.trim()) {
    uni.showToast({ title: '填写标题', icon: 'none' })
    return
  }
  if (!contentMd.value.trim()) {
    uni.showToast({ title: '写点正文', icon: 'none' })
    return
  }
  if (!(await ensureSession())) {
    goLogin()
    return
  }
  saving.value = true
  try {
    const payload = {
      title: title.value.trim(),
      slug: slug.value.trim() || undefined,
      description: description.value.trim() || undefined,
      type: type.value,
      tags: parseTags(),
      cover: cover.value || undefined,
      contentMd: contentMd.value,
    }
    const result = articleId.value
      ? await updateArticle(articleId.value, payload)
      : await createArticle(payload)
    uni.showToast({ title: articleId.value ? '已保存' : '已发布', icon: 'none' })
    setTimeout(() => {
      redirect(`${routes.blog.post}?slug=${encodeURIComponent(result.article.slug)}`)
    }, 400)
  } catch (err) {
    uni.showToast({ title: errorText(err), icon: 'none' })
  } finally {
    saving.value = false
  }
}

onLoad((query) => {
  articleId.value = (query?.id as string) || ''
})

onShow(() => {
  if (!hasSession()) {
    init()
    return
  }
  if (!ready.value) init()
})
</script>

<template>
  <view class="ah-page write">
    <AppLoading v-if="!ready || loading" text="准备中…" />

    <view v-else-if="!hasSession()" class="login-tip">
      <text class="login-tip__title">登录后即可投稿</text>
      <text class="login-tip__desc">统一身份登录，一次登录全站通用</text>
      <AppButton label="去登录" @tap="goLogin" />
    </view>

    <template v-else>
      <view class="field">
        <text class="field__label">标题</text>
        <input v-model="title" class="field__input" type="text" maxlength="120" placeholder="文章标题" placeholder-class="field__placeholder" />
      </view>

      <view class="field field--row">
        <text class="field__label">类型</text>
        <view class="chips">
          <text
            v-for="item in ARTICLE_TYPES"
            :key="item.key"
            class="chip"
            :class="{ 'chip--on': type === item.key }"
            @tap="type = item.key"
          >
            {{ item.label }}
          </text>
        </view>
      </view>

      <view class="field">
        <text class="field__label">简介</text>
        <input v-model="description" class="field__input" type="text" maxlength="200" placeholder="一句话介绍（选填）" placeholder-class="field__placeholder" />
      </view>

      <view class="field">
        <text class="field__label">标签</text>
        <input v-model="tags" class="field__input" type="text" maxlength="120" placeholder="用逗号分隔，如：Java, 生活" placeholder-class="field__placeholder" />
      </view>

      <view class="field">
        <text class="field__label">Slug</text>
        <input v-model="slug" class="field__input" type="text" maxlength="80" placeholder="留空自动生成（编辑时勿改）" placeholder-class="field__placeholder" />
      </view>

      <view class="field">
        <text class="field__label">封面</text>
        <view class="cover">
          <image v-if="cover" class="cover__image" :src="cover" mode="aspectFill" @tap="chooseCover" />
          <view v-else class="cover__empty" @tap="chooseCover">
            <text>{{ uploading ? '上传中…' : '选择封面' }}</text>
          </view>
          <text v-if="cover" class="cover__remove" @tap="cover = ''">移除</text>
        </view>
      </view>

      <view class="field">
        <view class="field__head">
          <text class="field__label">正文（Markdown）</text>
          <view class="field__head-actions">
            <text class="field__count">{{ wordCount }} 字</text>
            <text class="field__toggle" @tap="togglePreview">{{ preview ? '继续编辑' : '预览' }}</text>
          </view>
        </view>
        <view v-if="!preview" class="toolbar">
          <text v-for="item in TOOLBAR" :key="item.label" class="toolbar__btn" @tap="insertSnippet(item.snippet)">
            {{ item.label }}
          </text>
          <text class="toolbar__btn toolbar__btn--brand" @tap="insertImage">{{ uploading ? '上传中…' : '插图' }}</text>
        </view>
        <textarea
          v-if="!preview"
          v-model="contentMd"
          class="editor"
          maxlength="-1"
          placeholder="支持 Markdown 语法，标题、列表、代码块、图片等"
          placeholder-class="field__placeholder"
          :show-confirm-bar="false"
        />
        <view v-else class="preview">
          <rich-text v-if="previewHtml" class="preview__rich" :nodes="previewHtml" />
          <text v-else class="preview__empty">还没有内容</text>
        </view>
      </view>

      <view class="submit">
        <AppButton :label="articleId ? '保存修改' : '发布文章'" block :loading="saving" @tap="submit" />
      </view>
    </template>
  </view>
</template>

<style scoped lang="scss">
.write {
  padding-bottom: calc(32px + var(--ah-safe-bottom));
}

.login-tip {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  padding: 48px 16px;
}

.login-tip__title {
  font-size: 16px;
  font-weight: 600;
}

.login-tip__desc {
  font-size: 12px;
  color: var(--ah-ink-3);
}

.field {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-bottom: 14px;
}

.field--row {
  flex-direction: row;
  align-items: center;
  gap: 12px;
}

.field__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.field__label {
  font-size: 13px;
  font-weight: 600;
  color: var(--ah-ink-2);
}

.field__toggle {
  font-size: 12px;
  color: var(--ah-brand);
}

.field__head-actions {
  display: flex;
  align-items: center;
  gap: 12px;
}

.field__count {
  font-size: 12px;
  color: var(--ah-ink-3);
}

.toolbar {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  padding: 8px;
  border-radius: 10px;
  background: var(--ah-fill);
  border: 1px solid var(--ah-line);
}

.toolbar__btn {
  padding: 3px 9px;
  border-radius: 6px;
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
  font-size: 12px;
  color: var(--ah-ink-2);
}

.toolbar__btn--brand {
  color: var(--ah-brand);
  border-color: var(--ah-brand);
}

.field__input {
  height: 42px;
  padding: 0 12px;
  border-radius: 10px;
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
  font-size: 14px;
}

.field__placeholder {
  color: var(--ah-ink-3);
}

.chips {
  display: flex;
  gap: 8px;
}

.chip {
  padding: 5px 12px;
  border-radius: 999px;
  background: var(--ah-fill);
  color: var(--ah-ink-2);
  font-size: 12px;
}

.chip--on {
  background: var(--ah-brand-soft);
  color: var(--ah-brand);
}

.cover {
  display: flex;
  align-items: center;
  gap: 12px;
}

.cover__image {
  width: 120px;
  height: 76px;
  border-radius: 10px;
}

.cover__empty {
  width: 120px;
  height: 76px;
  border-radius: 10px;
  border: 1px dashed var(--ah-line);
  background: var(--ah-card);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 12px;
  color: var(--ah-ink-3);
}

.cover__remove {
  font-size: 12px;
  color: var(--ah-danger);
}

.editor {
  width: 100%;
  height: 320px;
  padding: 12px;
  border-radius: 10px;
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
  font-size: 14px;
  line-height: 1.7;
}

.preview {
  min-height: 200px;
  padding: 12px;
  border-radius: 10px;
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
}

.preview__rich {
  font-size: 14px;
  line-height: 1.8;
}

.preview__empty {
  font-size: 13px;
  color: var(--ah-ink-3);
}

.submit {
  margin-top: 8px;
}
</style>
