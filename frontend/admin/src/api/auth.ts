import { get, post } from './request'
import type { LoginResult } from '@/types'

export function login(data: { tenantCode: string; username: string; password: string }) {
  return post<LoginResult>('/auth/login', data, { silent: true })
}

export function fetchMe() {
  return get<LoginResult>('/auth/me')
}
