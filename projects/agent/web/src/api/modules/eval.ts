import { API_BASE_URL, del, get, patch, post, put, upload } from '@/api/http'
import { ApiError } from '@/api/errors'
import { getAccessToken } from '@/api/token'
import type { PageResult } from '@/types/api'
import type {
  CaseBatchResult,
  CaseImportResult,
  EvalCase,
  EvalCaseInput,
  EvalCompare,
  EvalDataset,
  EvalDatasetPayload,
  EvalEstimate,
  EvalResult,
  EvalRun,
  EvalRunPayload,
} from '@/types/eval'

export type EvalReportFormat = 'json' | 'csv' | 'md'

export interface EvalPageQuery {
  page?: number
  size?: number
}

export interface EvalRunQuery extends EvalPageQuery {
  datasetId?: string
  status?: string
}

export interface EvalResultQuery extends EvalPageQuery {
  status?: string
}

export interface CancelRunResult {
  status: string
}

export interface RetryFailedResult {
  newRunId: string
}

/** E-01 */
export function listDatasets(query: EvalPageQuery = {}): Promise<PageResult<EvalDataset>> {
  return get<PageResult<EvalDataset>>('/eval/datasets', { ...query })
}

/** E-02：管理员 */
export function createDataset(payload: EvalDatasetPayload): Promise<EvalDataset> {
  return post<EvalDataset>('/eval/datasets', payload)
}

/** E-03 */
export function getDataset(id: string): Promise<EvalDataset> {
  return get<EvalDataset>(`/eval/datasets/${id}`)
}

/** E-04：管理员；运行中返回 60004 */
export function updateDataset(id: string, payload: EvalDatasetPayload): Promise<EvalDataset> {
  return patch<EvalDataset>(`/eval/datasets/${id}`, payload)
}

/** E-05：管理员 */
export function deleteDataset(id: string): Promise<void> {
  return del<void>(`/eval/datasets/${id}`)
}

/** E-06 */
export function listCases(
  datasetId: string,
  query: EvalPageQuery = {},
): Promise<PageResult<EvalCase>> {
  return get<PageResult<EvalCase>>(`/eval/datasets/${datasetId}/cases`, { ...query })
}

/** E-07：单次 ≤ 100 条，caseKey 缺省由服务端生成 */
export function createCases(datasetId: string, cases: EvalCaseInput[]): Promise<CaseBatchResult> {
  return post<CaseBatchResult>(`/eval/datasets/${datasetId}/cases`, { cases })
}

/** E-08 */
export function updateCase(caseId: string, payload: EvalCaseInput): Promise<EvalCase> {
  return put<EvalCase>(`/eval/cases/${caseId}`, payload)
}

/** E-09 */
export function deleteCase(caseId: string): Promise<void> {
  return del<void>(`/eval/cases/${caseId}`)
}

/** E-10：上传 JSONL，≤ 1000 行 */
export function importCases(datasetId: string, file: File): Promise<CaseImportResult> {
  const form = new FormData()
  form.append('file', file)
  return upload<CaseImportResult>(`/eval/datasets/${datasetId}/import`, form)
}

/** E-11：导出 JSONL 需带 Access Token */
export function downloadCases(dataset: EvalDataset): Promise<void> {
  return downloadFile(`/eval/datasets/${dataset.id}/export`, `cases-${dataset.id}.jsonl`)
}

/** E-12 */
export function createRun(payload: EvalRunPayload): Promise<EvalRun> {
  return post<EvalRun>('/eval/runs', payload)
}

/** T-09：发起前预估调用次数与 token 消耗 */
export function estimateRun(payload: EvalRunPayload): Promise<EvalEstimate> {
  return post<EvalEstimate>('/eval/runs/estimate', payload)
}

/** E-13 */
export function listRuns(query: EvalRunQuery = {}): Promise<PageResult<EvalRun>> {
  return get<PageResult<EvalRun>>('/eval/runs', { ...query })
}

/** E-14 */
export function getRun(id: string): Promise<EvalRun> {
  return get<EvalRun>(`/eval/runs/${id}`)
}

/** E-15 */
export function listRunResults(
  runId: string,
  query: EvalResultQuery = {},
): Promise<PageResult<EvalResult>> {
  return get<PageResult<EvalResult>>(`/eval/runs/${runId}/results`, { ...query })
}

/** E-16：已完成返回 60004 */
export function cancelRun(id: string): Promise<CancelRunResult> {
  return post<CancelRunResult>(`/eval/runs/${id}/cancel`)
}

/** E-17 */
export function retryFailed(id: string): Promise<RetryFailedResult> {
  return post<RetryFailedResult>(`/eval/runs/${id}/retry-failed`)
}

/** E-18：json 返回结构，csv/md 返回文件流 */
export function downloadRunReport(runId: string, format: EvalReportFormat): Promise<void> {
  return downloadFile(
    `/eval/runs/${runId}/report?format=${format}`,
    `eval-report-${runId}.${format}`,
  )
}

/** E-19 */
export function compareRuns(baseRunId: string, targetRunId: string): Promise<EvalCompare> {
  return get<EvalCompare>('/eval/compare', { baseRunId, targetRunId })
}

function filenameFromHeader(header: string | null, fallback: string): string {
  if (!header) {
    return fallback
  }
  const match = /filename\*=UTF-8''([^;]+)|filename="?([^";]+)"?/i.exec(header)
  if (!match) {
    return fallback
  }
  const raw = match[1] ?? match[2]
  if (!raw) {
    return fallback
  }
  try {
    return decodeURIComponent(raw)
  } catch {
    return raw
  }
}

/** 下载需要携带 Access Token，使用 fetch 取 blob 后由临时链接触发保存 */
async function downloadFile(path: string, fallbackName: string): Promise<void> {
  const response = await fetch(`${API_BASE_URL}${path}`, {
    headers: { Authorization: `Bearer ${getAccessToken() ?? ''}` },
  })
  if (!response.ok) {
    throw new ApiError('下载失败，请稍后重试', { status: response.status })
  }
  const blob = await response.blob()
  const filename = filenameFromHeader(response.headers.get('Content-Disposition'), fallbackName)
  const url = URL.createObjectURL(blob)
  const anchor = window.document.createElement('a')
  anchor.href = url
  anchor.download = filename
  window.document.body.appendChild(anchor)
  anchor.click()
  anchor.remove()
  URL.revokeObjectURL(url)
}
