export const STATUSES = [
  { value: 'CREATED', label: '待支付' },
  { value: 'PAID', label: '已支付' },
  { value: 'COMPLETED', label: '已完成' },
  { value: 'CLOSED', label: '已关闭' },
  { value: 'REFUNDING', label: '退款中' },
  { value: 'REFUNDED', label: '已退款' }
]
export function statusLabel(s: string) {
  return STATUSES.find((x) => x.value === s)?.label || s
}
export function statusType(s: string): 'warning' | 'success' | 'primary' | 'info' | 'danger' {
  if (s === 'CREATED') return 'warning'
  if (s === 'PAID' || s === 'COMPLETED') return 'success'
  if (s === 'REFUNDING') return 'warning'
  if (s === 'REFUNDED') return 'danger'
  return 'info'
}
