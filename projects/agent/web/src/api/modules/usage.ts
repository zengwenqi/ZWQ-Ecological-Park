import { get } from '@/api/http'

export interface QuotaSnapshot {
  date: string
  dailyQuota: number
  used: number
  remaining: number
  ratio: number
  exhausted: boolean
  requests: number
}

/** S-06：当日额度快照，dailyQuota=0 表示不限额 */
export function fetchQuota(): Promise<QuotaSnapshot> {
  return get<QuotaSnapshot>('/usage/quota')
}
