<template>
  <div class="page">
    <div class="page-card ai-shell">
      <div class="ai-head">
        <div>
          <h3 class="ai-title">AI 智能客服 · 推荐点餐</h3>
          <div class="muted ai-sub">
            基于门店在售菜单（生效价 / 库存 / 会员折扣）回答门店咨询，并按人数、预算、口味（辣 / 不辣）、品类推荐搭配；
            未配置大模型时自动使用内置规则引擎演示。
          </div>
        </div>
        <div class="ai-head-right">
          <el-select v-model="storeId" placeholder="选择门店" style="width: 230px" @change="onStoreChange">
            <el-option v-for="s in stores" :key="s.id" :label="`${s.name}（#${s.id}）`" :value="s.id" />
          </el-select>
          <el-button @click="resetChat">清空对话</el-button>
        </div>
      </div>

      <div class="chat-box">
        <div ref="listRef" class="chat-list">
          <div v-for="(m, i) in messages" :key="i" class="msg-row" :class="m.role">
            <div class="avatar" :class="m.role">{{ m.role === 'user' ? '我' : 'AI' }}</div>
            <div class="bubble" :class="m.role">
              <div class="msg-text">{{ m.content }}</div>
              <template v-if="m.data">
                <div v-if="m.data.recommendations && m.data.recommendations.length" class="rec-list">
                  <div v-for="r in m.data.recommendations" :key="r.productId" class="rec-item">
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
                    <span class="muted">合计（{{ m.data.recommendations.length }} 项）</span>
                    <span class="total-amount">¥{{ money(m.data.totalAmount) }}</span>
                  </div>
                </div>
                <div v-if="m.data.sourceLabel" class="msg-meta">
                  <el-tag size="small" :type="m.data.source === 'LLM' ? 'success' : 'info'" effect="plain">
                    {{ m.data.sourceLabel }}
                  </el-tag>
                  <span v-if="m.data.storeName" class="muted">· {{ m.data.storeName }}</span>
                </div>
              </template>
            </div>
          </div>
          <div v-if="sending" class="msg-row assistant">
            <div class="avatar assistant">AI</div>
            <div class="bubble assistant thinking">正在思考推荐…</div>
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
            placeholder="例如：两个人吃，预算100以内推荐一下（Enter 发送，Shift+Enter 换行）"
            @keydown.enter.exact.prevent="send"
          />
          <el-button type="primary" size="large" :loading="sending" :disabled="!input.trim() || !storeId" @click="send">
            发送
          </el-button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { nextTick, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { listStores } from '@/api/org'
import { askOrderAssistant } from '@/api/ai'
import { errMsg } from '@/api/request'
import type { OrderAssistantVO, StoreVO } from '@/types'

interface ChatMsg {
  role: 'user' | 'assistant'
  content: string
  data?: OrderAssistantVO
}

const stores = ref<StoreVO[]>([])
const storeId = ref<number | undefined>(undefined)
const input = ref('')
const sending = ref(false)
const messages = ref<ChatMsg[]>([])
const listRef = ref<HTMLElement>()

const quickQuestions = [
  '两个人吃，预算100以内有什么推荐？',
  '有哪些不辣的菜？',
  '来点喝的',
  '门店地址在哪里？'
]

function money(v: string | number | undefined) {
  const n = Number(v ?? 0)
  return Number.isFinite(n) ? n.toFixed(2) : '0.00'
}

function scrollBottom() {
  nextTick(() => {
    if (listRef.value) listRef.value.scrollTop = listRef.value.scrollHeight
  })
}

function resetChat() {
  const s = stores.value.find((x) => x.id === storeId.value)
  messages.value = [
    {
      role: 'assistant',
      content: s
        ? `您好！我是「${s.name}」的 AI 点餐助手。告诉我人数、预算或口味偏好，我可以帮您搭配推荐；也可以问我门店地址、电话等信息。`
        : '您好！我是 AI 点餐助手，请先选择要咨询的门店。'
    }
  ]
  input.value = ''
}

function onStoreChange() {
  resetChat()
}

async function ask(text: string) {
  const q = (text || '').trim()
  if (!q || sending.value || !storeId.value) return
  const history = messages.value
    .filter((m) => m.content)
    .slice(-6)
    .map((m) => ({ role: m.role as 'user' | 'assistant', content: m.content }))
  messages.value.push({ role: 'user', content: q })
  input.value = ''
  sending.value = true
  scrollBottom()
  try {
    const data = await askOrderAssistant({ storeId: storeId.value, message: q, history })
    messages.value.push({ role: 'assistant', content: data.reply, data })
  } catch (e) {
    messages.value.push({ role: 'assistant', content: '抱歉，咨询失败：' + errMsg(e) })
  } finally {
    sending.value = false
    scrollBottom()
  }
}

function send() {
  if (!input.value.trim()) return
  ask(input.value)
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
  max-width: 720px;
  line-height: 1.6;
}
.ai-head-right {
  display: flex;
  gap: 8px;
  align-items: center;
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
</style>
