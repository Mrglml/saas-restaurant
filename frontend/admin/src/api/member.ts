import { del, get, post, put } from './request'
import type {
  EffectiveRulesVO,
  MemberVO,
  PageResult,
  RuleItemVO,
  SegmentVO
} from '@/types'

// ===== 会员 =====
export function pageMembers(params: {
  pageNum?: number
  pageSize?: number
  keyword?: string
  tierNo?: number
  status?: number
}) {
  return get<PageResult<MemberVO>>('/member/members', params)
}

export function getMember(id: number) {
  return get<MemberVO>(`/member/members/${id}`)
}

export interface MemberEntryReq {
  phone: string
  name?: string
  nickname?: string
  gender?: number
  registerStoreId?: number
  inviterCode?: string
}

/** 开卡入口：发布 OPEN_CARD 事件（开卡礼），同手机号已存在会员幂等返回 */
export function openCard(data: MemberEntryReq) {
  return post<MemberVO>('/member/members/open-card', data)
}

/** 入会入口：发布 JOIN_MEMBER 事件（入会礼），可带 inviterCode 绑定邀请人 */
export function joinMember(data: MemberEntryReq) {
  return post<MemberVO>('/member/members/join', data)
}

export function adjustPoints(id: number, data: { delta: number; remark?: string }) {
  return post<{ memberId: number; points: number; delta: number }>(
    `/member/members/${id}/points/adjust`,
    data
  )
}

export function pagePointLogs(id: number, params: { pageNum?: number; pageSize?: number }) {
  return get<PageResult<Record<string, unknown>>>(`/member/members/${id}/points-logs`, params)
}

// ===== 会员规则 =====
export function effectiveRules(storeId?: number) {
  return get<EffectiveRulesVO>('/member/member-rules/effective', storeId ? { storeId } : undefined)
}

export function rawRules(scopeType: string, scopeId?: number) {
  return get<Array<Record<string, unknown>>>('/member/member-rules', { scopeType, scopeId })
}

export function setRules(data: {
  scopeType: string
  scopeId?: number
  items: Array<{ ruleKey: string; ruleValue: string }>
}) {
  return put<{ scopeType: string; scopeId?: number; items: Array<{ ruleKey: string; ruleValue: string; version: number }> }>(
    '/member/member-rules',
    data
  )
}

export function deleteRule(scopeType: string, ruleKey: string, scopeId?: number) {
  return del<boolean>('/member/member-rules', { scopeType, scopeId, ruleKey })
}

export function forcePushRules(data: {
  scopeType: string
  scopeId?: number
  items: Array<{ ruleKey: string; ruleValue: string }>
}) {
  return post<{ removedOverrides: number; version: number }>('/member/member-rules/force-push', data)
}

export function pageRuleAudit(params: { pageNum?: number; pageSize?: number }) {
  return get<PageResult<Record<string, unknown>>>('/member/member-rules/audit', params)
}

// ===== 标签 =====
export function listTags() {
  return get<import('@/types').MemTagVO[]>('/member/tags')
}

export function createTag(data: { name: string; ruleType?: string; ruleJson?: string; status?: number }) {
  return post<import('@/types').MemTagVO>('/member/tags', data)
}

export function updateTag(
  id: number,
  data: { name?: string; ruleType?: string; ruleJson?: string; status?: number }
) {
  return put<import('@/types').MemTagVO>(`/member/tags/${id}`, data)
}

export function deleteTag(id: number) {
  return del<boolean>(`/member/tags/${id}`)
}

export function bindMemberTags(memberId: number, tagIds: number[]) {
  return post<number[]>(`/member/members/${memberId}/tags`, { tagIds })
}

export function refreshAutoTags() {
  return post<{ tags: number; matched: number; added: number; removed: number; failed: number; failedTagIds: number[] }>(
    '/member/tags/auto-refresh'
  )
}

// ===== 分群 =====
export function listSegments() {
  return get<SegmentVO[]>('/member/segments')
}

export function createSegment(data: { name: string; ruleJson: unknown; status?: number }) {
  return post<SegmentVO>('/member/segments', data)
}

export function updateSegment(id: number, data: { name?: string; ruleJson?: unknown; status?: number }) {
  return put<SegmentVO>(`/member/segments/${id}`, data)
}

export function deleteSegment(id: number) {
  return del<boolean>(`/member/segments/${id}`)
}

export function previewSegment(data: { segmentId?: number; ruleJson?: unknown }) {
  return post<{ count: number; sample: number[] }>('/member/segments/preview', data)
}

export function refreshSegment(id: number) {
  return post<number>(`/member/segments/${id}/refresh`)
}

export type { RuleItemVO }
