<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { ElConfigProvider } from 'element-plus/es/components/config-provider/index'
import zhCn from 'element-plus/es/locale/lang/zh-cn'

/**
 * 统一分页器：总数、每页条数、页码、跳页。
 *
 * <p>容器宽度不足时自动收起「每页条数」并压缩页码按钮数量，避免分页条换行挤压表格；
 * 切页与切条数统一抛 {@code change} 事件，调用方只需在回调里更新页码/条数并重新拉取数据。</p>
 */
const props = withDefaults(
  defineProps<{
    /** 数据总条数 */
    total: number
    /** 当前页（从 1 开始） */
    page: number
    /** 每页条数 */
    size: number
    /** 可选每页条数，默认 10/20/50/100 */
    pageSizes?: number[]
    /** 请求进行中时禁用交互，避免重复翻页 */
    disabled?: boolean
    align?: 'start' | 'center' | 'end'
  }>(),
  {
    pageSizes: () => [10, 20, 50, 100],
    disabled: false,
    align: 'end',
  },
)

const emit = defineEmits<{
  (event: 'update:page', page: number): void
  (event: 'update:size', size: number): void
  (event: 'change', payload: { page: number; size: number }): void
}>()

const root = ref<HTMLElement>()
const narrow = ref(false)
let observer: ResizeObserver | null = null

/** 切换每页条数时 el-pagination 会联动重算当前页，忽略这次联动避免重复请求 */
let resizing = false

const layout = computed(() =>
  narrow.value
    ? 'total, prev, pager, next, jumper'
    : 'total, sizes, prev, pager, next, jumper',
)

function handleSizeChange(size: number): void {
  resizing = true
  emit('update:size', size)
  emit('update:page', 1)
  emit('change', { page: 1, size })
  void nextTick(() => {
    resizing = false
  })
}

function handleCurrentChange(page: number): void {
  if (resizing) {
    return
  }
  emit('update:page', page)
  emit('change', { page, size: props.size })
}

onMounted(() => {
  if (!root.value || typeof ResizeObserver === 'undefined') {
    return
  }
  observer = new ResizeObserver((entries) => {
    const width = entries[0]?.contentRect.width ?? 0
    narrow.value = width > 0 && width < 620
  })
  observer.observe(root.value)
})

onBeforeUnmount(() => {
  observer?.disconnect()
  observer = null
})
</script>

<template>
  <div ref="root" class="ah-pager" :class="`ah-pager--${align}`">
    <el-config-provider :locale="zhCn">
      <el-pagination
        :current-page="page"
        :page-size="size"
        :page-sizes="pageSizes"
        :pager-count="narrow ? 5 : 7"
        :total="total"
        :disabled="disabled"
        :small="narrow"
        background
        :layout="layout"
        @size-change="handleSizeChange"
        @current-change="handleCurrentChange"
      />
    </el-config-provider>
  </div>
</template>

<style scoped>
.ah-pager {
  display: flex;
  width: 100%;
  padding-top: var(--ah-space-1);
}

.ah-pager--start {
  justify-content: flex-start;
}

.ah-pager--center {
  justify-content: center;
}

.ah-pager--end {
  justify-content: flex-end;
}

.ah-pager :deep(.el-pagination) {
  flex-wrap: wrap;
  row-gap: var(--ah-space-2);
  column-gap: var(--ah-space-2);
  --el-pagination-button-bg-color: var(--ah-color-card);
  --el-pagination-hover-color: var(--ah-color-brand);
}

/* 统一分页条内部间距，避免默认 margin-left 在换行时错位 */
.ah-pager :deep(.el-pagination > *) {
  margin-left: 0;
}

.ah-pager :deep(.el-pagination__total),
.ah-pager :deep(.el-pagination__jump) {
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text-secondary);
}

.ah-pager :deep(.el-pagination__editor) {
  width: 48px;
}

@media (max-width: 640px) {
  .ah-pager--end {
    justify-content: center;
  }
}
</style>
