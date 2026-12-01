import dayjs from 'dayjs'

/** 2026-10-28 14:05:32 */
export function formatDateTime(ts: number): string {
  return dayjs(ts).format('YYYY-MM-DD HH:mm:ss')
}

/** 今天 14:05 / 昨天 09:12 / 10-26 18:30 */
export function formatRelative(ts: number): string {
  const target = dayjs(ts)
  const now = dayjs()
  if (target.isSame(now, 'day')) {
    return `今天 ${target.format('HH:mm')}`
  }
  if (target.isSame(now.subtract(1, 'day'), 'day')) {
    return `昨天 ${target.format('HH:mm')}`
  }
  return target.format('MM-DD HH:mm')
}
