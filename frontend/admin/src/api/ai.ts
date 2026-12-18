import { get, post } from './request'
import type {
  ActivityConfirmReq,
  ActivityCreateResultVO,
  ActivityDraftVO,
  AgentRunHistoryVO,
  AgentRunVO,
  AiChatTurn,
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
  return post<AgentRunVO>('/marketing/ai/agent/run', { goal })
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
