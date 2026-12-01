<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { ElMessageBox } from 'element-plus/es/components/message-box/index.mjs'
import { Plus, Refresh } from '@element-plus/icons-vue'
import {
  createAlertChannel,
  deleteAlertChannel,
  getAlertSetting,
  getSystemCheckHistory,
  getSystemSelfCheck,
  listAlertChannels,
  testAlertChannel,
  testAlertSetting,
  updateAlertChannel,
  updateAlertSetting,
  type AlertChannel,
  type AlertLevel,
  type AlertSetting,
  type ComponentCheck,
  type SystemCheckRecord,
  type SystemSelfCheck,
} from '@/api/modules/system'
import { formatDateTime, formatRelative } from '@/utils/time'
import { showApiError, apiErrorMessage } from '@/utils/errorToast'
import { useActionLoading } from '@/composables/useActionLoading'

const { run, isLoading } = useActionLoading('admin-system')

const loading = ref(false)
const errorMessage = ref('')
const result = ref<SystemSelfCheck | null>(null)
const history = ref<SystemCheckRecord[]>([])

/** N-3：外部告警全局开关与静默时段；O-3 起 Webhook 改由多通道管理 */
const alertSetting = ref<AlertSetting | null>(null)
const alertSaving = ref(false)
const alertTesting = ref(false)
const alertForm = ref({
  enabled: false,
  quietStart: '',
  quietEnd: '',
})

/** O-3：告警通道列表与行内编辑状态 */
const channels = ref<AlertChannel[]>([])
const channelsLoading = ref(false)
const channelSaving = ref(false)
const channelTestingId = ref('')
const channelDeletingId = ref('')
const editingChannelId = ref('')
const showChannelDialog = ref(false)
const channelForm = ref({
  name: '',
  webhookUrl: '',
  minLevel: 'warning' as AlertLevel,
  keyword: '',
  quietStart: '',
  quietEnd: '',
  enabled: true,
})

const ALERT_LEVELS: { value: AlertLevel; label: string }[] = [
  { value: 'info', label: 'info（接收全部）' },
  { value: 'warning', label: 'warning（告警及以上）' },
  { value: 'error', label: 'error（仅错误）' },
]

const LEVEL_SHORT: Record<string, string> = {
  info: '全部',
  warning: '告警及以上',
  error: '仅错误',
}

function levelShort(level: string): string {
  return LEVEL_SHORT[level] ?? level
}

function applyAlertSetting(setting: AlertSetting): void {
  alertSetting.value = setting
  alertForm.value = {
    enabled: setting.enabled,
    quietStart: setting.quietStart ?? '',
    quietEnd: setting.quietEnd ?? '',
  }
}

async function loadAlertSetting(): Promise<void> {
  try {
    applyAlertSetting(await getAlertSetting())
  } catch {
    // 配置读取失败不影响自检主流程
  }
}

async function saveAlertSetting(): Promise<void> {
  if (alertSaving.value) {
    return
  }
  alertSaving.value = true
  try {
    const saved = await updateAlertSetting({
      enabled: alertForm.value.enabled,
      quietStart: alertForm.value.quietStart || null,
      quietEnd: alertForm.value.quietEnd || null,
    })
    applyAlertSetting(saved)
    ElMessage.success('告警配置已保存')
  } catch (error) {
    showApiError(error, '保存失败')
  } finally {
    alertSaving.value = false
  }
}

async function sendAlertTest(): Promise<void> {
  if (alertTesting.value) {
    return
  }
  alertTesting.value = true
  try {
    const ok = await testAlertSetting()
    if (ok) {
      ElMessage.success('测试消息已发送成功')
    } else {
      ElMessage.warning('已发送，但存在通道返回非 2xx，请检查 Webhook 地址')
    }
  } catch (error) {
    showApiError(error, '测试发送失败')
  } finally {
    alertTesting.value = false
  }
}

async function loadChannels(): Promise<void> {
  channelsLoading.value = true
  try {
    channels.value = await listAlertChannels()
  } catch {
    channels.value = []
  } finally {
    channelsLoading.value = false
  }
}

function startCreateChannel(): void {
  editingChannelId.value = ''
  channelForm.value = {
    name: '',
    webhookUrl: '',
    minLevel: 'warning',
    keyword: '',
    quietStart: '',
    quietEnd: '',
    enabled: true,
  }
  showChannelDialog.value = true
}

function startEditChannel(channel: AlertChannel): void {
  editingChannelId.value = channel.id
  channelForm.value = {
    name: channel.name,
    webhookUrl: channel.webhookUrl,
    minLevel: channel.minLevel,
    keyword: channel.keyword ?? '',
    quietStart: channel.quietStart ?? '',
    quietEnd: channel.quietEnd ?? '',
    enabled: channel.enabled,
  }
  showChannelDialog.value = true
}

async function saveChannel(): Promise<void> {
  if (channelSaving.value) {
    return
  }
  const payload = {
    name: channelForm.value.name.trim(),
    webhookUrl: channelForm.value.webhookUrl.trim(),
    minLevel: channelForm.value.minLevel,
    keyword: channelForm.value.keyword.trim() || null,
    quietStart: channelForm.value.quietStart || null,
    quietEnd: channelForm.value.quietEnd || null,
    enabled: channelForm.value.enabled,
  }
  if (!payload.name || !payload.webhookUrl) {
    ElMessage.warning('请填写通道名称与 Webhook 地址')
    return
  }
  if ((payload.quietStart === null) !== (payload.quietEnd === null)) {
    ElMessage.warning('通道静默时段需同时填写开始与结束时间')
    return
  }
  channelSaving.value = true
  try {
    if (editingChannelId.value) {
      await updateAlertChannel(editingChannelId.value, payload)
      ElMessage.success('通道已更新')
    } else {
      await createAlertChannel(payload)
      ElMessage.success('通道已新增')
    }
    showChannelDialog.value = false
    await loadChannels()
  } catch (error) {
    showApiError(error, '保存通道失败')
  } finally {
    channelSaving.value = false
  }
}

async function removeChannel(channel: AlertChannel): Promise<void> {
  if (channelDeletingId.value) {
    return
  }
  try {
    await ElMessageBox.confirm(
      `确认删除通道「${channel.name}」？删除后将不再向该地址推送告警。`,
      '删除告警通道',
      {
        type: 'warning',
        confirmButtonText: '删除',
        cancelButtonText: '取消',
        closeOnClickModal: false,
        closeOnPressEscape: false,
      },
    )
  } catch {
    return
  }
  channelDeletingId.value = channel.id
  try {
    await deleteAlertChannel(channel.id)
    await loadChannels()
    ElMessage.success('通道已删除')
  } catch (error) {
    showApiError(error, '删除通道失败')
  } finally {
    channelDeletingId.value = ''
  }
}

async function testOneChannel(channel: AlertChannel): Promise<void> {
  if (channelTestingId.value) {
    return
  }
  channelTestingId.value = channel.id
  try {
    const ok = await testAlertChannel(channel.id)
    if (ok) {
      ElMessage.success(`通道「${channel.name}」测试成功`)
    } else {
      ElMessage.warning(`通道「${channel.name}」返回非 2xx，请检查地址`)
    }
    await loadChannels()
  } catch (error) {
    showApiError(error, '测试发送失败')
  } finally {
    channelTestingId.value = ''
  }
}

const components = computed<ComponentCheck[]>(() => {
  if (!result.value) {
    return []
  }
  return [result.value.database, result.value.redis, result.value.python]
})

const COMPONENT_LABELS: Record<string, string> = {
  database: '数据库',
  redis: '缓存 Redis',
  python: 'Python 智能面',
}

function componentLabel(name: string): string {
  return COMPONENT_LABELS[name] ?? name
}

const heapUsage = computed(() => {
  if (!result.value || !result.value.jvm.heapMaxMb) {
    return '—'
  }
  return `${result.value.jvm.heapUsedMb} / ${result.value.jvm.heapMaxMb} MB`
})

const heapPercent = computed(() => {
  if (!result.value || !result.value.jvm.heapMaxMb) {
    return 0
  }
  return Math.min(100, Math.round((result.value.jvm.heapUsedMb / result.value.jvm.heapMaxMb) * 100))
})

const uptimeText = computed(() => {
  if (!result.value) {
    return '—'
  }
  const total = Math.max(0, Math.floor(result.value.uptimeSeconds))
  const days = Math.floor(total / 86400)
  const hours = Math.floor((total % 86400) / 3600)
  const minutes = Math.floor((total % 3600) / 60)
  if (days > 0) {
    return `${days} 天 ${hours} 小时`
  }
  if (hours > 0) {
    return `${hours} 小时 ${minutes} 分`
  }
  return `${minutes} 分 ${total % 60} 秒`
})

const checkedAtText = computed(() => (result.value ? formatRelative(result.value.checkedAt) : '—'))

function lastSentText(channel: AlertChannel): string {
  if (!channel.lastSentAt) {
    return '尚未发送'
  }
  return formatRelative(channel.lastSentAt)
}

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const [check, records] = await Promise.all([getSystemSelfCheck(), getSystemCheckHistory(20)])
    result.value = check
    history.value = records
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '系统自检失败')
    ElMessage.error(errorMessage.value)
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  void load()
  void loadAlertSetting()
  void loadChannels()
})
</script>

<template>
  <section class="page sys-page">
    <header class="sys-page__head">
      <div>
        <h1 class="sys-page__title">系统自检</h1>
        <p class="sys-page__sub text-secondary">
          实时探测数据库、缓存与 Python 智能面连通性，并展示 JVM 运行指标与告警通道状态。
        </p>
      </div>
      <el-button
        :icon="Refresh"
        size="small"
        :loading="isLoading('refresh') || loading"
        @click="run('refresh', load)"
      >
        重新检测
      </el-button>
    </header>

    <el-alert v-if="errorMessage" type="error" :closable="false" show-icon :title="errorMessage" />

    <div v-if="result" class="sys-banner" :class="result.status === 'up' ? 'is-up' : 'is-bad'">
      <div class="sys-banner__state">
        <span class="sys-banner__dot" />
        <div>
          <p class="sys-banner__label">整体状态</p>
          <p class="sys-banner__value">
            {{ result.status === 'up' ? '全部服务运行正常' : '存在异常组件，请及时排查' }}
          </p>
        </div>
      </div>
      <div class="sys-banner__meta">
        <div class="sys-banner__item">
          <span>版本</span>
          <strong>{{ result.version }}</strong>
        </div>
        <div class="sys-banner__item">
          <span>运行时长</span>
          <strong>{{ uptimeText }}</strong>
        </div>
        <div class="sys-banner__item">
          <span>检测时间</span>
          <strong>{{ checkedAtText }}</strong>
        </div>
      </div>
    </div>

    <div v-if="result" class="sys-grid">
      <article
        v-for="component in components"
        :key="component.name"
        class="sys-card"
        :class="component.ok ? 'is-ok' : 'is-bad'"
      >
        <header class="sys-card__head">
          <span class="sys-card__name">{{ componentLabel(component.name) }}</span>
          <el-tag size="small" :type="component.ok ? 'success' : 'danger'">
            {{ component.ok ? '正常' : '异常' }}
          </el-tag>
        </header>
        <p class="sys-card__latency">
          <span class="sys-card__num">{{ component.latencyMs }}</span>
          <span class="text-muted">ms</span>
        </p>
        <p class="sys-card__msg text-muted">{{ component.message || '—' }}</p>
      </article>

      <article class="sys-card is-neutral">
        <header class="sys-card__head">
          <span class="sys-card__name">JVM 运行指标</span>
          <el-tag size="small" type="info">{{ result.jvm.javaVersion }}</el-tag>
        </header>
        <p class="sys-card__latency">
          <span class="sys-card__num">{{ heapUsage }}</span>
        </p>
        <el-progress
          :percentage="heapPercent"
          :stroke-width="6"
          :show-text="false"
          :color="heapPercent >= 85 ? 'var(--ah-color-danger)' : 'var(--ah-color-brand)'"
        />
        <p class="sys-card__msg text-muted">
          处理器 {{ result.jvm.processors }} 核 · 线程 {{ result.jvm.threadCount }}
        </p>
      </article>
    </div>

    <section class="sys-panel">
      <header class="sys-panel__head">
        <div>
          <h2 class="sys-panel__title">告警设置</h2>
          <p class="sys-panel__sub text-muted">外部通道按级别过滤推送，静默时段内仅记录不外发。</p>
        </div>
        <div class="sys-panel__actions">
          <el-button size="small" :loading="alertTesting" @click="sendAlertTest">
            发送测试
          </el-button>
          <el-button type="primary" size="small" :loading="alertSaving" @click="saveAlertSetting">
            保存设置
          </el-button>
        </div>
      </header>
      <div class="sys-settings">
        <div class="sys-settings__switch">
          <el-switch v-model="alertForm.enabled" />
          <div>
            <p class="sys-settings__name">启用外部告警</p>
            <span class="text-muted">关闭后所有通道停止外发，自检结果仍会入库。</span>
          </div>
        </div>
        <div class="sys-settings__quiet">
          <span class="sys-settings__name">全局静默时段</span>
          <el-time-picker
            v-model="alertForm.quietStart"
            format="HH:mm"
            value-format="HH:mm"
            placeholder="开始"
            style="width: 120px"
          />
          <span class="text-muted">至</span>
          <el-time-picker
            v-model="alertForm.quietEnd"
            format="HH:mm"
            value-format="HH:mm"
            placeholder="结束"
            style="width: 120px"
          />
        </div>
      </div>
      <p v-if="alertSetting?.quietActive" class="sys-hint">
        当前处于静默时段，告警不会外发到任何通道。
      </p>
    </section>

    <section class="sys-panel">
      <header class="sys-panel__head">
        <div>
          <h2 class="sys-panel__title">告警通道</h2>
          <p class="sys-panel__sub text-muted">支持多 Webhook 通道，按级别、关键字与静默时段独立过滤。</p>
        </div>
        <div class="sys-panel__actions">
          <el-button size="small" :icon="Plus" @click="startCreateChannel">新增通道</el-button>
        </div>
      </header>
      <el-table
        v-loading="channelsLoading"
        :data="channels"
        class="sys-table"
        empty-text="暂无告警通道"
      >
        <el-table-column label="通道" min-width="180">
          <template #default="{ row }">
            <div class="sys-channel">
              <span class="sys-channel__name">{{ row.name }}</span>
              <span class="sys-channel__url">{{ row.webhookUrl }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="最低级别" width="120">
          <template #default="{ row }">{{ levelShort(row.minLevel) }}</template>
        </el-table-column>
        <el-table-column label="关键字" min-width="120">
          <template #default="{ row }">{{ row.keyword || '不过滤' }}</template>
        </el-table-column>
        <el-table-column label="静默时段" width="140">
          <template #default="{ row }">
            {{ row.quietStart && row.quietEnd ? `${row.quietStart} - ${row.quietEnd}` : '—' }}
          </template>
        </el-table-column>
        <el-table-column label="最近发送" min-width="150">
          <template #default="{ row }">
            <div class="sys-last">
              <span>{{ lastSentText(row) }}</span>
              <el-tag
                v-if="row.lastStatus"
                size="small"
                :type="row.lastStatus === 'ok' ? 'success' : 'danger'"
              >
                {{ row.lastStatus === 'ok' ? '成功' : '失败' }}
              </el-tag>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="80">
          <template #default="{ row }">
            <el-tag size="small" :type="row.enabled ? 'success' : 'info'">
              {{ row.enabled ? '启用' : '停用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="190" fixed="right">
          <template #default="{ row }">
            <el-button
              link
              size="small"
              type="primary"
              :loading="channelTestingId === row.id"
              :disabled="channelDeletingId === row.id"
              @click="testOneChannel(row)"
            >
              测试
            </el-button>
            <el-button
              link
              size="small"
              :disabled="channelTestingId === row.id"
              @click="startEditChannel(row)"
            >
              编辑
            </el-button>
            <el-button
              link
              size="small"
              type="danger"
              :loading="channelDeletingId === row.id"
              :disabled="channelTestingId === row.id"
              @click="removeChannel(row)"
            >
              删除
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </section>

    <section class="sys-panel">
      <header class="sys-panel__head">
        <div>
          <h2 class="sys-panel__title">检测记录</h2>
          <p class="sys-panel__sub text-muted">最近 20 次自检结果，用于回溯服务波动。</p>
        </div>
        <span class="text-muted sys-panel__count">{{ history.length }} 条</span>
      </header>
      <el-table :data="history" class="sys-table" empty-text="暂无检测记录">
        <el-table-column label="检测时间" min-width="170">
          <template #default="{ row }">{{ formatDateTime(row.checkedAt) }}</template>
        </el-table-column>
        <el-table-column label="整体状态" width="100">
          <template #default="{ row }">
            <el-tag size="small" :type="row.status === 'up' ? 'success' : 'danger'">
              {{ row.status === 'up' ? '正常' : '异常' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="数据库" width="110">
          <template #default="{ row }">
            <span :class="row.databaseOk ? 'is-ok' : 'is-bad'">
              {{ row.databaseOk ? '正常' : '异常' }} · {{ row.databaseLatencyMs }}ms
            </span>
          </template>
        </el-table-column>
        <el-table-column label="缓存" width="110">
          <template #default="{ row }">
            <span :class="row.redisOk ? 'is-ok' : 'is-bad'">
              {{ row.redisOk ? '正常' : '异常' }} · {{ row.redisLatencyMs }}ms
            </span>
          </template>
        </el-table-column>
        <el-table-column label="堆内存" width="130">
          <template #default="{ row }">{{ row.heapUsedMb }} / {{ row.heapMaxMb }} MB</template>
        </el-table-column>
        <el-table-column label="线程" width="80">
          <template #default="{ row }">{{ row.threadCount }}</template>
        </el-table-column>
        <el-table-column label="告警" min-width="160">
          <template #default="{ row }">
            <span v-if="row.alert" class="is-bad">{{ row.alertReason || '已触发告警' }}</span>
            <span v-else class="text-muted">—</span>
          </template>
        </el-table-column>
      </el-table>
    </section>

    <el-dialog
      v-model="showChannelDialog"
      :title="editingChannelId ? '编辑告警通道' : '新增告警通道'"
      width="520px"
      :close-on-click-modal="false"
      :close-on-press-escape="false"
    >
      <div class="channel-form">
        <label class="field">
          <span class="field__label">通道名称</span>
          <el-input v-model="channelForm.name" maxlength="60" placeholder="例如：运维群机器人" />
        </label>
        <label class="field">
          <span class="field__label">Webhook 地址</span>
          <el-input v-model="channelForm.webhookUrl" placeholder="https://..." />
        </label>
        <div class="channel-form__grid">
          <label class="field">
            <span class="field__label">最低接收级别</span>
            <el-select v-model="channelForm.minLevel">
              <el-option
                v-for="option in ALERT_LEVELS"
                :key="option.value"
                :label="option.label"
                :value="option.value"
              />
            </el-select>
          </label>
          <label class="field">
            <span class="field__label">关键字过滤（留空不过滤）</span>
            <el-input v-model="channelForm.keyword" placeholder="逗号分隔，匹配告警原因" />
          </label>
          <label class="field">
            <span class="field__label">通道静默开始</span>
            <el-time-picker
              v-model="channelForm.quietStart"
              format="HH:mm"
              value-format="HH:mm"
              placeholder="不设置"
              style="width: 100%"
            />
          </label>
          <label class="field">
            <span class="field__label">通道静默结束</span>
            <el-time-picker
              v-model="channelForm.quietEnd"
              format="HH:mm"
              value-format="HH:mm"
              placeholder="不设置"
              style="width: 100%"
            />
          </label>
        </div>
        <div class="channel-form__switch">
          <el-switch v-model="channelForm.enabled" />
          <span>启用该通道</span>
        </div>
      </div>
      <template #footer>
        <el-button :disabled="channelSaving" @click="showChannelDialog = false">取消</el-button>
        <el-button type="primary" :loading="channelSaving" @click="saveChannel">保存通道</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<style scoped>
.sys-page {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-4);
}

.sys-page__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--ah-space-4);
  flex-wrap: wrap;
}

.sys-page__title {
  margin: 0 0 var(--ah-space-1);
  font-size: var(--ah-font-size-xl);
  color: var(--ah-color-text);
}

.sys-page__sub {
  margin: 0;
  font-size: var(--ah-font-size-sm);
}

.sys-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-4);
  flex-wrap: wrap;
  padding: var(--ah-space-4);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
  background: var(--ah-color-card);
}

.sys-banner.is-up {
  border-color: color-mix(in srgb, var(--ah-color-success) 35%, var(--ah-color-border));
}

.sys-banner.is-bad {
  border-color: color-mix(in srgb, var(--ah-color-danger) 35%, var(--ah-color-border));
}

.sys-banner__state {
  display: flex;
  align-items: center;
  gap: var(--ah-space-3);
}

.sys-banner__dot {
  width: 10px;
  height: 10px;
  border-radius: var(--ah-radius-full);
  background: var(--ah-color-success);
  box-shadow: 0 0 0 4px color-mix(in srgb, var(--ah-color-success) 18%, transparent);
}

.sys-banner.is-bad .sys-banner__dot {
  background: var(--ah-color-danger);
  box-shadow: 0 0 0 4px color-mix(in srgb, var(--ah-color-danger) 18%, transparent);
}

.sys-banner__label {
  margin: 0;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
}

.sys-banner__value {
  margin: 2px 0 0;
  font-size: var(--ah-font-size-base);
  font-weight: 600;
}

.sys-banner__meta {
  display: flex;
  gap: var(--ah-space-6);
  flex-wrap: wrap;
}

.sys-banner__item {
  display: flex;
  flex-direction: column;
  gap: 2px;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
}

.sys-banner__item strong {
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text);
  font-weight: 600;
}

.sys-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: var(--ah-space-3);
}

.sys-card {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
  padding: var(--ah-space-4);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
  background: var(--ah-color-card);
  transition: border-color var(--ah-duration-fast) var(--ah-ease);
}

.sys-card:hover {
  border-color: var(--ah-color-brand);
}

.sys-card__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-2);
}

.sys-card__name {
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
  color: var(--ah-color-text);
}

.sys-card__latency {
  display: flex;
  align-items: baseline;
  gap: 4px;
  margin: 0;
}

.sys-card__num {
  font-size: var(--ah-font-size-xl);
  font-weight: 600;
  color: var(--ah-color-text);
}

.sys-card.is-bad .sys-card__num {
  color: var(--ah-color-danger);
}

.sys-card__msg {
  margin: 0;
  font-size: var(--ah-font-size-xs);
  line-height: 1.6;
  word-break: break-word;
}

.sys-panel {
  display: flex;
  flex-direction: column;
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
  background: var(--ah-color-card);
  overflow: hidden;
}

.sys-panel__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--ah-space-3);
  padding: var(--ah-space-3) var(--ah-space-4);
  border-bottom: 1px solid var(--ah-color-border);
}

.sys-panel__title {
  margin: 0 0 2px;
  font-size: var(--ah-font-size-base);
  color: var(--ah-color-text);
}

.sys-panel__sub {
  margin: 0;
  font-size: var(--ah-font-size-xs);
}

.sys-panel__actions {
  display: flex;
  gap: var(--ah-space-2);
}

.sys-panel__count {
  font-size: var(--ah-font-size-xs);
}

.sys-settings {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-4);
  flex-wrap: wrap;
  padding: var(--ah-space-4);
}

.sys-settings__switch {
  display: flex;
  align-items: center;
  gap: var(--ah-space-3);
}

.sys-settings__switch p {
  margin: 0 0 2px;
}

.sys-settings__switch span {
  font-size: var(--ah-font-size-xs);
}

.sys-settings__quiet {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  flex-wrap: wrap;
}

.sys-settings__name {
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text);
}

.sys-hint {
  margin: 0;
  padding: 0 var(--ah-space-4) var(--ah-space-3);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-warning);
}

.sys-table {
  --el-table-border-color: var(--ah-color-border);
  --el-table-header-bg-color: var(--ah-color-card-muted);
  --el-table-header-text-color: var(--ah-color-text-secondary);
  --el-table-row-hover-bg-color: var(--ah-color-card-muted);
  padding: var(--ah-space-2) var(--ah-space-4) var(--ah-space-3);
}

.sys-channel {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.sys-channel__name {
  font-weight: 600;
}

.sys-channel__url {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  word-break: break-all;
}

.sys-last {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  flex-wrap: wrap;
}

.is-ok {
  color: var(--ah-color-success);
}

.is-bad {
  color: var(--ah-color-danger);
}

.channel-form {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
}

.channel-form__grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
  gap: var(--ah-space-3);
}

.channel-form__switch {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  font-size: var(--ah-font-size-sm);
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

.field :deep(.el-select) {
  width: 100%;
}

@media (max-width: 720px) {
  .sys-banner__meta {
    gap: var(--ah-space-4);
  }
}
</style>
