<script setup lang="ts">
import * as echarts from 'echarts';
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { call, message } from './useAdminAuth';
import type { ChartsView, StatsView } from './types';

const emit = defineEmits<{
  (
    e: 'jump',
    module: 'interaction' | 'music' | 'articles' | 'playlists' | 'checkins' | 'food',
    status?: number | string,
    tab?: 'comments' | 'barrage' | 'moments'
  ): void;
}>();

const stats = ref<StatsView | null>(null);
const charts = ref<ChartsView | null>(null);
const loading = ref(false);
const failed = ref(false);

async function load() {
  loading.value = true;
  failed.value = false;
  try {
    const [summary, chart] = await Promise.all([
      call('/blog/v1/admin/stats') as Promise<StatsView>,
      call('/blog/v1/admin/stats/charts') as Promise<ChartsView>
    ]);
    stats.value = summary;
    charts.value = chart;
  } catch (e) {
    failed.value = true;
    console.warn(message(e, '概览加载失败'));
  } finally {
    loading.value = false;
  }
}

onMounted(load);

function num(value: number | undefined) {
  return loading.value || !stats.value ? '—' : value;
}

/* ---------- echarts 可视化：黑白灰、高对比 ---------- */

const trendEl = ref<HTMLDivElement | null>(null);
const donutEl = ref<HTMLDivElement | null>(null);
const rankArticleEl = ref<HTMLDivElement | null>(null);
const rankMusicEl = ref<HTMLDivElement | null>(null);
const rankFoodEl = ref<HTMLDivElement | null>(null);

const instances: ReturnType<typeof echarts.init>[] = [];
const resizeAll = () => instances.forEach((chart) => chart.resize());

const SERIES = [
  { key: 'articles', label: '文章' },
  { key: 'musicTracks', label: '曲目' },
  { key: 'moments', label: '动态' },
  { key: 'foodCheckins', label: '食记' }
] as const;

const GRAYS = ['#141414', '#575757', '#9a9a9a', '#cfcfcf'];
const PIE_GRAYS = ['#141414', '#3f3f3f', '#646464', '#898989', '#adadad', '#cccccc', '#e6e6e6'];
const MONO = 'ui-monospace, SFMono-Regular, Menlo, Consolas, monospace';

/** 从当前主题读取黑白灰令牌，深浅模式下都能看清 */
function palette() {
  const css = getComputedStyle(document.documentElement);
  const v = (name: string, fallback: string) => css.getPropertyValue(name).trim() || fallback;
  return {
    ink: v('--ink', '#141414'),
    ink2: v('--ink-2', '#555'),
    ink3: v('--ink-3', '#999'),
    line: v('--line', '#e4e0da'),
    surface: v('--surface', '#fffefb'),
    text: v('--ink-2', '#555')
  };
}

function mount(el: HTMLDivElement | null, option: echarts.EChartsCoreOption) {
  if (!el) return;
  const chart = echarts.init(el);
  chart.setOption(option);
  instances.push(chart);
}

/* 近 7 日趋势：分组柱状 */
function renderTrend(c: ReturnType<typeof palette>) {
  const data = charts.value;
  if (!data) return;
  mount(trendEl.value, {
    color: GRAYS,
    tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' } },
    legend: {
      top: 0,
      right: 0,
      icon: 'rect',
      itemWidth: 10,
      itemHeight: 10,
      itemGap: 14,
      textStyle: { color: c.text, fontSize: 11 }
    },
    grid: { left: 6, right: 6, top: 34, bottom: 0, containLabel: true },
    xAxis: {
      type: 'category',
      data: data.daily.map((d) => d.date.slice(5).replace('-', '/')),
      axisLine: { lineStyle: { color: c.line } },
      axisTick: { show: false },
      axisLabel: { color: c.text, fontSize: 11, fontFamily: MONO }
    },
    yAxis: {
      type: 'value',
      minInterval: 1,
      splitLine: { lineStyle: { color: c.line } },
      axisLabel: { color: c.text, fontSize: 11 }
    },
    series: SERIES.map((s) => ({
      name: s.label,
      type: 'bar',
      barWidth: 10,
      itemStyle: { borderRadius: [2, 2, 0, 0] },
      data: data.daily.map((d) => Number(d[s.key] ?? 0))
    }))
  });
}

/* 内容构成：环形图 */
function renderDonut(c: ReturnType<typeof palette>) {
  const data = charts.value;
  if (!data) return;
  const comp = data.composition;
  const entries = [
    { label: '动态', value: comp.moments },
    { label: '评论', value: comp.comments },
    { label: '弹幕', value: comp.barrages },
    { label: '文章', value: comp.articles },
    { label: '曲目', value: comp.musicTracks },
    { label: '歌单', value: comp.playlists },
    { label: '食记', value: comp.foodCheckins }
  ];
  const valueMap = new Map(entries.map((item) => [item.label, item.value]));
  mount(donutEl.value, {
    color: PIE_GRAYS,
    tooltip: { trigger: 'item', formatter: '{b}：{c}（{d}%）' },
    legend: {
      orient: 'vertical',
      right: 0,
      top: 'center',
      itemWidth: 10,
      itemHeight: 10,
      itemGap: 10,
      textStyle: { color: c.text, fontSize: 11 },
      formatter: (name: string) => `${name} · ${valueMap.get(name) ?? 0}`
    },
    series: [
      {
        type: 'pie',
        radius: ['55%', '82%'],
        center: ['30%', '50%'],
        avoidLabelOverlap: true,
        label: { show: false },
        labelLine: { show: false },
        itemStyle: { borderColor: c.surface, borderWidth: 2 },
        emphasis: { scaleSize: 4 },
        data: entries.map((item, i) => ({
          name: item.label,
          value: item.value,
          // 后几档浅灰切片加斜纹贴纸，避免和底色混在一起
          itemStyle:
            i >= 4
              ? {
                  decal: {
                    symbol: 'line',
                    rotation: Math.PI / 4,
                    symbolSize: 1.4,
                    dashArrayX: [3, 3],
                    dashArrayY: [2, 6]
                  }
                }
              : undefined
        }))
      }
    ]
  });
}

/* 热门榜单：横向条形 */
interface RankDatum {
  name: string;
  value: number;
  unit: string;
  sub: string;
}

function renderRank(
  el: HTMLDivElement | null,
  list: RankDatum[],
  c: ReturnType<typeof palette>,
  style: 'solid' | 'decal' | 'light'
) {
  if (!el || !list.length) return;
  const itemStyle =
    style === 'solid'
      ? { color: c.ink }
      : style === 'decal'
        ? {
            color: c.ink2,
            decal: { symbol: 'line', rotation: Math.PI / 4, symbolSize: 1.2, dashArrayX: [2, 4], dashArrayY: [2, 6] }
          }
        : { color: c.ink3 };
  mount(el, {
    grid: { left: 4, right: 56, top: 6, bottom: 6, containLabel: true },
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'shadow' },
      formatter: (params: unknown) => {
        const list0 = Array.isArray(params) ? params[0] : params;
        const hit = list0 as { dataIndex?: number } | undefined;
        const datum = hit?.dataIndex !== undefined ? list[hit.dataIndex] : null;
        return datum ? `${datum.name}<br/>${datum.sub}` : '';
      }
    },
    xAxis: {
      type: 'value',
      axisLabel: { show: false },
      splitLine: { show: false },
      axisLine: { show: false },
      axisTick: { show: false }
    },
    yAxis: {
      type: 'category',
      inverse: true,
      data: list.map((item) => item.name),
      axisLine: { lineStyle: { color: c.line } },
      axisTick: { show: false },
      axisLabel: { color: c.text, fontSize: 11, width: 96, overflow: 'truncate' }
    },
    series: [
      {
        type: 'bar',
        barWidth: 12,
        itemStyle: { borderRadius: [0, 6, 6, 0], ...itemStyle },
        label: {
          show: true,
          position: 'right',
          color: c.text,
          fontSize: 10.5,
          fontFamily: MONO,
          formatter: (p: { dataIndex: number }) => `${list[p.dataIndex].value} ${list[p.dataIndex].unit}`
        },
        data: list.map((item) => item.value)
      }
    ]
  });
}

function renderAll() {
  instances.splice(0).forEach((chart) => chart.dispose());
  const data = charts.value;
  if (!data) return;
  const c = palette();
  renderTrend(c);
  renderDonut(c);
  renderRank(
    rankArticleEl.value,
    data.topArticles.map((item) => ({
      name: item.title,
      value: item.viewCount,
      unit: '阅读',
      sub: `♥ ${item.likeCount} 点赞`
    })),
    c,
    'solid'
  );
  renderRank(
    rankMusicEl.value,
    data.topMusic.map((item) => ({
      name: item.title,
      value: item.playCount,
      unit: '播放',
      sub: `♥ ${item.likeCount} 点赞 · ${item.artist || '未知'}`
    })),
    c,
    'decal'
  );
  renderRank(
    rankFoodEl.value,
    data.topFood.map((item) => ({
      name: item.spotName,
      value: item.likeCount,
      unit: '赞',
      sub: `◐ ${item.viewCount} 阅读 · ${item.authorName}`
    })),
    c,
    'light'
  );
}

watch(charts, () => void nextTick(renderAll));

onMounted(() => {
  window.addEventListener('resize', resizeAll);
  void load();
});

onBeforeUnmount(() => {
  window.removeEventListener('resize', resizeAll);
  instances.splice(0).forEach((chart) => chart.dispose());
});
</script>

<template>
  <section class="a-stats">
    <div v-if="failed" class="a-empty">
      概览加载失败，
      <button type="button" class="a-link" @click="load">重试</button>
    </div>

    <div v-else class="a-stat-grid">
      <button type="button" class="a-stat-card" @click="emit('jump', 'interaction', undefined, 'moments')">
        <span class="a-stat-num">{{ num(stats?.moments) }}</span>
        <span class="a-stat-label">动态</span>
        <span
          v-if="stats?.hiddenMoments"
          class="a-stat-sub"
          @click.stop="emit('jump', 'interaction', 0, 'moments')"
        >隐藏 {{ stats.hiddenMoments }} 条</span>
      </button>

      <button type="button" class="a-stat-card" @click="emit('jump', 'interaction', undefined, 'comments')">
        <span class="a-stat-num">{{ num(stats?.comments) }}</span>
        <span class="a-stat-label">评论</span>
        <span
          v-if="stats?.hiddenComments"
          class="a-stat-sub"
          @click.stop="emit('jump', 'interaction', 0, 'comments')"
        >隐藏 {{ stats.hiddenComments }} 条</span>
      </button>

      <button type="button" class="a-stat-card" @click="emit('jump', 'interaction', undefined, 'barrage')">
        <span class="a-stat-num">{{ num(stats?.barrages) }}</span>
        <span class="a-stat-label">弹幕</span>
        <span
          v-if="stats?.hiddenBarrages"
          class="a-stat-sub"
          @click.stop="emit('jump', 'interaction', 0, 'barrage')"
        >隐藏 {{ stats.hiddenBarrages }} 条</span>
      </button>

      <button type="button" class="a-stat-card" @click="emit('jump', 'articles')">
        <span class="a-stat-num">{{ num(stats?.articles) }}</span>
        <span class="a-stat-label">文章</span>
        <span
          v-if="stats?.pendingArticles"
          class="a-stat-sub"
          @click.stop="emit('jump', 'articles', 'review')"
        >待审 {{ stats.pendingArticles }} 篇</span>
      </button>

      <button type="button" class="a-stat-card" @click="emit('jump', 'music')">
        <span class="a-stat-num">{{ num(stats?.musicTracks) }}</span>
        <span class="a-stat-label">曲库</span>
        <span
          v-if="stats?.pendingMusic"
          class="a-stat-sub"
          @click.stop="emit('jump', 'music', 0)"
        >待审 {{ stats.pendingMusic }} 首</span>
      </button>

      <button type="button" class="a-stat-card" @click="emit('jump', 'playlists')">
        <span class="a-stat-num">{{ num(stats?.playlists) }}</span>
        <span class="a-stat-label">歌单</span>
      </button>

      <button type="button" class="a-stat-card" @click="emit('jump', 'food')">
        <span class="a-stat-num">{{ num(stats?.foodCheckins) }}</span>
        <span class="a-stat-label">食记</span>
      </button>

      <button type="button" class="a-stat-card" @click="emit('jump', 'checkins')">
        <span class="a-stat-num">{{ num(stats?.checkins) }}</span>
        <span class="a-stat-label">打卡</span>
      </button>

      <div class="a-stat-card a-stat-plain">
        <span class="a-stat-num">{{ num(stats?.likes) }}</span>
        <span class="a-stat-label">点赞</span>
      </div>

      <div class="a-stat-card a-stat-plain">
        <span class="a-stat-num">{{ num(stats?.follows) }}</span>
        <span class="a-stat-label">关注</span>
      </div>

      <button type="button" class="a-stat-card a-stat-plain" title="刷新概览" @click="load">
        <span class="a-stat-num">{{ loading ? '…' : '↻' }}</span>
        <span class="a-stat-label">刷新概览</span>
      </button>
    </div>

    <p class="a-stats-tip">数字点击可直接进入对应模块；「隐藏 N 条」「待审 N」进入该模块对应的筛选。</p>

    <!-- 可视化区：趋势 + 构成 -->
    <div class="chart-grid" v-if="charts">
      <div class="chart-card chart-wide">
        <header class="chart-head">
          <h3>近 7 日新增趋势</h3>
          <span class="chart-note">悬停看明细</span>
        </header>
        <div ref="trendEl" class="chart-body"></div>
      </div>

      <div class="chart-card">
        <header class="chart-head">
          <h3>内容构成</h3>
          <span class="chart-note">全站累计</span>
        </header>
        <div ref="donutEl" class="chart-body"></div>
      </div>
    </div>

    <!-- 热门榜单 -->
    <div class="chart-grid chart-grid-rank" v-if="charts">
      <div class="chart-card">
        <header class="chart-head">
          <h3>热门文章 TOP 5</h3>
          <span class="chart-note">按阅读量</span>
        </header>
        <div v-if="charts.topArticles.length" ref="rankArticleEl" class="chart-body-rank"></div>
        <div v-else class="chart-empty">暂无已发布文章</div>
      </div>

      <div class="chart-card">
        <header class="chart-head">
          <h3>热门曲目 TOP 5</h3>
          <span class="chart-note">按播放量</span>
        </header>
        <div v-if="charts.topMusic.length" ref="rankMusicEl" class="chart-body-rank"></div>
        <div v-else class="chart-empty">暂无已发布曲目</div>
      </div>

      <div class="chart-card">
        <header class="chart-head">
          <h3>热门食记 TOP 5</h3>
          <span class="chart-note">按点赞量</span>
        </header>
        <div v-if="charts.topFood.length" ref="rankFoodEl" class="chart-body-rank"></div>
        <div v-else class="chart-empty">暂无公开食记</div>
      </div>
    </div>
  </section>
</template>
