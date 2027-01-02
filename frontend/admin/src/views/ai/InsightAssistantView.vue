<template>
  <div class="page">
    <div class="page-card ai-shell">
      <div class="ai-head">
        <div>
          <h3 class="ai-title">经营参谋</h3>
          <div class="muted ai-sub">
            说说你最近遇到的问题。我会先看相关数据，再建议从哪里入手。发券等操作需要另行确认。
          </div>
        </div>
        <div class="ai-head-right">
          <el-button @click="openHistory">执行历史</el-button>
          <el-button @click="openExecutions">执行与复盘</el-button>
          <el-button :disabled="sending" @click="resetChat">清空对话</el-button>
        </div>
      </div>

      <!-- 定时自主巡检 -->
      <div class="patrol-bar">
        <div class="patrol-left">
          <span class="patrol-title">每日自动巡检</span>
          <el-switch
            :model-value="patrol?.enabled || false"
            :loading="patrolSaving"
            :disabled="!!patrolError"
            @change="onTogglePatrol"
          />
          <el-select
            v-model="patrolPeriod"
            size="small"
            class="patrol-select"
            :disabled="patrolSaving || !!patrolError"
            @change="onChangePatrolPeriod"
          >
            <el-option v-for="p in periodOptions" :key="p.value" :label="p.label" :value="p.value" />
          </el-select>
          <el-button
            size="small"
            type="primary"
            plain
            :loading="patrolRunning"
            :disabled="!!patrolError || sending"
            @click="runPatrolNow"
          >
            立即巡检
          </el-button>
          <el-button size="small" :disabled="!patrol?.lastRunId" @click="loadLastPatrolReport">
            查看上次巡检
          </el-button>
        </div>
        <div class="patrol-right">
          <span v-if="patrol?.schedule" class="muted">{{ patrol.schedule }}</span>
          <template v-if="patrol?.lastPatrolAt">
            <span class="muted">上次巡检 {{ fmtTime(patrol.lastPatrolAt) }}</span>
            <el-tag v-if="patrol.hasAlert" size="small" type="danger" effect="light">
              发现 {{ patrol.lastAnomalyCount }} 项异常
            </el-tag>
            <el-tag v-else size="small" type="success" effect="light">上次巡检无异常</el-tag>
          </template>
          <span v-else class="muted">尚未执行过巡检</span>
        </div>
      </div>
      <el-alert
        v-if="patrolError"
        :title="`巡检配置加载失败：${patrolError}`"
        type="warning"
        :closable="false"
        show-icon
        class="patrol-alert"
      />

      <div class="chat-box">
        <div ref="listRef" class="chat-list">
          <div v-for="(m, i) in messages" :key="i" class="msg-row" :class="m.role">
            <div class="avatar" :class="m.role">{{ m.role === 'user' ? '我' : 'AI' }}</div>
            <div class="bubble" :class="m.role">
              <div class="msg-text">{{ m.content }}</div>
                <div v-if="m.examples?.length && i === messages.length - 1" class="guide-options">
                  <el-button v-for="example in m.examples" :key="example" round size="small"
                    :disabled="sending" @click="ask(example)">{{ example }}</el-button>
                </div>

              <!-- ============ 经营分析结果 ============ -->
              <template v-if="m.run">
                <div class="agent-card">
                  <div class="agent-head">
                    <el-tag
                      v-if="m.triggerType && m.triggerType !== 'MANUAL'"
                      size="small"
                      :type="triggerTagType(m.triggerType)"
                      effect="dark"
                    >
                      {{ triggerLabel(m.triggerType) }}
                    </el-tag>
                    <el-tag size="small" :type="m.run.success ? 'success' : 'warning'" effect="dark">
                      {{ m.run.success ? '分析完成' : '分析未完成' }}
                    </el-tag>
                    <el-tag size="small" effect="plain">{{ m.run.sourceLabel }}</el-tag>
                    <el-tag v-if="m.run.periodLabel" size="small" type="info" effect="plain">
                      {{ m.run.periodLabel }}
                    </el-tag>
                    <el-tag v-if="m.run.runId" size="small" type="info" effect="plain">
                      记录 #{{ m.run.runId }}
                    </el-tag>
                    <span class="muted">
                      {{ m.run.stepCount }} 步 · {{ m.run.totalElapsedMs }}ms
                      <template v-if="m.run.runtimeRunId"> · runtime {{ m.run.runtimeRunId }}</template>
                      <template v-if="m.run.tokensUsed != null"> · {{ m.run.tokensUsed }} tokens</template>
                    </span>
                  </div>

                  <InsightReportPanel
                    v-if="m.run.report"
                    :report="m.run.report"
                    :execs="m.execs"
                    :exec-busy="m.execBusy"
                    :review-busy="m.reviewBusy"
                    @execute="executeAction(m, $event)"
                    @review="reviewAction(m, $event.action, $event.exec)"
                  />

                  <details v-if="m.run.steps && m.run.steps.length" class="trace-details">
                    <summary class="trace-summary">执行轨迹（{{ m.run.stepCount }} 步，点击折叠/展开）</summary>
                    <div v-for="s in m.run.steps" :key="s.index" class="step-row">
                      <div class="step-head">
                        <span class="step-idx">{{ s.index }}</span>
                        <template v-if="s.tool">
                          <el-tag size="small" :type="s.ok ? 'success' : 'danger'" effect="plain">
                            {{ s.ok ? '取数成功' : '取数失败' }}
                          </el-tag>
                          <span class="step-tool">{{ s.tool }}</span>
                          <span class="muted">{{ s.elapsedMs }}ms</span>
                        </template>
                        <template v-else>
                          <el-tag size="small" type="info" effect="plain">规划</el-tag>
                        </template>
                      </div>
                      <div v-if="s.thought" class="step-thought">{{ s.thought }}</div>
                      <template v-if="s.tool">
                        <div class="step-line">
                          <span class="muted step-label">参数</span>
                          <code class="step-code">{{ compactJson(s.args) }}</code>
                        </div>
                        <div class="step-line">
                          <span class="muted step-label">结果</span>
                          <span class="step-result">{{ s.result }}</span>
                        </div>
                      </template>
                    </div>
                  </details>
                </div>
              </template>
            </div>
          </div>
          <div v-if="sending || patrolRunning" class="msg-row assistant">
            <div class="avatar assistant">AI</div>
            <div class="bubble assistant thinking">
              {{ checking ? '正在理解你的问题…' : patrolRunning ? '正在执行自主巡检：跨服务取数 → 规则诊断 → 生成报告…' : '经营参谋正在取数分析：交易 / 会员 / 优惠券 / 商品 / 门店…' }}
            </div>
          </div>
        </div>

        <div class="quick-row">
          <span class="muted">示例：</span>
          <el-button
            v-for="q in examples"
            :key="q"
            size="small"
            round
            :disabled="sending || patrolRunning"
            @click="ask(q)"
          >
            {{ q }}
          </el-button>
        </div>

        <div class="input-row">
          <el-select v-model="askPeriod" class="period-select" :disabled="sending">
            <el-option label="自动识别周期" value="" />
            <el-option v-for="p in periodOptions" :key="p.value" :label="p.label" :value="p.value" />
          </el-select>
          <el-input
            v-model="input"
            type="textarea"
            :rows="2"
            resize="none"
            maxlength="300"
            show-word-limit
            placeholder="输入经营问题，例如：近7天经营情况怎么样，会员复购和券核销有没有问题（Enter 发送，Shift+Enter 换行）"
            @keydown.enter.exact.prevent="send"
          />
          <el-button
            type="primary"
            size="large"
            :loading="sending"
            :disabled="!input.trim() || patrolRunning"
            @click="send"
          >
            开始分析
          </el-button>
        </div>
      </div>
    </div>

    <!-- 执行历史抽屉 -->
    <el-drawer v-model="historyVisible" title="经营参谋 · 执行历史" size="640px">
      <div v-loading="historyLoading" class="history-wrap">
        <div v-if="!historyList.length" class="muted history-empty">暂无执行记录</div>
        <div v-for="h in historyList" :key="h.id" class="history-card">
          <div class="history-head">
            <el-tag
              v-if="h.triggerType && h.triggerType !== 'MANUAL'"
              size="small"
              :type="triggerTagType(h.triggerType)"
              effect="dark"
            >
              {{ triggerLabel(h.triggerType) }}
            </el-tag>
            <el-tag v-else size="small" type="info" effect="plain">人工提问</el-tag>
            <el-tag v-if="h.alerted" size="small" type="danger" effect="dark">发现异常</el-tag>
            <el-tag size="small" :type="h.success ? 'success' : 'warning'" effect="dark">
              {{ h.success ? '成功' : '未完成' }}
            </el-tag>
            <el-tag size="small" effect="plain">{{ h.sourceLabel }}</el-tag>
            <span class="muted">#{{ h.id }} · {{ h.periodLabel || '-' }} · {{ fmtTime(h.createdAt) }}</span>
            <el-button link type="primary" size="small" @click="viewRunFromHistory(h)">载入对话查看报告</el-button>
          </div>
          <div class="history-goal">{{ h.goal }}</div>
          <div class="history-reply muted">{{ h.reply }}</div>
          <div class="history-meta muted">
            {{ h.stepCount }} 步 · {{ h.totalElapsedMs }}ms · {{ h.tokensUsed ?? 0 }} tokens
            <template v-if="h.report">
              · 异常 {{ h.report.anomalies ? h.report.anomalies.length : 0 }} 项 · 建议
              {{ h.report.actions ? h.report.actions.length : 0 }} 条
            </template>
          </div>
        </div>
        <div v-if="historyTotal > historyList.length" class="history-more">
          <el-button size="small" :loading="historyLoading" @click="loadHistory(historyPage + 1)">加载更多</el-button>
        </div>
      </div>
    </el-drawer>

    <!-- 建议执行与复盘抽屉 -->
    <el-drawer v-model="execsVisible" title="建议执行与复盘记录" size="680px">
      <div v-loading="execsLoading" class="history-wrap">
        <div v-if="!execsList.length" class="muted history-empty">
          暂无执行记录：在分析报告中确认执行可执行建议后会出现在这里
        </div>
        <div v-for="ex in execsList" :key="ex.id" class="history-card">
          <div class="history-head">
            <el-tag size="small" :type="execStatusType(ex.status)" effect="dark">{{ execStatusLabel(ex.status) }}</el-tag>
            <el-tag v-if="ex.alreadyExecuted" size="small" type="info" effect="plain">幂等回放</el-tag>
            <span class="exec-title">{{ ex.actionTitle || ex.actionCode }}</span>
            <span class="muted">#{{ ex.id }} · run #{{ ex.runId }} · {{ fmtTime(ex.createdAt) }}</span>
          </div>
          <div v-if="ex.marketingGoal" class="exec-goal muted">目标：{{ ex.marketingGoal }}</div>
          <div v-if="ex.reply" class="exec-reply">{{ ex.reply }}</div>
          <el-alert v-if="ex.errorMsg" :title="ex.errorMsg" type="error" :closable="false" show-icon class="exec-alert" />
          <div class="history-meta muted">
            <span v-if="ex.marketingRunId">营销 run #{{ ex.marketingRunId }}</span>
            <span v-if="ex.marketingSourceLabel">{{ ex.marketingSourceLabel }}</span>
            <span v-if="ex.marketingTokensUsed != null">{{ ex.marketingTokensUsed }} tokens</span>
            <span v-if="ex.segmentId">分群 #{{ ex.segmentId }}（{{ ex.segmentCount ?? 0 }} 人）</span>
            <span v-if="ex.campaignTotal != null">
              发券 {{ ex.campaignSent ?? 0 }}/{{ ex.campaignTotal }}（跳过 {{ ex.campaignSkipped ?? 0 }}，失败
              {{ ex.campaignFailed ?? 0 }}）
            </span>
            <span>{{ ex.elapsedMs }}ms</span>
          </div>
          <div class="review-line">
            <span class="muted">效果复盘：</span>
            <el-tag size="small" :type="ex.reviewStatus === 'DONE' ? 'success' : 'info'" effect="plain">
              {{ ex.reviewStatus === 'DONE' ? '已复盘' : `未到期（${ex.reviewReadyAt || '-'} 起）` }}
            </el-tag>
            <el-button
              link
              type="primary"
              size="small"
              :loading="!!execReviewBusy[ex.id]"
              @click="toggleExecReview(ex)"
            >
              {{ execReviews[ex.id] ? '收起复盘' : '查看复盘' }}
            </el-button>
          </div>
          <InsightReviewBox v-if="revOf(ex)" :review="revOf(ex)!" class="exec-review" />
        </div>
        <div v-if="execsTotal > execsList.length" class="history-more">
          <el-button size="small" :loading="execsLoading" @click="loadExecutions(execsPage + 1)">加载更多</el-button>
        </div>
      </div>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { routeQuestion } from './routeQuestion'
import { nextTick, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import InsightReportPanel from './InsightReportPanel.vue'
import InsightReviewBox from './InsightReviewBox.vue'
import { couponCaution } from './investigation'
import {
  executeInsightAction,
  getInsightPatrol,
  getInsightReview,
  getInsightRunDetail,
  listInsightExecutions,
  listInsightRuns,
  listInsightRunExecutions,
  runInsightAgent,
  runInsightPatrolNow,
  updateInsightPatrol
} from '@/api/ai'
import { errMsg } from '@/api/request'
import type {
  InsightActionVO,
  InsightAgentRunVO,
  InsightExecutionVO,
  InsightPatrolConfigVO,
  InsightReviewVO,
  InsightRunHistoryVO
} from '@/types'

interface ChatMsg {
  examples?: string[]
  role: 'user' | 'assistant'
  content: string
  run?: InsightAgentRunVO
  triggerType?: string
  execs?: Record<string, InsightExecutionVO>
  execBusy?: Record<string, boolean>
  reviewBusy?: Record<string, boolean>
}

const periodOptions = [
  { value: 'last_7_days', label: '近7天' },
  { value: 'last_14_days', label: '近14天' },
  { value: 'last_30_days', label: '近30天' },
  { value: 'this_week', label: '本周' },
  { value: 'last_week', label: '上周' },
  { value: 'this_month', label: '本月' },
  { value: 'last_month', label: '上月' }
]

const examples = [
  '帮我看看近7天整体经营情况，重点看会员复购和券核销',
  '上个月营收和客单价表现如何？哪些门店需要关注',
  '会员沉睡情况怎么样？有什么唤醒建议',
  '优惠券核销率低吗？帮我找出问题并给建议'
]

const input = ref('')
const askPeriod = ref('')
const sending = ref(false)
const checking = ref(false)
const messages = ref<ChatMsg[]>([])
const listRef = ref<HTMLElement>()

function welcome(): ChatMsg {
  return {
    role: 'assistant',
    content: '你想先看哪件事？比如“最近营业额降了，是来的人少了，还是每单花得少了？”',
    execs: {},
    execBusy: {},
    reviewBusy: {}
  }
}

function newAssistant(content: string, run?: InsightAgentRunVO, triggerType?: string): ChatMsg {
  return { role: 'assistant', content, run, triggerType, execs: {}, execBusy: {}, reviewBusy: {} }
}

function resetChat() {
  messages.value = [welcome()]
  input.value = ''
}

function scrollBottom() {
  nextTick(() => {
    if (listRef.value) listRef.value.scrollTop = listRef.value.scrollHeight
  })
}

// ===== 格式化辅助 =====
function num(v: unknown): number {
  const n = Number(v ?? 0)
  return Number.isFinite(n) ? n : 0
}
function compactJson(v: unknown): string {
  if (v == null) return '-'
  try {
    const s = JSON.stringify(v)
    return s.length > 260 ? s.slice(0, 260) + '…' : s
  } catch {
    return String(v)
  }
}
function fmtTime(v?: string): string {
  if (!v) return '-'
  return v.replace('T', ' ').slice(0, 19)
}
function triggerLabel(t?: string): string {
  const map: Record<string, string> = { MANUAL: '人工提问', PATROL_MANUAL: '立即巡检', SCHEDULED: '定时巡检' }
  return map[t || 'MANUAL'] || t || '人工提问'
}
function triggerTagType(t?: string): 'warning' | 'success' | 'info' {
  if (t === 'SCHEDULED') return 'success'
  if (t === 'PATROL_MANUAL') return 'warning'
  return 'info'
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

function runFromHistory(h: InsightRunHistoryVO): InsightAgentRunVO {
  return {
    runId: h.id,
    runtimeRunId: h.runtimeRunId,
    tokensUsed: h.tokensUsed,
    fallbackReason: h.fallbackReason,
    goal: h.goal,
    periodKey: h.periodKey,
    periodLabel: h.periodLabel,
    reply: h.reply,
    source: h.source,
    sourceLabel: h.sourceLabel,
    success: h.success,
    stepCount: h.stepCount,
    totalElapsedMs: h.totalElapsedMs,
    steps: h.steps || [],
    suggestions: [],
    report: h.report
  }
}

// ===== 提问与分析 =====
function send() {
  if (!input.value.trim()) return
  ask(input.value)
}

async function ask(raw: string) {
  const text = (raw || '').trim()
  if (!text || sending.value || patrolRunning.value) return
  messages.value.push({ role: 'user', content: text })
  input.value = ''
  sending.value = true
  scrollBottom()
  try {
    checking.value = true
    const guide = await routeQuestion('INSIGHT', text)
    checking.value = false
    if (guide) {
      messages.value.push({ ...newAssistant(guide.text), examples: guide.examples })
      return
    }
    const res = await runInsightAgent({ goal: text, period: askPeriod.value || undefined })
    const m = newAssistant(res.reply || '分析完成', res)
    messages.value.push(m)
    await loadRunExecutions(m)
  } catch (e) {
    messages.value.push(newAssistant('分析失败：' + errMsg(e)))
  } finally {
    checking.value = false
    sending.value = false
    scrollBottom()
  }
}

/** 拉取某次分析下已执行过的建议记录，回填到消息里（重复点击直接查看/回放）。 */
async function loadRunExecutions(m: ChatMsg) {
  const id = m.run?.runId
  if (!id) return
  try {
    const list = await listInsightRunExecutions(id)
    const map: Record<string, InsightExecutionVO> = {}
    for (const ex of list || []) {
      if (ex.actionCode) map[ex.actionCode] = ex
    }
    m.execs = { ...(m.execs || {}), ...map }
  } catch {
    // 忽略：不影响报告展示
  }
}

// ===== 一键转交营销 Agent 执行 =====
async function executeAction(m: ChatMsg, a: InsightActionVO) {
  const runId = m.run?.runId
  if (!runId || !a.executable || !a.marketingGoal || m.execBusy?.[a.code]) return
  const caution = couponCaution(m.run?.report)
  try {
    await ElMessageBox.confirm(
      (caution ? caution + '\n\n' : '') +
      `该操作会把建议转交营销 Agent 真实执行（创建分群、券模板并定向发券，可能产生实际让利成本）。\n\n` +
        `建议：${a.title}\n执行目标：${a.marketingGoal}`,
      '确认执行建议',
      { type: 'warning', confirmButtonText: caution ? '已核对，仍要执行' : '确认执行', cancelButtonText: '再想想',
        distinguishCancelAndClose: true, autofocus: !caution }
    )
  } catch {
    return
  }
  if (!m.execBusy) m.execBusy = {}
  if (!m.execs) m.execs = {}
  m.execBusy[a.code] = true
  try {
    const res = await executeInsightAction({ runId, actionCode: a.code, confirmed: true })
    m.execs = { ...m.execs, [a.code]: res }
    if (res.alreadyExecuted) {
      ElMessage.info('该建议已执行过，已回放上次执行结果（未重复发券）')
    } else if (res.success) {
      ElMessage.success('建议已转交营销 Agent 执行成功')
    } else {
      ElMessage.warning('营销 Agent 执行未成功：' + (res.errorMsg || res.reply || '请查看执行记录'))
    }
  } catch (e) {
    ElMessage.error('执行失败：' + errMsg(e))
  } finally {
    m.execBusy[a.code] = false
    scrollBottom()
  }
}

// ===== 效果复盘 =====
async function reviewAction(m: ChatMsg, a: InsightActionVO, ex: InsightExecutionVO) {
  if (!ex || !ex.id) return
  if (!m.reviewBusy) m.reviewBusy = {}
  if (m.reviewBusy[a.code]) return
  m.reviewBusy[a.code] = true
  try {
    const rv = await getInsightReview(ex.id)
    m.execs = {
      ...(m.execs || {}),
      [a.code]: { ...ex, review: rv, reviewStatus: rv.status }
    }
    if (rv.status === 'PENDING') {
      ElMessage.info(`未到复盘日，预计 ${rv.readyAt || '-'} 起可复盘`)
    }
  } catch (e) {
    ElMessage.error('复盘加载失败：' + errMsg(e))
  } finally {
    m.reviewBusy[a.code] = false
    scrollBottom()
  }
}

// ===== 定时自主巡检 =====
const patrol = ref<InsightPatrolConfigVO | null>(null)
const patrolPeriod = ref('last_7_days')
const patrolSaving = ref(false)
const patrolRunning = ref(false)
const patrolError = ref('')

async function loadPatrol() {
  try {
    const p = await getInsightPatrol()
    patrol.value = p
    patrolPeriod.value = p.periodKey || 'last_7_days'
    patrolError.value = ''
  } catch (e) {
    patrolError.value = errMsg(e)
  }
}

async function savePatrol(enabled: boolean, periodKey: string) {
  patrolSaving.value = true
  try {
    const p = await updateInsightPatrol({ enabled, periodKey })
    patrol.value = p
    patrolPeriod.value = p.periodKey || periodKey
    ElMessage.success(enabled ? '已开启每日定时巡检' : '已关闭定时巡检')
  } catch (e) {
    ElMessage.error('巡检配置保存失败：' + errMsg(e))
    await loadPatrol()
  } finally {
    patrolSaving.value = false
  }
}

function onTogglePatrol(val: string | number | boolean) {
  savePatrol(!!val, patrolPeriod.value)
}

function onChangePatrolPeriod() {
  if (!patrol.value) return
  savePatrol(patrol.value.enabled, patrolPeriod.value)
}

async function runPatrolNow() {
  if (patrolRunning.value || sending.value) return
  patrolRunning.value = true
  const pLabel = periodOptions.find((p) => p.value === patrolPeriod.value)?.label || patrolPeriod.value
  messages.value.push({ role: 'user', content: `立即巡检（${pLabel}）` })
  scrollBottom()
  try {
    const res = await runInsightPatrolNow(patrolPeriod.value)
    const m = newAssistant(res.reply || '巡检完成', res, 'PATROL_MANUAL')
    messages.value.push(m)
    await loadRunExecutions(m)
    await loadPatrol()
    const anomalies = res.report?.anomalies?.length || 0
    if (anomalies > 0) ElMessage.warning(`巡检完成，发现 ${anomalies} 项异常`)
    else ElMessage.success('巡检完成，未发现明显异常')
  } catch (e) {
    messages.value.push(newAssistant('巡检失败：' + errMsg(e)))
  } finally {
    patrolRunning.value = false
    scrollBottom()
  }
}

async function loadLastPatrolReport() {
  const id = patrol.value?.lastRunId
  if (!id) return
  try {
    const d = await getInsightRunDetail(id)
    const m = newAssistant(d.reply || '巡检报告', runFromHistory(d), d.triggerType || 'SCHEDULED')
    messages.value.push(m)
    await loadRunExecutions(m)
    scrollBottom()
  } catch (e) {
    ElMessage.error('加载上次巡检报告失败：' + errMsg(e))
  }
}

// ===== 执行历史抽屉 =====
const historyVisible = ref(false)
const historyLoading = ref(false)
const historyList = ref<InsightRunHistoryVO[]>([])
const historyTotal = ref(0)
const historyPage = ref(1)

function openHistory() {
  historyVisible.value = true
  loadHistory(1)
}

async function loadHistory(page: number) {
  if (historyLoading.value) return
  historyLoading.value = true
  try {
    const res = await listInsightRuns({ pageNum: page, pageSize: 10 })
    historyTotal.value = res.total
    historyPage.value = page
    historyList.value = page <= 1 ? res.list : [...historyList.value, ...res.list]
  } catch (e) {
    ElMessage.error('加载执行历史失败：' + errMsg(e))
  } finally {
    historyLoading.value = false
  }
}

async function viewRunFromHistory(h: Pick<InsightRunHistoryVO, 'id'>) {
  try {
    const d = await getInsightRunDetail(h.id)
    const m = newAssistant(d.reply || '分析报告', runFromHistory(d), d.triggerType || 'MANUAL')
    messages.value.push(m)
    await loadRunExecutions(m)
    historyVisible.value = false
    scrollBottom()
  } catch (e) {
    ElMessage.error('加载报告详情失败：' + errMsg(e))
  }
}

// ===== 建议执行与复盘抽屉 =====
const execsVisible = ref(false)
const execsLoading = ref(false)
const execsList = ref<InsightExecutionVO[]>([])
const execsTotal = ref(0)
const execsPage = ref(1)
const execReviews = ref<Record<number, InsightReviewVO>>({})
const execReviewBusy = ref<Record<number, boolean>>({})

function openExecutions() {
  execsVisible.value = true
  loadExecutions(1)
}

async function loadExecutions(page: number) {
  if (execsLoading.value) return
  execsLoading.value = true
  try {
    const res = await listInsightExecutions({ pageNum: page, pageSize: 10 })
    execsTotal.value = res.total
    execsPage.value = page
    execsList.value = page <= 1 ? res.list : [...execsList.value, ...res.list]
  } catch (e) {
    ElMessage.error('加载执行记录失败：' + errMsg(e))
  } finally {
    execsLoading.value = false
  }
}

function revOf(ex: InsightExecutionVO): InsightReviewVO | null {
  return execReviews.value[ex.id] || ex.review || null
}

async function toggleExecReview(ex: InsightExecutionVO) {
  if (execReviews.value[ex.id]) {
    const next = { ...execReviews.value }
    delete next[ex.id]
    execReviews.value = next
    return
  }
  if (execReviewBusy.value[ex.id]) return
  execReviewBusy.value = { ...execReviewBusy.value, [ex.id]: true }
  try {
    const rv = await getInsightReview(ex.id)
    execReviews.value = { ...execReviews.value, [ex.id]: rv }
    const idx = execsList.value.findIndex((x) => x.id === ex.id)
    if (idx >= 0) {
      execsList.value[idx] = { ...execsList.value[idx], review: rv, reviewStatus: rv.status }
    }
    if (rv.status === 'PENDING') {
      ElMessage.info(`未到复盘日，预计 ${rv.readyAt || '-'} 起可复盘`)
    }
  } catch (e) {
    ElMessage.error('复盘加载失败：' + errMsg(e))
  } finally {
    execReviewBusy.value = { ...execReviewBusy.value, [ex.id]: false }
  }
}

const insightRoute = useRoute()
onMounted(() => {
  resetChat()
  const id = Number(insightRoute.query.run)
  if (Number.isSafeInteger(id) && id > 0) viewRunFromHistory({ id })
  if (insightRoute.query.focus === 'products') {
    const days = insightRoute.query.days === '30' ? 30 : 7
    askPeriod.value = 'last_' + days + '_days'
    input.value = '请根据最近' + days + '天的商品销售、库存和门店表现，分析热销菜品，给出备货、套餐搭配和菜单优化建议。标明数据不足的部分。'
  }
  loadPatrol()
})
</script>

<style scoped>
.ai-shell {
  display: flex;
  flex-direction: column;
  min-height: calc(100vh - 120px);
}
.ai-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 16px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}
.ai-title {
  margin: 0 0 4px;
  font-size: 16px;
  font-weight: 700;
  color: var(--app-text);
}
.ai-sub {
  max-width: 820px;
  line-height: 1.6;
}
.ai-head-right {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}
.ai-head-right .el-button + .el-button {
  margin-left: 0;
}

/* ===== 巡检条 ===== */
.patrol-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
  padding: 9px 12px;
  margin-bottom: 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--app-radius-md);
  background: var(--app-info-bg);
}
.patrol-left {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.patrol-title {
  font-size: 13px;
  font-weight: 700;
  color: var(--app-text);
}
.patrol-select {
  width: 112px;
}
.patrol-right {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-size: 12px;
}
.patrol-alert {
  margin-bottom: 10px;
}

/* ===== 对话区 ===== */
.chat-box {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-height: 0;
}
.chat-list {
  flex: 1;
  min-height: 320px;
  max-height: calc(100vh - 360px);
  overflow-y: auto;
  padding: 12px 6px;
  background: var(--app-info-bg);
  border: 1px solid var(--app-border);
  border-radius: var(--app-radius-md);
}
.msg-row {
  display: flex;
  gap: 10px;
  margin-bottom: 14px;
}
.msg-row.user {
  flex-direction: row-reverse;
}
.avatar {
  flex: none;
  width: 32px;
  height: 32px;
  border-radius: 50%;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 11px;
  font-weight: 700;
  color: var(--app-primary);
  background: var(--el-color-primary-light-9);
  border: 1px solid var(--el-color-primary-light-8);
}
.avatar.assistant {
  background: var(--el-color-primary-light-9);
  color: var(--app-primary);
  border-color: var(--app-border);
}
.bubble {
  max-width: 86%;
  padding: 10px 12px;
  border-radius: 10px;
  background: var(--app-surface);
  border: 1px solid var(--app-border);
  line-height: 1.7;
  font-size: 13px;
  color: var(--app-text);
  word-break: break-word;
}
.bubble.user {
  max-width: 72%;
  background: linear-gradient(135deg, var(--app-primary) 0%, var(--app-primary-strong) 100%);
  border-color: transparent;
  color: white;
  box-shadow: 0 10px 22px -14px #14645024;
}
.bubble.thinking {
  color: var(--app-text-secondary);
  font-style: italic;
}
.guide-options { display:flex; flex-wrap:wrap; gap:8px; margin-top:12px }
.guide-options .el-button { margin:0; white-space:normal; height:auto; line-height:1.5; text-align:left }
.msg-text {
  white-space: pre-wrap;
}

/* ===== Agent 结果卡片 ===== */
.agent-card {
  margin-top: 10px;
  padding: 10px 12px;
  border: 1px solid var(--app-border);
  border-radius: var(--app-radius-md);
  background: var(--app-surface);
}
.agent-head {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  margin-bottom: 6px;
  font-size: 12px;
}
.trace-details {
  margin-top: 10px;
  border: 1px dashed var(--app-border);
  border-radius: 6px;
  padding: 6px 8px;
  background: var(--app-info-bg);
}
.trace-summary {
  cursor: pointer;
  font-size: 12px;
  font-weight: 600;
  color: var(--app-text-secondary);
  margin-bottom: 4px;
}
.step-row {
  padding: 8px 0;
  border-bottom: 1px dashed var(--app-border);
  font-size: 12px;
}
.step-row:last-child {
  border-bottom: none;
}
.step-head {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.step-idx {
  flex: none;
  width: 18px;
  height: 18px;
  border-radius: 50%;
  background: var(--el-color-primary-light-9);
  color: var(--app-primary);
  border: 1px solid var(--app-border);
  font-size: 10px;
  line-height: 16px;
  text-align: center;
  font-weight: 700;
}
.step-tool {
  font-family: var(--app-font-mono, Consolas, Menlo, monospace);
  font-weight: 600;
  color: var(--app-text);
}
.step-thought {
  margin: 4px 0 2px 24px;
  line-height: 1.65;
  color: var(--app-text-secondary);
  white-space: pre-wrap;
}
.step-line {
  display: flex;
  gap: 8px;
  margin: 4px 0 0 24px;
  align-items: flex-start;
  line-height: 1.6;
}
.step-label {
  flex: none;
  width: 28px;
}
.step-code {
  flex: 1;
  font-family: var(--app-font-mono, Consolas, Menlo, monospace);
  font-size: 11px;
  background: var(--app-surface-alt);
  border: 1px solid var(--app-border);
  border-radius: 6px;
  padding: 2px 6px;
  color: var(--app-text);
  word-break: break-all;
}
.step-result {
  flex: 1;
  color: var(--app-text);
  word-break: break-word;
}

/* ===== 输入区 ===== */
.quick-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin: 12px 0 8px;
}
.quick-row .el-button + .el-button {
  margin-left: 0;
}
.input-row {
  display: flex;
  gap: 10px;
  align-items: flex-end;
}
.input-row .period-select {
  width: 128px;
  flex: none;
}
.input-row .el-button {
  height: 54px;
}
.input-row .el-select :deep(.el-select__wrapper) {
  min-height: 54px;
}

/* ===== 抽屉 ===== */
.history-wrap {
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-height: 120px;
}
.history-empty {
  padding: 24px 12px;
  text-align: center;
  line-height: 1.7;
}
.history-card {
  padding: 10px 12px;
  border: 1px solid var(--app-border);
  border-radius: var(--app-radius-md);
  background: var(--app-surface);
}
.history-head {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  font-size: 12px;
}
.history-goal {
  margin-top: 6px;
  font-weight: 600;
  font-size: 13px;
  color: var(--app-text);
  word-break: break-word;
}
.history-reply {
  margin-top: 4px;
  font-size: 12px;
  line-height: 1.6;
  word-break: break-word;
  white-space: pre-wrap;
}
.history-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 2px 10px;
  margin-top: 6px;
  font-size: 11.5px;
  line-height: 1.6;
}
.history-more {
  text-align: center;
  padding: 6px 0;
}
.exec-title {
  font-weight: 700;
  color: var(--app-text);
  font-size: 12.5px;
}
.exec-goal {
  margin-top: 6px;
  font-size: 11.5px;
  line-height: 1.6;
}
.exec-reply {
  margin-top: 6px;
  font-size: 12px;
  line-height: 1.7;
  color: var(--app-text);
  white-space: pre-wrap;
  word-break: break-word;
}
.exec-alert {
  margin-top: 6px;
}
.review-line {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-wrap: wrap;
  margin-top: 8px;
  font-size: 12px;
}
.exec-review {
  margin-top: 6px;
}

@media (max-width: 760px) {
  .ai-shell {
    min-height: calc(100dvh - 78px);
    padding: 12px;
  }
  .ai-head {
    gap: 8px;
    margin-bottom: 10px;
  }
  .ai-title {
    font-size: 15px;
    line-height: 1.45;
  }
  .ai-sub {
    font-size: 11px;
    line-height: 1.6;
  }
  .ai-head-right {
    width: 100%;
    gap: 6px;
  }
  .ai-head-right .el-button {
    flex: 1 1 40%;
    margin-left: 0;
  }
  .patrol-bar {
    padding: 8px 10px;
    gap: 6px;
  }
  .patrol-left {
    width: 100%;
    gap: 6px;
  }
  .patrol-left .patrol-title {
    flex: 1 1 auto;
  }
  .patrol-right {
    width: 100%;
    font-size: 11px;
  }
  .chat-list {
    max-height: 58dvh;
    min-height: 250px;
    padding: 10px 8px;
    border-radius: 12px;
  }
  .msg-row {
    gap: 8px;
    margin-bottom: 12px;
  }
  .avatar {
    width: 28px;
    height: 28px;
    font-size: 10px;
  }
  .bubble,
  .bubble.user {
    max-width: calc(100% - 36px);
    padding: 9px 10px;
    border-radius: 12px;
    font-size: 12.5px;
  }
  .agent-card {
    padding: 9px 10px;
  }
  .trace-details {
    padding: 6px;
  }
  .step-thought {
    margin-left: 0;
  }
  .step-line {
    flex-direction: column;
    gap: 2px;
    margin-left: 0;
  }
  .step-label {
    width: auto;
  }
  .step-code {
    width: 100%;
    box-sizing: border-box;
  }
  .quick-row {
    gap: 6px;
    margin: 10px 0 6px;
  }
  .quick-row .el-button {
    height: auto;
    margin-left: 0;
    padding: 5px 9px;
    white-space: normal;
    text-align: left;
    line-height: 1.5;
  }
  .input-row {
    flex-wrap: wrap;
    align-items: stretch;
    gap: 8px;
  }
  .input-row .period-select {
    width: 100%;
    order: 2;
  }
  .input-row .period-select :deep(.el-select__wrapper) {
    min-height: 40px;
  }
  .input-row .el-input {
    order: 1;
    flex: 1 1 100%;
    width: 100%;
  }
  .input-row .el-button {
    order: 3;
    height: 44px;
    flex: 1 1 100%;
    margin-left: 0 !important;
  }
}
</style>
