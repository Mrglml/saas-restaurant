import { del, get, post, put } from './request'
import type {
  CalculateResultVO,
  CartVO,
  DiningTableVO,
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

export function refundOrder(orderNo: string, data: { requestId: string; amount?: number | string; reason?: string }) {
  return post<RefundResultVO>(`/trade/orders/${orderNo}/refund`, data)
}

/** 完成订单（PAID → COMPLETED，堂食出餐/结单） */
export function completeOrder(orderNo: string) {
  return post<OrderVO>(`/trade/orders/${orderNo}/complete`)
}

// ===== 桌台与扫码点餐二维码 =====
export function pageTables(params: { storeId?: number; keyword?: string; status?: number }) {
  return get<DiningTableVO[]>('/trade/tables', params as Record<string, unknown>)
}
export function createTable(data: { storeId: number; tableNo: string; name?: string; capacity?: number }) {
  return post<DiningTableVO>('/trade/tables', data)
}
export function updateTable(id: number, data: { tableNo?: string; name?: string; capacity?: number }) {
  return put<DiningTableVO>(`/trade/tables/${id}`, data)
}
export function updateTableStatus(id: number, status: number) {
  return put<DiningTableVO>(`/trade/tables/${id}/status`, { status })
}
export function resetTableQr(id: number) {
  return post<DiningTableVO>(`/trade/tables/${id}/reset-qr`)
}
export function deleteTable(id: number) {
  return del<boolean>(`/trade/tables/${id}`)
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
