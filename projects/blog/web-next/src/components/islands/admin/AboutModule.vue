<script setup lang="ts">
import { inject, onMounted, ref } from 'vue';
import { call, message } from './useAdminAuth';
import MarkdownEditor from './MarkdownEditor.vue';
import { NOTIFY_KEY } from './types';

/**
 * 关于页内容维护：富文本编辑「关于」页正文（文字/图片/emoji/视频），
 * 保存后前台立即生效；留空保存则恢复站点默认文案。
 */
const notify = inject(NOTIFY_KEY, () => {});

const loading = ref(true);
const saving = ref(false);
const error = ref('');
const contentMd = ref('');
const savedAt = ref('');

async function load() {
  loading.value = true;
  error.value = '';
  try {
    const data = await call<{ key: string; contentMd: string | null }>('/blog/v1/pages/about');
    contentMd.value = data.contentMd ?? '';
  } catch (e) {
    error.value = message(e, '关于页内容加载失败');
  } finally {
    loading.value = false;
  }
}

async function save() {
  saving.value = true;
  error.value = '';
  try {
    await call('/blog/v1/pages/about/admin', {
      method: 'PUT',
      body: JSON.stringify({ contentMd: contentMd.value })
    });
    savedAt.value = new Date().toLocaleTimeString('zh-CN', { hour12: false });
    notify('ok', contentMd.value.trim() ? '关于页已更新' : '已清空，前台恢复默认文案');
  } catch (e) {
    error.value = message(e, '保存失败');
  } finally {
    saving.value = false;
  }
}

onMounted(() => {
  void load();
});
</script>

<template>
  <div class="a-module">
    <div class="a-card a-about-card">
      <div class="a-about-head">
        <div>
          <p class="a-about-title">「关于」页正文</p>
          <p class="a-about-tip">
            支持文字、图片、emoji、视频，保存后前台关于页立即生效；清空内容保存即恢复默认文案。
          </p>
        </div>
        <div class="a-about-ops">
          <span v-if="savedAt" class="a-about-saved">已保存 {{ savedAt }}</span>
          <button type="button" class="a-btn a-btn-main" :disabled="saving || loading" @click="save">
            {{ saving ? '保存中…' : '保存' }}
          </button>
        </div>
      </div>

      <div v-if="loading" class="a-empty a-empty-inline">加载中…</div>
      <MarkdownEditor v-else v-model="contentMd" :rows="18" placeholder="写下关于页内容…支持图片、视频、emoji" />

      <p v-if="error" class="a-dialog-err">{{ error }}</p>
    </div>
  </div>
</template>
