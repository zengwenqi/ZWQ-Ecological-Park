<script setup lang="ts">
import { computed } from 'vue';
import { useRoute } from 'vue-router';

/**
 * 食记内部导航：广场 / 地图 / 我的空间 / 相册。
 * 四个页面共用一条吸附在顶栏下方的胶囊条，滚动时保持可见。
 */
const route = useRoute();

const links = [
  { to: '/food', label: '广场', hint: '大家的记录' },
  { to: '/food/map', label: '地图', hint: '店铺分布' },
  { to: '/food/mine', label: '我的空间', hint: '推荐 / 踩雷 / 待打卡' },
  { to: '/food/album', label: '相册', hint: '所有影像' }
];

const active = computed(() => route.path.replace(/\/+$/, '') || '/food');
</script>

<template>
  <nav class="food-nav" aria-label="食记导航">
    <span class="brand" aria-hidden="true">
      <svg viewBox="0 0 24 24" width="14" height="14">
        <path d="M6 3v8a3 3 0 0 0 3 3v7M6 3v6M9 3v6M17 3c-1.4 2-2 4-2 6 0 1.6.8 2.6 2 3v9"
          fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" />
      </svg>
    </span>
    <RouterLink
      v-for="link in links"
      :key="link.to"
      :to="link.to"
      class="tab"
      :class="{ on: active === link.to }"
      :aria-current="active === link.to ? 'page' : undefined"
    >
      {{ link.label }}
      <em>{{ link.hint }}</em>
    </RouterLink>
  </nav>
</template>

<style scoped>
.food-nav {
  position: sticky;
  top: calc(var(--header-h) + 2px);
  z-index: 24;
  display: flex;
  align-items: center;
  gap: 4px;
  width: fit-content;
  max-width: 100%;
  margin: 0 0 var(--sp-4);
  padding: 5px 8px 5px 6px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: color-mix(in srgb, var(--surface) 86%, transparent);
  backdrop-filter: blur(14px) saturate(1.1);
  box-shadow: var(--shadow-1);
  overflow-x: auto;
  scrollbar-width: none;
}

.food-nav::-webkit-scrollbar {
  display: none;
}

.brand {
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  flex: 0 0 auto;
  margin-right: 2px;
  border-radius: 50%;
  background: linear-gradient(135deg, rgba(217, 119, 87, 0.18), rgba(192, 92, 54, 0.08));
  color: #c05c36;
}

.tab {
  display: inline-flex;
  align-items: baseline;
  gap: 5px;
  padding: 6px 13px;
  border-radius: var(--radius-full);
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 12.5px;
  text-decoration: none;
  white-space: nowrap;
  transition: background 160ms linear, color 160ms linear, box-shadow 200ms var(--ease-out);
}

.tab em {
  font-style: normal;
  font-size: 10px;
  opacity: 0.62;
}

.tab:hover {
  background: var(--surface-2);
  color: var(--ink-2);
}

.tab.on {
  background: var(--surface);
  color: var(--ink);
  box-shadow: inset 0 0 0 1px var(--line), 0 2px 8px -4px rgba(0, 0, 0, 0.2);
}

.tab.on em {
  color: #c05c36;
  opacity: 1;
}

@media (max-width: 640px) {
  .tab em {
    display: none;
  }
  .food-nav {
    width: 100%;
  }
}
</style>
