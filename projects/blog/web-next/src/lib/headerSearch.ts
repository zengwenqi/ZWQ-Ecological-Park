/**
 * 顶栏搜索浮层的全局状态：任意页面都能唤起（首页 hero 搜索、顶栏图标等）。
 */
import { ref } from 'vue';

export const searchOpen = ref(false);
export const searchQuery = ref('');

/** 打开浮层，可带初始词 */
export function openSearch(query = '') {
  searchQuery.value = query;
  searchOpen.value = true;
}

export function closeSearch() {
  searchOpen.value = false;
}
