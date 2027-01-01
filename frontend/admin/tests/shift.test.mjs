// Node 22.6+ · node --experimental-strip-types --test tests/shift.test.mjs
import test from 'node:test'
import assert from 'node:assert/strict'
import { change } from '../src/views/ai/operations.ts'
import { patrol, kitchen, prepare, priorities, prepTarget, defaultOrders, suggestions } from '../src/views/ai/shift.ts'

const data = {
  stores: { 101:'湖滨店', 102:'江北店', 103:'新店' },
  trade: {
    current: { orderCount:10 }, daily: Array(7),
    topProducts: [{productId:1,qty:8},{productId:2,qty:3},{productId:3,qty:1}],
    storeRanking: [{storeId:101,paidAmount:'80.00',orderCount:5},{storeId:103,paidAmount:'450.00',orderCount:5}]
  },
  priorStores: [{storeId:101,paidAmount:'100.00',orderCount:5},{storeId:102,paidAmount:250,orderCount:10},
    {storeId:999,paidAmount:500,orderCount:20}],
  diagnosis:{anomalies:[]}
}
const supply = {
  materials: [{id:50,qty:'0.80',minimum:'0.10',avg_cost:'4.00'}, {id:51,qty:0,minimum:1,avg_cost:null}],
  parts: [{product_id:1,material_id:50,usage_qty:'0.1'},{product_id:2,material_id:50,usage_qty:'0.2'}]
}

test('金额零字符串和无效值不会产生无限涨幅', () => {
  assert.equal(change('12.00','0.00'),'上期为零')
  assert.equal(change('0.00','0.00'),'两期均为零')
  assert.equal(change('90.00','100.00'),'-10.0%')
  assert.equal(change('异常',10),'暂无数据')
})
test('优先巡查授权范围内流失金额最大的门店，缺失上期时不推断', () => {
  assert.deepEqual(patrol(data).map(s=>s.id),[102,101,103])
  assert.deepEqual(priorities(data,0).map(t=>t.store),[102,101])
  assert.equal(patrol({...data,priorStores:undefined})[0].id,103)
})
test('同一堂食单多行去重，排除待付款，15 分钟优先', () => {
  const row={status:'PAID',order_no:'A',table_no:'12',stage:1,age_seconds:900}
  const result=kitchen([row,row,{...row,order_no:'B',stage:0,age_seconds:899},{...row,order_no:'C',status:'CREATED'}])
  assert.equal(result.count,2)
  assert.equal(result.late,1)
  assert.equal(result.waiting,1)
  assert.match(result.queue[0],/12 桌 · 制作中 · 已等 15 分钟/)
})
test('共享原料只扣一次库存，缺配方不计算，缺单价不估总价',()=>{
  const result=prepare(data,supply,10)
  assert.equal(result.covered,2)
  assert.equal(result.gaps[0].need,1.4)
  assert.equal(result.gaps[0].gap,0.7)
  assert.equal(result.cost,null)
  assert.match(result.warning,/10 单样本/)
  const priced=prepare(data,{...supply,materials:supply.materials.slice(0,1)},10)
  assert.equal(priced.cost,2.8)
})
test('调整单量后向上取整，库存不可见仍能估份数，无成交不外推',()=>{
  assert.equal(defaultOrders(data),2)
  assert.deepEqual(prepare(data,undefined,3).dishes.map(d=>d.portions),[3,1,1])
  assert.equal(prepare({...data,trade:{...data.trade,current:{orderCount:0}}},undefined,10).dishes.length,0)
})
test('仅完整备料指令可改变目标单量',()=>{
  assert.equal(prepTarget('明天预计 120 单'),120)
  assert.equal(prepTarget('按80单备料'),80)
  for(const t of ['退款20单','明天0单','-35单','100000单','昨天100单吗'])assert.equal(prepTarget(t),undefined)
})
test('只采纳成功报告的建议，召回优先且标明需审批',()=>{
  const run={success:true,goal:'会员召回',runId:7,report:{couponEffect:{granted:12,used:5},actions:[{code:'SLOW_MOVING'},{code:'CHURN_HIGH',title:'召回券',executable:true}]}}
  assert.equal(suggestions(run)[0].title,'待审批 · 召回券')
  assert.match(suggestions(run)[0].detail,/#7.*需人工确认/)
  assert.deepEqual(suggestions({...run,success:false}),[])
  assert.deepEqual(suggestions({success:true,reply:'发券'}),[])
})
