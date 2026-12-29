/** C 端扫码点餐接口封装（/api/c/**，令牌为扫码会话令牌，与商家后台登录态完全隔离）。 */

export interface ApiResp<T> {
  code: number
  msg: string
  data: T
  traceId?: string
}

export class ApiError extends Error {
  code: number
  constructor(code: number, message: string) {
    super(message)
    this.name = 'ApiError'
    this.code = code
  }
}

const API_BASE = (import.meta.env.VITE_API_BASE as string | undefined) || '/api'

let sessionToken = ''

export function setSessionToken(token: string): void {
  sessionToken = token || ''
}
export function getSessionToken(): string {
  return sessionToken
}

interface RequestOpts {
  method?: string
  body?: unknown
  token?: string | null
  headers?: Record<string, string>
}

async function request<T>(path: string, opts: RequestOpts = {}): Promise<T> {
  const headers: Record<string, string> = { ...(opts.headers || {}) }
  const token = opts.token !== undefined ? opts.token : sessionToken
  if (token) headers.Authorization = `Bearer ${token}`
  if (opts.body !== undefined) headers['Content-Type'] = 'application/json'
  const method = opts.method || (opts.body !== undefined ? 'POST' : 'GET')
  let res: Response
  try {
    res = await fetch(API_BASE + path, {
      method,
      headers,
      body: opts.body !== undefined ? JSON.stringify(opts.body) : undefined
    })
  } catch {
    throw new ApiError(-1, '网络异常，请检查网络后重试')
  }
  let payload: ApiResp<T> | null = null
  try {
    payload = (await res.json()) as ApiResp<T>
  } catch {
    payload = null
  }
  if (!payload || typeof payload.code !== 'number') {
    throw new ApiError(res.status || -1, res.status === 502 || res.status === 503 ? '服务暂时不可用，请稍后重试' : '请求失败，请稍后重试')
  }
  if (payload.code !== 0) throw new ApiError(payload.code, payload.msg || '请求失败')
  return payload.data
}

// ===================== 类型 =====================

export interface MemberInfo {
  id: number
  phoneMask?: string
  name?: string
  tierNo?: number
  growth?: number
  points?: number
  balance?: number | string
}

export interface SessionVO {
  mockPayEnabled: boolean
  memberLoginEnabled: boolean
  demoLogin: boolean
  tenantId: number
  storeId: number
  storeName: string
  storeAddress?: string
  tableId: number
  tableNo: string
  tableName?: string
  capacity?: number
  sessionToken?: string | null
  expiresIn?: number | null
  memberId: number
  member?: MemberInfo | null
}

export interface MenuChoice {
  name: string
  qty: number
  extra: number | string
  unavailable: boolean
}

export interface MenuGroup {
  name: string
  required: boolean
  multiple: boolean
  choices: MenuChoice[]
}

export interface MenuSku {
  stock?: number
  independent?: boolean
  skuId: number
  name: string
  price: number | string
  sort?: number
}

export interface MenuProduct {
  menuRules?: { tags: string[]; description?: string; start?: string; end?: string; groups: MenuGroup[] }
  productId: number
  name: string
  spec?: string
  unit?: string
  image?: string
  categoryId?: number
  price: number | string
  memberDiscount?: boolean
  stock?: number
  soldOut?: boolean
  skus: MenuSku[]
}

export interface MenuCategory {
  id: number
  name: string
  sort?: number
  products: MenuProduct[]
}

export interface MenuVO {
  storeId: number
  categories: MenuCategory[]
}

export interface OrderItemReq {
  choices?: string[]
  productId: number
  skuId?: number
  qty: number
}

export interface AvailableCoupon {
  instanceId: number
  activityId?: number
  title?: string
  deduct?: number | string
}

export interface CalcVO {
  memberId?: number
  lines?: Array<{
    productId: number
    skuId?: number
    productName?: string
    spec?: string
    unit?: string
    qty: number
    unitPrice: number | string
    amount: number | string
  }>
  totalAmount?: number | string
  promoAmount?: number | string
  couponAmount?: number | string
  pointsAmount?: number | string
  payableAmount?: number | string
  usedPoints?: number
  pointsAvailable?: number
  memberDiscountRate?: number | string
  availableCoupons?: AvailableCoupon[]
  calcHash?: string
  degraded?: boolean
}

export interface OrderCreateVO {
  orderNo: string
  status: string
  orderType?: string
  tableId?: number
  tableNo?: string
  guestCount?: number
  remark?: string
  totalAmount?: number | string
  promoAmount?: number | string
  couponAmount?: number | string
  pointsAmount?: number | string
  payableAmount?: number | string
  usedPoints?: number
  expireTime?: string
  payNo?: string
  payStatus?: string
  calcHash?: string
}

export interface OrderItemVO {
  productId: number
  skuId?: number
  productName: string
  spec?: string
  unitPrice?: number | string
  promoUnitPrice?: number | string
  finalUnitPrice?: number | string
  qty: number
  amount?: number | string
  isGift?: number
}

export interface OrderVO {
  id?: number
  orderNo: string
  storeId?: number
  memberId?: number
  orderType?: string
  tableId?: number
  tableNo?: string
  guestCount?: number
  remark?: string
  status: string
  totalAmount?: number | string
  promoAmount?: number | string
  couponAmount?: number | string
  pointsAmount?: number | string
  payableAmount?: number | string
  paidAmount?: number | string
  usedPoints?: number
  expireTime?: string
  paidTime?: string
  closedTime?: string
  createdAt?: string
  items?: OrderItemVO[]
}

// ===================== 接口 =====================

/** 扫桌贴二维码换取 C 会话；携带同桌旧令牌时沿用会员身份。 */
export function scan(qrToken: string, oldToken?: string): Promise<SessionVO> {
  return request<SessionVO>('/c/scan', { method: 'POST', body: { token: qrToken }, token: oldToken || '' })
}

export function fetchMe(): Promise<SessionVO> {
  return request<SessionVO>('/c/me')
}

export function requestLoginCode(phone: string): Promise<boolean> {
  return request<boolean>('/c/member/code', { body: { phone } })
}

export function memberLogin(phone: string, code: string, name?: string): Promise<SessionVO> {
  return request<SessionVO>('/c/member/login', { body: { phone, code, name } })
}

export function fetchMenu(): Promise<MenuVO> {
  return request<MenuVO>('/c/menu')
}

export function calculate(payload: {
  items: OrderItemReq[]
  couponInstanceId?: number
  usePoints?: number
}): Promise<CalcVO> {
  return request<CalcVO>('/c/calculate', { body: payload })
}

export function createOrder(
  idempotencyKey: string,
  payload: {
    items: OrderItemReq[]
    couponInstanceId?: number
    usePoints?: number
    calcHash?: string
    remark?: string
    guestCount?: number
  }
): Promise<OrderCreateVO> {
  return request<OrderCreateVO>('/c/orders', {
    body: payload,
    headers: { 'Idempotency-Key': idempotencyKey }
  })
}

export function payOrder(orderNo: string): Promise<OrderVO> {
  return request<OrderVO>(`/c/orders/${encodeURIComponent(orderNo)}/pay`, { method: 'POST' })
}

export function fetchOrder(orderNo: string): Promise<OrderVO> {
  return request<OrderVO>(`/c/orders/${encodeURIComponent(orderNo)}`)
}

export function cancelOrder(orderNo: string): Promise<OrderVO> {
  return request<OrderVO>(`/c/orders/${encodeURIComponent(orderNo)}/cancel`, { method: 'POST' })
}

export function errText(e: unknown): string {
  if (e instanceof ApiError) return e.message
  if (e instanceof Error) return e.message
  return '操作失败，请重试'
}

export function isAuthError(e: unknown): boolean {
  return e instanceof ApiError && (e.code === 40101 || e.code === 40102 || e.code === 401)
}
