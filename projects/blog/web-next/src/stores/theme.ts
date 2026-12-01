/**
 * 全站明暗主题状态。
 * 与 index.html 的首帧防闪烁脚本保持同源：dark 时 html[data-theme='dark']，light 时移除该属性。
 * ref 与 DOM 属性双向同步，任何组件改 isDark，全站立即响应。
 */
import { ref, watch } from 'vue';

const STORAGE_KEY = 'theme';

function readInitial(): boolean {
  if (typeof document === 'undefined') return false;
  return document.documentElement.dataset.theme === 'dark';
}

export const isDark = ref(readInitial());

/** 同步写回 DOM 与 localStorage，保证首帧脚本与后续切换一致 */
watch(
  isDark,
  (dark) => {
    if (typeof document === 'undefined') return;
    const root = document.documentElement;
    if (dark) {
      root.dataset.theme = 'dark';
      // Element Plus 的暗色变量走 html.dark，与站点 data-theme 同步
      root.classList.add('dark');
    } else {
      delete root.dataset.theme;
      root.classList.remove('dark');
    }
    try {
      localStorage.setItem(STORAGE_KEY, dark ? 'dark' : 'light');
    } catch {
      // 隐私模式下 localStorage 可能不可用，忽略即可
    }
  },
  { immediate: true }
);

export function toggleTheme(): void {
  isDark.value = !isDark.value;
}

export function setTheme(dark: boolean): void {
  isDark.value = dark;
}
