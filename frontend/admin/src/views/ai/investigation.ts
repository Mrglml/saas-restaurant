import type { CouponInstanceVO, InsightAgentRunVO, InsightReportVO, PageResult } from '@/types'
import { compareStores, money, type Snapshot } from './operations.ts'
import type { Task } from './shift.ts'

/** 报告按发放时间、核销时间分别计数。不能把二者直接解释成同批转化率。 */
export function couponCaution(report?: InsightReportVO) {
  const c = report?.couponEffect
  if (!c) return '缺少券效果数据，先核实近期发放与使用情况。'
  if (c.granted > 0 && c.granted < 5 && c.used===0) return '仅发出 '+c.granted+' 张券，期间未核销，样本不足以判断效果。加发前请核对现有券。'
  if (c.granted > 0 && c.used === 0) return '本期发出 '+c.granted+' 张券，期间核销为零。先核查有效期、适用门店和结账抵扣，暂缓加发。'
  if (report?.anomalies?.some(a=>a.code==='COUPON_LOW')) return '报告提示券核销偏低，先检查现有券的使用障碍，再评估是否加发。'
  return ''
}

type Sample = Pick<CouponInstanceVO,'id'|'createdAt'|'validFrom'|'validTo'|'thresholdAmount'|'status'>
type CouponPage = (page:number) => Promise<PageResult<Sample>>

// 时间与服务端 LocalDateTime 保持一致。浏览器在其他时区也按上海时间核对。
export function shanghaiNow() {
  return new Intl.DateTimeFormat('sv-SE', {
    timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit',
    hour:'2-digit',minute:'2-digit',second:'2-digit',hourCycle:'h23'
  }).format(new Date())
}

function localTime(value?:string) {
  if (!value || !/^\d{4}-\d\d-\d\d[T ]\d\d:\d\d:\d\d(?:\.\d+)?$/.test(value)) return ''
  return value.slice(0,19).replace('T',' ')
}

export async function inspectCoupons(read:CouponPage, report:InsightReportVO, now=shanghaiNow()) {
  const expected = report.couponEffect?.granted
  if (!expected || !report.from || !report.to) return
  const counts = {sample:0, used:0, locked:0, ended:0, upcoming:0, valid:0, unknown:0, highThreshold:0}
  const seen = new Set<number>()
  const ticket = Number(report.overview?.avgTicket)
  // 最多核对最近 300 张。只返回数量，不保存券码、会员标识或订单号。
  for (let page=1;page<=3;page++) {
    const {list,total} = await read(page)
    for (const row of list) {
      if (seen.has(row.id)) continue
      seen.add(row.id)
      const date = localTime(row.createdAt).slice(0,10)
      if (!date || date < report.from || date > report.to) continue
      counts.sample++
      const start = localTime(row.validFrom), end = localTime(row.validTo)
      if (row.status==='USED') counts.used++
      else if (row.status==='LOCKED') counts.locked++
      else if (row.status==='EXPIRED' || (row.status==='UNUSED' && end && end<now)) counts.ended++
      else if (row.status!=='UNUSED' || !start || !end || start>end) counts.unknown++
      else if (start>now) counts.upcoming++
      else {
        counts.valid++
        if (ticket>0 && Number(row.thresholdAmount)>ticket) counts.highThreshold++
      }
    }
    if (counts.sample>=expected || seen.size>=total || !list.length) break
  }
  return {...counts,expected,now}
}

export function revenueBridge(d:Snapshot) {
  const {current:a,previous:b} = d.trade
  const before = Math.round(Number(b.paidAmount)*100)
  const after = Math.round(Number(a.paidAmount)*100)
  const delta = after-before
  if (!Number.isSafeInteger(delta) || !b.orderCount) return
  // 固定上期客单价，按分计算，剩余金额即客单价变化贡献。
  const volume = Math.round((a.orderCount-b.orderCount)*before/b.orderCount)
  return {delta:delta/100,volume:volume/100,ticket:(delta-volume)/100,orders:a.orderCount-b.orderCount}
}

export function recovery(gap:number,ticket:number,percent:number) {
  if (!(gap>0 && ticket>0 && percent>0 && percent<=100) || !Number.isFinite(gap+ticket)) return
  const cents = Math.round(gap*100*percent/100)
  const price = Math.round(ticket*100)
  if (!price || !cents) return
  return { amount:cents/100, orders:Math.ceil(cents/price) }
}

export function matches(run:InsightAgentRunVO, data:Snapshot, period:string) {
  const r = run.report, o = r?.overview, a = data.trade.current
  return !!(run.success && r && o && r.periodKey===period && r.from===a.from && r.to===a.to &&
    r.previousFrom===data.trade.previous.from && r.previousTo===data.trade.previous.to &&
    o.orderCount===a.orderCount && Number(o.paidAmount)===Number(a.paidAmount))
}

type Inspect = {
  coupons?: CouponPage
  store: (id:number)=>Promise<Snapshot>
  progress: (text:string)=>void
}
export type Investigation = {
  bridge?: ReturnType<typeof revenueBridge>
  focus?: {id:number;name:string;loss:number;ordersLost:number;dish?:string}
  batch?: Awaited<ReturnType<typeof inspectCoupons>>
  warnings:string[]
  steps:string[]
  tasks:Task[]
}

export async function investigate(run:InsightAgentRunVO,data:Snapshot,period:string,tools:Inspect):Promise<Investigation> {
  const audit:Investigation = {warnings:[],steps:[],tasks:[]}
  if (!matches(run,data,period) || !run.report) {
    audit.warnings.push('报告未完成或与看板周期、金额、单量不一致。已暂停合并建议，请刷新后重试。')
    return audit
  }
  audit.steps.push('交易对账')
  audit.bridge = revenueBridge(data)
  const report = run.report, c = report.couponEffect, risk = couponCaution(report)
  const ref = run.runId ? ' · 报告 #'+run.runId : ''
  if (c?.granted && (risk || /核销|优惠券|召回|发券/.test(run.goal))) {
    if (!tools.coupons) audit.warnings.push('没有券明细权限，未检查同批券。')
    else {
      tools.progress('按发放日期核对券状态与使用门槛')
      try {
        audit.batch = await inspectCoupons(tools.coupons,report)
        if (audit.batch) {
          audit.steps.push('同批券核对')
          if (audit.batch.sample!==c.granted) audit.warnings.push('明细数量与报告不一致，仅展示抽查结果，不外推全量。')
        }
      } catch { audit.warnings.push('券明细暂不可用，未对券状态作推断。') }
    }
  }
  if (risk && ((c && c.granted>=5) || report.actions?.some(a=>a.executable) || /券|召回/.test(run.goal))) {
    const b = audit.batch
    const check = b?.upcoming ? b.upcoming+' 张尚未生效，生效后再检查核销。' :
      b?.valid ? '抽查中有 '+b.valid+' 张未用且在有效期，核对适用门店和结账页抵扣提示。' :
      b?.ended ? b.ended+' 张已过期，核对发放至到期的可用时间。' : '先核对券状态、适用门店与结账提示。'
    audit.tasks.push({code:'CHECK_COUPON',title:'运营 · 加发前核对优惠券',detail:check+'下次复查同批已用张数。'+ref})
  }

  if (!data.priorStores) audit.warnings.push('上期门店明细不可用，跳过单店归因。')
  const focus = data.priorStores && compareStores(data).filter(s=>s.base>s.sales && Object.prototype.hasOwnProperty.call(data.stores,s.id))
    .sort((a,b)=>(b.base-b.sales)-(a.base-a.sales))[0]
  if (focus) {
    tools.progress('复核净营收减少最多的门店与商品明细')
    try {
      const single = await tools.store(focus.id)
      const {current:a,previous:b} = single.trade
      const prev = data.priorStores?.find(s=>s.storeId===focus.id)
      if (!single.stores[focus.id] || a.from!==report.from || a.to!==report.to || b.from!==report.previousFrom ||
        b.to!==report.previousTo || Number(a.paidAmount)!==focus.sales || Number(b.paidAmount)!==focus.base ||
        a.orderCount!==focus.qty || b.orderCount!==prev?.orderCount ||
        single.trade.storeRanking.some(s=>s.storeId!==focus.id)) throw Error('scope changed')
      // 只比较两期都进入前十的商品，榜单缺席不作零销量处理。
      const base = new Map(single.priorProducts?.map(p=>[p.productId,p.qty]))
      const drop = single.trade.topProducts.map(p=>({name:p.productName,lost:(base.get(p.productId) ?? p.qty)-p.qty}))
        .filter(p=>p.lost>0).sort((a,b)=>b.lost-a.lost)[0]
      const loss = Math.round((focus.base-focus.sales)*100)/100
      const ordersLost = b.orderCount-a.orderCount
      audit.focus = {id:focus.id,name:focus.name,loss,ordersLost,dish:drop && drop.name+' 少售 '+drop.lost+' 份'}
      audit.steps.push('单店复核')
      audit.tasks.push({code:'CHECK_STORE',title:'店长 · 核对'+focus.name,store:focus.id,
        detail:'净营收减少 '+money(loss)+'。'+(ordersLost>0?'先查接单时段、停卖和退款记录。':'先查套餐结构、折扣和退款。')+
          (drop?'复核'+drop.name+'的供应。':'')+'下次对比有效订单与净营收。'+ref})
    } catch { audit.warnings.push('重点店取数失败或两次快照不一致，未采用单店结论。') }
  }
  return audit
}

export function followUp(question:string,previous:{question:string;run:InsightAgentRunVO;audit?:Investigation}) {
  const r = previous.run.report
  if (!r || !previous.run.success) return question
  const c = r.couponEffect, o = r.overview
  // 追问只传前一轮问题和结构化数字，不拼接模型回复、工具原文或会员明细。
  const {focus,batch} = previous.audit || {}
  const facts = [o && '订单'+o.orderCount+'笔，净营收'+o.paidAmount,c && '发券'+c.granted+'张，期间核销'+c.used+'张',
    focus && '门店#'+focus.id+'净营收减少'+focus.loss,
    batch && '同批抽查'+batch.sample+'张，已用'+batch.used+'张，未生效'+batch.upcoming+'张'].filter(Boolean)
  const start = '追问：'+question+'。上一问：'
  const end = '。上次记录'+(previous.run.runId?'#'+previous.run.runId:'')+'：'+facts.join('；')+'。请重新查数核对，区分事实与推测，零核销先说明风险。'
  let context = Array.from(previous.question).slice(0,40)
  while (context.length && start.length+context.join('').length+end.length>300) context.pop()
  return start+context.join('')+end
}
