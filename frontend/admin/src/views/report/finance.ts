export type Sale={number:string;store:number;paid:number;returned:number;day:string}
export type Receipt=Sale & {kind:string;channel:string;payment:string}
export type Product={id:number;name:string;net:number;cost?:number|null;qty:number}
export type Shift={id:number;active?:number;opened_at:string;opened_by:number;closed_at:string;closed_by:number;sales:number;topups:number;wallet_net:number;refunds:number;counted:number;note:string}
export const cents=(n:number)=>Math.round(Number(n)*100)
export const money=(n:number)=>(n/100).toFixed(2)
export const net=(o:Sale)=>cents(o.paid)-cents(o.returned)
export const expected=(s:Shift)=>cents(s.sales)+cents(s.topups)-cents(s.refunds)-cents(s.wallet_net)
export function aggregate(rows:Sale[],key:(s:Sale)=>string){
  const groups=new Map<string,{name:string;count:number;paid:number;refund:number;net:number}>()
  for(const o of rows){
    const name=key(o)
    const r=groups.get(name)||{name,count:0,paid:0,refund:0,net:0}
    r.count++
    r.paid+=cents(o.paid)
    r.refund+=cents(o.returned)
    r.net=r.paid-r.refund
    groups.set(name,r)
  }
  return [...groups.values()]
}

export function reconcile(orders:Sale[],payments:Receipt[]){
  const pending=new Map(orders.map(o=>[o.number,o]))
  const lines=payments.filter(p=>p.kind==='ORDER').map(p=>{
    const o=pending.get(p.number)
    pending.delete(p.number)
    const reason=!o?'缺交易单或重复支付':o.store!==p.store?'门店不符':
      cents(o.paid)!==cents(p.paid)?'实付不符':cents(o.returned)!==cents(p.returned)?'退款不符':
      o.day!==p.day?'跨日入账':'一致'
    return {number:p.number,payment:p.payment,store:p.store,channel:p.channel,reason,trade:o?net(o):0,pay:net(p)}
  })
  for(const o of pending.values())lines.push({number:o.number,payment:'',store:o.store,channel:'',reason:'缺成功支付单',trade:net(o),pay:0})
  return lines.sort((a,b)=>Number(a.reason==='一致')-Number(b.reason==='一致'))
}
