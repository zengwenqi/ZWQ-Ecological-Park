<script setup lang="ts">
import { computed, inject, onMounted, ref } from 'vue';
import { useAdminList } from './useAdminList';
import AdminPager from './AdminPager.vue';
import { NOTIFY_KEY } from './types';
import type { BarrageRow, CommentRow, MomentRow } from './types';

const props = defineProps<{
  module: 'comments' | 'barrage' | 'moments';
  presetStatus: number | null;
}>();

const notify = inject(NOTIFY_KEY)!;

const MODULE_META = {
  comments: { label: '评论', path: 'comments', placeholder: '搜索内容或昵称' },
  barrage: { label: '弹幕', path: 'barrage', placeholder: '搜索弹幕内容或昵称' },
  moments: { label: '动态', path: 'moments', placeholder: '搜索动态内容' }
} as const;
const meta = MODULE_META[props.module];

type Row = CommentRow | BarrageRow | MomentRow;
const list = useAdminList<Row>(meta.path, meta.label, notify);

const asComment = (row: Row) => row as CommentRow;
const asBarrage = (row: Row) => row as BarrageRow;
const asMoment = (row: Row) => row as MomentRow;

const allChecked = computed(() => list.rows.value.length > 0 && list.selectedCount.value === list.rows.value.length);

const emptyText = computed(() => {
  if (list.hasFilters()) {
    if (list.keyword.value.trim()) return '没有匹配结果，换个关键词试试';
    if (list.status.value === 0) return '该筛选下没有隐藏内容';
    return '没有展示中的内容';
  }
  return '暂无数据';
});

function when(value: string) {
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return date.toLocaleString('zh-CN', { hour12: false });
}

function whereOf(row: Row) {
  if (props.module === 'comments') {
    const comment = asComment(row);
    return `${comment.targetType === 'article' ? '文章' : '动态'} · ${comment.targetId.slice(0, 10)}`;
  }
  if (props.module === 'barrage') return '全站弹幕';
  const moment = asMoment(row);
  return moment.visitorId ? `访客 ${moment.visitorId.slice(0, 8)}` : '匿名动态';
}

// 两步删除：第一次点击武装确认态，3 秒内再点才执行
const confirmId = ref('');
let confirmTimer: ReturnType<typeof setTimeout> | null = null;

function removeFlow(row: Row) {
  if (confirmId.value === row.id) {
    if (confirmTimer) clearTimeout(confirmTimer);
    confirmId.value = '';
    list.remove(row);
    return;
  }
  confirmId.value = row.id;
  if (confirmTimer) clearTimeout(confirmTimer);
  confirmTimer = setTimeout(() => {
    confirmId.value = '';
  }, 3000);
}

const batchArmed = ref(false);
let batchTimer: ReturnType<typeof setTimeout> | null = null;

function batchDeleteFlow() {
  if (batchArmed.value) {
    if (batchTimer) clearTimeout(batchTimer);
    batchArmed.value = false;
    list.batchDelete();
    return;
  }
  batchArmed.value = true;
  if (batchTimer) clearTimeout(batchTimer);
  batchTimer = setTimeout(() => {
    batchArmed.value = false;
  }, 3000);
}

onMounted(() => {
  if (props.presetStatus === 0 || props.presetStatus === 1) {
    list.status.value = props.presetStatus;
  }
  list.fetch();
});
</script>

<template>
  <section class="a-module">
    <div class="a-toolbar">
      <div class="a-chips">
        <button type="button" :class="{ active: list.status.value === null }" @click="list.setStatus(null)">全部</button>
        <button type="button" :class="{ active: list.status.value === 1 }" @click="list.setStatus(1)">展示中</button>
        <button type="button" :class="{ active: list.status.value === 0 }" @click="list.setStatus(0)">已隐藏</button>
      </div>
      <form class="a-search" @submit.prevent="list.search()">
        <input v-model="list.keyword.value" type="search" :placeholder="meta.placeholder" />
        <button type="submit">搜索</button>
      </form>
      <button type="button" class="a-btn-ghost" @click="list.fetch()">刷新</button>
    </div>

    <div v-if="list.loading.value" class="a-empty">加载中…</div>
    <div v-else-if="list.failed.value" class="a-empty">
      加载失败，<button type="button" class="a-link" @click="list.fetch()">重试</button>
    </div>
    <div v-else-if="!list.rows.value.length" class="a-empty">{{ emptyText }}</div>

    <template v-else>
      <div class="a-table" :class="`a-grid-${module}`">
        <div class="a-row a-row-head">
          <span class="a-cell a-cell-check">
            <input type="checkbox" :checked="allChecked" aria-label="全选" @change="list.selectAll(($event.target as HTMLInputElement).checked)" />
          </span>
          <template v-if="module === 'comments'">
            <span class="a-cell">昵称</span>
            <span class="a-cell">内容</span>
            <span class="a-cell">位置</span>
            <span class="a-cell">时间</span>
            <span class="a-cell">IP</span>
          </template>
          <template v-else-if="module === 'barrage'">
            <span class="a-cell">昵称</span>
            <span class="a-cell a-cell-dot">色</span>
            <span class="a-cell">内容</span>
            <span class="a-cell">时间</span>
          </template>
          <template v-else>
            <span class="a-cell">内容</span>
            <span class="a-cell">心情</span>
            <span class="a-cell">时间</span>
          </template>
          <span class="a-cell a-cell-ops">操作</span>
        </div>

        <div
          v-for="row in list.rows.value"
          :key="row.id"
          class="a-row"
          :class="{ 'a-row-hidden': row.status === 0 }"
        >
          <span class="a-cell a-cell-check">
            <input type="checkbox" :checked="list.selected.value.has(row.id)" @change="list.toggleSelect(row.id)" />
          </span>

          <template v-if="module === 'comments'">
            <span class="a-cell a-cell-nick">{{ asComment(row).nickname || '匿名' }}</span>
            <span class="a-cell a-cell-content">
              <span class="a-clamp" :title="asComment(row).content">{{ asComment(row).content }}</span>
              <span v-if="row.status === 0" class="a-badge">已隐藏</span>
            </span>
            <span class="a-cell a-cell-dim">{{ whereOf(row) }}</span>
            <span class="a-cell a-cell-time">{{ when(row.createdAt) }}</span>
            <span class="a-cell a-cell-dim">{{ asComment(row).ip || '—' }}</span>
          </template>

          <template v-else-if="module === 'barrage'">
            <span class="a-cell a-cell-nick">{{ asBarrage(row).nickname || '匿名' }}</span>
            <span class="a-cell a-cell-dot"><i class="a-dot" :style="{ background: asBarrage(row).color || '#c9c9c9' }"></i></span>
            <span class="a-cell a-cell-content">
              <span class="a-clamp" :title="asBarrage(row).content">{{ asBarrage(row).content }}</span>
              <span v-if="row.status === 0" class="a-badge">已隐藏</span>
            </span>
            <span class="a-cell a-cell-time">{{ when(row.createdAt) }}</span>
          </template>

          <template v-else>
            <span class="a-cell a-cell-content">
              <span class="a-clamp" :title="asMoment(row).content">{{ asMoment(row).content }}</span>
              <span v-if="row.status === 0" class="a-badge">已隐藏</span>
              <span v-if="asMoment(row).images?.length" class="a-thumbs">
                <img
                  v-for="(img, i) in asMoment(row).images.slice(0, 3)"
                  :key="i"
                  :src="img"
                  class="a-thumb"
                  alt=""
                  loading="lazy"
                />
              </span>
            </span>
            <span class="a-cell a-cell-dim">{{ asMoment(row).mood || '—' }}</span>
            <span class="a-cell a-cell-time">{{ when(row.createdAt) }}</span>
          </template>

          <span class="a-cell a-cell-ops">
            <button
              type="button"
              class="a-btn-ghost"
              :disabled="list.busyId.value === row.id"
              @click="list.toggleStatus(row)"
            >{{ row.status === 1 ? '隐藏' : '恢复' }}</button>
            <button
              type="button"
              class="a-btn-danger"
              :class="{ armed: confirmId === row.id }"
              :disabled="list.busyId.value === row.id"
              @click="removeFlow(row)"
            >{{ confirmId === row.id ? '确认删除?' : '删除' }}</button>
          </span>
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

    <div v-if="list.selectedCount.value" class="a-batch">
      <span class="a-batch-count">已选 {{ list.selectedCount.value }} 条</span>
      <button type="button" class="a-btn-ghost" @click="list.batchStatus(0)">隐藏</button>
      <button type="button" class="a-btn-ghost" @click="list.batchStatus(1)">恢复</button>
      <button type="button" class="a-btn-danger" :class="{ armed: batchArmed }" @click="batchDeleteFlow">
        {{ batchArmed ? '确认删除?' : '删除' }}
      </button>
      <button type="button" class="a-btn-ghost" @click="list.selectAll(false)">取消选择</button>
    </div>
  </section>
</template>
