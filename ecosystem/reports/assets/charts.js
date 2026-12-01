// 开发者生态圈规划报告图表
(function () {
  var style = getComputedStyle(document.documentElement);
  var accent = style.getPropertyValue('--accent').trim() || '#4B36FF';
  var accent2 = style.getPropertyValue('--accent2').trim() || '#FF5A3C';
  var ink = style.getPropertyValue('--ink').trim() || '#12100E';
  var muted = style.getPropertyValue('--muted').trim() || '#6B645C';
  var rule = style.getPropertyValue('--rule').trim() || '#E4DFD7';
  var bg2 = style.getPropertyValue('--bg2').trim() || '#FFFFFF';

  var tooltipBase = {
    appendToBody: true,
    backgroundColor: bg2,
    borderColor: rule,
    textStyle: { color: ink, fontSize: 12 },
    extraCssText: 'box-shadow:0 8px 24px rgba(18,16,14,.1);border-radius:8px;'
  };

  function axisBase() {
    return {
      axisLine: { lineStyle: { color: rule } },
      axisTick: { show: false },
      splitLine: { lineStyle: { color: rule, type: 'dashed' } },
      axisLabel: { color: muted, fontSize: 12 }
    };
  }

  // ---------- 图 1：生态圈角色矩阵 ----------
  var matrixEl = document.getElementById('chart-matrix');
  if (matrixEl && window.echarts) {
    var matrix = echarts.init(matrixEl, null, { renderer: 'svg' });
    matrix.setOption({
      animation: false,
      tooltip: Object.assign({ trigger: 'item' }, tooltipBase, {
        formatter: function (p) {
          return '<strong>' + p.data.name + '</strong><br/>表达浓度：' + p.value[0] + ' / 10<br/>交互强度：' + p.value[1] + ' / 10<br/>' + p.data.note;
        }
      }),
      grid: { left: 58, right: 60, top: 44, bottom: 58 },
      xAxis: Object.assign({}, axisBase(), {
        name: '表达浓度（视觉 / 排版 / 叙事）→',
        nameLocation: 'middle',
        nameGap: 34,
        nameTextStyle: { color: muted, fontSize: 11.5 },
        min: 0, max: 10
      }),
      yAxis: Object.assign({}, axisBase(), {
        name: '交互强度 →',
        nameLocation: 'middle',
        nameGap: 40,
        nameTextStyle: { color: muted, fontSize: 11.5 },
        min: 0, max: 10
      }),
      series: [{
        type: 'scatter',
        symbolSize: 24,
        label: {
          show: true,
          position: 'right',
          distance: 14,
          formatter: function (p) { return p.data.name; },
          color: ink,
          fontSize: 12,
          fontWeight: 600
        },
        data: [
          { name: '生态门户 Hub', value: [7.6, 5.2], note: '项目索引 + 个人叙事 + 统一入口', itemStyle: { color: accent } },
          { name: '博客', value: [9.4, 4.2], note: '审美表达 + 内容沉淀 + 技术试验', itemStyle: { color: accent } },
          { name: '实验室 / 实验页', value: [8.6, 8.2], note: '动效与交互试验场，可随时下线', itemStyle: { color: accent2 } },
          { name: 'Agent 项目', value: [3.6, 9.6], note: '强交互、重工程、低频访问', itemStyle: { color: accent2 } }
        ],
        markLine: {
          silent: true,
          symbol: 'none',
          lineStyle: { color: rule, type: 'dashed', width: 1 },
          label: { show: false },
          data: [{ xAxis: 5 }, { yAxis: 5 }]
        }
      }]
    });
    window.addEventListener('resize', function () { matrix.resize(); });
  }

  // ---------- 图 2：博客技术选型对比 ----------
  var blogEl = document.getElementById('chart-blogstack');
  if (blogEl && window.echarts) {
    var blog = echarts.init(blogEl, null, { renderer: 'svg' });
    blog.setOption({
      animation: false,
      tooltip: Object.assign({ trigger: 'axis', axisPointer: { type: 'shadow' } }, tooltipBase),
      legend: {
        bottom: 0,
        icon: 'roundRect',
        itemWidth: 10,
        itemHeight: 10,
        textStyle: { color: muted, fontSize: 12 }
      },
      grid: { left: 70, right: 28, top: 24, bottom: 64 },
      xAxis: Object.assign({}, axisBase(), {
        type: 'category',
        data: ['Astro', 'Next.js', 'Hugo', '自研 Vue'],
        splitLine: { show: false },
        axisLabel: { color: ink, fontSize: 12, fontWeight: 600 }
      }),
      yAxis: Object.assign({}, axisBase(), {
        type: 'value',
        min: 0,
        max: 5,
        interval: 1,
        name: '评分（1–5）',
        nameTextStyle: { color: muted, fontSize: 11.5 }
      }),
      series: [
        {
          name: '可塑性（内容模型 / 布局扩展）',
          type: 'bar',
          barGap: '12%',
          itemStyle: { color: accent, borderRadius: [3, 3, 0, 0] },
          data: [5, 4, 3, 4]
        },
        {
          name: '视觉与动效上限',
          type: 'bar',
          itemStyle: { color: accent + '99', borderRadius: [3, 3, 0, 0] },
          data: [5, 5, 2.5, 4.5]
        },
        {
          name: '交互能力',
          type: 'bar',
          itemStyle: { color: accent2, borderRadius: [3, 3, 0, 0] },
          data: [4, 5, 2, 5]
        },
        {
          name: 'SEO 与首屏',
          type: 'bar',
          itemStyle: { color: accent2 + '99', borderRadius: [3, 3, 0, 0] },
          data: [5, 4, 5, 1]
        }
      ]
    });
    window.addEventListener('resize', function () { blog.resize(); });
  }

  // ---------- 图 3：身份方案评分雷达 ----------
  var radarEl = document.getElementById('chart-radar');
  if (radarEl && window.echarts) {
    var radar = echarts.init(radarEl, null, { renderer: 'svg' });
    radar.setOption({
      animation: false,
      tooltip: Object.assign({ trigger: 'item' }, tooltipBase),
      legend: {
        bottom: 0,
        icon: 'roundRect',
        itemWidth: 10,
        itemHeight: 10,
        textStyle: { color: muted, fontSize: 12 }
      },
      radar: {
        center: ['50%', '46%'],
        radius: '60%',
        indicator: [
          { name: '体验一致', max: 5 },
          { name: '安全边界', max: 5 },
          { name: '实现可控', max: 5 },
          { name: '扩展性', max: 5 },
          { name: '维护负担轻', max: 5 }
        ],
        axisName: { color: ink, fontSize: 12 },
        splitLine: { lineStyle: { color: rule } },
        splitArea: { areaStyle: { color: ['rgba(0,0,0,0)', 'rgba(0,0,0,0.012)'] } },
        axisLine: { lineStyle: { color: rule } }
      },
      series: [{
        type: 'radar',
        symbolSize: 5,
        data: [
          {
            name: 'A · 各站独立登录',
            value: [2.2, 3.0, 5, 2.2, 5],
            lineStyle: { color: muted, width: 1.5 },
            itemStyle: { color: muted },
            areaStyle: { color: 'rgba(0,0,0,0.015)' }
          },
          {
            name: 'B · 轻量 OIDC（推荐）',
            value: [4.8, 4.8, 4.0, 5, 4.2],
            lineStyle: { color: accent, width: 2 },
            itemStyle: { color: accent },
            areaStyle: { color: accent + '24' }
          },
          {
            name: 'C · 完整 IdP（Keycloak）',
            value: [4.8, 5, 2.4, 4.6, 2.2],
            lineStyle: { color: accent2, width: 1.5, type: 'dashed' },
            itemStyle: { color: accent2 },
            areaStyle: { color: accent2 + '14' }
          }
        ]
      }]
    });
    window.addEventListener('resize', function () { radar.resize(); });
  }
})();
