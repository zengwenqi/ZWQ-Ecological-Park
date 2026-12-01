import { ref } from 'vue'

const visible = ref(false)

/**
 * 全局搜索面板的开合状态，供顶栏入口与快捷键共享。
 */
export function useGlobalSearch() {
  function open(): void {
    visible.value = true
  }

  function close(): void {
    visible.value = false
  }

  function toggle(): void {
    visible.value = !visible.value
  }

  return { visible, open, close, toggle }
}
