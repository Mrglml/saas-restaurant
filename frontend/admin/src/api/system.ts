import { get } from './request'
import type { PageResult, SysMenuVO, SysRoleVO, SysUserVO } from '@/types'

export function pageUsers(params: { pageNum?: number; pageSize?: number; keyword?: string }) {
  return get<PageResult<SysUserVO>>('/system/users', params)
}

export function listRoles() {
  return get<SysRoleVO[]>('/system/roles')
}

export function listMenus() {
  return get<SysMenuVO[]>('/system/menus')
}

/** 取配置值：租户配置优先，其次平台默认（后端的 key 需已完成 URI 编码） */
export function getConfig(key: string) {
  return get<string>(`/system/configs/${encodeURIComponent(key)}`)
}
