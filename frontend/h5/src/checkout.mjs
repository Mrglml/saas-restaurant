// 一次结算保留一个请求号。浏览器禁用存储时仍能在当前页面内重试。
const slot = 'saas_h5_pending_order'

/** @param {() => string} generate */
export function checkoutKeys(generate) {
  let pending = ''
  let key = ''
  try {
    const saved = JSON.parse(sessionStorage.getItem(slot) || 'null')
    if (saved && saved.until > Date.now() && typeof saved.key === 'string') {
      pending = saved.signature
      key = saved.key
    }
  } catch { /* sessionStorage 不可用 */ }

  return {
    /** @param {string} signature */
    forOrder(signature) {
      if (pending !== signature || !key) {
        pending = signature
        key = generate()
        try {
          sessionStorage.setItem(slot, JSON.stringify({ signature, key, until: Date.now() + 900000 }))
        } catch { /* 保留内存副本 */ }
      }
      return key
    },
    clear() {
      pending = ''
      key = ''
      try { sessionStorage.removeItem(slot) } catch { /* sessionStorage 不可用 */ }
    }
  }
}

/** @param {string} status */
export function paymentConfirmed(status) {
  return status === 'PAID' || status === 'COMPLETED'
}
