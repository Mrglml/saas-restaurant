export interface PageResult<T> {
  total: number
  list: T[]
}

export interface LoginResult {
  tenantMode?: string
  accessToken: string
  tokenType: string
  expiresIn: number
  userId: number
  tenantId: number
  username: string
  displayName?: string
  roleCodes: string[]
  dataScope: string
  brandId?: number
  storeIds: number[]
  permissions?: string[]
}

export interface StoreVO {
  id: number
  tenantId: number
  brandId: number
  code: string
  name: string
  address?: string
  contactPhone?: string
  businessStatus?: number
  status?: number
}

export interface BrandVO {
  id: number
  tenantId: number
  name: string
  code?: string
  status?: number
}

export interface RuleItemVO {
  value: string
  source: string
  version: number
}

export interface EffectiveRulesVO {
  storeId?: number
  rules: Record<string, RuleItemVO>
}

export interface MemberVO {
  id: number
  phoneMask: string
  name?: string
  nickname?: string
  gender?: number
  tierNo: number
  growth: number
  points: number
  balance: string
  registerStoreId?: number
  inviteCode?: string
  inviterId?: number
  status: number
  createdAt?: string
  stats?: Record<string, unknown> | null
  tags?: Array<{ id: number; name: string }>
}

export interface StoreVariant {
  skuId: number
  name: string
  basePrice: number
  price?: number | null
  stock?: number | null
}

export interface StoreProductVO {
  defaultName?: string
  localName?: string
  localHours?: string
  localCategory?: string
  variants?: StoreVariant[]
  image?: string
  menuRules?: MenuRules
  productId: number
  productName: string
  spec?: string
  unit?: string
  categoryId?: number
  source: string
  joinMemberDiscount: boolean
  suggestPrice: string
  salePrice?: string
  priceOverride?: boolean
  effectivePrice: string
  priceSource: string
  storeStatus: number
  productStatus: number
  stock: number
}

export interface ActivityTypeVO {
  code: string
  desc: string
  category: string
  priority: string
  implemented: boolean
  ruleTemplate?: string
}

export interface ActivityVO {
  id: number
  tenantId?: number
  name: string
  activityType: string
  scopeType: string
  scopeId?: number
  ruleJson?: Record<string, unknown> | string | null
  startTime?: string
  endTime?: string
  priority?: number
  quotaTotal?: number
  quotaUsed?: number
  status: string
  description?: string
  createdAt?: string
  updatedAt?: string
  items?: ActivityItemVO[]
  skus?: ActivitySkuVO[]
}

export interface ActivityItemVO {
  id?: number
  tenantId?: number
  activityId?: number
  itemType?: string
  itemId?: number
  refType?: string
  qty?: number
  activityPrice?: string | number
  discountRate?: string | number
  pointsPrice?: number
  cashPrice?: string | number
  stockTotal?: number
  stockLeft?: number
  perLimit?: number
  sort?: number
}

export interface ActivitySkuVO {
  id?: number
  productId?: number
  skuId?: number
  activityPrice?: string | number
  stockTotal?: number
  stockLeft?: number
  perLimit?: number
}

export interface PointsItemVO {
  id: number
  tenantId?: number
  activityId?: number
  itemType?: string
  itemId: number
  refType: string
  qty?: number
  pointsPrice: number
  cashPrice?: string | number
  stockTotal?: number
  stockLeft?: number
  perLimit?: number
  sort?: number
  createdAt?: string
}

export interface ExchangeResultVO {
  exchangeNo: string
  itemId: number
  qty: number
  pointsCost: number
  cashCost?: string | number
  couponInstanceId?: number
  couponCode?: string
  redeemCodeId?: number
  redeemCode?: string
  status: string
}

export interface RewardRecordVO {
  id: number
  tenantId?: number
  memberId: number
  activityId: number
  bizKey?: string
  bizType?: string
  rewardsJson?: string
  status: string
  failReason?: string
  createdAt?: string
  updatedAt?: string
}

export interface CampaignPreviewVO {
  count: number
  exists: boolean
}

export interface CampaignExecuteVO {
  activityId: number
  total: number
  sent: number
  skipped: number
  failed: number
}

export interface CouponInstanceVO {
  id: number
  activityId: number
  code?: string
  memberId: number
  name: string
  couponType: string
  thresholdAmount?: string
  discountAmount?: string
  discountRate?: string
  status: string
  lockedOrderNo?: string
  usedOrderNo?: string
  usedTime?: string
  validFrom?: string
  validTo?: string
  createdAt?: string
}

export interface GrantBatchVO {
  successIds: number[]
  skippedIds: number[]
  failed: Array<{ id?: number; reason?: string }>
}

export interface OrderSummaryVO {
  orderNo: string
  orderType: string
  activityId?: number
  groupId?: number
  tableId?: number
  tableNo?: string
  guestCount?: number
  remark?: string
  status: string
  storeId?: number
  memberId?: number
  totalAmount: string
  promoAmount?: string
  couponAmount?: string
  pointsAmount?: string
  payableAmount: string
  paidAmount?: string
  refundedAmount?: string
  expireTime?: string
  paidTime?: string
  closedTime?: string
  createdAt?: string
}

export interface OrderVO extends OrderSummaryVO {
  id: number
  brandId?: number
  couponInstanceId?: number
  usedPoints?: number
  closeReason?: string
  releaseDone?: number
  items: Array<{
    id?: number
    productId: number
    productName: string
    spec?: string
    unitPrice: string
    promoUnitPrice?: string
    finalUnitPrice?: string
    qty: number
    amount: string
    isGift?: number
  }>
  promos: Array<{
    id?: number
    promoStage: string
    promoType: string
    activityId?: number
    couponInstanceId?: number
    title?: string
    discountAmount?: string
  }>
  steps?: Array<{
    stage: string
    base?: string
    discount?: string
    after?: string
    hits?: Array<Record<string, unknown>>
  }>
  review?: Record<string, unknown> | null
}

export interface PaymentVO {
  payNo: string
  bizType: string
  bizNo: string
  amount: string
  status: string
  channel?: string
  tenantId?: number
  storeId?: number
  memberId?: number
  notifyTime?: string
  createdAt?: string
}

export interface NotifyResultVO {
  payNo: string
  status: string
  bizType: string
  bizNo: string
  amount: string
  changed: boolean
  bizResult?: string
  orderPaidChanged?: boolean
  giftAmount?: string
  giftPoints?: number
  balance?: string
  couponInstanceIds?: number[]
}

export interface SegmentVO {
  id: number
  name: string
  ruleJson: string
  memberCount?: number
  status?: number
  lastRefreshAt?: string
  updatedAt?: string
}

export interface ActivityJoinVO {
  id: number
  activityId: number
  memberId: number
  bizNo?: string
  status: string
  couponInstanceId?: number
  reason?: string
  createdAt?: string
}

// ===== 连锁商品 / 分类 =====
export interface ChoiceGroup {
  name: string
  kind: 'TASTE' | 'ADDON' | 'SET'
  required: boolean
  multiple: boolean
  choices: Array<{ name: string; extra: number; qty: number; productId?: number }>
}

export interface MenuRules {
  tags: string[]
  description: string
  start: string
  end: string
  groups: ChoiceGroup[]
}

export interface ProdProduct {
  itemCode?: string
  costPrice?: number
  menuRules?: MenuRules
  id: number
  tenantId?: number
  source: string
  storeId?: number
  categoryId?: number
  name: string
  spec?: string
  unit?: string
  image?: string
  suggestPrice: string
  joinMemberDiscount: number
  status: number
  createdAt?: string
  updatedAt?: string
}

export interface ProdSku {
  id: number
  productId: number
  name: string
  price: string
  status?: number
  sort?: number
}

export interface ProductDetailVO {
  product: ProdProduct
  skus: ProdSku[]
}

export interface CategoryNode {
  id: number
  parentId: number
  name: string
  sort?: number
  status?: number
  children?: CategoryNode[]
}

export interface DistributeResultVO {
  created: number
  skipped: number
  failed: Array<{ id: number; reason: string }>
}

// ===== 系统管理 =====
export interface SysUserVO {
  id: number
  username: string
  displayName?: string
  phone?: string
  status?: number
  lastLoginAt?: string
  createdAt?: string
}

export interface SysRoleVO {
  id: number
  tenantId: number
  code: string
  name: string
  dataScope: string
  brandId?: number
  status?: number
  remark?: string
  createdAt?: string
}

export interface SysMenuVO {
  id: number
  parentId: number
  name: string
  type: string
  path?: string
  component?: string
  permission?: string
  icon?: string
  sort?: number
  visible?: number
  status?: number
}

// ===== 数据报表 =====
export interface OrderStatusStatVO {
  status: string
  count: number
  amount: string
}

export interface OrderTypeStatVO {
  orderType: string
  count: number
  amount: string
}

export interface OrderDailyStatVO {
  date: string
  orderCount: number
  paidAmount: string
}

export interface OrderStoreStatVO {
  storeId: number
  orderCount: number
  paidAmount: string
}

export interface OrderStatsVO {
  totalOrders: number
  todayOrders: number
  paidOrders: number
  refundOrders: number
  paidAmount: string
  todayPaidAmount: string
  promoAmount: string
  refundAmount: string
  avgTicket: string
  byStatus: OrderStatusStatVO[]
  byType: OrderTypeStatVO[]
  daily: OrderDailyStatVO[]
  topStores: OrderStoreStatVO[]
}

export interface ActivityStatsVO {
  activityId: number
  name: string
  activityType: string
  status: string
  couponGranted: number
  couponUsed: number
  rewardSuccess: number
  rewardFailed: number
  exchangeCount: number
  quotaTotal: number
  quotaUsed: number
}

export interface CouponSummaryVO {
  total: number
  unused: number
  locked: number
  used: number
  expired: number
  transfers: number
  usedRate: number
}

export interface CouponTrendPointVO {
  date: string
  granted: number
  used: number
}

export interface NameCountVO {
  name: string
  count: number
}

export interface PointsSummaryVO {
  rewardSuccessCount: number
  rewardFailedCount: number
  rewardPointsIssued: number
  rewardGrowthIssued: number
  exchangeCount: number
  exchangePointsCost: number
  exchangeCashCost: string | number
}

export interface BizPointsRowVO {
  bizType: string
  records: number
  points: number
  growth: number
}

export interface CouponPointsReportVO {
  coupon: CouponSummaryVO
  couponTrend: CouponTrendPointVO[]
  grantTypes: NameCountVO[]
  points: PointsSummaryVO
  pointsByBiz: BizPointsRowVO[]
}


// ===== 审计日志 =====
export interface LoginLogVO {
  id: number
  tenantId: number
  userId: number
  username: string
  success: number
  failReason?: string
  ip?: string
  ua?: string
  createdAt?: string
}

export interface OperLogVO {
  id: number
  tenantId: number
  userId: number
  module: string
  action: string
  method: string
  uri: string
  requestSummary?: string
  responseCode: number
  costMs: number
  traceId?: string
  ip?: string
  createdAt?: string
}

// ===== 券包发放 / 会员标签 =====
export interface GrantRespVO {
  instanceId?: number
  code?: string
  skipped?: boolean
  reason?: string
}

export interface MemTagVO {
  id: number
  tenantId?: number
  name: string
  ruleType: string
  ruleJson?: string
  status: number
  createdAt?: string
}

// ===== AI 助手（智能客服 / 营销活动智能创建） =====
export interface AiChatTurn {
  role: 'user' | 'assistant'
  content: string
}

export interface AiRecommendationVO {
  productId: number
  name: string
  spec?: string
  unit?: string
  categoryName?: string
  unitPrice: string | number
  qty: number
  subtotal: string | number
  joinMemberDiscount?: boolean
  reason?: string
}

export interface OrderAssistantVO {
  reply: string
  source: string
  sourceLabel: string
  storeId: number
  storeName: string
  recommendations: AiRecommendationVO[]
  totalAmount: string | number
  suggestions: string[]
}

export interface ActivityDraftVO {
  valid: boolean
  source?: string
  sourceLabel?: string
  reply?: string
  error?: string
  activityType?: string
  activityTypeName?: string
  name?: string
  description?: string
  scopeType?: string
  ruleJson?: Record<string, unknown> | null
  startTime?: string
  endTime?: string
  warnings?: string[]
  suggestions?: string[]
}

export interface ActivityConfirmReq {
  activityType: string
  name: string
  description?: string
  scopeType?: string
  ruleJson: Record<string, unknown>
  startTime: string
  endTime: string
  enable?: boolean
}

export interface ActivityCreateResultVO {
  activity: ActivityVO
  enabled: boolean
  enableError?: string
  reply?: string
}

export interface AgentStepVO {
  index: number
  thought?: string
  tool?: string
  args?: unknown
  result?: string
  ok?: boolean
  elapsedMs?: number
}

export interface AgentRunVO {
  runId?: number
  goal: string
  reply: string
  source: string
  sourceLabel: string
  success: boolean
  stepCount: number
  totalElapsedMs: number
  steps: AgentStepVO[]
  suggestions: string[]
  activityIds: number[]
  segmentId?: number
  segmentCount?: number
  campaignTotal?: number
  campaignSent?: number
  campaignSkipped?: number
  campaignFailed?: number
}

/** 客服 Agent 执行轨迹单步（与 AgentStepVO 结构一致） */
export type OrderAgentStepVO = AgentStepVO

export interface OrderAgentVO {
  runId?: number
  reply: string
  source: string
  sourceLabel: string
  success: boolean
  storeId: number
  storeName: string
  stepCount: number
  totalElapsedMs: number
  steps: OrderAgentStepVO[]
  recommendations: AiRecommendationVO[]
  totalAmount: string | number
  suggestions: string[]
}

export interface OrderAgentHistoryVO {
  id: number
  message: string
  reply: string
  source: string
  sourceLabel: string
  success: boolean
  stepCount: number
  totalElapsedMs: number
  createdAt: string
  steps: OrderAgentStepVO[]
}

export interface AgentRunHistoryVO {
  id: number
  goal: string
  reply: string
  source: string
  sourceLabel: string
  success: boolean
  stepCount: number
  totalElapsedMs: number
  activityIds: number[]
  segmentId?: number
  createdAt: string
  steps: AgentStepVO[]
}

/** 订单退款结果（支持部分退款/多次退款） */
export interface RefundResultVO {
  orderNo: string
  orderStatus: string
  refundNo: string
  refundStatus: string
  amount: string
  reason?: string
  refundedAmount?: string
  remainingRefundable?: string
  fullRefund?: boolean
}

export interface OrderCreateVO {
  orderNo: string
  payNo?: string
  status: string
  orderType?: string
  tableId?: number
  tableNo?: string
  guestCount?: number
  remark?: string
  totalAmount?: string
  promoAmount?: string
  couponAmount?: string
  pointsAmount?: string
  payableAmount: string
  usedPoints?: number
}

/** 扫码点餐桌台（qrToken 为桌贴二维码凭证） */
export interface DiningTableVO {
  id: number
  tenantId?: number
  storeId: number
  tableNo: string
  name?: string
  capacity?: number
  qrToken: string
  status: number
  createdAt?: string
  updatedAt?: string
}

export interface CalculateResultVO {
  totalAmount: string
  promoAmount?: string
  couponAmount?: string
  pointsAmount?: string
  payableAmount: string
  usedPoints?: number
  calcHash?: string
}

/** 购物车条目（含实时算价） */
export interface CartItemVO {
  id: number
  storeId: number
  productId: number
  skuId?: number
  qty: number
  productName?: string
  spec?: string
  unit?: string
  price?: string
  saleable?: boolean
  amount?: string
}

export interface CartVO {
  storeId: number
  memberId: number
  totalQty: number
  totalAmount: string
  allSaleable: boolean
  items: CartItemVO[]
}

// ===== 经营参谋（门店经营分析 Agent · 分析 → 执行 → 复盘闭环） =====
export interface InsightDailyPointVO {
  date: string
  paidAmount: number | string
  orderCount: number
}

export interface InsightOverviewVO {
  from?: string
  to?: string
  previousFrom?: string
  previousTo?: string
  paidAmount: number | string
  orderCount: number
  avgTicket: number | string
  promoAmount: number | string
  refundAmount: number | string
  payingMembers: number
  repeatBuyers: number
  repeatRatePct: number
  revenueChangePct: number
  orderChangePct: number
  avgTicketChangePct: number
  repeatRateChangePct: number
  dailyTrend: InsightDailyPointVO[]
}

export interface InsightMemberHealthVO {
  totalMembers: number
  newMembers: number
  dormantMembers: number
  neverPurchasedMembers: number
  dormantRatePct: number
  dormantDays: number
}

export interface InsightCouponEffectVO {
  granted: number
  used: number
  unused: number
  expired: number
  usedRatePct: number
  prevGranted: number
  prevUsed: number
  prevUsedRatePct: number
  usedRateChangePct: number
}

export interface InsightProductSalesVO {
  productId?: number | null
  productName?: string
  qty: number
  amount: number | string
}

export interface InsightProductInsightVO {
  onSaleProductCount: number
  soldProductCount: number
  sellThroughRatePct: number
  topProducts: InsightProductSalesVO[]
}

export interface InsightStoreRankVO {
  rank: number
  storeId?: number | null
  storeName?: string
  paidAmount: number | string
  orderCount: number
  payingMembers: number
  sharePct: number
}

export interface InsightAnomalyVO {
  code: string
  level: string
  title: string
  evidence?: string
  advice?: string
}

export interface InsightActionVO {
  code: string
  title: string
  detail?: string
  executable: boolean
  marketingGoal?: string | null
}

export interface InsightReportVO {
  periodKey?: string
  periodLabel?: string
  from?: string
  to?: string
  previousFrom?: string
  previousTo?: string
  scopeLabel?: string
  generatedAt?: string
  overview?: InsightOverviewVO
  memberHealth?: InsightMemberHealthVO
  couponEffect?: InsightCouponEffectVO
  productInsight?: InsightProductInsightVO
  storeRanking: InsightStoreRankVO[]
  anomalies: InsightAnomalyVO[]
  actions: InsightActionVO[]
  highlights: string[]
  dataWarnings: string[]
}

export interface InsightStepVO {
  index: number
  thought?: string
  tool?: string
  args?: unknown
  result?: string
  ok?: boolean
  elapsedMs?: number
}

export interface InsightAgentRunVO {
  runId?: number
  runtimeRunId?: string
  tokensUsed?: number
  fallbackReason?: string
  goal: string
  periodKey?: string
  periodLabel?: string
  reply: string
  source: string
  sourceLabel: string
  success: boolean
  stepCount: number
  totalElapsedMs: number
  steps: InsightStepVO[]
  suggestions: string[]
  report?: InsightReportVO
}

export interface InsightRunHistoryVO {
  id: number
  runtimeRunId?: string
  tokensUsed?: number
  fallbackReason?: string
  goal: string
  periodKey?: string
  periodLabel?: string
  reply: string
  source: string
  sourceLabel: string
  success: boolean
  stepCount: number
  totalElapsedMs: number
  createdAt?: string
  triggerType?: string
  alerted?: boolean
  report?: InsightReportVO
  steps: InsightStepVO[]
}

export interface InsightActionExecuteReq {
  runId: number
  actionCode: string
  confirmed: boolean
}

export interface InsightReviewVO {
  status: string
  readyAt?: string
  daysElapsed: number
  from?: string
  to?: string
  granted: number
  used: number
  usedRatePct: number
  prevGranted: number
  prevUsed: number
  prevUsedRatePct: number
  usedRateChangePct: number
  verdict?: string
  verdictLabel?: string
  summary?: string
}

export interface InsightExecutionVO {
  id: number
  runId?: number
  actionCode?: string
  actionTitle?: string
  marketingGoal?: string
  status: string
  success: boolean
  alreadyExecuted: boolean
  reply?: string
  errorMsg?: string
  marketingRunId?: number
  marketingRuntimeRunId?: string
  marketingSource?: string
  marketingSourceLabel?: string
  marketingTokensUsed?: number
  fallbackReason?: string
  marketingStepCount: number
  activityIds: number[]
  segmentId?: number
  segmentCount?: number
  campaignTotal?: number
  campaignSent?: number
  campaignSkipped?: number
  campaignFailed?: number
  elapsedMs: number
  createdAt?: string
  reviewStatus?: string
  reviewReadyAt?: string
  review?: InsightReviewVO
}

export interface InsightPatrolConfigVO {
  enabled: boolean
  periodKey: string
  periodLabel: string
  scopeLabel?: string
  lastPatrolAt?: string
  lastRunId?: number
  lastAnomalyCount: number
  hasAlert: boolean
  schedule?: string
}

export interface InsightPatrolUpdateReq {
  enabled: boolean
  periodKey: string
}
