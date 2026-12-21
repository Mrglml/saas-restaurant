import { del, get, post, put } from './request'
import type {
  CalculateResultVO,
  CartVO,
  OrderCreateVO,
  OrderSummaryVO,
  OrderVO,
  PageResult,
  RefundResultVO
} from '@/types'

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
  return post<RefundResultVO>(`/trade/orders/${orderNo}/refund`, data)
}

export function calculateOrder(data: {
  storeId: number
  memberId?: number
  items: Array<{ productId: number; skuId?: number; qty: number }>
  couponInstanceId?: number
  usePoints?: number
}) {
  return post<CalculateResultVO>('/trade/calculate', data)
}

export function createOrder(
  idempotencyKey: string,
  data: {
    storeId: number
    memberId?: number
    items: Array<{ productId: number; skuId?: number; qty: number }>
    couponInstanceId?: number
    usePoints?: number
    calcHash?: string
  }
) {
  return post<OrderCreateVO>('/trade/orders', data, { headers: { 'Idempotency-Key': idempotencyKey } })
}

// ===== 购物车（门店 + 会员维度，实时算价） =====
export function getCart(storeId: number, memberId?: number) {
  return get<CartVO>('/trade/cart', { storeId, memberId })
}
export function addCartItem(data: { storeId: number; productId: number; skuId?: number; qty?: number; memberId?: number }) {
  return post<CartVO>('/trade/cart/items', data)
}
export function updateCartItemQty(id: number, qty: number) {
  return put<CartVO>(`/trade/cart/items/${id}`, { qty })
}
export function removeCartItem(id: number) {
  return del<CartVO>(`/trade/cart/items/${id}`)
}
export function clearCart(storeId: number, memberId?: number) {
  return del<CartVO>('/trade/cart', { storeId, memberId })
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
