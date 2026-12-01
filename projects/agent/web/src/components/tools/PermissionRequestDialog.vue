<script setup lang="ts">
import { ref, watch } from 'vue'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { createToolPermissionRequest } from '@/api/modules/tools'
import type { ToolPermissionRequest } from '@/types/tool'
import { showApiError } from '@/utils/errorToast'

/**
 * 工具权限申请弹窗：展示目标工具与服务，填写理由后提交。
 * 提交成功后通过 submitted 事件把申请记录回传给父组件做局部状态更新。
 */
const props = defineProps<{
  modelValue: boolean
  serverId: string
  serverName: string
  toolName: string
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
  (e: 'submitted', request: ToolPermissionRequest): void
}>()

const reason = ref('')
const submitting = ref(false)

watch(
  () => props.modelValue,
  (visible) => {
    if (visible) {
      reason.value = ''
    }
  },
)

function close(): void {
  if (submitting.value) return
  emit('update:modelValue', false)
}

async function submit(): Promise<void> {
  if (!reason.value.trim()) {
    ElMessage.warning('请填写申请理由')
    return
  }
  submitting.value = true
  try {
    const request = await createToolPermissionRequest({
      serverId: props.serverId,
      toolName: props.toolName,
      reason: reason.value.trim(),
    })
    ElMessage.success('已提交申请，等待管理员审批')
    emit('submitted', request)
    close()
  } catch (error) {
    showApiError(error, '提交申请失败')
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="申请工具权限"
    width="520px"
    :close-on-click-modal="false"
    :close-on-press-escape="false"
    append-to-body
    @update:model-value="close"
  >
    <div class="request-dialog__target">
      <div class="request-dialog__row">
        <span class="request-dialog__label">工具</span>
        <code class="request-dialog__value">{{ toolName }}</code>
      </div>
      <div class="request-dialog__row">
        <span class="request-dialog__label">服务</span>
        <span class="request-dialog__value">{{ serverName }}</span>
      </div>
    </div>
    <label class="request-dialog__field">
      <span class="request-dialog__label">申请理由（必填）</span>
      <el-input
        v-model="reason"
        type="textarea"
        :rows="4"
        maxlength="500"
        show-word-limit
        :disabled="submitting"
        placeholder="说明业务场景与为什么需要该工具，便于管理员审批"
      />
    </label>
    <p class="request-dialog__tip">提交后会通知全部管理员，审批结果将通过站内通知告知你。</p>
    <template #footer>
      <el-button :disabled="submitting" @click="close">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="submit">提交申请</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.request-dialog__target {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-bottom: 16px;
  padding: 12px;
  border: 1px solid var(--ah-color-border);
  border-radius: 8px;
  background: var(--ah-color-card-muted);
}

.request-dialog__row {
  display: flex;
  align-items: center;
  gap: 12px;
}

.request-dialog__label {
  flex-shrink: 0;
  width: 88px;
  color: var(--ah-color-text-secondary);
  font-size: 13px;
}

.request-dialog__value {
  font-weight: 600;
  word-break: break-all;
}

.request-dialog__field {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.request-dialog__tip {
  margin: 12px 0 0;
  color: var(--ah-color-text-secondary);
  font-size: 12px;
}
</style>
