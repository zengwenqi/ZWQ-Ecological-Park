export interface ApiResponse<T> {
  code: number
  message: string
  data: T
  traceId?: string
  timestamp?: number
}

export interface PageResult<T> {
  items: T[]
  total: number
  page: number
  size: number
}
