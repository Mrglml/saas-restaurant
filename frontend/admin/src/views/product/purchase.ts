export interface Supplier { id:number; name:string; contact:string; enabled:number }
export interface Quote { supplier:number; name:string; price:number; date:string }
export interface Plan {
  id:number; name:string; unit:string; qty:number; minimum:number; used:number; demand:number
  waste:number; wasteCost:number; incoming:number; pending:number; overdue:number; later:number
  gap:number; avgCost:number|null; quotes:Quote[]
}
export const states = {
  PENDING:'待审批', ORDERED:'待收货', PARTIAL:'部分到货', RECEIVED:'已收齐', REJECTED:'已驳回', CLOSED:'已关闭'
}
export type Status = keyof typeof states
export interface OrderItem {
  material_id:number; material_name:string; unit:string; qty:number; price:number; received:number
}
export interface Purchase {
  id:number; order_no:string; supplier_name:string; due:string; created:string; actor:number
  state:Status; version:number; note:string; reason:string; items:OrderItem[]
  reviewer?:number; reviewed?:string; closed_by?:number; closed?:string
}
export interface Receipt {
  receipt_no:string; created:string; actor:number; material_name:string; unit:string
  delta:number; unit_cost:number; note:string
}
export interface DraftLine { material?:number; qty?:number; price?:number }

export function dueDate(days:number, now=Date.now()) {
  return new Date(now+8*3600000+days*86400000).toISOString().slice(0,10)
}

export function totals(rows:Plan[]) {
  const gaps=rows.filter(r=>r.gap>0)
  let estimate=0, unpriced=0
  for(const row of gaps){
    const price=row.quotes[0]?.price ?? row.avgCost
    if(price==null) unpriced++
    else estimate+=price*row.gap
  }
  return { gaps, estimate, unpriced, waste:rows.reduce((n,r)=>n+Number(r.wasteCost),0),
    attention:rows.filter(r=>r.pending>0 || r.overdue>0 || r.later>0) }
}

export function outstanding(row:OrderItem) {
  return Math.max(0,Number((row.qty-row.received).toFixed(3)))
}

export function priceFor(row:Plan|undefined,supplier?:number) {
  return row?.quotes.find(q=>q.supplier===supplier)?.price
}

export function draftFor(rows:Plan[],supplier?:number):DraftLine[] {
  return rows.filter(r=>r.gap>0).map(r=>({material:r.id,qty:r.gap,price:priceFor(r,supplier)}))
}

export function refNo() {
  return Array.from(crypto.getRandomValues(new Uint32Array(4)),v=>v.toString(16).padStart(8,'0')).join('')
}
