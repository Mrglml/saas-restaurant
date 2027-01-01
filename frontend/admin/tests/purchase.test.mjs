import test from 'node:test'
import assert from 'node:assert/strict'
import { draftFor, dueDate, totals, outstanding } from '../src/views/product/purchase.ts'

const beef = { id:1, gap:3, quotes:[{ supplier:8, price:40 },{ supplier:9, price:50 }], avgCost:42, wasteCost:8 }
const vegetable = { id:2, gap:2, quotes:[], avgCost:null, wasteCost:2, pending:3 }

test('补货估算单列缺价和待审批，排除没有缺口的原料',()=>{
  const s=totals([beef,vegetable,{...beef,gap:0}])
  assert.equal(s.estimate,120)
  assert.equal(s.unpriced,1)
  assert.equal(s.gaps.length,2)
  assert.equal(s.waste,18)
  assert.deepEqual(s.attention,[vegetable])
})
test('只带出所选供应商的历史单价，无记录不编价',()=>{
  assert.deepEqual(draftFor([beef,vegetable],9),[{material:1,qty:3,price:50},{material:2,qty:2,price:undefined}])
  assert.equal(draftFor([beef],7)[0].price,undefined)
})
test('实收余量保留三位小数，预计到货日期按北京时间跨年',()=>{
  assert.equal(outstanding({qty:0.3,received:0.2}),0.1)
  assert.equal(dueDate(1,Date.parse('2026-12-30T17:00:00Z')),'2027-01-01')
})
