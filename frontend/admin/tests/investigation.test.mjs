import test from 'node:test'
import assert from 'node:assert/strict'
import { couponCaution, followUp, inspectCoupons, investigate, recovery, revenueBridge } from '../src/views/ai/investigation.ts'
import { suggestions } from '../src/views/ai/shift.ts'

const period='last_7_days'
const overview={orderCount:6,paidAmount:'363.80',avgTicket:'60.63'}
const report={periodKey:period,from:'2026-12-26',to:'2027-01-01',previousFrom:'2026-12-19',previousTo:'2026-12-25',
  overview,couponEffect:{granted:153,used:0},actions:[{code:'CHURN_HIGH',executable:true,title:'发券'},{code:'COUPON_LOW'},{code:'OTHER'}]}
const run={success:true,report,runId:42,goal:'会员召回',reply:'不应拼接模型文本'}
const data={stores:{101:'西湖',102:'滨江'},trade:{
  current:{...overview,from:report.from,to:report.to},
  previous:{orderCount:85,paidAmount:'3055.40',from:report.previousFrom,to:report.previousTo},
  storeRanking:[{storeId:101,orderCount:5,paidAmount:256.8},{storeId:102,orderCount:1,paidAmount:107}]
},priorStores:[{storeId:999,orderCount:999,paidAmount:99999},{storeId:101,orderCount:55,paidAmount:2055.4},{storeId:102,orderCount:30,paidAmount:1000}]}
const single={stores:data.stores,trade:{current:{...data.trade.current,paidAmount:256.8,orderCount:5},previous:{...data.trade.previous,paidAmount:'2055.40',orderCount:55},
  storeRanking:[data.trade.storeRanking[0]],topProducts:[{productId:2,productName:'面',qty:1},{productId:3,qty:2}]},
  priorProducts:[{productId:1,qty:45},{productId:2,qty:10}]}
const now='2027-01-01 13:00:00'
const coupon={id:1,status:'UNUSED',createdAt:'2026-12-26T00:00:00',thresholdAmount:'65.00',validFrom:'2026-12-28 00:00:00',validTo:'2027-01-03 00:00:00'}
test('营收拆分以分为单位并能对账，半数缺口需要 23 单',()=>{
  const r=revenueBridge(data)
  assert.equal(r.delta,-2691.6)
  assert.equal(Math.round((r.volume+r.ticket)*100),-269160)
  assert.deepEqual(recovery(-r.delta,60.63,50),{amount:1345.8,orders:23})
  assert.equal(recovery(100,0,50),undefined)
  assert.equal(revenueBridge({trade:{current:overview,previous:{orderCount:0,paidAmount:0}}}),undefined)
})
test('零核销、缺券数据时不推荐加发，健康时恢复建议',()=>{
  assert.match(couponCaution(report),/暂缓/)
  assert.match(couponCaution({...report,couponEffect:{granted:1,used:0}}),/样本不足/)
  assert.deepEqual(suggestions(run).map(t=>t.code),['OTHER'])
  assert.equal(suggestions({...run,report:{...report,couponEffect:undefined}}).some(t=>t.code==='CHURN_HIGH'),false)
  assert.equal(couponCaution({...report,couponEffect:{granted:100,used:40}}),'')
})
test('按发放时间切分，跨页去重，区分尚未生效、未用、过期、锁定与已用',async()=>{
  const rows=[coupon,{...coupon,id:2,validFrom:'2027-01-02 00:00:00'},{...coupon,id:3,validTo:'2026-12-31 00:00:00'},
    {...coupon,id:4,status:'LOCKED'},{...coupon,id:5,status:'USED'},{...coupon,id:6,validFrom:null},
    {...coupon,id:7,createdAt:'2026-12-25 23:59:59'}]
  const r=await inspectCoupons(async n=>({total:7,list:n===1?rows.slice(0,4):rows.slice(3)}),report,now)
  assert.deepEqual(r,{now,expected:153,sample:6,valid:1,upcoming:1,ended:1,used:1,locked:1,unknown:1,highThreshold:1})
})
test('抽查有上限，汇总不含券码与会员信息',async()=>{
  let calls=0
  const r=await inspectCoupons(async n=>{calls++;return {total:500,list:[{...coupon,id:n,memberId:123,code:'private'}]}},report,now)
  assert.equal(calls,3)
  assert.equal(r.sample,3)
  assert.doesNotMatch(JSON.stringify(r),/private|memberId/)
})
test('跨期或交易数据变化直接停止，后续工具不被调用',async()=>{
  for(const patch of [{periodKey:'last_30_days'},{overview:{...overview,paidAmount:999}},{from:'2026-12-29'}]){
    let reads=0
    const r=await investigate({...run,report:{...report,...patch}},data,period,{store:()=>reads++,coupons:()=>reads++})
    assert.equal(reads,0)
    assert.equal(r.tasks.length,0)
    assert.equal(r.warnings.length,1)
  }
})
test('选择授权范围内损失最大店，未上榜不能推断为零销量',async()=>{
  const log=[]
  const r=await investigate(run,data,period,{progress:()=>{},store:async id=>{log.push(id);return single}})
  assert.deepEqual(log,[101])
  assert.equal(r.focus.loss,1798.6)
  assert.equal(r.focus.ordersLost,50)
  assert.equal(r.focus.dish,'面 少售 9 份')
  assert.match(r.warnings.join(),/权限/)
  assert.equal(r.tasks[0].code,'CHECK_COUPON')
})
test('券工具失败与单店混入其他门店时不伪造结论',async()=>{
  const r=await investigate(run,data,period,{progress:()=>{},coupons:async()=>{throw Error()},store:async()=>({...single,trade:{...single.trade,storeRanking:data.trade.storeRanking}})})
  assert.equal(r.focus,undefined)
  assert.equal(r.batch,undefined)
  assert.equal(r.warnings.length,2)
})
test('追问沿用上一问与汇总证据，不转传大模型原文',()=>{
  const audit={focus:{id:101,name:'敏感店名',loss:110},batch:{sample:153,used:0,upcoming:2}}
  const q=followUp('先查什么？',{question:'关注复购',run,audit})
  assert.match(q,/关注复购.*#42.*363.80.*153/)
  assert.match(q,/门店#101.*110.*同批抽查153.*未生效2/)
  assert.doesNotMatch(q,/不应拼接|敏感店名/)
  assert.ok(followUp('问'.repeat(100),{question:'前'.repeat(100),run,audit}).length<=300)
})
