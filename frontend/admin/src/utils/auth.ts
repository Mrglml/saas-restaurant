const TOKEN_KEY = 'saas_admin_token'
const PROFILE_KEY = 'saas_admin_profile'

export interface UserProfile {
  tenantMode?: string
  userId: number
  tenantId: number
  username: string
  displayName?: string
  roleCodes: string[]
  dataScope: string
  brandId?: number
  storeIds: number[]
  /** 接口级 RBAC 权限点（`*` 表示全部），仅用于界面提示，真实校验在后端。 */
  permissions?: string[]
}

/**
 * 令牌放 sessionStorage（按标签页隔离），不使用 localStorage、不放 URL。
 * 后端当前仅签发 30 分钟 access token，未提供 refresh token 接口。
 */
export function getToken(): string {
  return sessionStorage.getItem(TOKEN_KEY) || ''
}

export function setToken(token: string): void {
  sessionStorage.setItem(TOKEN_KEY, token)
}

export function getProfile(): UserProfile | null {
  const raw = sessionStorage.getItem(PROFILE_KEY)
  if (!raw) return null
  try {
    return JSON.parse(raw) as UserProfile
  } catch {
    return null
  }
}

export function setProfile(profile: UserProfile): void {
  sessionStorage.setItem(PROFILE_KEY, JSON.stringify(profile))
}

export function clearSession(): void {
  sessionStorage.removeItem(TOKEN_KEY)
  sessionStorage.removeItem(PROFILE_KEY)
}
