import { get } from './request'
import type { LoginLogVO, OperLogVO, PageResult } from '@/types'

export function pageLoginLogs(params: {
  pageNum?: number
  pageSize?: number
  username?: string
  success?: number
}) {
  return get<PageResult<LoginLogVO>>('/infra/login-logs', params)
}

export function pageOperLogs(params: {
  pageNum?: number
  pageSize?: number
  module?: string
  method?: string
  uri?: string
}) {
  return get<PageResult<OperLogVO>>('/infra/oper-logs', params)
}
