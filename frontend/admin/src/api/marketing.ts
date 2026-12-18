import { get, post, put } from './request'
import type {
  ActivityJoinVO,
  ActivityTypeVO,
  ActivityVO,
  CampaignExecuteVO,
  CampaignPreviewVO,
  CouponInstanceVO,
  ExchangeResultVO,
  GrantBatchVO,
  PageResult,
  PointsItemVO,
  RewardRecordVO
} from '@/types'

// ===== 活动（统一 mkt_activity） =====
export function activityTypes() {
  return get<ActivityTypeVO[]>('/marketing/activity-types')
}

export function pageActivities(params: {
  pageNum?: number
  pageSize?: number
  activityType?: string
  status?: string
  keyword?: string
  scopeType?: string
}) {
  return get<PageResult<ActivityVO>>('/marketing/activities', params)
}

export function getActivity(id: number) {
  return get<ActivityVO>(`/marketing/activities/${id}`)
}

export function createActivity(data: Record<string, unknown>) {
  return post<ActivityVO>('/marketing/activities', data)
}

export function updateActivity(id: number, data: Record<string, unknown>) {
  return put<ActivityVO>(`/marketing/activities/${id}`, data)
}

export function updateActivityStatus(id: number, status: string) {
  return put<ActivityVO>(`/marketing/activities/${id}/status`, { status })
}

// ===== 券模板 / 实例 / 发券 =====
export function pageCouponTemplates(params: {
  pageNum?: number
  pageSize?: number
  keyword?: string
  status?: string
}) {
  return get<PageResult<ActivityVO>>('/marketing/coupon-templates', params)
}

export function createCouponTemplate(data: Record<string, unknown>) {
  return post<ActivityVO>('/marketing/coupon-templates', data)
}

export function updateCouponTemplateStatus(id: number, status: string) {
  return put<ActivityVO>(`/marketing/coupon-templates/${id}/status`, { status })
}

export function pageCouponInstances(params: {
  pageNum?: number
  pageSize?: number
  memberId?: number
  activityId?: number
  status?: string
}) {
  return get<PageResult<CouponInstanceVO>>('/marketing/coupon-instances', params)
}

export function grantCoupons(data: {
  templateId: number
  memberIds?: number[]
  all?: boolean
  bizNo?: string
  channel?: string
}) {
  return post<GrantBatchVO>('/marketing/coupons/grant', data)
}

// ===== 券包（mkt_activity type=COUPON_PACK + items COUPON） =====
export function pageCouponPacks(params: {
  pageNum?: number
  pageSize?: number
  keyword?: string
  status?: string
}) {
  return get<PageResult<ActivityVO>>('/marketing/coupon-packs', params)
}

export function createCouponPack(data: Record<string, unknown>) {
  return post<ActivityVO>('/marketing/coupon-packs', data)
}

export function updateCouponPack(id: number, data: Record<string, unknown>) {
  return put<ActivityVO>(`/marketing/coupon-packs/${id}`, data)
}

export function grantCouponPack(id: number, data: { memberId: number; bizNo?: string }) {
  return post<import('@/types').GrantRespVO[]>(`/marketing/coupon-packs/${id}/grant`, data)
}

// ===== 精准营销 =====
export function pageCampaigns(params: { pageNum?: number; pageSize?: number; status?: string }) {
  return get<PageResult<ActivityVO>>('/marketing/campaigns', params)
}

export function createCampaign(data: Record<string, unknown>) {
  return post<ActivityVO>('/marketing/campaigns', data)
}

export function updateCampaign(id: number, data: Record<string, unknown>) {
  return put<ActivityVO>(`/marketing/campaigns/${id}`, data)
}

export function previewCampaign(data: { segmentId?: number; ruleJson?: unknown }) {
  return post<CampaignPreviewVO>('/marketing/campaigns/preview', data)
}

export function executeCampaign(id: number) {
  return post<CampaignExecuteVO>(`/marketing/campaigns/${id}/execute`)
}

export function pageCampaignMembers(
  id: number,
  params: { pageNum?: number; pageSize?: number; status?: string }
) {
  return get<PageResult<ActivityJoinVO>>(`/marketing/campaigns/${id}/members`, params)
}

// ===== 秒杀 / 拼团（内部仍落 mkt_activity，活动类型固定） =====
export function pageSeckill(params: { pageNum?: number; pageSize?: number; status?: string }) {
  return get<PageResult<ActivityVO>>('/marketing/seckill', params)
}

export function createSeckill(data: Record<string, unknown>) {
  return post<ActivityVO>('/marketing/seckill', data)
}

export function updateSeckill(id: number, data: Record<string, unknown>) {
  return put<ActivityVO>(`/marketing/seckill/${id}`, data)
}

export function pageGroupBuy(params: { pageNum?: number; pageSize?: number; status?: string }) {
  return get<PageResult<ActivityVO>>('/marketing/group-buy', params)
}

export function createGroupBuy(data: Record<string, unknown>) {
  return post<ActivityVO>('/marketing/group-buy', data)
}

export function updateGroupBuy(id: number, data: Record<string, unknown>) {
  return put<ActivityVO>(`/marketing/group-buy/${id}`, data)
}

// ===== 积分商城 =====
export function listPointsItems(activityId?: number) {
  return get<PointsItemVO[]>('/marketing/points-mall/items', activityId ? { activityId } : undefined)
}

export function addPointsItem(data: Record<string, unknown>, activityId?: number) {
  return post<PointsItemVO>('/marketing/points-mall/items', data, {
    params: activityId ? { activityId } : {}
  })
}

export function updatePointsItem(id: number, data: Record<string, unknown>) {
  return put<PointsItemVO>(`/marketing/points-mall/items/${id}`, data)
}

export function exchangePoints(data: { itemId: number; qty: number; memberId?: number }) {
  return post<ExchangeResultVO>('/marketing/points-mall/exchanges', data)
}

// ===== 充值优惠规则 =====
export function pageTopupRules(params: { pageNum?: number; pageSize?: number; status?: string }) {
  return get<PageResult<ActivityVO>>('/marketing/topup-rules', params)
}

export function createTopupRule(data: Record<string, unknown>) {
  return post<ActivityVO>('/marketing/topup-rules', data)
}

export function updateTopupRule(id: number, data: Record<string, unknown>) {
  return put<ActivityVO>(`/marketing/topup-rules/${id}`, data)
}

// ===== 发奖记录 =====
export function pageRewardRecords(params: {
  pageNum?: number
  pageSize?: number
  memberId?: number
  activityId?: number
  status?: string
}) {
  return get<PageResult<RewardRecordVO>>('/marketing/reward-records', params)
}

export function retryRewardRecord(id: number) {
  return post<RewardRecordVO>(`/marketing/reward-records/${id}/retry`)
}

// ===== 活动效果统计 =====
export function listActivityStats(activityId?: number) {
  return get<import('@/types').ActivityStatsVO[]>(
    '/marketing/stats/activity',
    activityId ? { activityId } : undefined
  )
}

/** 券与积分报表：券状态/渠道/近 7 日趋势 + 发奖积分与积分商城兑换 */
export function getCouponPointsReport() {
  return get<import('@/types').CouponPointsReportVO>('/marketing/stats/coupon-points')
}
