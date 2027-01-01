<template>
  <div class="report-panel">
    <!-- 数据降级提示 -->
    <el-alert
      v-for="(w, wi) in report.dataWarnings || []"
      :key="'warn' + wi"
      :title="`数据提示：${w}`"
      type="warning"
      :closable="false"
      show-icon
      class="data-warning"
    />

    <!-- 关键指标（本期 vs 上期等长周期） -->
    <div v-if="report.overview" class="ov">
      <div class="ov-head">
        <span class="ov-range">{{ report.from }} ~ {{ report.to }}</span>
        <span class="muted">
          对比上期 {{ report.previousFrom }} ~ {{ report.previousTo }}
          <template v-if="report.scopeLabel"> · {{ report.scopeLabel }}</template>
        </span>
      </div>
      <div class="kpi-grid">
        <div class="kpi">
          <div class="kpi-label">支付金额</div>
          <div class="kpi-value">¥{{ money(report.overview.paidAmount) }}</div>
          <div class="kpi-delta" :class="deltaClass(report.overview.revenueChangePct)">
            {{ signedPct(report.overview.revenueChangePct) }} 环比
          </div>
        </div>
        <div class="kpi">
          <div class="kpi-label">订单数</div>
          <div class="kpi-value">{{ report.overview.orderCount }}</div>
          <div class="kpi-delta" :class="deltaClass(report.overview.orderChangePct)">
            {{ signedPct(report.overview.orderChangePct) }} 环比
          </div>
        </div>
        <div class="kpi">
          <div class="kpi-label">客单价</div>
          <div class="kpi-value">¥{{ money(report.overview.avgTicket) }}</div>
          <div class="kpi-delta" :class="deltaClass(report.overview.avgTicketChangePct)">
            {{ signedPct(report.overview.avgTicketChangePct) }} 环比
          </div>
        </div>
        <div class="kpi">
          <div class="kpi-label">复购率</div>
          <div class="kpi-value">{{ pct(report.overview.repeatRatePct) }}%</div>
          <div class="kpi-delta" :class="deltaClass(report.overview.repeatRateChangePct)">
            {{ signedPct(report.overview.repeatRateChangePct, ' 百分点') }} 环比
          </div>
        </div>
        <div class="kpi">
          <div class="kpi-label">优惠让利</div>
          <div class="kpi-value">¥{{ money(report.overview.promoAmount) }}</div>
          <div class="kpi-delta muted">
            支付会员 {{ report.overview.payingMembers }} 人 · 复购 {{ report.overview.repeatBuyers }} 人
          </div>
        </div>
        <div class="kpi">
          <div class="kpi-label">退款金额</div>
          <div class="kpi-value">¥{{ money(report.overview.refundAmount) }}</div>
          <div class="kpi-delta muted">已支付订单退款汇总</div>
        </div>
      </div>
    </div>

    <!-- 会员健康 / 券效果 / 商品动销 -->
    <div class="health-grid">
      <div v-if="report.memberHealth" class="mini-card">
        <div class="mini-title">会员健康</div>
        <div class="mini-stats">
          <div class="mini-item">
            <span class="mini-num">{{ report.memberHealth.totalMembers }}</span>
            <span class="mini-label">总会员</span>
          </div>
          <div class="mini-item">
            <span class="mini-num">{{ report.memberHealth.newMembers }}</span>
            <span class="mini-label">本期新增</span>
          </div>
          <div class="mini-item">
            <span class="mini-num warn">{{ report.memberHealth.dormantMembers }}</span>
            <span class="mini-label">沉睡（{{ report.memberHealth.dormantDays }} 天未消费）</span>
          </div>
          <div class="mini-item">
            <span class="mini-num">{{ report.memberHealth.neverPurchasedMembers }}</span>
            <span class="mini-label">从未购买</span>
          </div>
        </div>
        <div class="mini-foot muted">沉睡会员占比 {{ pct(report.memberHealth.dormantRatePct) }}%</div>
      </div>

      <div v-if="report.couponEffect" class="mini-card">
        <div class="mini-title">优惠券效果</div>
        <div class="mini-stats">
          <div class="mini-item">
            <span class="mini-num">{{ report.couponEffect.granted }}</span>
            <span class="mini-label">发放</span>
          </div>
          <div class="mini-item">
            <span class="mini-num">{{ report.couponEffect.used }}</span>
            <span class="mini-label">核销</span>
          </div>
          <div class="mini-item">
            <span class="mini-num">{{ report.couponEffect.unused }}</span>
            <span class="mini-label">未使用</span>
          </div>
          <div class="mini-item">
            <span class="mini-num good">{{ pct(report.couponEffect.usedRatePct) }}%</span>
            <span class="mini-label">核销率</span>
          </div>
        </div>
        <div class="mini-foot muted">
          上期核销率 {{ pct(report.couponEffect.prevUsedRatePct) }}%，环比
          <span :class="deltaClass(report.couponEffect.usedRateChangePct)">
            {{ signedPct(report.couponEffect.usedRateChangePct, ' 百分点') }}
          </span>
          ；已过期 {{ report.couponEffect.expired }} 张，上期发 {{ report.couponEffect.prevGranted }} / 核销 {{ report.couponEffect.prevUsed }}
        </div>
      </div>

      <div v-if="report.productInsight" class="mini-card">
        <div class="mini-title">商品动销</div>
        <div class="mini-stats">
          <div class="mini-item">
            <span class="mini-num">{{ report.productInsight.onSaleProductCount }}</span>
            <span class="mini-label">在售商品</span>
          </div>
          <div class="mini-item">
            <span class="mini-num">{{ report.productInsight.soldProductCount }}</span>
            <span class="mini-label">期内有销</span>
          </div>
          <div class="mini-item">
            <span class="mini-num good">{{ pct(report.productInsight.sellThroughRatePct) }}%</span>
            <span class="mini-label">动销率</span>
          </div>
        </div>
        <div v-if="report.productInsight.topProducts && report.productInsight.topProducts.length" class="top-products">
          <div v-for="(p, pi) in report.productInsight.topProducts.slice(0, 3)" :key="pi" class="top-line">
            <span class="top-name">{{ pi + 1 }}. {{ p.productName || ('商品 ' + (p.productId ?? '-')) }}</span>
            <span class="muted">{{ p.qty }} 件 · ¥{{ money(p.amount) }}</span>
          </div>
        </div>
      </div>
    </div>

    <!-- 经营亮点 -->
    <div v-if="report.highlights && report.highlights.length" class="section">
      <div class="section-title">经营亮点</div>
      <ul class="hl-list">
        <li v-for="(h, hi) in report.highlights" :key="hi">{{ h }}</li>
      </ul>
    </div>

    <!-- 异常诊断 -->
    <div class="section">
      <div class="section-title">
        异常诊断
        <span class="section-count">{{ report.anomalies ? report.anomalies.length : 0 }}</span>
      </div>
      <div v-if="!report.anomalies || !report.anomalies.length" class="muted empty-line">
        未发现明显异常，经营指标整体平稳。
      </div>
      <div
        v-for="(a, ai) in report.anomalies || []"
        :key="'an' + ai"
        class="anomaly"
        :class="'lv-' + (a.level || 'LOW').toLowerCase()"
      >
        <div class="anomaly-head">
          <el-tag size="small" :type="levelType(a.level)" effect="dark">{{ levelLabel(a.level) }}</el-tag>
          <span class="anomaly-title">{{ a.title }}</span>
          <el-tag size="small" effect="plain" type="info">{{ a.code }}</el-tag>
        </div>
        <div v-if="a.evidence" class="anomaly-line">
          <span class="line-key muted">证据</span>
          <span>{{ a.evidence }}</span>
        </div>
        <div v-if="a.advice" class="anomaly-line">
          <span class="line-key muted">建议</span>
          <span>{{ a.advice }}</span>
        </div>
      </div>
    </div>

    <!-- 门店排行 -->
    <div v-if="report.storeRanking && report.storeRanking.length" class="section">
      <div class="section-title">门店排行</div>
      <div class="rank-table">
        <div class="rank-row rank-head">
          <span class="c-rank">#</span>
          <span class="c-name">门店</span>
          <span class="c-num">支付金额</span>
          <span class="c-num">订单</span>
          <span class="c-num">会员</span>
          <span class="c-num">占比</span>
        </div>
        <div v-for="(s, si) in report.storeRanking" :key="'st' + si" class="rank-row">
          <span class="c-rank">{{ s.rank }}</span>
          <span class="c-name">{{ s.storeName || ('门店 ' + (s.storeId ?? '-')) }}</span>
          <span class="c-num money">¥{{ money(s.paidAmount) }}</span>
          <span class="c-num">{{ s.orderCount }}</span>
          <span class="c-num">{{ s.payingMembers }}</span>
          <span class="c-num">{{ pct(s.sharePct) }}%</span>
        </div>
      </div>
    </div>

    <!-- 行动建议 + 一键转营销 Agent 执行 -->
    <div class="section">
      <div class="section-title">
        行动建议
        <span class="section-count">{{ report.actions ? report.actions.length : 0 }}</span>
      </div>
      <el-alert v-if="couponCaution(report) && report.actions?.some(a=>a.executable)"
        :title="couponCaution(report)" type="warning" :closable="false" show-icon/>
      <div v-if="!report.actions || !report.actions.length" class="muted empty-line">本次未生成行动建议。</div>
      <div v-for="(a, ai) in report.actions || []" :key="a.code || ai" class="action-row">
        <div class="action-main">
          <div class="action-head">
            <span class="action-title">{{ a.title }}</span>
            <el-tag v-if="a.executable" size="small" type="danger" effect="plain">可转交营销 Agent 执行</el-tag>
            <el-tag v-else size="small" type="info" effect="plain">按建议手工处理</el-tag>
            <el-tag size="small" effect="plain" type="info">{{ a.code }}</el-tag>
          </div>
          <div v-if="a.detail" class="action-detail">{{ a.detail }}</div>
          <div v-if="a.executable && a.marketingGoal" class="action-goal">
            <span class="muted">转交营销 Agent 目标</span>
            <code class="action-goal-code">{{ a.marketingGoal }}</code>
          </div>
        </div>
        <div class="action-side">
          <el-button
            v-if="a.executable"
            type="primary"
            size="small"
            :loading="!!execBusy[a.code]"
            :disabled="!a.marketingGoal || !!execBusy[a.code]"
            @click="emit('execute', a)"
          >
            {{ execs[a.code] ? '重新查看执行' : '确认转交营销 Agent 执行' }}
          </el-button>
        </div>

        <!-- 执行结果 + 复盘 -->
        <div v-if="execs[a.code]" class="exec-card">
          <div class="exec-head">
            <el-tag size="small" :type="execStatusType(execs[a.code].status)" effect="dark">
              {{ execStatusLabel(execs[a.code].status) }}
            </el-tag>
            <el-tag v-if="execs[a.code].alreadyExecuted" size="small" type="info" effect="plain">幂等回放（未重复调用）</el-tag>
            <el-tag v-if="execs[a.code].marketingSourceLabel" size="small" effect="plain">
              {{ execs[a.code].marketingSourceLabel }}
            </el-tag>
            <span class="muted">
              执行记录 #{{ execs[a.code].id }}
              <template v-if="execs[a.code].marketingRunId"> · 营销 run #{{ execs[a.code].marketingRunId }}</template>
              <template v-if="execs[a.code].marketingTokensUsed != null"> · {{ execs[a.code].marketingTokensUsed }} tokens</template>
              <template v-if="execs[a.code].elapsedMs"> · {{ execs[a.code].elapsedMs }}ms</template>
            </span>
          </div>
          <div v-if="execs[a.code].reply" class="exec-reply">{{ execs[a.code].reply }}</div>
          <el-alert
            v-if="execs[a.code].errorMsg"
            :title="execs[a.code].errorMsg"
            type="error"
            :closable="false"
            show-icon
            class="exec-alert"
          />
          <div
            v-if="execs[a.code].campaignTotal != null || execs[a.code].segmentId || (execs[a.code].activityIds && execs[a.code].activityIds.length)"
            class="exec-metrics"
          >
            <span v-if="execs[a.code].segmentId">
              分群 #{{ execs[a.code].segmentId }}（命中 {{ execs[a.code].segmentCount ?? 0 }} 人）
            </span>
            <span v-if="execs[a.code].campaignTotal != null">
              发券：目标 {{ execs[a.code].campaignTotal }} / 已发 {{ execs[a.code].campaignSent ?? 0 }} / 跳过
              {{ execs[a.code].campaignSkipped ?? 0 }} / 失败 {{ execs[a.code].campaignFailed ?? 0 }}
            </span>
            <span v-if="execs[a.code].activityIds && execs[a.code].activityIds.length">
              活动 #{{ execs[a.code].activityIds.join(' / #') }}
            </span>
          </div>

          <div class="review-line">
            <span class="muted">效果复盘：</span>
            <template v-if="execs[a.code].review">
              <span class="muted">已复盘，结论见下方</span>
            </template>
            <template v-else>
              <span class="muted">
                {{ execs[a.code].reviewStatus === 'DONE' ? '已复盘' : `未到复盘日（${execs[a.code].reviewReadyAt || '-'} 起可复盘）` }}
              </span>
              <el-button
                link
                type="primary"
                size="small"
                :loading="!!reviewBusy[a.code]"
                @click="emit('review', { action: a, exec: execs[a.code] })"
              >
                {{ execs[a.code].reviewStatus === 'DONE' ? '查看复盘结论' : '提前 / 查看复盘' }}
              </el-button>
            </template>
          </div>
          <InsightReviewBox v-if="execs[a.code].review" :review="execs[a.code].review!" />
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import InsightReviewBox from './InsightReviewBox.vue'
import { couponCaution } from './investigation'
import type { InsightActionVO, InsightExecutionVO, InsightReportVO } from '@/types'

const props = withDefaults(
  defineProps<{
    report: InsightReportVO
    execs?: Record<string, InsightExecutionVO>
    execBusy?: Record<string, boolean>
    reviewBusy?: Record<string, boolean>
  }>(),
  {
    execs: () => ({}),
    execBusy: () => ({}),
    reviewBusy: () => ({})
  }
)

const emit = defineEmits<{
  (e: 'execute', action: InsightActionVO): void
  (e: 'review', payload: { action: InsightActionVO; exec: InsightExecutionVO }): void
}>()

function num(v: unknown): number {
  const n = Number(v ?? 0)
  return Number.isFinite(n) ? n : 0
}
function money(v: unknown): string {
  return num(v).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}
function pct(v: unknown): string {
  return num(v).toFixed(1)
}
function signedPct(v: unknown, unit = '%'): string {
  const n = num(v)
  return `${n > 0 ? '+' : ''}${n.toFixed(1)}${unit}`
}
function deltaClass(v: unknown): string {
  const n = num(v)
  return n > 0 ? 'delta-up' : n < 0 ? 'delta-down' : ''
}
function levelType(level?: string): 'danger' | 'warning' | 'info' {
  if (level === 'HIGH') return 'danger'
  if (level === 'MEDIUM') return 'warning'
  return 'info'
}
function levelLabel(level?: string): string {
  const map: Record<string, string> = { HIGH: '高优先级', MEDIUM: '需关注', LOW: '提示' }
  return map[level || ''] || level || '提示'
}
function execStatusType(s?: string): 'success' | 'danger' | 'warning' {
  if (s === 'SUCCESS') return 'success'
  if (s === 'FAILED') return 'danger'
  return 'warning'
}
function execStatusLabel(s?: string): string {
  const map: Record<string, string> = { RUNNING: '执行中', SUCCESS: '执行成功', FAILED: '执行失败' }
  return map[s || ''] || s || '-'
}
void props
</script>

<style scoped>
.report-panel {
  margin-top: 10px;
}
.data-warning {
  margin-bottom: 8px;
}
.ov {
  padding: 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--app-radius-md);
  background: var(--app-info-bg);
}
.ov-head {
  display: flex;
  align-items: baseline;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 8px;
  font-size: 12px;
}
.ov-range {
  font-weight: 700;
  color: var(--app-text);
}
.kpi-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
}
.kpi {
  padding: 8px 10px;
  border-radius: 8px;
  background: var(--app-surface);
  border: 1px solid var(--app-border);
  min-width: 0;
}
.kpi-label {
  font-size: 11px;
  color: var(--app-text-muted);
  margin-bottom: 2px;
}
.kpi-value {
  font-size: 17px;
  font-weight: 700;
  color: var(--app-text);
  font-variant-numeric: tabular-nums;
  line-height: 1.3;
  word-break: break-all;
}
.kpi-delta {
  margin-top: 2px;
  font-size: 11px;
  line-height: 1.5;
}
.delta-up {
  color: var(--app-primary);
}
.delta-down {
  color: #316a93;
}
.health-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
  margin-top: 8px;
}
.mini-card {
  padding: 9px 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--app-radius-md);
  background: var(--app-surface);
  min-width: 0;
}
.mini-title {
  font-size: 12px;
  font-weight: 700;
  color: var(--app-text);
  margin-bottom: 6px;
}
.mini-stats {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 14px;
}
.mini-item {
  display: flex;
  flex-direction: column;
  gap: 1px;
}
.mini-num {
  font-size: 14px;
  font-weight: 700;
  color: var(--app-text);
  font-variant-numeric: tabular-nums;
}
.mini-num.warn {
  color: var(--app-warning);
}
.mini-num.good {
  color: var(--app-success);
}
.mini-label {
  font-size: 10.5px;
  color: var(--app-text-muted);
}
.mini-foot {
  margin-top: 6px;
  font-size: 11px;
  line-height: 1.6;
}
.top-products {
  margin-top: 6px;
  padding-top: 5px;
  border-top: 1px dashed var(--app-border);
}
.top-line {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  font-size: 11px;
  line-height: 1.7;
}
.top-name {
  color: var(--app-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.section {
  margin-top: 10px;
  padding: 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--app-radius-md);
  background: var(--app-surface);
}
.section-title {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12.5px;
  font-weight: 700;
  color: var(--app-text);
  margin-bottom: 8px;
}
.section-count {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 18px;
  height: 18px;
  padding: 0 5px;
  border-radius: 9px;
  background: var(--el-color-primary-light-9);
  color: var(--app-primary);
  font-size: 11px;
  font-weight: 700;
}
.empty-line {
  font-size: 12px;
  padding: 2px 0;
}
.hl-list {
  margin: 0;
  padding-left: 18px;
  font-size: 12px;
  line-height: 1.8;
  color: var(--app-text);
}
.anomaly {
  padding: 8px 10px;
  border-radius: 8px;
  border: 1px solid var(--app-border);
  border-left: 3px solid var(--app-border);
  background: var(--app-info-bg);
  margin-bottom: 8px;
}
.anomaly:last-child {
  margin-bottom: 0;
}
.anomaly.lv-high {
  border-left-color: #ff5b4d;
}
.anomaly.lv-medium {
  border-left-color: var(--app-warning);
}
.anomaly.lv-low {
  border-left-color: #8a7d72;
}
.anomaly-head {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  margin-bottom: 4px;
}
.anomaly-title {
  font-size: 12.5px;
  font-weight: 700;
  color: var(--app-text);
}
.anomaly-line {
  display: flex;
  gap: 8px;
  font-size: 12px;
  line-height: 1.7;
  color: var(--app-text);
}
.line-key {
  flex: none;
  width: 28px;
}
.rank-table {
  border: 1px solid var(--app-border);
  border-radius: 8px;
  overflow: hidden;
  font-size: 12px;
}
.rank-row {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 6px 8px;
  border-bottom: 1px solid var(--app-border);
  color: var(--app-text);
}
.rank-row:last-child {
  border-bottom: none;
}
.rank-head {
  background: var(--app-info-bg);
  color: var(--app-text-muted);
  font-size: 11px;
}
.c-rank {
  flex: none;
  width: 22px;
  color: var(--app-text-muted);
}
.c-name {
  flex: 1.4;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.c-num {
  flex: 1;
  text-align: right;
  font-variant-numeric: tabular-nums;
}
.c-num.money {
  font-weight: 600;
}
.action-row {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  gap: 8px;
  padding: 9px 10px;
  border: 1px solid var(--app-border);
  border-radius: 8px;
  background: var(--app-info-bg);
  margin-bottom: 8px;
}
.action-row:last-child {
  margin-bottom: 0;
}
.action-main {
  flex: 1 1 280px;
  min-width: 0;
}
.action-side {
  flex: none;
}
.action-head {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.action-title {
  font-size: 12.5px;
  font-weight: 700;
  color: var(--app-text);
}
.action-detail {
  margin-top: 4px;
  font-size: 12px;
  line-height: 1.7;
  color: var(--app-text-secondary);
  white-space: pre-wrap;
}
.action-goal {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
  margin-top: 5px;
  font-size: 11px;
  align-items: baseline;
}
.action-goal-code {
  flex: 1 1 240px;
  padding: 2px 6px;
  border-radius: 6px;
  border: 1px solid var(--app-border);
  background: var(--app-surface-alt);
  color: var(--app-text);
  font-family: var(--app-font-mono, Consolas, Menlo, monospace);
  font-size: 11px;
  word-break: break-all;
}
.exec-card {
  flex: 1 1 100%;
  margin-top: 2px;
  padding: 8px 10px;
  border: 1px solid var(--app-border-warm, var(--app-border));
  border-radius: 8px;
  background: var(--app-surface);
  font-size: 12px;
}
.exec-head {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.exec-reply {
  margin-top: 6px;
  line-height: 1.7;
  color: var(--app-text);
  white-space: pre-wrap;
  word-break: break-word;
}
.exec-alert {
  margin-top: 6px;
}
.exec-metrics {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 14px;
  margin-top: 6px;
  padding: 5px 8px;
  border-radius: 6px;
  background: var(--app-info-bg);
  color: var(--app-text);
  font-weight: 600;
  font-size: 11.5px;
}
.review-line {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-wrap: wrap;
  margin-top: 6px;
  font-size: 11.5px;
}

@media (max-width: 760px) {
  .kpi-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .health-grid {
    grid-template-columns: 1fr;
  }
  .kpi-value {
    font-size: 15px;
  }
  .action-row {
    padding: 8px;
  }
  .action-side {
    flex: 1 1 100%;
  }
  .action-side .el-button {
    width: 100%;
  }
  .c-num:nth-child(5) {
    display: none;
  }
  .rank-head .c-num:nth-child(5) {
    display: none;
  }
}
</style>
