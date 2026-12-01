export interface DashboardOverview {
  requests: number
  successRate: number
  avgFirstTokenMs: number
  p95FirstTokenMs: number
  totalTokens: number
  cost: number
  activeUsers: number
  toolCalls: number
  quotaUsedRatio: number
}

export interface DashboardUsageItem {
  date: string
  route: string
  requests: number
  successRate: number
  firstTokenP50: number
  firstTokenP95: number
  durationP95: number
}

export interface DashboardCostItem {
  date: string
  model: string
  inputTokens: number
  outputTokens: number
  cost: number
}

export interface DashboardCostUser {
  userId: string
  name: string
  tokens: number
  cost: number
}

export interface DashboardCostResult {
  items: DashboardCostItem[]
  total: number
  users: DashboardCostUser[]
}

export interface DashboardToolItem {
  toolName: string
  calls: number
  successRate: number
  p95DurationMs: number
}

export interface DashboardToolFailure {
  reason: string
  count: number
}

export interface DashboardToolResult {
  items: DashboardToolItem[]
  failures: DashboardToolFailure[]
}

export interface DashboardEvalTrendItem {
  runId: string
  name: string
  createdAt: number
  metrics: {
    recall: number
    mrr: number
    faithfulness: number
    relevancy: number
  }
}

export type DashboardExportType = 'usage' | 'cost' | 'tools'
