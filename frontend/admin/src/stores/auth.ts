import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { fetchMe, login as apiLogin } from '@/api/auth'
import {
  clearSession,
  getProfile,
  getToken,
  setProfile,
  setToken,
  type UserProfile
} from '@/utils/auth'

export const useAuthStore = defineStore('auth', () => {
  const token = ref(getToken())
  const profile = ref<UserProfile | null>(getProfile())
  const isLoggedIn = computed(() => !!token.value)
  const permissions = computed(() => profile.value?.permissions || [])
  const operator = computed(() => permissions.value.includes('billing:operator'))
  function available(path: string) {
    if (operator.value) return path === '/billing'
    if (path === '/billing') return profile.value?.dataScope === 'ALL' && profile.value.roleCodes.includes('CHAIN_ADMIN')
    if (['/ai/manager','/ai/center','/ai/insight'].includes(path)) return !permissions.value.includes('billing:no-ai')
    if (path === '/finance') return !permissions.value.includes('billing:no-finance')
    return true
  }

  /** 是否拥有权限点：`*` 拥有全部；数组为任一满足（OR） */
  function can(permission?: string | string[]): boolean {
    if (!permission || (Array.isArray(permission) && permission.length === 0)) return true
    const owned = permissions.value
    if (owned.includes('*')) return true
    const required = Array.isArray(permission) ? permission : [permission]
    return required.some((p) => owned.includes(p))
  }

  async function login(form: { tenantCode: string; username: string; password: string }) {
    const r = await apiLogin(form)
    token.value = r.accessToken
    setToken(r.accessToken)
    const p: UserProfile = {
      userId: r.userId,
      tenantId: r.tenantId,
      tenantMode: r.tenantMode,
      username: r.username,
      displayName: r.displayName,
      roleCodes: r.roleCodes || [],
      dataScope: r.dataScope,
      brandId: r.brandId,
      storeIds: r.storeIds || [],
      permissions: r.permissions || []
    }
    profile.value = p
    setProfile(p)
    return r
  }

  async function refreshMe() {
    try {
      const me = await fetchMe()
      const p: UserProfile = {
        userId: me.userId,
        tenantId: me.tenantId,
        tenantMode: me.tenantMode || profile.value?.tenantMode,
        username: me.username,
        displayName: me.displayName,
        roleCodes: me.roleCodes || [],
        dataScope: me.dataScope,
        brandId: me.brandId,
        storeIds: me.storeIds || [],
        permissions: me.permissions || []
      }
      profile.value = p
      setProfile(p)
    } catch {
      // 401 由 request 拦截器统一处理
    }
  }

  function logout() {
    token.value = ''
    profile.value = null
    clearSession()
  }

  return { token, profile, isLoggedIn, permissions, operator, available, can, login, refreshMe, logout }
})
