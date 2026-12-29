<template>
  <div class="review-card">
    <template v-if="review.status === 'PENDING'">
      <div class="review-pending">
        <el-tag size="small" type="info" effect="plain">复盘未到期</el-tag>
        <span class="muted">
          执行日 {{ review.from || '-' }}，预计 {{ review.readyAt || '-' }} 起可复盘（已过 {{ review.daysElapsed }} 天）
        </span>
      </div>
      <div v-if="review.summary" class="review-summary">{{ review.summary }}</div>
    </template>
    <template v-else>
      <div class="review-head">
        <el-tag size="small" :type="verdictType(review.verdict)" effect="dark">
          {{ review.verdictLabel || review.verdict || '复盘完成' }}
        </el-tag>
        <span class="muted">
          复盘区间 {{ review.from }} ~ {{ review.to }}（执行后 {{ review.daysElapsed }} 天）
        </span>
      </div>
      <div class="review-metrics">
        <div class="rv-item">
          <span class="rv-num">{{ review.granted }}</span>
          <span class="rv-label">发券</span>
        </div>
        <div class="rv-item">
          <span class="rv-num">{{ review.used }}</span>
          <span class="rv-label">核销</span>
        </div>
        <div class="rv-item">
          <span class="rv-num">{{ pct(review.usedRatePct) }}%</span>
          <span class="rv-label">核销率</span>
        </div>
        <div class="rv-item">
          <span class="rv-num">{{ pct(review.prevUsedRatePct) }}%</span>
          <span class="rv-label">上期核销率</span>
        </div>
        <div class="rv-item">
          <span class="rv-num" :class="deltaClass(review.usedRateChangePct)">{{ signedPct(review.usedRateChangePct, 'pp') }}</span>
          <span class="rv-label">环比变化</span>
        </div>
        <div class="rv-item">
          <span class="rv-num">{{ review.prevGranted }} / {{ review.prevUsed }}</span>
          <span class="rv-label">上期发 / 核销</span>
        </div>
      </div>
      <div v-if="review.summary" class="review-summary">{{ review.summary }}</div>
    </template>
  </div>
</template>

<script setup lang="ts">
import type { InsightReviewVO } from '@/types'

defineProps<{ review: InsightReviewVO }>()

function num(v: unknown): number {
  const n = Number(v ?? 0)
  return Number.isFinite(n) ? n : 0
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
function verdictType(v?: string): 'success' | 'warning' | 'info' {
  if (v === 'GOOD') return 'success'
  if (v === 'LOW') return 'warning'
  return 'info'
}
</script>

<style scoped>
.review-card {
  margin-top: 6px;
  padding: 8px 10px;
  border-radius: 8px;
  border: 1px solid var(--app-border);
  background: var(--app-info-bg);
  font-size: 12px;
  line-height: 1.6;
}
.review-pending,
.review-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.review-metrics {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 16px;
  margin-top: 8px;
}
.rv-item {
  display: flex;
  flex-direction: column;
  gap: 1px;
  min-width: 62px;
}
.rv-num {
  font-size: 14px;
  font-weight: 700;
  color: var(--app-text);
  font-variant-numeric: tabular-nums;
}
.rv-label {
  font-size: 11px;
  color: var(--app-text-muted);
}
.review-summary {
  margin-top: 8px;
  padding-top: 6px;
  border-top: 1px dashed var(--app-border);
  color: var(--app-text-secondary);
  white-space: pre-wrap;
}
.delta-up {
  color: var(--app-success);
}
.delta-down {
  color: var(--app-danger);
}
</style>
