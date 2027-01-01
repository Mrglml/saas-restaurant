export type Overview={from:string;to:string;orderCount:number;paidAmount:number;avgTicket:number;refundAmount:number;payingMembers:number;repeatRate:number}
type Store={storeId:number;paidAmount:number;orderCount:number}
type Product={productId:number;productName:string;qty:number;amount:number}
type Alert={code:string;level:string;title:string;evidence:string;advice:string}
export type Snapshot={
  stores:Record<string,string>
  trade:{current:Overview;previous:Overview;daily:{date:string;paidAmount:number;orderCount:number}[];storeRanking:Store[];topProducts:Product[]}
  priorStores?:Store[];priorProducts?:Product[]
  diagnosis:{anomalies:Alert[];highlights:string[]}
  warning?:string
}
export const money=(v:number)=>'¥'+Number(v).toFixed(2)
export function change(current:number|string,previous:number|string){
  // 接口里的 BigDecimal 会序列化成 "0.00" 等十进制字符串。
  const now=Number(current),before=Number(previous)
  if(!Number.isFinite(now)||!Number.isFinite(before))return '暂无数据'
  if(!before)return now?'上期为零':'两期均为零'
  const delta=(now-before)*100/before
  return Math.abs(delta)<0.05?'持平':(delta>0?'+':'')+delta.toFixed(1)+'%'
}
export function compareStores(d:Snapshot){
  const prev=new Map(d.priorStores?.map(s=>[s.storeId,s]))
  const cur=new Map(d.trade.storeRanking.map(s=>[s.storeId,s]))
  const ids=new Set([...Object.keys(d.stores).map(Number),...prev.keys(),...cur.keys()])
  return [...ids].map(id=>{
    const now=cur.get(id),before=prev.get(id)
    const sales=Number(now?.paidAmount||0),base=Number(before?.paidAmount||0)
    const risk=Boolean(before && before.orderCount>=5 && base>0 && sales<=base*0.8)
    return {id,name:d.stores[id]||'门店 #'+id,sales,base,qty:now?.orderCount||0,risk,
      delta:d.priorStores?change(sales,base):'缺上期数据',
      action:risk?(now?'核对订单量与客单价':'检查营业和接单状态'):!now?'暂无有效订单':!before?'关注后续成交':'持续观察'}
  }).sort((a,b)=>b.sales-a.sales)
}
export function compareProducts(d:Snapshot){
  const prior=new Map(d.priorProducts?.map(p=>[p.productId,p]))
  return d.trade.topProducts.map(p=>{
    const before=prior.get(p.productId)
    const decline=before && before.qty>=5 && p.qty<=before.qty*0.8
    const growth=before && before.qty>=5 && p.qty>=before.qty*1.2
    return {...p,delta:before?change(p.qty,before.qty):'无可比记录',
      action:decline?'核查缺货、售价和菜单位置，再决定是否促销':growth?'核对高峰备料与库存，避免售罄':
        !before?'先记录连续销量，暂不据此增减备货':'对比套餐搭配率，小范围测试推荐位'}
  })
}
export function headline(d:Snapshot){
  const a=d.trade.current,b=d.trade.previous
  if(!a.orderCount)return '本期暂无有效订单，请核对营业状态与统计范围。'
  if(!b.orderCount)return '本期成交 '+a.orderCount+' 单，上期没有有效订单，暂不判断增长趋势。'
  const volume=(a.orderCount-b.orderCount)*b.avgTicket
  const ticket=a.paidAmount-b.paidAmount-volume
  if(Math.abs(a.paidAmount-b.paidAmount)<0.005)return '两期净营收持平，本期成交 '+a.orderCount+' 单，客单价 '+money(a.avgTicket)+'。'
  const impact=(v:number)=>(v>=0?'增加':'减少')+money(Math.abs(v))
  if(!volume || Math.abs(ticket)<0.01)return '本期净营收'+impact(a.paidAmount-b.paidAmount)+'，主要来自'+(!volume?'客单价':'单量')+'变化。'
  return '本期净营收'+impact(a.paidAmount-b.paidAmount)+'。按上期客单价估算，单量变化使营收'+impact(volume)+'，客单价变化使营收'+impact(ticket)+'。'
}
export function quickAnswer(q:string,d:Snapshot){
  const a=d.trade.current,b=d.trade.previous
  if(/退款|退单/.test(q))return '本期订单累计退款 '+money(a.refundAmount)+'，上期 '+money(b.refundAmount)+'。按付款日归属。'
  if(/客单价/.test(q))return '本期客单价 '+money(a.avgTicket)+'，上期 '+money(b.avgTicket)+'，环比 '+change(a.avgTicket,b.avgTicket)+'。'
  if(/复购/.test(q))return a.payingMembers?'本期 '+a.payingMembers+' 位消费会员，复购率 '+(a.repeatRate*100).toFixed(1)+'%。':'暂无消费会员，无法计算复购率。'
  if(/商品|菜品|热销|备货/.test(q)){
    const list=compareProducts(d).slice(0,3)
    return list.length?list.map(p=>p.productName+' · '+p.qty+' 份，'+p.action).join('\n'):'没有可分析的热销商品。'
  }
  if(/异常|预警/.test(q))return d.diagnosis.anomalies.map(a=>a.title+'。'+a.advice).join('\n')||'未触发本期交易预警。'
  if(/订单量|单量|多少单/.test(q))return '本期 '+a.orderCount+' 笔有效订单，上期 '+b.orderCount+' 笔。'
  if(/营收|营业额|收入/.test(q))return '本期净营收 '+money(a.paidAmount)+'，上期 '+money(b.paidAmount)+'。'+headline(d)
  return ''
}
