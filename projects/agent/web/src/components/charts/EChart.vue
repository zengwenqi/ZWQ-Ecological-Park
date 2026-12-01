<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import * as echarts from 'echarts/core'
import { BarChart, LineChart, PieChart } from 'echarts/charts'
import {
  GridComponent,
  LegendComponent,
  TitleComponent,
  TooltipComponent,
} from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import type { EChartsOption } from 'echarts'

echarts.use([
  BarChart,
  LineChart,
  PieChart,
  GridComponent,
  LegendComponent,
  TitleComponent,
  TooltipComponent,
  CanvasRenderer,
])

const props = withDefaults(defineProps<{ option: EChartsOption; height?: number }>(), {
  height: 280,
})

const container = ref<HTMLDivElement | null>(null)
const chart = shallowRef<ReturnType<typeof echarts.init> | null>(null)
let observer: ResizeObserver | null = null

function render(): void {
  if (!container.value) {
    return
  }
  if (!chart.value) {
    chart.value = echarts.init(container.value)
  }
  chart.value.setOption(props.option, true)
}

onMounted(() => {
  render()
  observer = new ResizeObserver(() => chart.value?.resize())
  if (container.value) {
    observer.observe(container.value)
  }
})

watch(() => props.option, render, { deep: true })

onBeforeUnmount(() => {
  observer?.disconnect()
  observer = null
  chart.value?.dispose()
  chart.value = null
})
</script>

<template>
  <div ref="container" class="echart" :style="{ height: `${height}px` }"></div>
</template>

<style scoped>
.echart {
  width: 100%;
}
</style>
