<script setup lang="ts">
import { computed, ref } from 'vue';
import ListModule from './ListModule.vue';
import type { InteractionTab } from './types';

const props = defineProps<{
  presetTab: InteractionTab;
  presetStatus: number | null;
}>();

const tab = ref<InteractionTab>(props.presetTab);
const status = ref<number | null>(props.presetStatus);

const TABS: { key: InteractionTab; label: string }[] = [
  { key: 'comments', label: '评论' },
  { key: 'barrage', label: '弹幕' },
  { key: 'moments', label: '动态' }
];

const HINTS: Record<InteractionTab, string> = {
  comments: '文章与动态下的留言，可按展示状态筛选、隐藏或删除。',
  barrage: '全站飘过的弹幕，隐藏后立即从前台消失。',
  moments: '用户发布的动态与图片，支持隐藏与删除。'
};

const hint = computed(() => HINTS[tab.value]);

function switchTab(next: InteractionTab) {
  tab.value = next;
  status.value = null;
}
</script>

<template>
  <section class="a-module">
    <div class="a-tabs">
      <button
        v-for="item in TABS"
        :key="item.key"
        type="button"
        :class="{ active: tab === item.key }"
        @click="switchTab(item.key)"
      >{{ item.label }}</button>
    </div>
    <p class="a-module-hint">{{ hint }}</p>

    <ListModule
      :key="`${tab}-${status ?? 'all'}`"
      :module="tab"
      :preset-status="status"
    />
  </section>
</template>
