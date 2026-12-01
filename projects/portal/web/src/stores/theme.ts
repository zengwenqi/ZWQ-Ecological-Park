import { ref, watch } from 'vue';

const STORAGE_KEY = 'portal-theme';

/** true = 深色（站点默认），false = 浅色 */
export const isDark = ref(
  typeof document === 'undefined' || document.documentElement.dataset.theme !== 'light'
);

function apply(dark: boolean): void {
  const root = document.documentElement;
  if (dark) {
    delete root.dataset.theme;
  } else {
    root.dataset.theme = 'light';
  }

  try {
    localStorage.setItem(STORAGE_KEY, dark ? 'dark' : 'light');
  } catch {
    /* 隐私模式下忽略存储失败 */
  }

  document
    .querySelector('meta[name="theme-color"]')
    ?.setAttribute('content', dark ? '#0b0b0f' : '#f7f6f3');
}

watch(isDark, apply, { immediate: true });
