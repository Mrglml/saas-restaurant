<template>
  <div class="page">
    <div class="page-card ai-shell">
      <div class="ai-head">
        <div>
          <h3 class="ai-title">AI 营销助手 · 一句话创建活动</h3>
          <div class="muted ai-sub">
            手动输入或语音说出活动想法（如“满100减20，明天开始，持续7天”），AI 解析为活动类型、规则与时间窗并自动校验；
            支持手动调整后一键创建为草稿或创建并启用。未配置大模型时自动使用内置规则解析。
          </div>
        </div>
        <div class="ai-head-right">
          <el-button @click="resetChat">清空对话</el-button>
        </div>
      </div>

      <div class="chat-box">
        <div ref="listRef" class="chat-list">
          <div v-for="(m, i) in messages" :key="i" class="msg-row" :class="m.role">
            <div class="avatar" :class="m.role">{{ m.role === 'user' ? '我' : 'AI' }}</div>
            <div class="bubble" :class="m.role">
              <div class="msg-text">{{ m.content }}</div>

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
            <div class="bubble assistant thinking">正在解析活动描述…</div>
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
            placeholder="输入活动描述，例如：满100减20，明天开始，持续7天（Enter 发送，Shift+Enter 换行）"
            @keydown.enter.exact.prevent="send"
          />
          <el-button type="primary" size="large" :loading="sending" :disabled="!input.trim()" @click="send">
            发送
          </el-button>
        </div>
        <div v-if="recording" class="recording-tip">
          正在聆听… 请说出活动描述（例如“满100减20，明天开始，持续7天”），识别结果会自动填入上方输入框
        </div>
        <div v-else-if="!voiceSupported" class="recording-tip muted">
          当前浏览器不支持语音识别，请手动输入（推荐使用 Chrome / Edge 并允许麦克风权限）
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { confirmAiActivity, draftAiActivity } from '@/api/ai'
import { errMsg } from '@/api/request'
import type { ActivityCreateResultVO, ActivityDraftVO } from '@/types'

interface ChatMsg {
  role: 'user' | 'assistant'
  content: string
  sourceText?: string
  draft?: ActivityDraftVO
  created?: ActivityCreateResultVO
  busy?: boolean
}

const router = useRouter()
const input = ref('')
const sending = ref(false)
const messages = ref<ChatMsg[]>([])
const listRef = ref<HTMLElement>()
const recording = ref(false)
const voiceSupported = ref(false)
let recognition: any = null

const examples = [
  '满100减20，明天开始，持续7天',
  '满200打8.5折，本周有效',
  '全场9折，长期有效',
  '第二份半价',
  '充值满200送30',
  '下单每消费1元送2积分',
  '满3单送50积分',
  '每天签到送5积分'
]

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

function scopeText(scope?: string) {
  if (scope === 'TENANT') return '全租户（连锁通用）'
  if (scope === 'BRAND') return '品牌范围'
  if (scope === 'STORE') return '指定门店'
  return scope || '全租户（连锁通用）'
}

function resetChat() {
  messages.value = [
    {
      role: 'assistant',
      content:
        '您好！我是营销活动智能助手。直接说出或输入想做活动（满减、打折、第二份半价、充值赠送、签到礼、下单送积分等），' +
        '我会解析活动类型、规则参数和生效时间，确认后一键创建。'
    }
  ]
  input.value = ''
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
    const draft = await draftAiActivity(text)
    messages.value.push({ role: 'assistant', content: draft.reply || '', sourceText: text, draft })
  } catch (e) {
    messages.value.push({ role: 'assistant', content: '解析失败：' + errMsg(e) })
  } finally {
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
  max-width: 760px;
  line-height: 1.6;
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
  font-size: 12px;
  font-weight: 700;
  color: #fff;
  background: var(--app-primary, #e8552d);
}
.avatar.assistant {
  background: #2b313c;
}
.bubble {
  max-width: 78%;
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
  background: var(--app-primary, #e8552d);
  border-color: transparent;
  color: #fff;
}
.bubble.thinking {
  color: var(--app-text-secondary);
  font-style: italic;
}
.msg-text {
  white-space: pre-wrap;
}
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
  background: #fff;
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
</style>
