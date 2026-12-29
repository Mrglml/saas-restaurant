import { test } from 'node:test'
import assert from 'node:assert/strict'
import { checkoutKeys, paymentConfirmed } from '../src/checkout.mjs'

test('响应丢失或刷新复用同一次结算的请求号，改餐和下一单使用新号', () => {
  let saved
  const storage = {
    getItem: () => saved,
    setItem: (_, value) => { saved = value },
    removeItem: () => { saved = null }
  }
  Object.defineProperty(globalThis, 'sessionStorage', { configurable: true, value: storage })
  let sequence = 0
  const generate = () => String(++sequence)
  const initial = checkoutKeys(generate)
  const key = initial.forOrder('table-1/cart-1')
  assert.equal(initial.forOrder('table-1/cart-1'), key)
  const retry = checkoutKeys(generate)
  assert.equal(retry.forOrder('table-1/cart-1'), key)
  const changed = retry.forOrder('table-1/cart-2')
  assert.notEqual(changed, key)
  retry.clear()
  assert.notEqual(retry.forOrder('table-1/cart-2'), changed)
})

test('只为已支付和已完成的订单提示支付成功', () => {
  for (const status of ['CLOSED', 'CREATED', 'REFUNDING', 'REFUNDED', '']) assert.equal(paymentConfirmed(status), false)
  for (const status of ['PAID', 'COMPLETED']) assert.equal(paymentConfirmed(status), true)
})
