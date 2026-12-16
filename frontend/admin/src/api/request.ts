import axios, { AxiosError, type AxiosRequestConfig } from 'axios'
import { ElMessage } from 'element-plus'
import { clearSession, getToken } from '@/utils/auth'

export interface ApiResponse<T> {
  code: number
  msg: string
  data: T
  traceId?: string
}

export class BizError extends Error {
  code: number
  traceId?: string
  constructor(code: number, msg: string, traceId?: string) {
    super(msg)
    this.name = 'BizError'
    this.code = code
    this.traceId = traceId
  }
}

const http = axios.create({
  baseURL: import.meta.env.VITE_API_BASE || '/api',
  timeout: 15000
})

http.interceptors.request.use((config) => {
  const token = getToken()
  if (token) {
    config.headers = config.headers || {}
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

function handleUnauthorized(msg: string): void {
  clearSession()
  if (!window.location.pathname.startsWith('/login')) {
    window.location.href = '/login'
  }
  ElMessage.warning(msg || '登录已失效，请重新登录')
}

http.interceptors.response.use(
  (res) => {
    const body = res.data as ApiResponse<unknown> | unknown
    if (body && typeof body === 'object' && typeof (body as ApiResponse<unknown>).code === 'number') {
      const r = body as ApiResponse<unknown>
      if (r.code === 0) return r.data as never
      if (r.code === 40101 || r.code === 40102 || r.code === 401) {
        handleUnauthorized(r.msg)
      } else if (!(res.config as SilentConfig).silent) {
        ElMessage.error(r.msg || '请求失败')
      }
      return Promise.reject(new BizError(r.code, r.msg || '请求失败', r.traceId))
    }
    return body as never
  },
  (err: AxiosError<ApiResponse<unknown>>) => {
    const cfg = (err.config || {}) as SilentConfig
    let code = -1
    let msg = '网络异常，请检查网关与后端服务是否已启动'
    const body = err.response?.data
    if (body && typeof body.code === 'number') {
      code = body.code
      msg = body.msg || msg
      if (code === 40101 || code === 40102 || code === 401) {
        handleUnauthorized(msg)
      }
    } else if (err.response?.status === 401) {
      code = 401
      handleUnauthorized(msg)
    } else if (err.code === 'ECONNABORTED') {
      msg = '请求超时，请稍后重试'
    }
    if (!cfg.silent && code !== 401 && code !== 40101 && code !== 40102) {
      ElMessage.error(msg)
    }
    return Promise.reject(new BizError(code, msg))
  }
)

interface SilentConfig extends AxiosRequestConfig {
  silent?: boolean
}

export function request<T>(config: AxiosRequestConfig & { silent?: boolean }): Promise<T> {
  return http.request(config) as unknown as Promise<T>
}

export function get<T>(url: string, params?: Record<string, unknown>, config?: SilentConfig): Promise<T> {
  return request<T>({ method: 'GET', url, params, ...config })
}

export function post<T>(url: string, data?: unknown, config?: SilentConfig): Promise<T> {
  return request<T>({ method: 'POST', url, data, ...config })
}

export function put<T>(url: string, data?: unknown, config?: SilentConfig): Promise<T> {
  return request<T>({ method: 'PUT', url, data, ...config })
}

export function del<T>(url: string, params?: Record<string, unknown>, config?: SilentConfig): Promise<T> {
  return request<T>({ method: 'DELETE', url, params, ...config })
}

export function errMsg(e: unknown): string {
  if (e instanceof BizError) return e.message
  if (e instanceof Error) return e.message
  return '操作失败'
}
