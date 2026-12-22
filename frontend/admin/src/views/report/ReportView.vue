<template>
  <div class="page">
    <div class="report-head page-card">
      <div>
        <h3 class="head-title">经营数据报表</h3>
        <p class="muted">
          订单指标按当前账号数据范围实时聚合（{{ scopeText }}）；活动效果取自统一活动表 mkt_activity 的券、发奖与积分兑换统计。
        </p>
      </div>
      <div class="head-actions">
        <span class="muted" v-if="updatedAt">更新于 {{ updatedAt }}</span>
        <el-button type="primary" :loading="loading" @click="loadAll">刷新数据</el-button>
      </div>
    </div>

    <!-- 订单核心指标 -->
    <div class="stat-grid">
      <div class="stat-card primary">
        <div class="stat-label">支付金额</div>
        <div class="stat-value">¥{{ money(stats?.paidAmount) }}</div>
        <div class="stat-foot">今日 ¥{{ money(stats?.todayPaidAmount) }}</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">已支付订单</div>
        <div class="stat-value">{{ stats?.paidOrders ?? '-' }}</div>
        <div class="stat-foot">共 {{ stats?.totalOrders ?? 0 }} 单 · 今日新增 {{ stats?.todayOrders ?? 0 }} 单</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">客单价</div>
        <div class="stat-value">¥{{ money(stats?.avgTicket) }}</div>
        <div class="stat-foot">支付金额 / 已支付订单</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">营销让利</div>
        <div class="stat-value">¥{{ money(stats?.promoAmount) }}</div>
        <div class="stat-foot">已支付订单：促销 + 券 + 积分抵扣</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">退款金额</div>
        <div class="stat-value danger">¥{{ money(stats?.refundAmount) }}</div>
        <div class="stat-foot">退款订单 {{ stats?.refundOrders ?? 0 }} 笔</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">营销活动</div>
        <div class="stat-value">{{ actStats.length }}</div>
        <div class="stat-foot">券核销 {{ totalCouponUsed }} 张 · 发奖 {{ totalRewardSuccess }} 次</div>
      </div>
    </div>

    <el-row :gutter="14">
      <el-col :xs="24" :md="15">
        <div class="page-card panel">
          <div class="panel-head">
            <h4 class="card-title">近 7 日订单趋势</h4>
            <div class="legend">
              <span class="legend-item"><i class="dot bar"></i>订单数（单）</span>
              <span class="legend-item"><i class="dot line"></i>支付金额（元）</span>
            </div>
          </div>
          <div v-if="daily.length" class="trend-wrap">
            <svg class="trend-svg" :viewBox="`0 0 ${chart.W} ${chart.H}`" role="img" aria-label="近 7 日订单趋势">
              <!-- 网格线 -->
              <line
                v-for="(gy, idx) in chart.gridY"
                :key="idx"
                :x1="chart.padL"
                :x2="chart.W - chart.padR"
                :y1="gy"
                :y2="gy"
                stroke="var(--chart-grid)"
                stroke-dasharray="3 3"
                stroke-width="1"
              />
              <!-- 左轴：订单数 -->
              <text
                v-for="(gy, idx) in chart.gridY"
                :key="'ly' + idx"
                :x="chart.padL - 6"
                :y="gy + 3"
                text-anchor="end"
                class="axis-text"
              >
                {{ chart.orderTicks[idx] }}
              </text>
              <!-- 柱：订单数 -->
              <g v-for="b in chart.bars" :key="b.label">
                <rect :x="b.x" :y="b.y" :width="b.w" :height="b.h" rx="4" fill="var(--chart-bar)" />
                <title>{{ b.label }}：订单 {{ b.orders }} 单，支付 ¥{{ money(b.paid) }}</title>
                <text v-if="b.orders > 0" :x="b.cx" :y="b.y - 5" text-anchor="middle" class="bar-text">
                  {{ b.orders }}
                </text>
                <text :x="b.cx" :y="chart.H - 8" text-anchor="middle" class="axis-text">{{ b.label }}</text>
              </g>
              <!-- 折线：支付金额 -->
              <polyline
                v-if="chart.bars.length > 1"
                :points="chart.linePoints"
                fill="none"
                stroke="var(--chart-line)"
                stroke-width="2"
                stroke-linejoin="round"
                stroke-linecap="round"
              />
              <circle v-for="b in chart.bars" :key="'c' + b.label" :cx="b.cx" :cy="b.lineY" r="3.5" fill="var(--app-bg)" stroke="var(--chart-line)" stroke-width="2">
                <title>{{ b.label }}：支付 ¥{{ money(b.paid) }}</title>
              </circle>
            </svg>
          </div>
          <el-empty v-else description="暂无订单数据" :image-size="70" />
        </div>
      </el-col>

      <el-col :xs="24" :md="9">
        <div class="page-card panel">
          <h4 class="card-title">订单状态分布</h4>
          <div v-if="statusRows.length" class="status-list">
            <div v-for="s in statusRows" :key="s.status" class="status-row">
              <div class="status-top">
                <el-tag size="small" :type="statusMeta(s.status).type" effect="light">
                  {{ statusMeta(s.status).label }}
                </el-tag>
                <span class="status-count">{{ s.count }} 单</span>
                <span class="money status-amount">¥{{ money(s.amount) }}</span>
              </div>
              <el-progress
                :percentage="pctNum(s.count, stats?.totalOrders || 0)"
                :stroke-width="6"
                :show-text="false"
                :color="statusMeta(s.status).color"
              />
            </div>
          </div>
          <el-empty v-else description="暂无数据" :image-size="70" />
        </div>
      </el-col>
    </el-row>

    <el-row :gutter="14" class="row-gap">
      <el-col :xs="24" :md="12">
        <div class="page-card panel">
          <h4 class="card-title">订单类型分布</h4>
          <el-table :data="typeRows" border stripe size="small" v-loading="loading">
            <el-table-column label="订单类型" width="130">
              <template #default="{ row }">
                <el-tag size="small" effect="plain">{{ typeLabel(row.orderType) }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="count" label="订单数" width="90" align="right" />
            <el-table-column label="已支付金额" align="right">
              <template #default="{ row }">
                <span class="money">¥{{ money(row.amount) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="占比" min-width="140">
              <template #default="{ row }">
                <el-progress
                  :percentage="pctNum(row.count, stats?.totalOrders || 0)"
                  :stroke-width="6"
                  :show-text="false"
                  color="var(--chart-line)"
                />
                <span class="muted">{{ pct(row.count, stats?.totalOrders || 0) }}</span>
              </template>
            </el-table-column>
          </el-table>
        </div>
      </el-col>

      <el-col :xs="24" :md="12">
        <div class="page-card panel">
          <h4 class="card-title">门店支付 Top 5</h4>
          <el-table :data="stats?.topStores || []" border stripe size="small" v-loading="loading">
            <el-table-column label="门店" min-width="140">
              <template #default="{ row }">
                {{ storeName(row.storeId) }}
                <span class="muted">#{{ row.storeId }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="orderCount" label="已支付订单" width="100" align="right" />
            <el-table-column label="支付金额" width="120" align="right">
              <template #default="{ row }">
                <span class="money">¥{{ money(row.paidAmount) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="占比" min-width="120">
              <template #default="{ row }">
                <el-progress
                  :percentage="pctNum(Number(row.paidAmount), Number(stats?.paidAmount || 0))"
                  :stroke-width="6"
                  :show-text="false"
                  color="var(--el-color-primary)"
                />
              </template>
            </el-table-column>
            <template #empty>
              <span class="muted">暂无已支付订单</span>
            </template>
          </el-table>
        </div>
      </el-col>
    </el-row>

    <div class="page-card panel" style="margin-top: 14px">
      <div class="panel-head">
        <h4 class="card-title">营销活动效果</h4>
        <span class="muted">券发放 / 核销、支付后发奖、积分商城兑换（最多展示最近 100 个活动）</span>
      </div>
      <el-table :data="actStats" border stripe size="small" v-loading="loadingAct">
        <el-table-column prop="activityId" label="ID" width="70" />
        <el-table-column prop="name" label="活动名称" min-width="150" show-overflow-tooltip />
        <el-table-column prop="activityType" label="类型" width="140" />
        <el-table-column label="状态" width="96">
          <template #default="{ row }">
            <el-tag size="small" :type="actStatusMeta(row.status).type">{{ actStatusMeta(row.status).label }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="配额使用" min-width="150">
          <template #default="{ row }">
            <template v-if="row.quotaTotal > 0">
              <el-progress
                :percentage="pctNum(row.quotaUsed, row.quotaTotal)"
                :stroke-width="6"
                :show-text="false"
                :color="pctNum(row.quotaUsed, row.quotaTotal) >= 90 ? 'var(--app-danger)' : 'var(--el-color-primary)'"
              />
              <span class="muted">{{ row.quotaUsed }} / {{ row.quotaTotal }}</span>
            </template>
            <span v-else class="muted">不限</span>
          </template>
        </el-table-column>
        <el-table-column label="券发放" width="84" align="right">
          <template #default="{ row }">{{ row.couponGranted }}</template>
        </el-table-column>
        <el-table-column label="券核销" width="84" align="right">
          <template #default="{ row }">{{ row.couponUsed }}</template>
        </el-table-column>
        <el-table-column label="核销率" width="84" align="right">
          <template #default="{ row }">
            <span class="money">{{ pct(row.couponUsed, row.couponGranted) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="发奖成功" width="90" align="right">
          <template #default="{ row }">{{ row.rewardSuccess }}</template>
        </el-table-column>
        <el-table-column label="发奖失败" width="90" align="right">
          <template #default="{ row }">
            <span :class="{ 'text-danger': row.rewardFailed > 0 }">{{ row.rewardFailed }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="exchangeCount" label="兑换次数" width="90" align="right" />
        <template #empty>
          <span class="muted">暂无活动数据</span>
        </template>
      </el-table>
    </div>

    <!-- 券与积分报表 -->
    <div class="page-card panel" style="margin-top: 14px" v-loading="loadingReport">
      <div class="panel-head">
        <h4 class="card-title">券与积分报表</h4>
        <span class="muted">券状态与核销率、发放渠道、近 7 日发放/核销趋势；发奖积分/成长与积分商城兑换（当前租户）</span>
      </div>
      <template v-if="report">
        <div class="mini-grid">
          <div class="mini-card">
            <div class="mini-label">券发放总量</div>
            <div class="mini-value">{{ report.coupon.total }}</div>
            <div class="mini-foot">已核销 {{ report.coupon.used }} 张 · 核销率 {{ report.coupon.usedRate }}%</div>
          </div>
          <div class="mini-card">
            <div class="mini-label">未使用 / 锁定中</div>
            <div class="mini-value">{{ report.coupon.unused }} / {{ report.coupon.locked }}</div>
            <div class="mini-foot">已过期 {{ report.coupon.expired }} 张 · 转赠 {{ report.coupon.transfers }} 次</div>
          </div>
          <div class="mini-card">
            <div class="mini-label">发奖累计积分</div>
            <div class="mini-value">{{ report.points.rewardPointsIssued }}</div>
            <div class="mini-foot">成功 {{ report.points.rewardSuccessCount }} 次 · 失败 {{ report.points.rewardFailedCount }} 次</div>
          </div>
          <div class="mini-card">
            <div class="mini-label">发奖累计成长值</div>
            <div class="mini-value">{{ report.points.rewardGrowthIssued }}</div>
            <div class="mini-foot">来自事件型发奖与订单奖励</div>
          </div>
          <div class="mini-card">
            <div class="mini-label">积分商城兑换</div>
            <div class="mini-value">{{ report.points.exchangeCount }}</div>
            <div class="mini-foot">消耗 {{ report.points.exchangePointsCost }} 积分 · 补差 ¥{{ money(report.points.exchangeCashCost) }}</div>
          </div>
        </div>

        <el-row :gutter="14" class="row-gap">
          <el-col :xs="24" :md="10">
            <h5 class="sub-title">券状态分布</h5>
            <div class="status-list">
              <div v-for="s in couponStatusRows" :key="s.label" class="status-row">
                <div class="status-top">
                  <el-tag size="small" :type="s.type" effect="light">{{ s.label }}</el-tag>
                  <span class="status-count">{{ s.value }} 张</span>
                  <span class="muted status-amount">{{ pct(s.value, report.coupon.total) }}</span>
                </div>
                <el-progress
                  :percentage="pctNum(s.value, report.coupon.total)"
                  :stroke-width="6"
                  :show-text="false"
                  :color="s.color"
                />
              </div>
            </div>
            <h5 class="sub-title" style="margin-top: 16px">发放渠道</h5>
            <div v-if="report.grantTypes.length" class="channel-list">
              <el-tag v-for="g in report.grantTypes" :key="g.name" size="small" effect="plain" round>
                {{ grantLabel(g.name) }} · {{ g.count }} 张
              </el-tag>
            </div>
            <span v-else class="muted">暂无发券记录</span>
          </el-col>

          <el-col :xs="24" :md="14">
            <div class="panel-head" style="margin-bottom: 2px">
              <h5 class="sub-title" style="margin: 0">近 7 日券发放 / 核销趋势</h5>
              <div class="legend">
                <span class="legend-item"><i class="dot bar"></i>发放（张）</span>
                <span class="legend-item"><i class="dot line"></i>核销（张）</span>
              </div>
            </div>
            <svg
              v-if="report.couponTrend.length"
              class="trend-svg coupon-svg"
              :viewBox="`0 0 ${couponChart.W} ${couponChart.H}`"
              role="img"
              aria-label="近 7 日券发放与核销趋势"
            >
              <line
                v-for="gy in [couponChart.padT, couponChart.baseline]"
                :key="gy"
                :x1="couponChart.padL"
                :x2="couponChart.W - 10"
                :y1="gy"
                :y2="gy"
                stroke="var(--chart-grid)"
                stroke-dasharray="3 3"
                stroke-width="1"
              />
              <g v-for="b in couponChart.bars" :key="b.label">
                <rect :x="b.gx" :y="b.gy" :width="b.gw" :height="b.gh" rx="3" fill="var(--chart-bar)" />
                <rect :x="b.ux" :y="b.uy" :width="b.uw" :height="b.uh" rx="3" fill="var(--chart-line)" />
                <title>{{ b.label }}：发放 {{ b.granted }} 张，核销 {{ b.used }} 张</title>
                <text :x="b.cx" :y="couponChart.H - 6" text-anchor="middle" class="axis-text">{{ b.label }}</text>
              </g>
            </svg>
            <el-empty v-else description="暂无趋势数据" :image-size="60" />

            <h5 class="sub-title" style="margin-top: 12px">发奖明细（按事件类型）</h5>
            <el-table :data="report.pointsByBiz" border stripe size="small">
              <el-table-column label="事件类型" width="170">
                <template #default="{ row }">
                  <el-tag size="small" effect="plain">{{ bizLabel(row.bizType) }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="records" label="成功记录" width="90" align="right" />
              <el-table-column label="发放积分" width="100" align="right">
                <template #default="{ row }">{{ row.points }}</template>
              </el-table-column>
              <el-table-column label="发放成长值" width="110" align="right">
                <template #default="{ row }">{{ row.growth }}</template>
              </el-table-column>
              <template #empty>
                <span class="muted">暂无发奖记录</span>
              </template>
            </el-table>
          </el-col>
        </el-row>
      </template>
      <el-empty v-else description="暂无券与积分数据" :image-size="70" />
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '@/stores/auth'
import { getOrderStats } from '@/api/trade'
import { getCouponPointsReport, listActivityStats } from '@/api/marketing'
import { listStores } from '@/api/org'
import type { ActivityStatsVO, CouponPointsReportVO, OrderStatsVO } from '@/types'

type TagType = 'success' | 'warning' | 'danger' | 'info' | 'primary' | undefined

const STATUS_META: Record<string, { label: string; type: TagType; color: string }> = {
  CREATED: { label: '待支付', type: 'warning', color: 'var(--chart-status-created)' },
  PAID: { label: '已支付', type: 'success', color: 'var(--chart-status-paid)' },
  COMPLETED: { label: '已完成', type: 'primary', color: 'var(--chart-status-completed)' },
  REFUNDING: { label: '退款中', type: 'warning', color: 'var(--chart-status-created)' },
  REFUNDED: { label: '已退款', type: 'danger', color: 'var(--chart-status-refunded)' },
  CLOSED: { label: '已关闭', type: 'info', color: 'var(--chart-status-closed)' }
}

const TYPE_LABEL: Record<string, string> = {
  NORMAL: '普通订单',
  SECKILL: '秒杀订单',
  GROUP_BUY: '拼团订单'
}

const ACT_STATUS: Record<string, { label: string; type: TagType }> = {
  DRAFT: { label: '草稿', type: 'info' },
  ENABLED: { label: '启用中', type: 'success' },
  DISABLED: { label: '已停用', type: 'warning' },
  EXPIRED: { label: '已过期', type: 'danger' }
}

const auth = useAuthStore()
const loading = ref(false)
const loadingAct = ref(false)
const loadingReport = ref(false)
const stats = ref<OrderStatsVO | null>(null)
const actStats = ref<ActivityStatsVO[]>([])
const report = ref<CouponPointsReportVO | null>(null)
const storeNames = ref<Record<number, string>>({})
const updatedAt = ref('')

const scopeText = computed(() => {
  const map: Record<string, string> = { ALL: '全部数据', BRAND: '品牌', STORE: '门店', CUSTOM: '自定义' }
  const s = auth.profile?.dataScope
  return s ? map[s] || s : '全部数据'
})

const daily = computed(() => stats.value?.daily || [])

const statusRows = computed(() => {
  const rows = (stats.value?.byStatus || []).slice()
  rows.sort((a, b) => b.count - a.count)
  return rows
})

const typeRows = computed(() => {
  const rows = (stats.value?.byType || []).slice()
  rows.sort((a, b) => b.count - a.count)
  return rows
})

const totalCouponUsed = computed(() => actStats.value.reduce((s, a) => s + a.couponUsed, 0))
const totalRewardSuccess = computed(() => actStats.value.reduce((s, a) => s + a.rewardSuccess, 0))

type TagColor = 'success' | 'warning' | 'danger' | 'info' | 'primary' | undefined

const couponStatusRows = computed(() => {
  const c = report.value?.coupon
  if (!c) return []
  const rows: Array<{ label: string; value: number; type: TagColor; color: string }> = [
    { label: '已核销', value: c.used, type: 'success', color: 'var(--chart-status-paid)' },
    { label: '未使用', value: c.unused, type: 'primary', color: 'var(--chart-line)' },
    { label: '锁定中', value: c.locked, type: 'warning', color: 'var(--chart-status-created)' },
    { label: '已过期', value: c.expired, type: 'info', color: 'var(--chart-status-closed)' }
  ]
  return rows
})

const couponChart = computed(() => {
  const W = 640
  const H = 180
  const padL = 24
  const padR = 10
  const padT = 16
  const padB = 24
  const innerW = W - padL - padR
  const innerH = H - padT - padB
  const d = report.value?.couponTrend || []
  const max = Math.max(1, ...d.map((x) => Math.max(x.granted, x.used)))
  const slot = innerW / Math.max(1, d.length)
  const baseline = padT + innerH
  const bars = d.map((x, i) => {
    const cx = padL + slot * i + slot / 2
    const gh = (x.granted / max) * innerH
    const uh = (x.used / max) * innerH
    return {
      label: x.date,
      granted: x.granted,
      used: x.used,
      cx,
      gx: cx - 15,
      gy: baseline - gh,
      gw: 12,
      gh,
      ux: cx + 3,
      uy: baseline - uh,
      uw: 12,
      uh
    }
  })
  return { W, H, padL, padT, innerH, baseline, bars }
})

const GRANT_LABEL: Record<string, string> = {
  MANUAL: '后台发放',
  CAMPAIGN: '精准营销',
  REWARD: '事件发奖',
  PACK: '券包发放',
  EXCHANGE: '积分兑换',
  SECKILL: '秒杀',
  GROUP_BUY: '拼团'
}
function grantLabel(code: string) {
  return GRANT_LABEL[code] || code
}

const BIZ_LABEL: Record<string, string> = {
  REGISTER: '注册',
  SIGN_IN: '签到',
  OPEN_CARD: '开卡',
  JOIN_MEMBER: '入会',
  INVITE_REGISTER: '邀请注册',
  ORDER_REWARD: '订单奖励',
  ORDER_FULL_AMOUNT_REWARD: '满额奖励',
  ORDER_FULL_TIMES_REWARD: '满次奖励',
  PAY_SUCCESS: '支付成功',
  TOPUP: '充值',
  UNKNOWN: '未知'
}
function bizLabel(code: string) {
  return BIZ_LABEL[code] || code
}

const chart = computed(() => {
  const W = 640
  const H = 200
  const padL = 40
  const padR = 20
  const padT = 20
  const padB = 26
  const innerW = W - padL - padR
  const innerH = H - padT - padB
  const d = daily.value
  const maxOrders = Math.max(1, ...d.map((x) => x.orderCount))
  const maxPaid = Math.max(1, ...d.map((x) => Number(x.paidAmount)))
  const slot = innerW / Math.max(1, d.length)
  const bars = d.map((x, i) => {
    const orders = Number(x.orderCount || 0)
    const paid = Number(x.paidAmount || 0)
    const h = (orders / maxOrders) * innerH
    const bw = Math.min(30, slot * 0.42)
    const cx = padL + slot * i + slot / 2
    const lineY = padT + innerH - (paid / maxPaid) * innerH
    return { label: x.date, orders, paid, cx, x: cx - bw / 2, y: padT + innerH - h, w: bw, h, lineY }
  })
  const linePoints = bars.map((b) => `${b.cx.toFixed(1)},${b.lineY.toFixed(1)}`).join(' ')
  const gridY = [padT, padT + innerH / 2, padT + innerH]
  const orderTicks = [maxOrders, Math.round(maxOrders / 2), 0]
  return { W, H, padL, padR, padT, innerH, bars, linePoints, gridY, orderTicks }
})

function money(v?: string | number | null) {
  const n = Number(v ?? 0)
  return (Number.isFinite(n) ? n : 0).toLocaleString('zh-CN', {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2
  })
}

function pctNum(a: number, b: number) {
  if (!b) return 0
  return Math.min(100, Math.round((a / b) * 1000) / 10)
}

function pct(a: number, b: number) {
  if (!b) return '0%'
  return `${((a / b) * 100).toFixed(1)}%`
}

function statusMeta(s: string) {
  return STATUS_META[s] || { label: s, type: 'info' as TagType, color: 'var(--chart-status-closed)' }
}

function typeLabel(t: string) {
  return TYPE_LABEL[t] || t
}

function actStatusMeta(s: string) {
  return ACT_STATUS[s] || { label: s || '-', type: 'info' as TagType }
}

function storeName(id: number) {
  return storeNames.value[id] || `门店 #${id}`
}

function nowText() {
  const d = new Date()
  const p = (n: number) => String(n).padStart(2, '0')
  return `${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`
}

async function loadAll() {
  loading.value = true
  loadingAct.value = true
  loadingReport.value = true
  try {
    const [s, a, r] = await Promise.allSettled([getOrderStats(), listActivityStats(), getCouponPointsReport()])
    if (s.status === 'fulfilled') {
      stats.value = s.value
    } else {
      ElMessage.error('订单统计加载失败：' + (s.reason?.message || '未知错误'))
    }
    if (a.status === 'fulfilled') {
      actStats.value = a.value
    } else {
      ElMessage.error('活动效果加载失败：' + (a.reason?.message || '未知错误'))
    }
    if (r.status === 'fulfilled') {
      report.value = r.value
    } else {
      ElMessage.error('券与积分报表加载失败：' + (r.reason?.message || '未知错误'))
    }
    updatedAt.value = nowText()
  } finally {
    loading.value = false
    loadingAct.value = false
    loadingReport.value = false
  }
}

async function loadStores() {
  try {
    const list = await listStores()
    const map: Record<number, string> = {}
    for (const s of list) map[s.id] = s.name
    storeNames.value = map
  } catch {
    // 门店名称仅用于展示，失败时回退为 门店 #id
  }
}

onMounted(() => {
  loadStores()
  loadAll()
})
</script>

<style scoped>
.report-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 16px;
  margin-bottom: 14px;
}
.head-title {
  margin: 0 0 4px;
  font-size: 17px;
}
.head-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  white-space: nowrap;
}
@media (max-width: 760px) {
  .report-head {
    flex-direction: column;
    align-items: stretch;
    gap: 10px;
  }
  .head-actions {
    justify-content: space-between;
    flex-wrap: wrap;
    white-space: normal;
  }
  .legend {
    flex-wrap: wrap;
    gap: 8px 12px;
  }
  .stat-value {
    font-size: 20px;
  }
  .mini-value {
    font-size: 19px;
  }
}
.stat-grid {
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: 12px;
  margin-bottom: 14px;
}
@media (max-width: 1280px) {
  .stat-grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}
@media (max-width: 760px) {
  .stat-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
.stat-card {
  background: var(--app-surface);
  border-radius: 10px;
  padding: 14px 16px;
  box-shadow: 0 1px 2px rgba(20, 24, 31, 0.04);
  border: 1px solid transparent;
}
.stat-card.primary {
  background: var(--app-surface-gradient);
  border-color: var(--app-border-warm);
}
.stat-label {
  font-size: 12px;
  color: var(--app-text-secondary);
}
.stat-value {
  font-size: 24px;
  font-weight: 700;
  margin: 6px 0 2px;
  color: var(--app-text);
  font-variant-numeric: tabular-nums;
}
.stat-value.danger {
  color: var(--app-danger-text);
}
.stat-foot {
  font-size: 11px;
  color: var(--app-text-muted);
  line-height: 1.5;
}
.panel {
  height: 100%;
}
.panel-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 8px;
  gap: 10px;
  flex-wrap: wrap;
}
.card-title {
  margin: 0 0 8px;
  font-size: 15px;
}
.panel-head .card-title {
  margin: 0;
}
.legend {
  display: flex;
  gap: 14px;
  font-size: 12px;
  color: var(--app-text-secondary);
}
.legend-item {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}
.dot {
  display: inline-block;
  width: 10px;
  height: 10px;
  border-radius: 2px;
}
.dot.bar {
  background: var(--chart-bar);
}
.dot.line {
  background: var(--chart-line);
  border-radius: 50%;
}
.trend-wrap {
  padding: 6px 0 0;
}
.trend-svg {
  display: block;
  width: 100%;
  height: auto;
}
.axis-text {
  font-size: 10px;
  fill: var(--chart-axis-text);
}
.bar-text {
  font-size: 10px;
  fill: var(--app-text-secondary);
  font-weight: 600;
}
.status-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding-top: 4px;
}
.status-row {
  display: flex;
  flex-direction: column;
  gap: 5px;
}
.status-top {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
}
.status-count {
  color: var(--app-text);
}
.status-amount {
  margin-left: auto;
}
.row-gap {
  margin-bottom: 0;
}
.text-danger {
  color: var(--app-danger-text);
  font-weight: 600;
}
.mini-grid {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 10px;
  margin-bottom: 14px;
}
@media (max-width: 1280px) {
  .mini-grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}
@media (max-width: 760px) {
  .mini-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
.mini-card {
  background: var(--app-surface);
  border: 1px solid var(--app-border-warm);
  border-radius: 10px;
  padding: 12px 14px;
}
.mini-label {
  font-size: 12px;
  color: var(--app-text-secondary);
}
.mini-value {
  font-size: 22px;
  font-weight: 700;
  margin: 4px 0 2px;
  color: var(--app-text);
  font-variant-numeric: tabular-nums;
}
.mini-foot {
  font-size: 11px;
  color: var(--app-text-muted);
  line-height: 1.5;
}
.sub-title {
  margin: 0 0 8px;
  font-size: 13px;
  font-weight: 600;
  color: var(--app-text);
}
.channel-list {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.coupon-svg {
  max-height: 190px;
}
</style>
