/** 0.8723 → 87.2%；缺省值显示为 — */
export function formatPercent(value?: number | null, digits = 1): string {
  if (value === undefined || value === null || Number.isNaN(value)) {
    return '—'
  }
  return `${(value * 100).toFixed(digits)}%`
}

/** 带正负号的变化率，用于对比场景 */
export function formatDelta(value?: number | null, digits = 1): string {
  if (value === undefined || value === null || Number.isNaN(value)) {
    return '—'
  }
  const sign = value > 0 ? '+' : ''
  return `${sign}${(value * 100).toFixed(digits)}%`
}

/** 对比差值附带涨跌箭头：+12.3% ▲ / -4.5% ▼ */
export function formatDeltaArrow(value?: number | null, digits = 1): string {
  if (value === undefined || value === null || Number.isNaN(value)) {
    return '—'
  }
  if (value === 0) {
    return formatDelta(value, digits)
  }
  return `${formatDelta(value, digits)} ${value > 0 ? '▲' : '▼'}`
}

/** 0.42 → 0.4200（金额保留四位，避免小成本被截断） */
export function formatCost(value?: number | null): string {
  if (value === undefined || value === null || Number.isNaN(value)) {
    return '—'
  }
  return value.toFixed(4)
}

export function formatMs(value?: number | null): string {
  if (value === undefined || value === null || Number.isNaN(value)) {
    return '—'
  }
  return `${Math.round(value)}ms`
}

export function formatNumber(value?: number | null): string {
  if (value === undefined || value === null || Number.isNaN(value)) {
    return '—'
  }
  return value.toLocaleString('zh-CN')
}
