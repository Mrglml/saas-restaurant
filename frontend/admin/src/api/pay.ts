import { get, post } from './request'
import type { NotifyResultVO, PaymentVO } from '@/types'

export function createTopupPayment(data: {
  amount: number | string
  storeId?: number
  memberId?: number
  bizType?: string
  bizNo?: string
  payNo?: string
}) {
  return post<PaymentVO>('/pay/payments', { bizType: 'TOPUP', ...data })
}

export function getPayment(payNo: string) {
  return get<PaymentVO>(`/pay/payments/${payNo}`)
}

export function mockNotify(data: { payNo: string; amount: number | string; success: boolean }) {
  return post<NotifyResultVO>('/pay/mock-notify', data, { silent: true })
}

export function refundPayment(data: {
  requestId: string
  payNo: string
  amount: number | string
  bizNo?: string
  reason?: string
}) {
  return post<Record<string, unknown>>('/pay/refunds', data)
}
