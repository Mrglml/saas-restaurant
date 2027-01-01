import { compareStores, money, type Snapshot } from './operations.ts'
import type { InsightAgentRunVO } from '@/types'
import { couponCaution } from './investigation.ts'

export type TicketRow = {
  status: string; stage: number; table_no: string; order_no: string; age_seconds: number
}
export type Supply = {
  materials: { id: number; name: string; unit: string; qty: number; minimum: number; avg_cost: number | null }[]
  parts: { product_id: number; material_id: number; usage_qty: number }[]
}

export function patrol(data: Snapshot) {
  // 只对当前仍有权限的门店给出可点击的巡查入口。
  return compareStores(data).filter(s => Object.prototype.hasOwnProperty.call(data.stores, s.id))
    .sort((a,b) => Number(b.risk) - Number(a.risk) ||
      (a.risk ? (b.base-b.sales) - (a.base-a.sales) : b.sales-a.sales))
}

export function kitchen(rows: TicketRow[]) {
  const active = rows.filter(t => t.status === 'PAID')
  const tickets = [...new Map(active.map(t => [t.order_no, t])).values()]
    .sort((a,b) => b.age_seconds-a.age_seconds)
  const late = tickets.filter(t => t.age_seconds >= 900)
  const waiting = tickets.filter(t => t.stage === 0)
  const ordered = [...new Set([...late,...waiting,...tickets])]
  return {
    count: tickets.length, late: late.length, waiting: waiting.length,
    queue: ordered.map(t => t.table_no + ' 桌 · ' + (['待接单','制作中','待送达'][t.stage] || '待核实') +
      ' · 已等 ' + Math.floor(t.age_seconds / 60) + ' 分钟')
  }
}

export function defaultOrders(d: Snapshot) {
  const days = d.trade.daily.length
  return days ? Math.ceil(d.trade.current.orderCount / days) : 0
}

// 按商品历史件单比换算下一天备料。共享原料统一扣一次可用库存、留一份安全库存。
export function prepare(d: Snapshot, supply: Supply | undefined, orders: number) {
  const total = d.trade.current.orderCount
  const usage = new Map<number, number>()
  const parts = supply?.parts || []
  const known = new Set(supply?.materials.map(m => m.id))
  const dishes = (total ? d.trade.topProducts : []).map(p => {
    const portions = Math.ceil(p.qty * orders / total)
    const recipe = parts.filter(r => r.product_id === p.productId)
    const covered = recipe.length > 0 && recipe.every(r => known.has(r.material_id))
    if (covered) {
      for (const r of recipe) {
        usage.set(r.material_id, (usage.get(r.material_id) || 0) + r.usage_qty * portions)
      }
    }
    return { name: p.productName, qty: p.qty, portions, covered }
  }).sort((a,b) => b.portions - a.portions)
  const materials = (supply?.materials || []).map(m => {
    const need = Number((usage.get(m.id) || 0).toFixed(6))
    const gap = Math.max(0, Number((need + Number(m.minimum) - Number(m.qty)).toFixed(6)))
    return { ...m, need, gap, cost: m.avg_cost == null ? null : gap * m.avg_cost }
  }).filter(m => m.need || m.gap).sort((a,b) => Number(b.gap > 0) - Number(a.gap > 0))
  const gaps = materials.filter(m => m.gap > 0)
  const cost = gaps.some(m => m.cost === null) ? null : gaps.reduce((sum,m) => sum + (m.cost || 0), 0)
  const warning = total && total < 20 ? '仅有 '+total+' 单样本，少量大单可能放大估算，请按实际预订复核。' :
    total && orders > 2 * defaultOrders(d) ? '预计单量超过日均两倍，请核实客流和产能。' : ''
  return { dishes, materials, gaps, cost, warning, covered: dishes.filter(p => p.covered).length }
}

export type Task = { title: string; detail: string; action?: 'supply' | 'kitchen' | 'prep'; store?: number; code?: string }

// 只采纳报告里的结构化建议。即使模型在回复中生成指令，也不能触发业务写入。
export function suggestions(run?: InsightAgentRunVO): Task[] {
  if (!run?.success || !run.report) return []
  const { actions, anomalies } = run.report
  const retention = /会员|复购|召回|沉睡|老客|顾客|核销/.test(run.goal)
  const score = (code:string) => {
    const member = /^(CHURN|COUPON|REPEAT)/.test(code)
    const high = anomalies?.some(a => a.code===code && a.level==='HIGH')
    return (retention && member ? 2 : 0) + (high ? 1 : 0)
  }
  const caution = couponCaution(run.report)
  return (actions || []).filter(a=>!caution || (!a.executable && a.code!=='COUPON_LOW'))
    .sort((a,b)=>score(b.code)-score(a.code)).slice(0,3).map(a=>{
    const issue = anomalies?.find(i=>i.code===a.code)
    return {
      code: a.code,
      title: (a.executable ? '待审批 · ' : '待评估 · ') + a.title,
      detail: [issue?.evidence || a.detail, run.runId ? '经营参谋 #'+run.runId : '', a.executable ? '尚未执行，需人工确认' : ''].filter(Boolean).join(' · ')
    }
  })
}
export function priorities(d: Snapshot, store: number, line?: ReturnType<typeof kitchen>, plan?: ReturnType<typeof prepare>) {
  const tasks: Task[] = []
  if (line?.count) tasks.push({
    title: line.late ? '催办 ' + line.late + ' 笔等待至少 15 分钟的堂食单' :
      line.waiting ? '核对 ' + line.waiting + ' 笔待接单' : '跟进 ' + line.count + ' 笔堂食单',
    detail: line.queue.slice(0,3).join('；'), action: 'kitchen'
  })
  if (plan?.gaps.length) tasks.push({
    title: '盘点 ' + plan.gaps.length + ' 种原料缺口',
    detail: plan.gaps.slice(0,3).map(m => m.name + ' 缺 ' + m.gap + m.unit).join('、'),
    action: 'supply'
  })
  if (!store) {
    for (const s of patrol(d).filter(s => s.risk).slice(0,3)) tasks.push({
      title: '巡查' + s.name, detail: '净营收较上期少 ' + money(s.base - s.sales) + '，' + s.action, store: s.id
    })
  }
  for (const a of d.diagnosis.anomalies.filter(a => a.level !== 'INFO').slice(0,3)) {
    tasks.push({ title: a.title, detail: a.advice || a.evidence })
  }
  if (plan?.dishes.length) tasks.push({
    title: '确认下一天的备餐量',
    detail: plan.dishes.slice(0,3).map(p => p.name + ' ' + p.portions + ' 份').join('、'),
    action: 'prep'
  })
  if (!tasks.length) {
    const c = d.trade.current
    const first = !store && patrol(d)[0]
    tasks.push(first ? {
      title: '核对' + first.name + '的接单与备料', detail: '本期 ' + first.qty + ' 单，先从营收排名第一的门店开始。', store: first.id
    } : {
      title: c.orderCount ? '复核本期订单与退款' : '核对营业时间和接单状态',
      detail: c.orderCount ? '有效订单 ' + c.orderCount + ' 笔，退款 ' + money(c.refundAmount) : '无有效订单，先确认统计周期和营业状态。'
    })
  }
  return tasks
}

export function prepTarget(text: string) {
  const match = text.trim().match(/^(?:明天|明日|下一天)?\s*(?:按|预计|备餐|备料|准备)?\s*([1-9]\d{0,4})\s*单(?:来|的)?\s*(?:备料|备餐|备货|怎么备料|要备多少)?[？?。]?$/)
  return match ? Number(match[1]) : undefined
}
