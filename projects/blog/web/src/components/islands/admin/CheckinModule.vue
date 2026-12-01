<script setup lang="ts">
import { inject, onMounted } from 'vue';
import { useAdminList } from './useAdminList';
import AdminPager from './AdminPager.vue';
import { NOTIFY_KEY } from './types';
import type { CheckinRow } from './types';

const notify = inject(NOTIFY_KEY)!;
const list = useAdminList<CheckinRow>('checkins', '打卡', notify);

function when(value: string) {
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return date.toLocaleString('zh-CN', { hour12: false });
}

onMounted(list.fetch);
</script>

<template>
  <section class="a-module">
    <div class="a-toolbar">
      <form class="a-search" @submit.prevent="list.search()">
        <input v-model="list.keyword.value" type="search" placeholder="搜索昵称（服务端过滤）" />
        <button type="submit">搜索</button>
      </form>
      <button type="button" class="a-btn-ghost" @click="list.fetch()">刷新</button>
    </div>

    <div v-if="list.loading.value" class="a-empty">加载中…</div>
    <div v-else-if="list.failed.value" class="a-empty">
      加载失败，<button type="button" class="a-link" @click="list.fetch()">重试</button>
    </div>
    <div v-else-if="!list.rows.value.length" class="a-empty">
      {{ list.keyword.value.trim() ? '没有匹配结果，换个昵称试试' : '还没有打卡记录' }}
    </div>

    <template v-else>
      <div class="a-table a-grid-checkins">
        <div class="a-row a-row-head">
          <span class="a-cell">昵称</span>
          <span class="a-cell">访客</span>
          <span class="a-cell">打卡日</span>
          <span class="a-cell">连续</span>
          <span class="a-cell">备注</span>
          <span class="a-cell">记录时间</span>
        </div>
        <div v-for="row in list.rows.value" :key="row.id" class="a-row">
          <span class="a-cell a-cell-nick">{{ row.nickname || '匿名' }}</span>
          <span class="a-cell a-cell-dim">{{ row.visitorId.slice(0, 8) }}</span>
          <span class="a-cell">{{ row.checkinDate }}</span>
          <span class="a-cell">{{ row.streak ? `${row.streak} 天` : '—' }}</span>
          <span class="a-cell a-cell-content">
            <span class="a-clamp" :title="row.note ?? ''">{{ row.note || '—' }}</span>
          </span>
          <span class="a-cell a-cell-time">{{ when(row.createdAt) }}</span>
        </div>
      </div>

      <AdminPager
        :total="list.total.value"
        :page="list.page.value"
        :pages="list.pages.value"
        :size="list.size.value"
        @go="list.goPage"
        @size="list.setSize"
      />
    </template>
  </section>
</template>
