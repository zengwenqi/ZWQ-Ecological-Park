export type DatasetVisibility = 'public' | 'private'

export type EvalRunStatus = 'pending' | 'running' | 'completed' | 'failed' | 'cancelled'

export type CaseDifficulty = 'easy' | 'medium' | 'hard'

export interface EvalDataset {
  id: string
  name: string
  description?: string | null
  ownerId?: string | null
  visibility: DatasetVisibility
  caseCount: number
  createdAt: number
  updatedAt: number
}

export interface EvalDatasetPayload {
  name?: string
  description?: string
  visibility?: DatasetVisibility
}

export interface EvalCase {
  id: string
  caseKey: string
  question: string
  kbIds: string[]
  groundTruth: string
  relevantChunkIds: string[]
  tags: string[]
  difficulty: CaseDifficulty
}

export interface EvalCaseInput {
  caseKey?: string
  question: string
  kbIds?: string[]
  groundTruth: string
  relevantChunkIds?: string[]
  tags?: string[]
  difficulty?: CaseDifficulty
}

export interface EvalCaseFailure {
  line: number
  error: string
}

export interface CaseBatchResult {
  created: number
  updated: number
  failed: EvalCaseFailure[]
}

export interface CaseImportResult {
  total: number
  created: number
  failed: EvalCaseFailure[]
}

export interface EvalRetrievalConfig {
  denseTopK: number
  sparseTopK: number
  rerankTopK: number
  rrfK: number
  rerankMinScore: number
  rerankEnabled?: boolean
}

export interface EvalRunConfig {
  kbIds?: string[]
  retrieval?: EvalRetrievalConfig
  promptVersions?: Record<string, number>
  model: string
  judgeModel?: string
  concurrency?: number
  seed?: number
  maxTokens?: number
}

export interface EvalMetrics {
  recall: number
  mrr: number
  faithfulness: number
  relevancy: number
  contextPrecision: number
  emptyRate: number
  citationCoverage: number
  avgFirstTokenMs: number
  totalCost: number
}

export interface EvalRun {
  id: string
  datasetId: string
  datasetName: string
  name: string
  status: EvalRunStatus
  metrics?: EvalMetrics | null
  total: number
  succeeded: number
  failed: number
  progress: number
  errorMessage?: string | null
  createdBy?: string | null
  createdByName?: string | null
  startedAt?: number | null
  finishedAt?: number | null
  createdAt: number
}

export interface EvalRunPayload {
  datasetId: string
  name?: string
  config: EvalRunConfig
}

/** T-09：发起前消耗预估 */
export interface EvalEstimate {
  caseCount: number
  estimatedCalls: number
  estimatedTokens: number
  maxTokens: number
}

export interface EvalResult {
  caseId: string
  caseKey: string
  question: string
  status: string
  recall?: number | null
  mrr?: number | null
  faithfulness?: number | null
  relevancy?: number | null
  contextPrecision?: number | null
  latencyMs?: number | null
  tokensIn?: number | null
  tokensOut?: number | null
  answer?: string | null
  errorCode?: string | null
  judgeFailed: boolean
}

export interface EvalCompareMetric {
  name: string
  base: number
  target: number
  delta: number
  ciLow: number
  ciHigh: number
  significant: boolean
}

export interface EvalCompareCase {
  caseId: string
  caseKey: string
  recallDelta: number
  faithfulnessDelta: number
  change: string
}

export interface EvalCompare {
  metrics: EvalCompareMetric[]
  changedCases: EvalCompareCase[]
}
