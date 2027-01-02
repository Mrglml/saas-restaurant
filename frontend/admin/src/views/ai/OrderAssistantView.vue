<template>
  <div class="page">
    <div class="page-card ai-shell">
      <div class="ai-head">
        <div>
          <h3 class="ai-title">AI 智能客服</h3>
          <div class="muted ai-sub">
            <template v-if="mode === 'agent'">查菜价、会员权益或订单进度。只有查询权限，不会替你下单或发券。</template>
            <template v-else>选好门店，告诉我几个人吃、预算多少、有没有忌口。我会从在售菜单里帮你搭配。</template>
          </div>
        </div>
        <div class="ai-head-right">
          <el-button :type="mode === 'ask' ? 'primary' : 'default'" :disabled="sending" @click="switchMode('ask')">智能问答</el-button>
          <el-button :type="mode === 'agent' ? 'primary' : 'default'" :disabled="sending" @click="switchMode('agent')">Agent 工具调用</el-button>
          <el-select v-model="storeId" :disabled="sending" placeholder="选择门店" style="width: 210px" @change="onStoreChange">
            <el-option v-for="s in stores" :key="s.id" :label="`${s.name}（#${s.id}）`" :value="s.id" />
          </el-select>
          <el-input
            v-if="mode === 'agent'"
            v-model="memberIdText"
            placeholder="会员ID（可选，查券/查积分）"
            clearable
            style="width: 190px"
          />
          <el-button v-if="mode === 'agent'" @click="openHistory">历史记录</el-button>
          <el-button :disabled="sending" @click="resetChat">清空对话</el-button>
        </div>
      </div>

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

              <!-- ============ 推荐 / 试算结果（智能问答与 Agent 共用） ============ -->
              <template v-if="recommendationsOf(m).length">
                <div class="rec-list">
                  <div v-for="r in recommendationsOf(m)" :key="r.productId" class="rec-item">
                    <div class="rec-main">
                      <span class="rec-name">{{ r.name }}</span>
                      <el-tag size="small" effect="plain">{{ r.categoryName || '菜品' }}</el-tag>
                      <el-tag v-if="r.joinMemberDiscount" size="small" type="warning" effect="plain">会员折扣</el-tag>
                      <span class="rec-reason muted">{{ r.reason }}</span>
                    </div>
                    <div class="rec-nums">
                      <span class="muted">¥{{ money(r.unitPrice) }} × {{ r.qty }}</span>
                      <span class="money">¥{{ money(r.subtotal) }}</span>
                    </div>
                  </div>
                  <div class="rec-total">
                    <span class="muted">合计（{{ recommendationsOf(m).length }} 项）</span>
                    <span class="total-amount">¥{{ money(totalOf(m)) }}</span>
                  </div>
                  <div class="order-action-row">
                    <el-button
                      type="primary"
                      size="small"
                      :loading="busyIdx === i && busyAction === 'add'"
                      :disabled="addedIdx[i] || (busyIdx === i && busyAction === 'order')"
                      @click="addAllToCart(m, i)"
                    >
                      {{ addedIdx[i] ? '已加入购物车' : '加入购物车' }}
                    </el-button>
                    <el-button
                      type="success"
                      size="small"
                      plain
                      :loading="busyIdx === i && busyAction === 'order'"
                      :disabled="busyIdx === i && busyAction === 'add'"
                      @click="goOrder(m, i)"
                    >
                      去购物车下单
                    </el-button>
                    <span class="muted order-action-hint">{{ cartHint(m) }}</span>
                  </div>
                </div>
              </template>

              <!-- ============ 智能问答来源 ============ -->
              <template v-if="m.data">
                <div v-if="m.data.sourceLabel" class="msg-meta">
                  <el-tag size="small" :type="m.data.source === 'LLM' ? 'success' : 'info'" effect="plain">
                    {{ m.data.sourceLabel }}
                  </el-tag>
                  <span v-if="m.data.storeName" class="muted">· {{ m.data.storeName }}</span>
                </div>
              </template>

              <!-- ============ Agent 执行轨迹 ============ -->
              <template v-if="m.agent">
                <div class="agent-card">
                  <div class="agent-head">
                    <el-tag size="small" :type="m.agent.success ? 'success' : 'warning'" effect="dark">
                      {{ m.agent.success ? '已完成' : '未完成' }}
                    </el-tag>
                    <el-tag size="small" effect="plain">{{ m.agent.stepCount }} 步 · {{ m.agent.totalElapsedMs }}ms</el-tag>
                    <el-tag size="small" type="info" effect="plain">{{ m.agent.sourceLabel }}</el-tag>
                    <span v-if="m.agent.runId" class="muted">记录 #{{ m.agent.runId }}</span>
                  </div>
                  <details class="trace-details" open>
                    <summary class="trace-summary">执行轨迹（{{ m.agent.stepCount }} 步，点击折叠/展开）</summary>
                    <div v-for="s in m.agent.steps" :key="s.index" class="step-row">
                      <div class="step-head">
                        <span class="step-idx">{{ s.index }}</span>
                        <template v-if="s.tool">
                          <el-tag size="small" :type="s.ok ? 'success' : 'danger'" effect="plain">
                            {{ s.ok ? '工具成功' : '工具失败' }}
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
                  <div v-if="m.agent.suggestions && m.agent.suggestions.length" class="suggest-row">
                    <span class="muted">还可以试试：</span>
                    <el-tag
                      v-for="(sg, si) in m.agent.suggestions"
                      :key="si"
                      class="click-tag"
                      effect="plain"
                      @click="input = sg"
                    >
                      {{ sg }}
                    </el-tag>
                  </div>
                </div>
              </template>
            </div>
          </div>
          <div v-if="sending" class="msg-row assistant">
            <div class="avatar assistant">AI</div>
            <div class="bubble assistant thinking">
              {{ checking ? '正在理解你的问题…' : mode === 'agent' ? 'Agent 正在选择只读工具并执行查询…' : '正在思考推荐…' }}
            </div>
          </div>
        </div>

        <div class="quick-row">
          <span class="muted">试试：</span>
          <el-button
            v-for="q in quickQuestions"
            :key="q"
            size="small"
            round
            :disabled="sending || !storeId"
            @click="ask(q)"
          >
            {{ q }}
          </el-button>
        </div>

        <div class="input-row">
          <el-input
            v-model="input"
            type="textarea"
            :rows="2"
            resize="none"
            maxlength="300"
            show-word-limit
            :placeholder="inputPlaceholder"
            @keydown.enter.exact.prevent="send"
          />
          <el-button type="primary" size="large" :loading="sending" :disabled="!input.trim() || !storeId" @click="send">
            发送
          </el-button>
        </div>
      </div>
    </div>

    <!-- 执行记录抽屉 -->
    <el-drawer v-model="historyVisible" title="客服 Agent 执行记录" size="600px">
      <div v-loading="historyLoading" class="history-wrap">
        <div v-if="!historyList.length" class="muted history-empty">暂无执行记录</div>
        <div v-for="h in historyList" :key="h.id" class="history-card">
          <div class="history-head">
            <el-tag size="small" :type="h.success ? 'success' : 'warning'" effect="dark">
              {{ h.success ? '已完成' : '未完成' }}
            </el-tag>
            <el-tag size="small" effect="plain">{{ h.sourceLabel }}</el-tag>
            <span class="muted">{{ h.stepCount }} 步 · {{ h.totalElapsedMs }}ms · #{{ h.id }}</span>
            <el-button link type="primary" size="small" @click="toggleHistoryDetail(h)">查看轨迹</el-button>
          </div>
          <div class="history-goal">{{ h.message }}</div>
          <div class="history-reply muted">{{ h.reply }}</div>
          <div v-if="historyDetail[h.id]" class="history-steps">
            <div v-for="s in historyDetail[h.id].steps" :key="s.index" class="step-row">
              <div class="step-head">
                <span class="step-idx">{{ s.index }}</span>
                <template v-if="s.tool">
                  <el-tag size="small" :type="s.ok ? 'success' : 'danger'" effect="plain">{{ s.ok ? '成功' : '失败' }}</el-tag>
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
          </div>
        </div>
        <div v-if="historyTotal > historyList.length" class="history-more">
          <el-button size="small" :loading="historyLoading" @click="loadHistory(historyPage + 1)">加载更多</el-button>
        </div>
      </div>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { routeQuestion } from './routeQuestion'
import { computed, nextTick, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { listStores } from '@/api/org'
import {
  askOrderAssistant,
  getOrderAgentRunDetail,
  listOrderAgentRuns,
  runOrderAgent
} from '@/api/ai'
import { addCartItem } from '@/api/trade'
import { errMsg } from '@/api/request'
import type {
  AiChatTurn,
  AiRecommendationVO,
  OrderAgentHistoryVO,
  OrderAgentVO,
  OrderAssistantVO,
  StoreVO
} from '@/types'

type Mode = 'ask' | 'agent'

interface ChatMsg {
  examples?: string[]
  conversational?: boolean
  role: 'user' | 'assistant'
  content: string
  data?: OrderAssistantVO
  agent?: OrderAgentVO
}

const router = useRouter()
const stores = ref<StoreVO[]>([])
const storeId = ref<number | undefined>(undefined)
const mode = ref<Mode>('agent')
const memberIdText = ref('')
const input = ref('')
const sending = ref(false)
const checking = ref(false)
const messages = ref<ChatMsg[]>([])
const listRef = ref<HTMLElement>()

// ===== 推荐结果一键加购 / 去购物车下单 =====
/** 未填写会员ID时与购物车页默认会员保持一致（演示态 #1001） */
const DEFAULT_CART_MEMBER_ID = 1001
const busyIdx = ref<number | null>(null)
const busyAction = ref<'add' | 'order' | null>(null)
const addedIdx = ref<Record<number, boolean>>({})


function recommendationsOf(m: ChatMsg): AiRecommendationVO[] {
  if (m.agent && Array.isArray(m.agent.recommendations)) return m.agent.recommendations
  if (m.data && Array.isArray(m.data.recommendations)) return m.data.recommendations
  return []
}

function totalOf(m: ChatMsg): string | number {
  if (m.agent) return m.agent.totalAmount
  if (m.data) return m.data.totalAmount
  return 0
}

function storeIdOf(m: ChatMsg): number | undefined {
  return m.agent?.storeId || m.data?.storeId || storeId.value
}

function cartMemberId(): number {
  const mid = parseMemberId()
  return typeof mid === 'number' && mid > 0 ? mid : DEFAULT_CART_MEMBER_ID
}

function cartHint(m: ChatMsg): string {
  const sid = storeIdOf(m)
  return `将按门店 #${sid ?? '-'} · 会员 #${cartMemberId()} 带入购物车，可调整数量后提交订单`
}

async function addItemsToCart(m: ChatMsg): Promise<{ ok: number; errors: string[] }> {
  const sid = storeIdOf(m)
  const recs = recommendationsOf(m).filter((r) => r.productId && (r.qty || 0) > 0)
  if (!sid || !recs.length) return { ok: 0, errors: ['暂无可加入购物车的商品'] }
  const memberId = cartMemberId()
  let ok = 0
  const errors: string[] = []
  for (const r of recs) {
    try {
      await addCartItem({ storeId: sid, productId: r.productId, qty: r.qty || 1, memberId })
      ok++
    } catch (e) {
      errors.push(`${r.name}：${errMsg(e)}`)
    }
  }
  return { ok, errors }
}

async function addAllToCart(m: ChatMsg, idx: number) {
  if (busyIdx.value !== null) return
  busyIdx.value = idx
  busyAction.value = 'add'
  try {
    const { ok, errors } = await addItemsToCart(m)
    if (ok > 0) {
      addedIdx.value = { ...addedIdx.value, [idx]: true }
      if (errors.length) ElMessage.warning(`已加入 ${ok} 项，${errors.length} 项失败：${errors[0]}`)
      else ElMessage.success(`已加入购物车（${ok} 项），可继续「去购物车下单」`)
    } else {
      ElMessage.error('加入购物车失败：' + (errors[0] || '无可加购商品'))
    }
  } finally {
    busyIdx.value = null
    busyAction.value = null
  }
}

async function goOrder(m: ChatMsg, idx: number) {
  if (busyIdx.value !== null) return
  const sid = storeIdOf(m)
  if (!sid) {
    ElMessage.warning('请先选择门店')
    return
  }
  busyIdx.value = idx
  busyAction.value = 'order'
  try {
    // 未加购过则先按推荐清单加购，再跳购物车（自动加载并试算）
    if (!addedIdx.value[idx]) {
      const { ok, errors } = await addItemsToCart(m)
      if (ok <= 0) {
        ElMessage.error('加入购物车失败：' + (errors[0] || '无可加购商品'))
        return
      }
      addedIdx.value = { ...addedIdx.value, [idx]: true }
      if (errors.length) ElMessage.warning(`已加入 ${ok} 项，${errors.length} 项失败：${errors[0]}`)
    }
    await router.push({
      path: '/trade/cart',
      query: { storeId: String(sid), memberId: String(cartMemberId()), auto: '1' }
    })
  } finally {
    busyIdx.value = null
    busyAction.value = null
  }
}

const askQuestions = [
  '两个人吃，预算100以内有什么推荐？',
  '有哪些不辣的菜？',
  '来点喝的',
  '门店地址在哪里？'
]

const agentQuestions = [
  '两个人吃，预算100以内推荐一下',
  '帮我试算 2份招牌牛肉面 1杯酸梅汤 多少钱',
  '会员1001有哪些可用的券？',
  '门店地址在哪里？'
]

const quickQuestions = computed(() => (mode.value === 'agent' ? agentQuestions : askQuestions))

const inputPlaceholder = computed(() =>
  mode.value === 'agent'
    ? '例如：两个人吃预算100推荐一下 / 试算2份招牌牛肉面多少钱 / 会员1001有哪些券 / 查订单 O2026...（Enter 发送）'
    : '例如：两个人吃，预算100以内推荐一下（Enter 发送，Shift+Enter 换行）'
)

function money(v: string | number | undefined) {
  const n = Number(v ?? 0)
  return Number.isFinite(n) ? n.toFixed(2) : '0.00'
}

function compactJson(v: unknown) {
  if (v == null) return '-'
  try {
    const s = JSON.stringify(v)
    return s.length > 260 ? s.slice(0, 260) + '…' : s
  } catch {
    return String(v)
  }
}

function scrollBottom() {
  nextTick(() => {
    if (listRef.value) listRef.value.scrollTop = listRef.value.scrollHeight
  })
}

function resetChat() {
  const s = stores.value.find((x) => x.id === storeId.value)
  if (mode.value === 'agent') {
    messages.value = [
      {
        role: 'assistant',
        content: s
          ? `您好！我是「${s.name}」的客服。想查菜价、会员可用的券，还是订单进度？`
          : '您好！我是门店客服，请先选择要咨询的门店。'
      }
    ]
  } else {
    messages.value = [
      {
        role: 'assistant',
        content: s
          ? `您好！我是「${s.name}」的 AI 点餐助手。告诉我人数、预算或口味偏好，我可以帮您搭配推荐；也可以问我门店地址、电话等信息。`
          : '您好！我是 AI 点餐助手，请先选择要咨询的门店。'
      }
    ]
  }
  input.value = ''
  busyIdx.value = null
  busyAction.value = null
  addedIdx.value = {}
}

function switchMode(m: Mode) {
  if (mode.value === m) return
  mode.value = m
  resetChat()
}

function onStoreChange() {
  resetChat()
}

function parseMemberId(): number | undefined | null {
  const raw = memberIdText.value.trim()
  if (!raw) return undefined
  const n = Number(raw)
  if (!Number.isInteger(n) || n <= 0) return null
  return n
}

async function ask(text: string) {
  const q = (text || '').trim()
  if (!q || sending.value || !storeId.value) return
  const history: AiChatTurn[] = messages.value
    .filter((m) => !m.conversational && m.content && !(m.role === 'assistant' && m.content.startsWith('您好！我是')))
    .slice(-6)
    .map((m) => ({ role: m.role, content: m.content }))
  const userIndex = messages.value.length
  messages.value.push({ role: 'user', content: q })
  input.value = ''
  sending.value = true
  scrollBottom()
  try {
    checking.value = true
    const guide = await routeQuestion('ORDER', q, history.filter(t => t.role === 'user').pop()?.content)
    checking.value = false
    if (guide) {
      messages.value[userIndex].conversational = true
      messages.value.push({ role: 'assistant', content: guide.text, examples: guide.examples, conversational: true })
      return
    }
    if (mode.value === 'agent') {
      const memberId = parseMemberId()
      if (memberId === null) {
        messages.value.push({ role: 'assistant', content: '会员ID 需为正整数（仅查会员/券时需要，可直接留空）。' })
        return
      }
      const res = await runOrderAgent({ storeId: storeId.value, message: q, memberId, history })
      messages.value.push({ role: 'assistant', content: res.reply, agent: res })
    } else {
      const data = await askOrderAssistant({ storeId: storeId.value, message: q, history })
      messages.value.push({ role: 'assistant', content: data.reply, data })
    }
  } catch (e) {
    messages.value.push({ role: 'assistant', content: '抱歉，咨询失败：' + errMsg(e) })
  } finally {
    checking.value = false
    sending.value = false
    scrollBottom()
  }
}

function send() {
  if (!input.value.trim()) return
  ask(input.value)
}

// ===== 执行记录 ====
const historyVisible = ref(false)
const historyLoading = ref(false)
const historyList = ref<OrderAgentHistoryVO[]>([])
const historyTotal = ref(0)
const historyPage = ref(1)
const historyDetail = ref<Record<number, OrderAgentHistoryVO>>({})

function openHistory() {
  historyVisible.value = true
  loadHistory(1)
}

async function loadHistory(page: number) {
  if (historyLoading.value) return
  historyLoading.value = true
  try {
    const res = await listOrderAgentRuns({ pageNum: page, pageSize: 10 })
    historyTotal.value = res.total
    historyPage.value = page
    historyList.value = page <= 1 ? res.list : [...historyList.value, ...res.list]
  } catch (e) {
    ElMessage.error('加载执行记录失败：' + errMsg(e))
  } finally {
    historyLoading.value = false
  }
}

async function toggleHistoryDetail(h: OrderAgentHistoryVO) {
  if (historyDetail.value[h.id]) {
    const next = { ...historyDetail.value }
    delete next[h.id]
    historyDetail.value = next
    return
  }
  try {
    const d = await getOrderAgentRunDetail(h.id)
    historyDetail.value = { ...historyDetail.value, [h.id]: d }
  } catch (e) {
    ElMessage.error('加载轨迹失败：' + errMsg(e))
  }
}

onMounted(async () => {
  try {
    stores.value = await listStores()
    const preferred = stores.value.find((s) => s.id === 101) || stores.value[0]
    if (preferred) storeId.value = preferred.id
  } catch (e) {
    ElMessage.error('门店列表加载失败：' + errMsg(e))
  } finally {
    resetChat()
  }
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
  max-width: 760px;
  line-height: 1.6;
}
.ai-head-right {
  display: flex;
  gap: 8px;
  align-items: center;
  flex-wrap: wrap;
}
.ai-head-right .el-button + .el-button {
  margin-left: 0;
}
.chat-box {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-height: 0;
}
.chat-list {
  flex: 1;
  min-height: 320px;
  max-height: calc(100vh - 330px);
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
  max-width: 82%;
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
.msg-meta {
  margin-top: 8px;
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.rec-list {
  margin-top: 10px;
  border-top: 1px dashed var(--app-border);
  padding-top: 8px;
}
.rec-item {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  padding: 6px 0;
  border-bottom: 1px dashed var(--app-border);
}
.rec-item:last-of-type {
  border-bottom: none;
}
.rec-main {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.rec-name {
  font-weight: 600;
}
.rec-reason {
  font-size: 12px;
}
.rec-nums {
  flex: none;
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 2px;
}
.rec-total {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-top: 8px;
  padding-top: 8px;
  border-top: 1px solid var(--app-border);
}
.total-amount {
  font-size: 16px;
  font-weight: 700;
  color: var(--app-danger-text);
  font-variant-numeric: tabular-nums;
}
.order-action-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 10px;
  padding-top: 10px;
  border-top: 1px dashed var(--app-border);
}
.order-action-row .el-button + .el-button {
  margin-left: 0;
}
.order-action-hint {
  font-size: 12px;
}

/* ===== Agent 轨迹 ===== */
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
}
.trace-details {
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
.suggest-row {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 10px;
  align-items: center;
}
.click-tag {
  cursor: pointer;
}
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
.input-row .el-button {
  height: 54px;
}

/* ===== 历史抽屉 ===== */
.history-wrap {
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-height: 120px;
}
.history-empty {
  padding: 24px 0;
  text-align: center;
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
}
.history-steps {
  margin-top: 8px;
  padding: 6px 8px;
  border: 1px dashed var(--app-border);
  border-radius: 6px;
  background: var(--app-info-bg);
}
.history-more {
  text-align: center;
  padding: 6px 0;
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
  .ai-head-right .el-select,
  .ai-head-right .el-input {
    flex: 1 1 100%;
    width: 100% !important;
  }
  .ai-head-right .el-button {
    flex: 1 1 40%;
    margin-left: 0 !important;
  }
  .chat-list {
    max-height: 56dvh;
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
  .rec-item {
    flex-wrap: wrap;
    align-items: flex-start;
    gap: 4px 8px;
  }
  .rec-main {
    flex: 1 1 100%;
    gap: 5px;
  }
  .rec-nums {
    flex-direction: row;
    align-items: baseline;
    gap: 8px;
  }
  .order-action-row .el-button {
    flex: 1 1 auto;
    margin-left: 0 !important;
  }
  .order-action-hint {
    flex: 0 0 100%;
    line-height: 1.6;
  }
  .agent-card,
  .draft-card {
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
  .history-head {
    gap: 5px;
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
  .input-row .el-input {
    order: 1;
    flex: 1 1 100%;
    width: 100%;
  }
  .input-row .el-button {
    height: 46px;
    order: 3;
    flex: 1 1 auto;
    margin-left: 0 !important;
  }
  .input-row .mic-btn {
    order: 2;
    flex: 1 1 auto;
    min-width: 0;
  }
  .draft-row {
    flex-direction: column;
    gap: 3px;
  }
  .draft-label {
    width: auto;
  }
  .rule-box {
    width: 100% !important;
    box-sizing: border-box;
  }
  .draft-actions,
  .created-line {
    flex-wrap: wrap;
  }
  .recording-tip {
    line-height: 1.65;
  }
}
</style>