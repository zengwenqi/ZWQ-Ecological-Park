<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import {
  createMcpTemplate,
  getMcpTemplate,
  publishMcpTemplateVersion,
  updateMcpTemplate,
} from '@/api/modules/tools'
import type { McpTemplate, TemplateParam } from '@/types/tool'
import { useAuthStore } from '@/stores/auth'
import { showApiError } from '@/utils/errorToast'

/**
 * MCP 模板提交弹窗：普通用户提交进入待审核队列，管理员提交即审核通过。
 * 编辑模式（驳回后重新提交）回填模板详情，提交时元信息走 PATCH、配置走新版本发布，均重新送审。
 */
const props = defineProps<{
  modelValue: boolean
  /** 驳回重编时传入模板概要，弹窗打开时自动拉取详情回填 */
  editingTemplate?: McpTemplate | null
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
  (e: 'submitted'): void
}>()

const authStore = useAuthStore()

const editing = computed(() => Boolean(props.editingTemplate))

const form = reactive({
  name: '',
  slug: '',
  summary: '',
  description: '',
  category: 'general',
  transport: 'stdio' as 'stdio' | 'http',
  command: '',
  argsText: '[]',
  url: '',
  paramsText: '[]',
  timeoutMs: 10000,
  version: '1.0.0',
  changelog: '',
  enabled: true,
})

const submitting = ref(false)
const detailLoading = ref(false)

watch(
  () => props.modelValue,
  async (visible) => {
    if (!visible) return
    resetForm()
    if (props.editingTemplate) {
      detailLoading.value = true
      try {
        const detail = await getMcpTemplate(props.editingTemplate.id)
        form.name = detail.name
        form.slug = detail.slug
        form.summary = detail.summary ?? ''
        form.description = detail.description ?? ''
        form.category = detail.category || 'general'
        form.transport = detail.transport
        form.command = detail.command ?? ''
        form.argsText = JSON.stringify(detail.args ?? [], null, 2)
        form.url = detail.url ?? ''
        form.paramsText = JSON.stringify(detail.params ?? [], null, 2)
        form.timeoutMs = detail.timeoutMs
        form.version = bumpVersion(detail.version)
        form.changelog = ''
      } catch (error) {
        showApiError(error, '模板详情加载失败')
      } finally {
        detailLoading.value = false
      }
    }
  },
)

function resetForm(): void {
  form.name = ''
  form.slug = ''
  form.summary = ''
  form.description = ''
  form.category = 'general'
  form.transport = 'stdio'
  form.command = ''
  form.argsText = '[]'
  form.url = ''
  form.paramsText = '[]'
  form.timeoutMs = 10000
  form.version = '1.0.0'
  form.changelog = ''
  form.enabled = true
}

/** 版本号自动递增建议：x.y.z → x.y.z+1，无法解析时追加 -r1 */
function bumpVersion(version: string): string {
  const match = /^(\d+)\.(\d+)\.(\d+)$/.exec(version.trim())
  if (match) {
    return `${match[1]}.${match[2]}.${Number(match[3]) + 1}`
  }
  return `${version}-r1`
}

const slugPattern = /^[a-z][a-z0-9_]{1,31}$/

function close(): void {
  if (submitting.value) return
  emit('update:modelValue', false)
}

function validate(): boolean {
  if (!form.name.trim()) {
    ElMessage.warning('请填写模板名称')
    return false
  }
  if (!editing.value && !slugPattern.test(form.slug.trim())) {
    ElMessage.warning('slug 需以小写字母开头，仅含小写字母、数字、下划线，长度 2-32')
    return false
  }
  if (!form.version.trim()) {
    ElMessage.warning('请填写版本号')
    return false
  }
  if (form.transport === 'stdio' && !form.command.trim()) {
    ElMessage.warning('stdio 模板需填写启动命令')
    return false
  }
  if (form.transport === 'http' && !form.url.trim()) {
    ElMessage.warning('http 模板需填写服务地址')
    return false
  }
  return true
}

function parseJsonField(text: string, fallback: string): string | null {
  if (!text.trim()) return fallback
  try {
    JSON.parse(text)
    return text
  } catch {
    return null
  }
}

async function submit(): Promise<void> {
  if (!validate()) return
  const argsText = parseJsonField(form.argsText, '[]')
  if (argsText === null) {
    ElMessage.warning('启动参数需为合法 JSON 数组')
    return
  }
  const paramsText = parseJsonField(form.paramsText, '[]')
  if (paramsText === null) {
    ElMessage.warning('参数定义需为合法 JSON 数组')
    return
  }
  let params: TemplateParam[]
  let args: string[]
  try {
    params = JSON.parse(paramsText) as TemplateParam[]
    args = JSON.parse(argsText) as string[]
    if (!Array.isArray(params) || !Array.isArray(args)) throw new Error('not array')
  } catch {
    ElMessage.warning('参数定义与启动参数需为 JSON 数组')
    return
  }

  submitting.value = true
  try {
    if (!editing.value) {
      const payload: Record<string, unknown> = {
        name: form.name.trim(),
        slug: form.slug.trim(),
        summary: form.summary.trim(),
        description: form.description.trim(),
        category: form.category.trim() || 'general',
        transport: form.transport,
        command: form.transport === 'stdio' ? form.command.trim() : null,
        args: form.transport === 'stdio' ? args : [],
        url: form.transport === 'http' ? form.url.trim() : null,
        params,
        timeoutMs: form.timeoutMs,
        version: form.version.trim(),
        changelog: form.changelog.trim(),
      }
      if (authStore.isAdmin) {
        payload.enabled = form.enabled
      }
      await createMcpTemplate(payload)
      ElMessage.success(authStore.isAdmin ? '模板已创建并上架' : '模板已提交，等待管理员审核')
    } else {
      // 编辑模式：元信息 PATCH + 配置走新版本发布，两者均重新送审
      await updateMcpTemplate(props.editingTemplate!.id, {
        name: form.name.trim(),
        summary: form.summary.trim(),
        description: form.description.trim(),
        category: form.category.trim() || 'general',
      })
      await publishMcpTemplateVersion(props.editingTemplate!.id, {
        version: form.version.trim(),
        changelog: form.changelog.trim() || '重新提交',
        transport: form.transport,
        command: form.transport === 'stdio' ? form.command.trim() : null,
        args: form.transport === 'stdio' ? args : [],
        url: form.transport === 'http' ? form.url.trim() : null,
        params,
        timeoutMs: form.timeoutMs,
      })
      ElMessage.success('模板已重新提交审核')
    }
    emit('submitted')
    close()
  } catch (error) {
    showApiError(error, '模板提交失败')
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    :title="editing ? '重新提交模板' : '提交 MCP 模板'"
    width="640px"
    :close-on-click-modal="false"
    :close-on-press-escape="false"
    append-to-body
    @update:model-value="close"
  >
    <div v-if="detailLoading" class="submit-dialog__hint">模板详情加载中…</div>
    <template v-else>
      <div class="submit-dialog__grid">
        <label class="submit-dialog__field">
          <span class="submit-dialog__label">名称（必填）</span>
          <el-input v-model="form.name" maxlength="64" placeholder="例如：地图服务" :disabled="submitting" />
        </label>
        <label class="submit-dialog__field">
          <span class="submit-dialog__label">slug（工具名前缀，唯一）</span>
          <el-input
            v-model="form.slug"
            maxlength="32"
            :disabled="editing || submitting"
            placeholder="例如：maps"
          />
        </label>
      </div>
      <label class="submit-dialog__field">
        <span class="submit-dialog__label">简介</span>
        <el-input v-model="form.summary" maxlength="200" placeholder="一句话介绍模板能力" :disabled="submitting" />
      </label>
      <label class="submit-dialog__field">
        <span class="submit-dialog__label">详细描述</span>
        <el-input v-model="form.description" type="textarea" :rows="3" placeholder="工具能力、适用场景" :disabled="submitting" />
      </label>
      <div class="submit-dialog__grid">
        <label class="submit-dialog__field">
          <span class="submit-dialog__label">分类</span>
          <el-input v-model="form.category" maxlength="32" placeholder="general" :disabled="submitting" />
        </label>
        <label class="submit-dialog__field">
          <span class="submit-dialog__label">传输方式</span>
          <el-radio-group v-model="form.transport" :disabled="submitting">
            <el-radio value="stdio">stdio（本地进程）</el-radio>
            <el-radio value="http">http（远程服务）</el-radio>
          </el-radio-group>
        </label>
      </div>
      <template v-if="form.transport === 'stdio'">
        <div class="submit-dialog__grid">
          <label class="submit-dialog__field">
            <span class="submit-dialog__label">启动命令（必填）</span>
            <el-input v-model="form.command" placeholder="例如：python" :disabled="submitting" />
          </label>
          <label class="submit-dialog__field">
            <span class="submit-dialog__label">超时（毫秒）</span>
            <el-input-number v-model="form.timeoutMs" :min="1000" :max="600000" :step="1000" :disabled="submitting" />
          </label>
        </div>
        <label class="submit-dialog__field">
          <span class="submit-dialog__label">启动参数（JSON 数组）</span>
          <el-input
            v-model="form.argsText"
            type="textarea"
            :rows="2"
            :disabled="submitting"
            placeholder='["-m", "mcp_servers.maps"]'
          />
        </label>
      </template>
      <div v-else class="submit-dialog__grid">
        <label class="submit-dialog__field">
          <span class="submit-dialog__label">服务地址（必填）</span>
          <el-input v-model="form.url" placeholder="https://example.com/mcp" :disabled="submitting" />
        </label>
        <label class="submit-dialog__field">
          <span class="submit-dialog__label">超时（毫秒）</span>
          <el-input-number v-model="form.timeoutMs" :min="1000" :max="600000" :step="1000" :disabled="submitting" />
        </label>
      </div>
      <label class="submit-dialog__field">
        <span class="submit-dialog__label">
          安装参数定义（JSON 数组：key/label/required/secret/target/defaultValue）
        </span>
        <el-input
          v-model="form.paramsText"
          type="textarea"
          :rows="4"
          :disabled="submitting"
          placeholder='[{"key":"API_KEY","label":"API 密钥","required":true,"secret":true,"target":"env","defaultValue":""}]'
        />
      </label>
      <div class="submit-dialog__grid">
        <label class="submit-dialog__field">
          <span class="submit-dialog__label">版本号{{ editing ? '（需与历史版本不同）' : '' }}</span>
          <el-input v-model="form.version" maxlength="32" placeholder="1.0.0" :disabled="submitting" />
        </label>
        <label class="submit-dialog__field">
          <span class="submit-dialog__label">版本说明</span>
          <el-input v-model="form.changelog" maxlength="200" placeholder="首个版本" :disabled="submitting" />
        </label>
      </div>
      <label v-if="authStore.isAdmin && !editing" class="submit-dialog__field submit-dialog__inline">
        <el-checkbox v-model="form.enabled" :disabled="submitting">创建后立即上架（管理员提交默认审核通过）</el-checkbox>
      </label>
      <p class="submit-dialog__hint">
        {{ authStore.isAdmin
          ? '管理员提交即审核通过；普通用户提交后需等待管理员审核。'
          : '提交后进入待审核队列，审核结果将通过站内通知告知你。' }}
      </p>
    </template>
    <template #footer>
      <el-button :disabled="submitting" @click="close">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="submit">
        {{ editing ? '重新提交' : '提交模板' }}
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.submit-dialog__grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
}

.submit-dialog__field {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-bottom: 12px;
}

.submit-dialog__label {
  color: var(--ah-color-text-secondary, #909399);
  font-size: 13px;
}

.submit-dialog__inline {
  align-items: flex-start;
}

.submit-dialog__hint {
  margin: 8px 0 0;
  color: var(--ah-color-text-secondary, #909399);
  font-size: 12px;
}
</style>
