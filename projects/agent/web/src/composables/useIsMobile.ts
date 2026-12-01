import { ref } from 'vue'

/** 移动端断点，与样式中的 @media (max-width: 768px) 保持一致 */
export const MOBILE_BREAKPOINT = 768

const isMobile = ref(false)
let initialized = false

/**
 * 全应用共享的移动端判定。
 * 只初始化一次媒体查询监听，各处直接使用同一个响应式值。
 */
export function useIsMobile(): typeof isMobile {
  if (typeof window !== 'undefined' && !initialized) {
    initialized = true
    const query = window.matchMedia(`(max-width: ${MOBILE_BREAKPOINT}px)`)
    isMobile.value = query.matches
    query.addEventListener('change', (event) => {
      isMobile.value = event.matches
    })
  }
  return isMobile
}

/** 供非组件上下文（如 ref 初始值）同步读取一次当前视口判定 */
export function isMobileViewport(): boolean {
  return typeof window !== 'undefined' && window.innerWidth <= MOBILE_BREAKPOINT
}
