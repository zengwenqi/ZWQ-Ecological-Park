<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Refresh } from '@element-plus/icons-vue'
import {
  listAllPersonalModelConfigs,
  listModelConfigs,
  type AdminModelConfig,
} from '@/api/modules/models'
import { useActionLoading } from '@/composables/useActionLoading'

const router = useRouter()
const { run, isLoading } = useActionLoading('admin-models')

const officialItems = ref<AdminModelConfig[]>([])
const personalItems = ref<AdminModelConfig[]>([])
const loading = ref(false)
const errorMessage = ref('')

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  const [official, personal] = await Promise.allSettled([
    listModelConfigs(),
    listAllPersonalModelConfigs(),
  ])
  officialItems.value = official.status === 'fulfilled' ? official.value : []
  personalItems.value = personal.status === 'fulfilled' ? personal.value : []
  if (official.status === 'rejected' && personal.status === 'rejected') {
    errorMessage.value = '模型配置加载失败，请稍后重试'
  }
  loading.value = false
}

onMounted(load)
</script>

<template>
  <section class="page model-page">
    <header class="model-page__head">
      <div>
        <h2 class="model-page__title">官方模型配置</h2>
        <p class="model-page__desc text-secondary">
          官方模型由服务端配置文件 <code>agenthub.models.official</code> 定义，启动时扫描同步，网页端只读；个人配置由用户在网页自行添加，仅本人可见可用。需要调整官方模型时，编辑配置文件并重启服务即可。
        </p>
      </div>
      <div class="model-page__actions">
        <el-button :loading="isLoading('refresh') || loading" @click="run('refresh', load)">
          <el-icon><Refresh /></el-icon>
          刷新
        </el-button>
        <el-button @click="router.push('/models')">我的个人模型</el-button>
      </div>
    </header>

    <el-alert
      v-if="errorMessage"
      :title="errorMessage"
      type="error"
      show-icon
      :closable="false"
      class="model-page__alert"
    />

    <section class="model-group">
      <div class="model-group__head">
        <h3 class="model-group__title">官方配置</h3>
        <span class="model-group__hint">服务端配置文件内置 · 所有用户可用 · 只读</span>
      </div>
      <div class="model-page__body">
        <table v-if="officialItems.length" class="model-table">
          <thead>
            <tr>
              <th>名称</th>
              <th>模型标识</th>
              <th>Base URL</th>
              <th>API Key</th>
              <th>状态</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in officialItems" :key="item.id">
              <td class="model-table__name">
                {{ item.name }}
                <el-tag v-if="item.builtin" size="small" effect="plain" class="model-tag">
                  配置文件
                </el-tag>
              </td>
              <td class="model-table__mono">{{ item.modelName }}</td>
              <td class="model-table__mono model-table__url">{{ item.baseUrl }}</td>
              <td class="model-table__mono">{{ item.apiKeyMasked }}</td>
              <td>
                <el-tag :type="item.enabled ? 'success' : 'info'" size="small" effect="light">
                  {{ item.enabled ? '已启用' : '已停用' }}
                </el-tag>
              </td>
            </tr>
          </tbody>
        </table>

        <div v-else-if="!loading" class="model-empty">
          <p class="model-empty__title">配置文件尚未内置官方模型</p>
          <p class="model-empty__hint text-muted">
            在服务端 <code>application.yml</code> 的
            <code>agenthub.models.official</code> 中添加模型后重启服务即可生效。
          </p>
        </div>
      </div>
    </section>

    <section class="model-group">
      <div class="model-group__head">
        <h3 class="model-group__title">个人配置</h3>
        <span class="model-group__hint">用户网页自行添加 · 仅本人可见可用</span>
      </div>
      <div class="model-page__body">
        <table v-if="personalItems.length" class="model-table">
          <thead>
            <tr>
              <th>名称</th>
              <th>模型标识</th>
              <th>Base URL</th>
              <th>归属用户</th>
              <th>状态</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in personalItems" :key="item.id">
              <td class="model-table__name">{{ item.name }}</td>
              <td class="model-table__mono">{{ item.modelName }}</td>
              <td class="model-table__mono model-table__url">{{ item.baseUrl }}</td>
              <td class="model-table__mono">{{ item.ownerName || item.ownerId }}</td>
              <td>
                <el-tag :type="item.enabled ? 'success' : 'info'" size="small" effect="light">
                  {{ item.enabled ? '已启用' : '已停用' }}
                </el-tag>
              </td>
            </tr>
          </tbody>
        </table>

        <p v-else-if="!loading" class="model-group__empty">还没有任何个人配置</p>
      </div>
    </section>
  </section>
</template>

<style scoped src="../../styles/model-config.css"></style>

<style scoped>
.model-group {
  margin-bottom: var(--ah-space-5);
}

.model-group__head {
  display: flex;
  align-items: baseline;
  gap: var(--ah-space-2);
  margin-bottom: var(--ah-space-2);
}

.model-group__title {
  margin: 0;
  font-size: var(--ah-font-size-lg);
}

.model-group__hint {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
}

.model-group__empty {
  margin: 0;
  padding: var(--ah-space-8) 0;
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text-secondary);
  text-align: center;
}
</style>
