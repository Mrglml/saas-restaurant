import { get, post, put } from './request'
import type {
  ActivityConfirmReq,
  ActivityCreateResultVO,
  ActivityDraftVO,
  AgentRunHistoryVO,
  AgentRunVO,
  AiChatTurn,
  InsightActionExecuteReq,
  InsightAgentRunVO,
  InsightExecutionVO,
  InsightPatrolConfigVO,
  InsightPatrolUpdateReq,
  InsightReviewVO,
  InsightRunHistoryVO,
  OrderAgentHistoryVO,
  OrderAgentVO,
  OrderAssistantVO,
  PageResult
} from '@/types'

/** AI 智能客服 · 推荐点餐（按门店在售菜单） */
export function askOrderAssistant(data: { storeId: number; message: string; history?: AiChatTurn[] }) {
  return post<OrderAssistantVO>('/product/ai/order-assistant', data)
}

/** 营销活动智能助手：自然语言/语音文本 → 活动草案（不落库） */
export function draftAiActivity(text: string) {
  return post<ActivityDraftVO>('/marketing/ai/activity/draft', { text })
}

/** 营销活动智能助手：确认创建（enable=true 时创建后立即启用） */
export function confirmAiActivity(data: ActivityConfirmReq) {
  return post<ActivityCreateResultVO>('/marketing/ai/activity/create', data)
}

/** 营销 Agent：一句话目标 → 多步工具调用/规则规划执行，返回执行轨迹与结果 */
export function runMarketingAgent(goal: string) {
  // 真实大模型多步执行（建券/发券/启用）可能超过默认 15s，单独放宽到 120s
  return post<AgentRunVO>('/marketing/ai/agent/run', { goal }, { timeout: 120000 })
}

/** AI 智能客服 Agent：只读工具多步调用（搭配推荐/价格试算/会员/券/订单查询），返回执行轨迹 */
export function runOrderAgent(data: { storeId: number; message: string; memberId?: number; history?: AiChatTurn[] }) {
  return post<OrderAgentVO>('/product/ai/order-agent', data)
}

/** 客服 Agent 执行记录（落库 ai_agent_run，分页） */
export function listOrderAgentRuns(params: { pageNum?: number; pageSize?: number } = {}) {
  return get<PageResult<OrderAgentHistoryVO>>('/product/ai/order-agent/runs', params)
}

/** 客服 Agent 执行记录详情（含完整轨迹） */
export function getOrderAgentRunDetail(id: number) {
  return get<OrderAgentHistoryVO>(`/product/ai/order-agent/runs/${id}`)
}

/** 营销 Agent 执行记录（落库 ai_agent_run，分页） */
export function listAgentRuns(params: { pageNum?: number; pageSize?: number } = {}) {
  return get<PageResult<AgentRunHistoryVO>>('/marketing/ai/agent/runs', params)
}

/** 营销 Agent 执行记录详情（含完整轨迹） */
export function getAgentRunDetail(id: number) {
  return get<AgentRunHistoryVO>(`/marketing/ai/agent/runs/${id}`)
}

// ===== 经营参谋（门店经营分析 Agent） =====
export interface InsightRunReq {
  goal: string
  period?: string
  idempotencyKey?: string
}

/** 经营参谋：一句话经营问题 → 跨服务取数 + 规则诊断 + 解读 → 报告与行动建议 */
export function runInsightAgent(data: InsightRunReq) {
  return post<InsightAgentRunVO>('/insight/ai/agent/run', data, { timeout: 120000 })
}

/** 经营参谋执行历史（分页） */
export function listInsightRuns(params: { pageNum?: number; pageSize?: number } = {}) {
  return get<PageResult<InsightRunHistoryVO>>('/insight/ai/agent/runs', params)
}

/** 经营参谋执行历史详情（含完整报告与轨迹） */
export function getInsightRunDetail(id: number) {
  return get<InsightRunHistoryVO>(`/insight/ai/agent/runs/${id}`)
}

/** 确认后一键转交营销 Agent 执行某条可执行建议（同 run + 建议幂等） */
export function executeInsightAction(data: InsightActionExecuteReq) {
  // 同步等待营销 Agent 多步真实执行（约 5~40s），超时需大于网关路由 120s 之外留足前端余量
  return post<InsightExecutionVO>('/insight/ai/actions/execute', data, { timeout: 130000 })
}

/** 某次分析下的建议执行记录（含复盘状态） */
export function listInsightRunExecutions(runId: number) {
  return get<InsightExecutionVO[]>(`/insight/ai/runs/${runId}/executions`)
}

/** 建议执行记录分页（全局） */
export function listInsightExecutions(params: { pageNum?: number; pageSize?: number } = {}) {
  return get<PageResult<InsightExecutionVO>>('/insight/ai/executions', params)
}

/** 单条执行记录详情 */
export function getInsightExecution(id: number) {
  return get<InsightExecutionVO>(`/insight/ai/executions/${id}`)
}

/** 执行效果复盘（未到复盘日返回 PENDING；到期返回核销率与基线对比及结论） */
export function getInsightReview(executionId: number) {
  return get<InsightReviewVO>(`/insight/ai/executions/${executionId}/review`)
}

/** 当前账号的定时巡检配置与上次巡检结果 */
export function getInsightPatrol() {
  return get<InsightPatrolConfigVO>('/insight/ai/patrol')
}

/** 开启/关闭每日自动巡检并设置巡检统计周期 */
export function updateInsightPatrol(data: InsightPatrolUpdateReq) {
  return put<InsightPatrolConfigVO>('/insight/ai/patrol', data)
}

/** 立即巡检一次（结果落库并刷新巡检状态） */
export function runInsightPatrolNow(periodKey?: string) {
  return post<InsightAgentRunVO>('/insight/ai/patrol/run-now', periodKey ? { periodKey } : {}, { timeout: 120000 })
}
