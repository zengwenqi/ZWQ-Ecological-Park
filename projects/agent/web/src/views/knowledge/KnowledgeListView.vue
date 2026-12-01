<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { createKnowledgeBase, listKnowledgeBases } from '@/api/modules/knowledge'
import type { KnowledgeBase, KbStatus, KbVisibility } from '@/types/knowledge'
import { formatRelative } from '@/utils/time'
import { showApiError, apiErrorMessage } from '@/utils/errorToast'
import { useActionLoading } from '@/composables/useActionLoading'
import TablePager from '@/components/common/TablePager.vue'

const router = useRouter()
const { run, isLoading } = useActionLoading('knowledge-list')

const items = ref<KnowledgeBase[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = ref(12)
const keyword = ref('')
const visibility = ref<KbVisibility | ''>('')
const loading = ref(false)
const errorMessage = ref('')

const showCreate = ref(false)
const creating = ref(false)
const form = ref({ name: '', description: '', visibility: 'private' as KbVisibility })

const statusLabels: Record<KbStatus, string> = {
  active: '可用',
  rebuilding: '重建中',
  failed: '异常',
  deleted: '已删除',
}

function statusType(status: KbStatus): 'success' | 'warning' | 'danger' | 'info' {
  if (status === 'active') return 'success'
  if (status === 'rebuilding') return 'warning'
  if (status === 'failed') return 'danger'
  return 'info'
}

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const result = await listKnowledgeBases({
      page: page.value,
      size: pageSize.value,
      keyword: keyword.value.trim() || undefined,
      visibility: visibility.value || undefined,
    })
    items.value = result.items
    total.value = result.total
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '知识库加载失败')
  } finally {
    loading.value = false
  }
}

function search(): Promise<void> {
  page.value = 1
  return load()
}

function handlePageChange(payload: { page: number; size: number }): void {
  page.value = payload.page
  pageSize.value = payload.size
  void run('page', load)
}

function open(item: KnowledgeBase): void {
  void router.push(`/knowledge/${item.id}`)
}

function openCreate(): void {
  form.value = { name: '', description: '', visibility: 'private' }
  showCreate.value = true
}

function closeCreate(): void {
  if (!creating.value) {
    showCreate.value = false
  }
}

async function submitCreate(): Promise<void> {
  const name = form.value.name.trim()
  if (!name) {
    ElMessage.warning('请输入知识库名称')
    return
  }
  creating.value = true
  try {
    const created = await createKnowledgeBase({
      name,
      description: form.value.description.trim(),
      visibility: form.value.visibility,
    })
    showCreate.value = false
    ElMessage.success('知识库已创建')
    await router.push(`/knowledge/${created.id}`)
  } catch (error) {
    showApiError(error, '创建失败')
  } finally {
    creating.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="page knowledge">
    <header class="knowledge__header">
      <div>
        <h1 class="knowledge__title">知识库</h1>
        <p class="text-secondary">管理文档集合，跟踪解析状态并调试召回效果</p>
      </div>
      <el-button type="primary" @click="openCreate">新建知识库</el-button>
    </header>

    <section class="knowledge__filters">
      <el-input
        v-model="keyword"
        class="knowledge__search"
        placeholder="按名称搜索"
        clearable
        :disabled="isLoading('search')"
        @keyup.enter="run('search', search)"
        @clear="run('search', search)"
      />
      <el-select v-model="visibility" class="knowledge__select" :disabled="isLoading('search')" @change="run('search', search)">
        <el-option label="全部可见性" value="" />
        <el-option label="私有" value="private" />
        <el-option label="公开" value="public" />
      </el-select>
      <el-button :loading="isLoading('search')" @click="run('search', search)">搜索</el-button>
    </section>

    <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" />

    <div v-if="loading" class="knowledge__hint">加载中…</div>
    <div v-else-if="!items.length" class="knowledge__hint">
      还没有知识库，点击右上角「新建知识库」开始
    </div>
    <div v-else class="knowledge__grid">
      <article v-for="item in items" :key="item.id" class="kb-card" @click="open(item)">
        <header class="kb-card__head">
          <h2 class="kb-card__name">{{ item.name }}</h2>
          <el-tag size="small" :type="item.visibility === 'public' ? 'success' : 'info'">
            {{ item.visibility === 'public' ? '公开' : '私有' }}
          </el-tag>
        </header>
        <p class="kb-card__desc">{{ item.description || '暂无描述' }}</p>
        <footer class="kb-card__meta">
          <span>{{ item.docCount }} 篇文档 · {{ item.chunkCount }} 个切片</span>
          <el-tag size="small" :type="statusType(item.status)">{{ statusLabels[item.status] }}</el-tag>
        </footer>
        <footer class="kb-card__foot">
          <span>{{ item.ownerName || '未知创建者' }}</span>
          <span>更新于 {{ formatRelative(item.updatedAt) }}</span>
        </footer>
      </article>
    </div>

    <TablePager
      v-if="total > 0"
      align="center"
      :total="total"
      :page="page"
      :size="pageSize"
      :page-sizes="[12, 24, 48, 96]"
      :disabled="isLoading('page')"
      @change="handlePageChange"
    />

    <div v-if="showCreate" class="modal-mask">
      <div class="modal">
        <h2 class="modal__title">新建知识库</h2>
        <label class="field">
          <span class="field__label">名称</span>
          <el-input v-model="form.name" maxlength="100" placeholder="例如：员工手册" :disabled="creating" />
        </label>
        <label class="field">
          <span class="field__label">描述</span>
          <el-input
            v-model="form.description"
            type="textarea"
            :rows="3"
            maxlength="500"
            placeholder="这个知识库包含哪些资料？"
            :disabled="creating"
          />
        </label>
        <label class="field">
          <span class="field__label">可见性</span>
          <el-select v-model="form.visibility" class="knowledge__select" :disabled="creating">
            <el-option label="私有（仅自己可见）" value="private" />
            <el-option label="公开（所有用户可读）" value="public" />
          </el-select>
        </label>
        <div class="modal__actions">
          <el-button :disabled="creating" @click="closeCreate">取消</el-button>
          <el-button type="primary" :loading="creating" @click="submitCreate">创建</el-button>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.knowledge {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-4);
}

.knowledge__header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--ah-space-4);
}

.knowledge__title {
  font-size: 22px;
  line-height: 30px;
  font-weight: 600;
  margin-bottom: var(--ah-space-1);
}

.knowledge__filters {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  flex-wrap: wrap;
}

.knowledge__search {
  max-width: 300px;
}

.knowledge__select {
  width: 180px;
}

.knowledge__hint {
  padding: var(--ah-space-8);
  text-align: center;
  color: var(--ah-color-text-secondary);
  background: var(--ah-color-card);
  border: 1px dashed var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.knowledge__grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(280px, 1fr));
  gap: var(--ah-space-3);
}

.kb-card {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
  padding: var(--ah-space-4);
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
  cursor: pointer;
  transition: border-color 0.15s ease, box-shadow 0.15s ease;
}

.kb-card:hover {
  border-color: var(--ah-color-brand);
  box-shadow: var(--ah-shadow-md);
}

.kb-card__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-2);
}

.kb-card__name {
  font-size: 16px;
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.kb-card__desc {
  min-height: 44px;
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-sm);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.kb-card__meta,
.kb-card__foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-2);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.modal-mask {
  position: fixed;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--ah-color-overlay);
  z-index: 200;
}

.modal {
  width: min(480px, calc(100vw - 32px));
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
  padding: var(--ah-space-6);
  background: var(--ah-color-bg-elevated);
  border-radius: var(--ah-radius-lg);
  box-shadow: var(--ah-shadow-lg);
}

.modal__title {
  font-size: 18px;
  font-weight: 600;
}

.field {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-1);
}

.field__label {
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text-secondary);
}

.modal__actions {
  display: flex;
  justify-content: flex-end;
  gap: var(--ah-space-2);
  margin-top: var(--ah-space-2);
}
</style>
