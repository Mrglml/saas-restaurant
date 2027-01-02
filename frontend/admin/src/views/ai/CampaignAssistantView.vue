<template>
  <div class="page">
    <div class="page-card ai-shell">
      <div class="ai-head">
        <div>
          <h3 class="ai-title">AI 营销助手</h3>
          <div class="muted ai-sub">
            <template v-if="mode === 'agent'">写清给谁、优惠多少、何时生效。确认后才会提交，可能向会员实际发券。</template>
            <template v-else>先说说想做什么优惠。我会整理成草稿，你可以改好金额和时间再决定是否启用。</template>
          </div>
        </div>
        <div class="ai-head-right">
          <el-button :type="mode === 'draft' ? 'primary' : 'default'" :disabled="sending" @click="switchMode('draft')">拟活动草稿</el-button>
          <el-button :type="mode === 'agent' ? 'primary' : 'default'" :disabled="sending" @click="switchMode('agent')">确认后执行</el-button>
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

              <!-- ============ Agent 执行结果与轨迹 ============ -->
              <template v-if="m.agent">
                <div class="agent-card">
                  <div class="agent-head">
                    <el-tag size="small" :type="m.agent.success ? 'success' : 'warning'" effect="dark">
                      {{ m.agent.success ? '任务完成' : '未完成' }}
                    </el-tag>
                    <el-tag size="small" effect="plain">{{ m.agent.stepCount }} 步 · {{ m.agent.totalElapsedMs }}ms</el-tag>
                    <el-tag size="small" type="info" effect="plain">{{ m.agent.sourceLabel }}</el-tag>
                  </div>
                  <div v-if="m.agent.segmentId || m.agent.campaignTotal != null" class="agent-metrics">
                    <span v-if="m.agent.segmentId">分群 #{{ m.agent.segmentId }}（命中 {{ m.agent.segmentCount ?? 0 }} 人）</span>
                    <span v-if="m.agent.campaignTotal != null">
                      执行：目标 {{ m.agent.campaignTotal }} / 已发 {{ m.agent.campaignSent }} / 跳过 {{ m.agent.campaignSkipped }} / 失败 {{ m.agent.campaignFailed }}
                    </span>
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
                      @click="reuseText(sg)"
                    >
                      {{ sg }}
                    </el-tag>
                  </div>
                </div>
              </template>

              <!-- ============ 活动草案（拟活动草稿模式） ============ -->
              <template v-if="m.draft">
                <div class="draft-card">
                  <div class="draft-head">
                    <el-tag v-if="m.draft.activityType" size="small" type="success" effect="dark">
                      {{ m.draft.activityTypeName || m.draft.activityType }} · {{ m.draft.activityType }}
                    </el-tag>
                    <el-tag v-else size="small" type="danger" effect="plain">未能识别</el-tag>
                    <span v-if="m.draft.sourceLabel" class="muted">{{ m.draft.sourceLabel }}</span>
                  </div>

                  <template v-if="m.draft.valid">
                    <div class="draft-name">{{ m.draft.name }}</div>
                    <div class="draft-row">
                      <span class="draft-label muted">生效时间</span>
                      <span>{{ m.draft.startTime }} ~ {{ m.draft.endTime }}</span>
                    </div>
                    <div class="draft-row">
                      <span class="draft-label muted">适用范围</span>
                      <span>{{ scopeText(m.draft.scopeType) }}</span>
                    </div>
                    <div class="draft-row">
                      <span class="draft-label muted">规则参数</span>
                      <pre class="json-box rule-box">{{ prettyJson(m.draft.ruleJson) }}</pre>
                    </div>
                    <el-alert
                      v-for="(w, wi) in m.draft.warnings || []"
                      :key="wi"
                      :title="w"
                      type="warning"
                      :closable="false"
                      show-icon
                      class="draft-alert"
                    />
                    <div v-if="!m.created" class="draft-actions">
                      <el-button type="primary" :loading="m.busy" @click="create(m, false)">创建为草稿</el-button>
                      <el-button type="success" plain :loading="m.busy" @click="create(m, true)">创建并启用</el-button>
                      <el-button text size="small" @click="reuse(m)">再改改</el-button>
                    </div>
                    <div v-if="m.created" class="created-box">
                      <div class="created-line">
                        <el-tag size="small" :type="m.created.enabled ? 'success' : 'info'" effect="dark">
                          已创建 #{{ m.created.activity.id }} · {{ m.created.activity.status }}
                        </el-tag>
                        <span class="created-reply">{{ m.created.reply }}</span>
                      </div>
                      <el-button link type="primary" size="small" @click="goActivities">
                        前往营销活动页查看 →
                      </el-button>
                    </div>
                  </template>

                  <template v-else>
                    <el-alert
                      :title="m.draft.error || m.draft.reply || '未能识别活动描述'"
                      type="warning"
                      :closable="false"
                      show-icon
                    />
                    <div v-if="m.draft.suggestions && m.draft.suggestions.length" class="suggest-row">
                      <span class="muted">可以这样说：</span>
                      <el-tag
                        v-for="(sg, si) in m.draft.suggestions"
                        :key="si"
                        class="click-tag"
                        effect="plain"
                        @click="reuseText(sg)"
                      >
                        {{ sg }}
                      </el-tag>
                    </div>
                  </template>
                </div>
              </template>
            </div>
          </div>
          <div v-if="sending" class="msg-row assistant">
            <div class="avatar assistant">AI</div>
            <div class="bubble assistant thinking">
              {{ checking ? '正在理解你的问题…' : mode === 'agent' ? 'Agent 正在规划并执行多步任务…' : '正在解析活动描述…' }}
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
            :disabled="sending"
            @click="ask(q)"
          >
            {{ q }}
          </el-button>
        </div>

        <div class="input-row">
          <el-button
            class="mic-btn"
            :type="recording ? 'danger' : 'default'"
            :title="voiceTitle"
            @click="toggleVoice"
          >
            {{ recording ? '停止聆听' : '语音输入' }}
          </el-button>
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
          <el-button type="primary" size="large" :loading="sending" :disabled="!input.trim()" @click="send">
            发送
          </el-button>
        </div>
        <div v-if="recording" class="recording-tip">
          正在聆听… 请说出{{ mode === 'agent' ? '执行目标' : '活动描述' }}（例如“{{ mode === 'agent' ? '给全部会员发一张满100减20的券并执行' : '满100减20，明天开始，持续7天' }}”），识别结果会自动填入上方输入框
        </div>
        <div v-else-if="!voiceSupported" class="recording-tip muted">
          当前浏览器不支持语音识别，请手动输入（推荐使用 Chrome / Edge 并允许麦克风权限）
        </div>
      </div>
    </div>

    <!-- Agent 执行记录抽屉（落库 ai_agent_run） -->
    <el-drawer v-model="historyVisible" title="营销 Agent 执行记录" size="620px">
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
          <div class="history-goal">{{ h.goal }}</div>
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
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  confirmAiActivity,
  draftAiActivity,
  getAgentRunDetail,
  listAgentRuns,
  runMarketingAgent
} from '@/api/ai'
import { errMsg } from '@/api/request'
import type { ActivityCreateResultVO, ActivityDraftVO, AgentRunHistoryVO, AgentRunVO } from '@/types'

type Mode = 'draft' | 'agent'

interface ChatMsg {
  examples?: string[]
  role: 'user' | 'assistant'
  content: string
  sourceText?: string
  draft?: ActivityDraftVO
  created?: ActivityCreateResultVO
  agent?: AgentRunVO
  busy?: boolean
}

const router = useRouter()
const mode = ref<Mode>('draft')
const input = ref('')
const sending = ref(false)
const checking = ref(false)
const messages = ref<ChatMsg[]>([])
const listRef = ref<HTMLElement>()
const recording = ref(false)
const voiceSupported = ref(false)
let recognition: any = null

const draftExamples = [
  '满100减20，明天开始，持续7天',
  '满200打8.5折，本周有效',
  '全场9折，长期有效',
  '第二份半价',
  '充值满200送30',
  '下单每消费1元送2积分',
  '满3单送50积分',
  '每天签到送5积分'
]

const agentExamples = [
  '给全部会员发一张满100减20的券，明天开始持续7天，执行并告诉我结果',
  '创建一个满100减20的活动并启用，明天开始，持续7天',
  '创建一个充值满200送30的活动并启用',
  '给等级2以上会员发满200打8.5折的券并执行'
]

const examples = computed(() => (mode.value === 'agent' ? agentExamples : draftExamples))

const inputPlaceholder = computed(() =>
  mode.value === 'agent'
    ? '输入一句话目标，例如：给全部会员发一张满100减20的券并执行（Enter 发送，Shift+Enter 换行）'
    : '输入活动描述，例如：满100减20，明天开始，持续7天（Enter 发送，Shift+Enter 换行）'
)

const voiceTitle = '语音输入（依赖浏览器语音识别，支持 Chrome / Edge 等）'

function scrollBottom() {
  nextTick(() => {
    if (listRef.value) listRef.value.scrollTop = listRef.value.scrollHeight
  })
}

function prettyJson(v: unknown) {
  if (v == null) return '-'
  try {
    return JSON.stringify(v, null, 2)
  } catch {
    return String(v)
  }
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

function scopeText(scope?: string) {
  if (scope === 'TENANT') return '全租户（连锁通用）'
  if (scope === 'BRAND') return '品牌范围'
  if (scope === 'STORE') return '指定门店'
  return scope || '全租户（连锁通用）'
}

function resetChat() {
  if (mode.value === 'agent') {
    messages.value = [
      {
        role: 'assistant',
        content: '先核对要做的事。比如“给等级 2 以上会员发满 100 减 10 的券，明天生效，有效期 7 天”。确认前不会提交。'
      }
    ]
  } else {
    messages.value = [
      {
        role: 'assistant',
        content: '想做满减、打折，还是充值赠送？比如“周末两天，满 80 减 10”。'
      }
    ]
  }
  input.value = ''
}

function switchMode(m: Mode) {
  if (mode.value === m) return
  mode.value = m
  resetChat()
}

function reuse(m: ChatMsg) {
  input.value = m.sourceText || m.draft?.name || ''
}

function reuseText(text: string) {
  input.value = text
}

async function ask(raw: string) {
  const text = (raw || '').trim()
  if (!text || sending.value) return
  messages.value.push({ role: 'user', content: text })
  input.value = ''
  sending.value = true
  scrollBottom()
  try {
    checking.value = true
    const guide = await routeQuestion(mode.value === 'agent' ? 'EXECUTE' : 'DRAFT', text)
    checking.value = false
    if (guide) {
      messages.value.push({ role: 'assistant', content: guide.text, examples: guide.examples })
      return
    }
    if (mode.value === 'agent') {
      const confirmed = await ElMessageBox.confirm(
        '将按以下指令执行，可能创建或启用活动、向会员发券。请核对人群、金额和期限。\n\n' + text,
        '确认营销操作', { confirmButtonText: '确认执行', cancelButtonText: '先不执行', type: 'warning' }
      ).then(() => true, () => false)
      if (!confirmed) {
        messages.value.push({ role: 'assistant', content: '没有提交。你可以修改下方指令，或切到草稿模式。' })
        input.value = text
        return
      }
      const res = await runMarketingAgent(text)
      messages.value.push({ role: 'assistant', content: res.reply, agent: res })
    } else {
      const draft = await draftAiActivity(text)
      messages.value.push({ role: 'assistant', content: draft.reply || '', sourceText: text, draft })
    }
  } catch (e) {
    messages.value.push({ role: 'assistant', content: (mode.value === 'agent' ? '执行失败：' : '解析失败：') + errMsg(e) })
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

async function create(m: ChatMsg, enable: boolean) {
  const d = m.draft
  if (!d || !d.valid || !d.activityType || !d.name || !d.startTime || !d.endTime || !d.ruleJson || m.busy) return
  m.busy = true
  try {
    const res = await confirmAiActivity({
      activityType: d.activityType,
      name: d.name,
      description: d.description,
      scopeType: d.scopeType || 'TENANT',
      ruleJson: d.ruleJson,
      startTime: d.startTime,
      endTime: d.endTime,
      enable
    })
    m.created = res
    ElMessage.success(res.enabled ? '活动已创建并启用' : '活动已创建为草稿')
    scrollBottom()
  } catch (e) {
    ElMessage.error('创建失败：' + errMsg(e))
  } finally {
    m.busy = false
  }
}

function goActivities() {
  router.push('/marketing/activities')
}

// ===== 语音输入（Web Speech API，浏览器原生能力；不支持时回退为手动输入） =====
function initVoice() {
  const w = window as any
  const SR = w.SpeechRecognition || w.webkitSpeechRecognition
  if (!SR) {
    voiceSupported.value = false
    return
  }
  voiceSupported.value = true
  try {
    recognition = new SR()
    recognition.lang = 'zh-CN'
    recognition.interimResults = true
    recognition.continuous = false
    recognition.onstart = () => {
      recording.value = true
    }
    recognition.onresult = (e: any) => {
      let text = ''
      for (let i = 0; i < e.results.length; i++) {
        text += e.results[i][0].transcript
      }
      input.value = text.trim()
    }
    recognition.onerror = (e: any) => {
      recording.value = false
      const map: Record<string, string> = {
        'not-allowed': '麦克风权限被拒绝，请在浏览器地址栏允许使用麦克风',
        'service-not-allowed': '浏览器语音服务不可用，请手动输入',
        'no-speech': '没有听到说话内容，请再试一次',
        network: '语音识别服务网络异常（部分浏览器依赖境外语音服务），请改用手动输入',
        'audio-capture': '未检测到可用麦克风'
      }
      ElMessage.warning(map[e.error] || '语音识别失败：' + e.error)
    }
    recognition.onend = () => {
      recording.value = false
    }
  } catch {
    voiceSupported.value = false
    recognition = null
  }
}

function toggleVoice() {
  if (!voiceSupported.value || !recognition) {
    ElMessage.warning('当前浏览器不支持语音识别，请手动输入（推荐 Chrome / Edge，并允许麦克风权限）')
    return
  }
  if (recording.value) {
    try {
      recognition.stop()
    } catch {
      recording.value = false
    }
    return
  }
  try {
    recognition.start()
  } catch {
    ElMessage.warning('语音识别启动失败，请稍后重试或手动输入')
  }
}

// ===== 执行记录（ai_agent_run 落库） =====
const historyVisible = ref(false)
const historyLoading = ref(false)
const historyList = ref<AgentRunHistoryVO[]>([])
const historyTotal = ref(0)
const historyPage = ref(1)
const historyDetail = ref<Record<number, AgentRunHistoryVO>>({})

function openHistory() {
  historyVisible.value = true
  loadHistory(1)
}

async function loadHistory(page: number) {
  if (historyLoading.value) return
  historyLoading.value = true
  try {
    const res = await listAgentRuns({ pageNum: page, pageSize: 10 })
    historyTotal.value = res.total
    historyPage.value = page
    historyList.value = page <= 1 ? res.list : [...historyList.value, ...res.list]
  } catch (e) {
    ElMessage.error('加载执行记录失败：' + errMsg(e))
  } finally {
    historyLoading.value = false
  }
}

async function toggleHistoryDetail(h: AgentRunHistoryVO) {
  if (historyDetail.value[h.id]) {
    const next = { ...historyDetail.value }
    delete next[h.id]
    historyDetail.value = next
    return
  }
  try {
    const d = await getAgentRunDetail(h.id)
    historyDetail.value = { ...historyDetail.value, [h.id]: d }
  } catch (e) {
    ElMessage.error('加载轨迹失败：' + errMsg(e))
  }
}

onMounted(() => {
  initVoice()
  resetChat()
})

onBeforeUnmount(() => {
  if (recognition) {
    try {
      recognition.abort()
    } catch {
      // ignore
    }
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
  max-width: 780px;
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
}
.agent-metrics {
  display: flex;
  gap: 14px;
  flex-wrap: wrap;
  padding: 6px 8px;
  margin-bottom: 8px;
  border-radius: 6px;
  background: var(--app-info-bg);
  font-size: 12px;
  color: var(--app-text);
  font-weight: 600;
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

/* ===== 草案卡片 ===== */
.draft-card {
  margin-top: 10px;
  padding: 10px 12px;
  border: 1px solid var(--app-border-warm);
  border-radius: var(--app-radius-md);
  background: var(--app-surface-gradient);
}
.draft-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 6px;
}
.draft-name {
  font-size: 14px;
  font-weight: 700;
  margin-bottom: 6px;
}
.draft-row {
  display: flex;
  gap: 10px;
  margin-bottom: 6px;
  font-size: 12px;
  align-items: flex-start;
}
.draft-label {
  flex: none;
  width: 60px;
}
.rule-box {
  flex: 1;
  margin: 0;
  background: var(--app-surface-alt);
  border-radius: 8px;
}
.draft-alert {
  margin-top: 6px;
}
.draft-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 10px;
}
.draft-actions .el-button + .el-button {
  margin-left: 0;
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
.created-box {
  margin-top: 10px;
  padding-top: 8px;
  border-top: 1px dashed var(--app-border);
}
.created-line {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-size: 12px;
}
.created-reply {
  color: var(--app-text-secondary);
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
.mic-btn {
  min-width: 96px;
}
.recording-tip {
  margin-top: 6px;
  font-size: 12px;
  color: var(--app-danger-text);
}
.recording-tip.muted {
  color: var(--app-text-muted);
}

/* ===== 历史记录抽屉 ===== */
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