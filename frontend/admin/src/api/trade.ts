import { get, post } from './request'
import type { OrderSummaryVO, OrderVO, PageResult } from '@/types'

export function pageOrders(params: {
  pageNum?: number
  pageSize?: number
  status?: string
  orderType?: string
  memberId?: number
  storeId?: number
}) {
  return get<PageResult<OrderSummaryVO>>('/trade/orders', params)
}

export function getOrder(orderNo: string) {
  return get<OrderVO>(`/trade/orders/${orderNo}`)
}

export function cancelOrder(orderNo: string, reason?: string) {
  return post<OrderVO>(`/trade/orders/${orderNo}/cancel`, { reason })
}

export function refundOrder(orderNo: string, data: { amount?: number | string; reason?: string }) {
  return post<Record<string, unknown>>(`/trade/orders/${orderNo}/refund`, data)
}

export function verifyRedeemCode(code: string, verifyStoreId?: number) {
  return post<Record<string, unknown>>(
    `/trade/redeem-codes/${encodeURIComponent(code)}/verify`,
    { verifyStoreId }
  )
}

export function getOrderStats() {
  return get<import('@/types').OrderStatsVO>('/trade/stats/orders')
}
