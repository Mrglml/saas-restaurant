export type OwnerAdvice = {
  source: 'LOCAL' | 'INSIGHT_LLM' | 'CHAT'
  model?: string
  answer: string
  steps: string[]
  script: string
  cost: string
  review: string
  evidence: string[]
  followups: string[]
}

export type OwnerTurn = { question: string; reply: OwnerAdvice }

export function handoverText(a: OwnerAdvice) {
  return [a.answer, ...a.steps, a.script && '话术「'+a.script+'」', a.cost, a.review].filter(Boolean).join('\n')
}

// 保留最初的问题和最新条件，避免把大段历史或旧的统计传给模型。
export function contextFor(turns: OwnerTurn[]) {
  const online = turns.filter(t => t.reply.source === 'INSIGHT_LLM')
  const selected = online.length <= 4 ? online : [online[0], ...online.slice(-3)]
  return selected.map(({ question, reply }) => ({
    question, answer: handoverText(reply).slice(0, 1000)
  }))
}

function fen(value: string) {
  if (!/^\d{1,7}(\.\d{1,2})?$/.test(value.trim())) return undefined
  return Math.round(Number(value) * 100)
}

// 按分计算，保证向下取整后不突破预算。
export function giftPlan(budget: string, cost: string) {
  const total = fen(budget), unit = fen(cost)
  if (total == null || !unit) return undefined
  const limit = Math.floor(total / unit)
  return { limit, spend: (limit * unit / 100).toFixed(2), remaining: ((total % unit) / 100).toFixed(2) }
}
