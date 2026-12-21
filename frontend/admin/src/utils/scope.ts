import type { UserProfile } from '@/utils/auth'

export type ScopeType = 'TENANT' | 'BRAND' | 'STORE'

export interface ScopeOption {
  label: string
  value: ScopeType
}

export interface ScopeDefaults {
  scopeType: ScopeType
  scopeId?: number
}

/**
 * 当前登录用户可配置的活动数据范围，与后端 ActivityService.checkScopeWritable 保持一致：
 * - ALL（连锁管理员）：TENANT / BRAND / STORE
 * - BRAND（品牌管理员）：BRAND（仅本品牌）/ STORE（本品牌门店）
 * - STORE / CUSTOM（门店店长等）：仅 STORE（本店）
 */
export function allowedScopes(profile: UserProfile | null | undefined): ScopeOption[] {
  const ds = profile?.dataScope || 'STORE'
  if (ds === 'ALL') {
    return [
      { label: 'TENANT 租户级', value: 'TENANT' },
      { label: 'BRAND 品牌级', value: 'BRAND' },
      { label: 'STORE 门店级', value: 'STORE' }
    ]
  }
  if (ds === 'BRAND') {
    return [
      { label: 'BRAND 品牌级', value: 'BRAND' },
      { label: 'STORE 门店级', value: 'STORE' }
    ]
  }
  return [{ label: 'STORE 门店级', value: 'STORE' }]
}

/** 新建表单默认范围：按登录用户数据范围自动填入合法默认值，避免门店/品牌账号提交 TENANT 被 40301 拒绝。 */
export function defaultScope(profile: UserProfile | null | undefined): ScopeDefaults {
  const ds = profile?.dataScope || 'STORE'
  if (ds === 'ALL') return { scopeType: 'TENANT', scopeId: undefined }
  if (ds === 'BRAND') {
    return { scopeType: 'BRAND', scopeId: profile?.brandId || undefined }
  }
  return { scopeType: 'STORE', scopeId: profile?.storeIds?.[0] }
}

/** 范围下拉是否锁定（仅一种可选范围时禁用选择）。 */
export function isScopeLocked(profile: UserProfile | null | undefined): boolean {
  return allowedScopes(profile).length <= 1
}

/** BRAND 范围对象是否锁定为当前品牌（品牌管理员只能配置本品牌）。 */
export function isBrandScopeLocked(profile: UserProfile | null | undefined): boolean {
  return profile?.dataScope === 'BRAND'
}

/** 当前用户可选择的门店 ID（STORE 范围对象下拉；ALL/BRAND 允许手输任意门店 ID）。 */
export function ownStoreIds(profile: UserProfile | null | undefined): number[] {
  if (!profile) return []
  if (profile.dataScope === 'STORE' || profile.dataScope === 'CUSTOM') {
    return profile.storeIds || []
  }
  return []
}
