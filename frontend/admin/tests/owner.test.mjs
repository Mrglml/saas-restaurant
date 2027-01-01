import test from 'node:test'
import assert from 'node:assert/strict'
import { giftPlan, contextFor } from '../src/views/ai/owner.ts'

test('按分计算优惠上限，处理预算小于一份和小数误差', () => {
  assert.deepEqual(giftPlan('100','3.5'),{limit:28,spend:'98.00',remaining:'2.00'})
  assert.equal(giftPlan('0.3','0.1').limit,3)
  assert.equal(giftPlan('3','4').limit,0)
  for (const x of ['', '-1', '0', '1e2', '1.223', '金额']) assert.equal(giftPlan('10',x),undefined)
})

test('继续聊保留原问题和最近三轮，排除过时数据和本地备用建议', () => {
  const turns = ['预算100元','a','b','c','d','不打折','备用'].map(question => ({
    question, reply:{source: question==='备用' ? 'LOCAL':'INSIGHT_LLM', answer:'办法', steps:['安排'], cost:'0元', evidence:['过时']}
  }))
  const history = contextFor(turns)
  assert.deepEqual(history.map(t=>t.question),['预算100元','c','d','不打折'])
  assert.equal(history[0].answer,'办法\n安排\n0元')
})
