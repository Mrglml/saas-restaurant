<script setup lang="ts">
import DishImage from './DishImage.vue'
import { checkoutKeys, paymentConfirmed } from './checkout.mjs'
import { computed, nextTick, onMounted, reactive, ref } from 'vue'
import {
  ApiError,
  calculate,
  cancelOrder,
  createOrder,
  errText,
  fetchMe,
  fetchMenu,
  fetchOrder,
  isAuthError,
  memberLogin,
  requestLoginCode,
  payOrder,
  scan,
  setSessionToken
} from './api'
import type {
  CalcVO,
  MenuCategory,
  MenuProduct,
  MenuVO,
  OrderItemReq,
  OrderVO,
  SessionVO
} from './api'

const TOKEN_KEY = 'saas_c_session_token'

type Phase = 'loading' | 'needScan' | 'menu' | 'order'

const phase = ref<Phase>('loading')
const scanError = ref('')
const session = ref<SessionVO | null>(null)
const menu = ref<MenuVO | null>(null)
const menuLoading = ref(false)
const menuError = ref('')
const activeCat = ref(0)
const searching = ref(false)
const keyword = ref('')
const dishSearch = ref<HTMLInputElement>()
function toggleSearch() {
  keyword.value = ''
  searching.value = !searching.value
  if (searching.value) nextTick(() => dishSearch.value?.focus())
}

interface CartItem {
  choices: string[]
  pool: string
  limit: number
  key: string
  productId: number
  skuId?: number
  name: string
  spec: string
  unitPrice: number
  image: string
  qty: number
}

const cart = ref<CartItem[]>([])
const cartOpen = ref(false)
const checkoutOpen = ref(false)
const loginOpen = ref(false)
const skuSheet = reactive<{ show: boolean; product: MenuProduct | null; skuId: number; qty: number }>({
  show: false,
  product: null,
  skuId: 0,
  qty: 1
})

const guestCount = ref(2)
const remark = ref('')
const calc = ref<CalcVO | null>(null)
const calcLoading = ref(false)
const payableText = computed(() => calcLoading.value ? '计算中…' : calc.value ? '¥' + money(calc.value.payableAmount) : '—')
const selectedCouponId = ref(0)
const usePointsOn = ref(false)
const pointsInput = ref(0)
const submitting = ref(false)
const submission = checkoutKeys(genKey)
const sendingCode = ref(false)

const loginForm = reactive({ phone: '', code: '', name: '' })
const loggingIn = ref(false)

const order = ref<OrderVO | null>(null)
const orderLoading = ref(false)
const paying = ref(false)
const lastOrderNo = ref('')

const toastText = ref('')
let toastTimer: number | undefined
function toast(msg: string) {
  toastText.value = msg
  if (toastTimer) window.clearTimeout(toastTimer)
  toastTimer = window.setTimeout(() => {
    toastText.value = ''
  }, 2200)
}

const member = computed(() => (session.value && session.value.memberId > 0 && session.value.member ? session.value.member : null))
const categories = computed<MenuCategory[]>(() => menu.value?.categories || [])
const activeProducts = computed<MenuProduct[]>(() => {
  const query = keyword.value.trim().toLowerCase()
  if (query) {
    return categories.value.flatMap(c => c.products || []).filter(p => p.name.toLowerCase().includes(query))
  }
  const c = categories.value.find((x) => x.id === activeCat.value) || categories.value[0]
  return c ? c.products || [] : []
})
const quantities = computed(() => {
  const qty = new Map<number,number>()
  for (const item of cart.value) qty.set(item.productId, (qty.get(item.productId) || 0) + item.qty)
  return qty
})
const cartCount = computed(() => cart.value.reduce((s, i) => s + i.qty, 0))
const cartTotal = computed(() => cart.value.reduce((s, i) => s + i.unitPrice * i.qty, 0))
const pointsAvailable = computed(() => {
  const fromCalc = Number(calc.value?.pointsAvailable ?? 0)
  if (fromCalc > 0) return fromCalc
  return Number(member.value?.points ?? 0)
})
const picks = ref<string[]>([])
const groups = computed(() => skuSheet.product?.menuRules?.groups || [])
const extras = computed(() => groups.value.flatMap(g => g.choices
  .filter(c => picks.value.includes(g.name + ':' + c.name))
  .map(c => ({ label:g.name + ':' + c.name, extra:Number(c.extra), qty:c.qty }))))
const supplement = computed(() => extras.value.reduce((sum, c) => sum + c.extra, 0))
function choose(group: string, choice: string, multiple: boolean) {
  const key = group + ':' + choice
  const selected = picks.value.includes(key)
  picks.value = picks.value.filter(k => multiple ? k !== key : !k.startsWith(group + ':'))
  if (!selected) picks.value.push(key)
}

const skuSheetTotal = computed(() => {
  const p = skuSheet.product
  if (!p) return 0
  const sku = (p.skus || []).find((s) => s.skuId === skuSheet.skuId)
  return (Number(sku ? sku.price : p.price) + supplement.value) * skuSheet.qty
})

function money(v: unknown): string {
  const n = Number(v ?? 0)
  return Number.isFinite(n) ? n.toFixed(2) : '0.00'
}

function formatTime(v?: string): string {
  if (!v) return ''
  return v.replace('T', ' ').slice(0, 16)
}

function priceLabel(p: MenuProduct): string {
  const prices = (p.skus || []).filter(s => s.stock !== 0).map(s => Number(s.price))
  const options = p.menuRules?.groups || []
  let min = prices.length ? Math.min(...prices) : Number(p.price)
  for (const g of options) {
    const available = g.choices.filter(c => !c.unavailable)
    if (g.required && available.length) min += Math.min(...available.map(c => Number(c.extra)))
  }
  return '¥' + money(min) + (new Set(prices).size > 1 || options.some(g => g.choices.some(c => Number(c.extra))) ? ' 起' : '')
}

function poolFor(p: MenuProduct, skuId?: number) {
  const sku = p.skus?.find(s => s.skuId === skuId)
  return { pool: p.productId + ':' + (sku?.independent ? skuId : 0), limit: sku?.stock ?? p.stock ?? 99 }
}

function remaining({pool, limit}: {pool:string; limit:number}) {
  return Math.max(0, limit - cart.value.reduce((sum, i) => sum + (pool === i.pool ? i.qty : 0), 0))
}

function configurable(p: MenuProduct) {
  return p.skus?.length > 1 || !!p.menuRules?.groups?.length
}

function qrTokenFromHash(): string {
  const h = window.location.hash || ''
  const idx = h.indexOf('?')
  if (idx < 0) return ''
  const sp = new URLSearchParams(h.slice(idx + 1))
  return sp.get('t') || sp.get('token') || ''
}

function saveToken(token: string) {
  setSessionToken(token)
  try {
    if (token) sessionStorage.setItem(TOKEN_KEY, token)
    else sessionStorage.removeItem(TOKEN_KEY)
  } catch {
    /* ignore */
  }
}

function applySession(s: SessionVO) {
  if (s.sessionToken) saveToken(s.sessionToken)
  session.value = s
}

function handleErr(e: unknown): boolean {
  const tableDisabled = e instanceof ApiError && e.code === 40301 && /桌台已停用/.test(e.message || '')
  if (isAuthError(e) || tableDisabled) {
    phase.value = 'needScan'
    scanError.value = tableDisabled ? errText(e) : '会话已失效，请重新扫描桌贴二维码'
    checkoutOpen.value = false
    cartOpen.value = false
    loginOpen.value = false
    skuSheet.show = false
    order.value = null
    return true
  }
  return false
}

async function enterMenu() {
  phase.value = 'loading'
  scanError.value = ''
  menuError.value = ''
  const t = qrTokenFromHash()
  let stored = ''
  try {
    stored = sessionStorage.getItem(TOKEN_KEY) || ''
  } catch {
    stored = ''
  }
  if (t) {
    try {
      const s = await scan(t, stored || undefined)
      applySession(s)
    } catch (e) {
      saveToken('')
      phase.value = 'needScan'
      scanError.value = errText(e)
      return
    }
  } else if (stored) {
    setSessionToken(stored)
    try {
      const s = await fetchMe()
      applySession(s)
    } catch (e) {
      saveToken('')
      phase.value = 'needScan'
      scanError.value = isAuthError(e) ? '会话已过期，请重新扫描桌贴二维码' : errText(e)
      return
    }
  } else {
    phase.value = 'needScan'
    scanError.value = '请扫描餐桌上的二维码进入点餐'
    return
  }
  phase.value = 'menu'
  await loadMenu()
}

async function loadMenu() {
  menuLoading.value = true
  menuError.value = ''
  try {
    const m = await fetchMenu()
    menu.value = m
    const cats = m.categories || []
    if (!cats.some((c) => c.id === activeCat.value)) {
      activeCat.value = cats.length ? cats[0].id : 0
    }
  } catch (e) {
    if (handleErr(e)) return
    menuError.value = errText(e)
  } finally {
    menuLoading.value = false
  }
}

function pickProduct(p: MenuProduct, details = false) {
  if (p.soldOut) {
    toast('该商品已售罄')
    return
  }
  const skus = p.skus || []
  if (configurable(p) || details) {
    picks.value = (p.menuRules?.groups || []).flatMap(g =>
      g.required && g.choices.length === 1 && !g.choices[0].unavailable ? [g.name + ':' + g.choices[0].name] : [])
    skuSheet.product = p
    skuSheet.skuId = skus.find(s => s.stock !== 0)?.skuId || 0
    skuSheet.qty = 1
    skuSheet.show = true
  } else {
    const sku = skus[0]
    addProduct(p, sku?.skuId, Number(sku ? sku.price : p.price), 1, sku?.name || p.spec || '')
  }
}

function addProduct(p: MenuProduct, skuId: number | undefined, price: number, qty: number, spec: string, choices: string[] = []) {
  const key = JSON.stringify([p.productId, skuId || 0, choices])
  const allocation = poolFor(p, skuId)
  const exist = cart.value.find((i) => i.key === key)
  const target = (exist ? exist.qty : 0) + qty
  if (qty > remaining(allocation) || target > 99) {
    toast('库存不足')
    return
  }
  if (exist) {
    exist.qty = target
  } else {
    cart.value.push({
      key, choices, ...allocation,
      productId: p.productId,
      skuId: skuId || undefined,
      name: p.name,
      spec: spec && spec !== '默认' ? spec : '',
      unitPrice: price,
      image: p.image || '',
      qty
    })
  }
  toast('已加入购物车')
  return true
}

function confirmSku() {
  const p = skuSheet.product
  if (!p) return
  const sku = (p.skus || []).find((s) => s.skuId === skuSheet.skuId)
  const missing = groups.value.find(g => g.required && !picks.value.some(k => k.startsWith(g.name + ':')))
  if (missing) return toast('请选择' + missing.name)
  const price = Number(sku ? sku.price : p.price) + supplement.value
  const name = [sku?.name || p.spec, ...extras.value.map(c => c.label + (c.qty > 1 ? '×' + c.qty : ''))].filter(Boolean).join(' / ')
  if (addProduct(p, sku?.skuId, price, skuSheet.qty, name, extras.value.map(c => c.label))) skuSheet.show = false
}

function changeQty(key: string, delta: number) {
  const item = cart.value.find((i) => i.key === key)
  if (!item) return
  if (delta > remaining(item)) return toast('库存不足')
  const next = item.qty + delta
  if (next <= 0) {
    cart.value = cart.value.filter((i) => i.key !== key)
    if (!cart.value.length) cartOpen.value = false
  } else {
    item.qty = Math.min(next, 99)
  }
}

function clearCart() {
  submission.clear()
  cart.value = []
  cartOpen.value = false
}

function orderItems(): OrderItemReq[] {
  return cart.value.map((i) => ({ productId: i.productId, skuId: i.skuId, qty: i.qty, choices: i.choices }))
}

function openCheckout() {
  if (!cart.value.length) return
  cartOpen.value = false
  checkoutOpen.value = true
  selectedCouponId.value = 0
  usePointsOn.value = false
  pointsInput.value = 0
  guestCount.value = session.value?.capacity === 1 ? 1 : 2
  recalc()
}

async function recalc() {
  if (!cart.value.length) {
    calc.value = null
    return
  }
  const seq = ++calcSeq
  calcLoading.value = true
  try {
    const payload: { items: OrderItemReq[]; couponInstanceId?: number; usePoints?: number } = { items: orderItems() }
    if (member.value) {
      if (selectedCouponId.value > 0) payload.couponInstanceId = selectedCouponId.value
      if (usePointsOn.value && pointsInput.value > 0) payload.usePoints = Math.floor(pointsInput.value)
    }
    const r = await calculate(payload)
    if (seq !== calcSeq) return
    calc.value = r
  } catch (e) {
    if (seq !== calcSeq) return
    if (!handleErr(e)) toast(errText(e))
  } finally {
    if (seq === calcSeq) calcLoading.value = false
  }
}
let calcSeq = 0

function onPointsToggle() {
  if (usePointsOn.value) {
    pointsInput.value = Math.max(0, Math.floor(pointsAvailable.value))
  } else {
    pointsInput.value = 0
  }
  recalc()
}

function onPointsChange() {
  const max = Math.max(0, Math.floor(pointsAvailable.value))
  let v = Math.floor(Number(pointsInput.value) || 0)
  if (v < 0) v = 0
  if (v > max) v = max
  pointsInput.value = v
  recalc()
}

async function sendCode() {
  const phone = loginForm.phone.trim()
  if (!/^1[3-9]\d{9}$/.test(phone)) return toast('请输入正确的手机号')
  if (sendingCode.value) return
  sendingCode.value = true
  try {
    await requestLoginCode(phone)
    toast('验证码已发送，5 分钟内有效')
  } catch (e) {
    if (!handleErr(e)) toast(errText(e))
  } finally {
    sendingCode.value = false
  }
}

function openLogin() {
  loginOpen.value = true
}

async function submitLogin() {
  if (loggingIn.value) return
  const phone = loginForm.phone.trim()
  if (!/^1\d{10}$/.test(phone)) {
    toast('请输入正确的手机号')
    return
  }
  const code = loginForm.code.trim()
  if (!code) {
    toast('请输入验证码')
    return
  }
  loggingIn.value = true
  try {
    const s = await memberLogin(phone, code, loginForm.name.trim() || undefined)
    applySession(s)
    loginOpen.value = false
    loginForm.code = ''
    toast('入会成功，已享会员权益')
    if (checkoutOpen.value) await recalc()
  } catch (e) {
    if (!handleErr(e)) toast(errText(e))
  } finally {
    loggingIn.value = false
  }
}

function genKey(): string {
  const c = (globalThis as { crypto?: Crypto }).crypto
  if (c && typeof c.randomUUID === 'function') return c.randomUUID().replace(/-/g, '')
  return Date.now().toString(36) + Math.random().toString(36).slice(2, 12)
}

async function submitOrder() {
  if (submitting.value) return
  if (!calc.value || calcLoading.value) {
    toast('正在计算优惠，请稍候')
    return
  }
  submitting.value = true
  try {
    const payload: {
      items: OrderItemReq[]
      couponInstanceId?: number
      usePoints?: number
      calcHash?: string
      remark?: string
      guestCount?: number
    } = {
      items: orderItems(),
      calcHash: calc.value.calcHash,
      remark: remark.value.trim() || undefined,
      guestCount: guestCount.value
    }
    if (member.value) {
      if (selectedCouponId.value > 0) payload.couponInstanceId = selectedCouponId.value
      if (usePointsOn.value && pointsInput.value > 0) payload.usePoints = Math.floor(pointsInput.value)
    }
    const s = session.value
    const signature = JSON.stringify([s?.tenantId, s?.storeId, s?.tableId, s?.memberId, payload])
    const created = await createOrder(submission.forOrder(signature), payload)
    checkoutOpen.value = false
    clearCart()
    calc.value = null
    remark.value = ''
    await enterOrder(created.orderNo)
    toast(created.status === 'CREATED' ? '下单成功，请尽快支付' : statusText(created.status))
  } catch (e) {
    if (handleErr(e)) return
    toast(errText(e))
    // 超时和处理中保留首次报价与请求号，避免在库存已经预扣后重新试算。
    if (e instanceof ApiError && e.code >= 40000 && e.code < 50000 && e.code !== 40909) {
      submission.clear()
      recalc()
    }
  } finally {
    submitting.value = false
  }
}

async function enterOrder(orderNo: string) {
  lastOrderNo.value = orderNo
  order.value = null
  phase.value = 'order'
  await loadOrder(orderNo)
}

async function loadOrder(orderNo: string) {
  orderLoading.value = true
  try {
    order.value = await fetchOrder(orderNo)
  } catch (e) {
    if (!handleErr(e)) toast(errText(e))
  } finally {
    orderLoading.value = false
  }
}

function viewLastOrder() {
  if (lastOrderNo.value) enterOrder(lastOrderNo.value)
}

function backToMenu() {
  order.value = null
  phase.value = 'menu'
  if (!menu.value) loadMenu()
}

async function refreshOrder() {
  if (!order.value) return
  await loadOrder(order.value.orderNo)
  if (order.value && phase.value === 'order') toast('已刷新')
}

async function payNow() {
  if (!order.value || paying.value) return
  const orderNo = order.value.orderNo
  paying.value = true
  try {
    order.value = await payOrder(orderNo)
    const status = order.value.status
    toast(paymentConfirmed(status) ? '支付成功' : '订单' + statusText(status))
  } catch (e) {
    if (handleErr(e)) return
    toast(errText(e))
    await loadOrder(orderNo)
  } finally {
    paying.value = false
  }
}

async function cancelCurrent() {
  if (!order.value) return
  if (!window.confirm('确认取消该订单吗？')) return
  const orderNo = order.value.orderNo
  try {
    order.value = await cancelOrder(orderNo)
    toast('订单已取消')
  } catch (e) {
    if (handleErr(e)) return
    toast(errText(e))
    await loadOrder(orderNo)
  }
}

function statusText(s: string): string {
  const map: Record<string, string> = {
    CREATED: '待支付',
    PAID: '已支付',
    COMPLETED: '已完成',
    CLOSED: '已关闭',
    REFUNDING: '退款中',
    REFUNDED: '已退款',
    CANCELLED: '已取消'
  }
  return map[s] || s
}

function statusDesc(o: OrderVO): string {
  switch (o.status) {
    case 'CREATED':
      return o.expireTime ? `请在 ${formatTime(o.expireTime)} 前完成支付` : '请尽快完成支付'
    case 'PAID':
      return '已支付成功，请等待商家备餐上菜'
    case 'COMPLETED':
      return '订单已完成，欢迎再次光临'
    case 'CLOSED':
      return '订单已关闭，可返回菜单重新下单'
    default:
      return ''
  }
}

onMounted(() => {
  enterMenu()
})
</script>

<template>
  <div class="app">
    <!-- 加载中 -->
    <div v-if="phase === 'loading'" class="center-page">
      <div class="spinner"></div>
      <p class="muted">正在进入点餐…</p>
    </div>

    <!-- 需要扫码 -->
    <div v-else-if="phase === 'needScan'" class="center-page scan-page">
      <div class="scan-art"><img src="./soup.svg" alt="" /></div>
      <h1>扫码点餐</h1>
      <p class="muted">{{ scanError || '请扫描餐桌上的二维码进入点餐' }}</p>
      <button class="btn primary" @click="enterMenu">重新进入</button>
    </div>

    <!-- 菜单 -->
    <div v-else-if="phase === 'menu'" class="menu-page">
      <header class="topbar store-bar">
        <img class="store-icon" src="./soup.svg" alt="" />
        <div class="store-main">
          <div class="store-name">{{ session?.storeName || '门店' }}</div>
          <div class="store-sub">
            <span class="table-tag">{{ session?.tableNo }} 号桌</span>
            <span v-if="session?.tableName && session.tableName !== session.tableNo" class="muted">{{ session.tableName }}</span>
            <span v-if="session?.capacity" class="muted">· {{ session.capacity }} 人桌</span>
          </div>
        </div>
        <button v-if="session && session.memberId > 0" class="member-chip" @click="openLogin">
          {{ session.member?.name || '会员' }}
        </button>
        <button v-else-if="session?.memberLoginEnabled" class="member-chip guest" @click="openLogin">会员登录</button>
        <button class="search-toggle" aria-label="搜索菜品" :aria-expanded="searching" @click="toggleSearch">
          <svg width="19" height="19" viewBox="0 0 24 24" stroke="currentColor" fill="none" stroke-width="2" stroke-linecap="round" aria-hidden="true">
            <circle cx="10" cy="10" r="7"/><path d="M15 15l6 6"/>
          </svg>
        </button>
      </header>
      <div v-if="searching" class="dish-search">
        <input ref="dishSearch" v-model="keyword" type="search" placeholder="搜索全部分类的菜品" aria-label="菜品名称" @keydown.esc="toggleSearch" />
        <button @click="toggleSearch">取消</button>
      </div>
      <button v-if="lastOrderNo" class="order-pill" @click="viewLastOrder">
        查看当前订单 · {{ lastOrderNo.slice(-6) }}
      </button>

      <div v-if="menuLoading" class="center-block">
        <div class="spinner"></div>
        <p class="muted">菜单加载中…</p>
      </div>
      <div v-else-if="menuError" class="center-block">
        <p class="muted">{{ menuError }}</p>
        <button class="btn primary sm" @click="loadMenu">重试</button>
      </div>
      <template v-else>
        <div v-if="!categories.length" class="center-block">
          <p class="muted">门店暂未上架商品</p>
        </div>
        <div v-else class="menu-wrap">
          <nav v-if="!keyword.trim()" aria-label="菜品分类" class="cat-nav">
            <button
              v-for="c in categories"
              :key="c.id"
              class="cat-item"
              :aria-pressed="c.id === activeCat"
              :class="{ active: c.id === activeCat }"
              @click="activeCat = c.id"
            >
              {{ c.name }}
            </button>
          </nav>
          <main class="prod-list" :key="keyword.trim() || activeCat">
            <p v-if="!activeProducts.length" class="empty-text">{{ keyword.trim() ? '没找到这道菜，试试其他关键词' : '该分类暂无菜品' }}</p>
            <div v-for="p in activeProducts" :key="p.productId" class="prod-card" :class="{ soldout: p.soldOut }">
              <button class="prod-thumb" :aria-label="'查看' + p.name" @click="pickProduct(p,true)">
                <DishImage :image="p.image" :name="p.name" />
              </button>
              <div class="prod-info">
                <button class="prod-name" @click="pickProduct(p,true)">{{ p.name }}</button>
                  <div v-if="p.menuRules?.description" class="dish-copy">{{ p.menuRules.description }}</div>
                <div class="prod-spec">
                  <span v-if="p.spec">{{ p.spec }}</span>
                  <span v-if="p.unit && p.unit !== p.spec">/ {{ p.unit }}</span>
                  <span v-if="p.stock && p.stock > 0 && p.stock <= 5" class="low-stock">仅剩 {{ p.stock }} 份</span>
                </div>
                <div class="prod-tags">
                  <span v-for="tag in p.menuRules?.tags" :key="tag" class="tag member">{{ tag }}</span>
                    <span v-if="p.memberDiscount" class="tag member">会员价</span>
                  <span v-if="p.soldOut" class="tag sold">已售罄</span>
                </div>
                <div class="prod-bottom">
                  <span class="price">{{ priceLabel(p) }}</span>
                  <span v-if="quantities.has(p.productId)" class="chosen-qty">已选 {{ quantities.get(p.productId) }}</span>
                  <button v-if="!p.soldOut" class="add-btn" :class="{ choose: configurable(p) }" :aria-label="'选择' + p.name" @click="pickProduct(p)">
                    {{ configurable(p) ? '选规格' : '＋' }}
                  </button>
                </div>
              </div>
            </div>
          </main>
        </div>
      </template>

      <!-- 底部购物车栏 -->
      <div v-if="categories.length" class="cart-bar">
        <button class="cart-icon" aria-label="查看购物车" @click="cartOpen = cart.length > 0">
          <svg width="26" height="26" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <path d="M4 8h16l1 13H3zM8 11V7a4 4 0 1 1 8 0v4" />
          </svg>
          <span v-if="cartCount > 0" class="badge">{{ cartCount }}</span>
        </button>
        <button class="cart-total" @click="cartOpen = cart.length > 0">
          <template v-if="cartCount > 0">
            <span class="amount">¥{{ money(cartTotal) }}</span>
            <span class="sub">共 {{ cartCount }} 件</span>
          </template>
          <span v-else class="sub">还没选菜哦</span>
        </button>
        <button class="checkout-btn" :disabled="!cartCount" @click="openCheckout">去结算</button>
      </div>
    </div>

    <!-- 订单详情 -->
    <div v-else-if="phase === 'order'" class="order-page">
      <header class="topbar order-bar">
        <button class="back-btn" @click="backToMenu">‹ 菜单</button>
        <span class="topbar-title">订单详情</span>
        <span class="topbar-right"></span>
      </header>
      <div v-if="!order && orderLoading" class="center-block">
        <div class="spinner"></div>
        <p class="muted">加载订单…</p>
      </div>
      <div v-else-if="!order" class="center-block">
        <p class="muted">订单加载失败</p>
        <button v-if="lastOrderNo" class="btn primary sm" @click="loadOrder(lastOrderNo)">重试</button>
      </div>
      <template v-else>
        <section class="status-hero" :class="'st-' + order.status">
          <div class="status-title">{{ statusText(order.status) }}</div>
          <div class="status-desc">{{ statusDesc(order) }}</div>
        </section>

        <section class="card">
          <div class="card-row">
            <span class="muted">桌台</span>
            <span>{{ order.tableNo || session?.tableNo }} 号桌 · {{ order.guestCount || 1 }} 人</span>
          </div>
          <div v-if="order.remark" class="card-row">
            <span class="muted">备注</span>
            <span>{{ order.remark }}</span>
          </div>
          <div class="card-row">
            <span class="muted">订单号</span>
            <span class="mono">{{ order.orderNo }}</span>
          </div>
          <div class="card-row">
            <span class="muted">下单时间</span>
            <span>{{ formatTime(order.createdAt) }}</span>
          </div>
        </section>

        <section class="card">
          <div class="card-title">菜品明细</div>
          <div
            v-for="(it, idx) in order.items || []"
            :key="it.productId + '-' + (it.skuId || 0) + '-' + idx"
            class="order-item"
          >
            <div class="oi-main">
              <div class="oi-name">
                {{ it.productName }}
                <span v-if="it.isGift" class="tag gift">赠</span>
              </div>
              <div v-if="it.spec" class="oi-spec">{{ it.spec }}</div>
            </div>
            <div class="oi-qty">×{{ it.qty }}</div>
            <div class="oi-amt">¥{{ money(it.amount ?? Number(it.finalUnitPrice ?? it.unitPrice ?? 0) * it.qty) }}</div>
          </div>
          <div class="divider"></div>
          <div class="card-row">
            <span class="muted">商品合计</span>
            <span>¥{{ money(order.totalAmount) }}</span>
          </div>
          <div v-if="Number(order.promoAmount || 0) > 0" class="card-row discount">
            <span>活动优惠</span>
            <span>-¥{{ money(order.promoAmount) }}</span>
          </div>
          <div v-if="Number(order.couponAmount || 0) > 0" class="card-row discount">
            <span>优惠券</span>
            <span>-¥{{ money(order.couponAmount) }}</span>
          </div>
          <div v-if="Number(order.pointsAmount || 0) > 0" class="card-row discount">
            <span>积分抵扣{{ order.usedPoints ? `（${order.usedPoints} 积分）` : '' }}</span>
            <span>-¥{{ money(order.pointsAmount) }}</span>
          </div>
          <div class="card-row total">
            <span>应付金额</span>
            <span>¥{{ money(order.payableAmount) }}</span>
          </div>
          <div v-if="order.status === 'PAID' || order.status === 'COMPLETED'" class="card-row muted">
            <span>实付金额</span>
            <span>¥{{ money(order.paidAmount ?? order.payableAmount) }}</span>
          </div>
        </section>

        <div class="order-actions">
          <template v-if="order.status === 'CREATED'">
            <button class="btn ghost" :disabled="paying" @click="cancelCurrent">取消订单</button>
            <button v-if="session?.mockPayEnabled" class="btn primary grow" :disabled="paying" @click="payNow">
              {{ paying ? '支付中…' : `立即支付 ¥${money(order.payableAmount)}` }}
            </button>
          </template>
          <template v-else>
            <button v-if="order.status === 'PAID'" class="btn ghost" @click="refreshOrder">刷新状态</button>
            <button class="btn primary grow" @click="backToMenu">继续点餐</button>
          </template>
        </div>
        <p v-if="order.status === 'CREATED'" class="pay-tip">{{ session?.mockPayEnabled ? '演示环境使用模拟支付' : '线上支付未开启，请联系店员' }}</p>
      </template>
    </div>

    <!-- 规格选择 -->
    <div v-if="skuSheet.show && skuSheet.product" class="overlay" @click.self="skuSheet.show = false">
      <div class="sheet">
        <div class="sheet-head">
          <div class="sheet-title">{{ skuSheet.product.name }}</div>
          <button class="close" aria-label="关闭" @click="skuSheet.show = false">×</button>
        </div>
        <div class="sheet-body">
          <DishImage class="dish-cover" :image="skuSheet.product.image" :name="skuSheet.product.name" />
          <p v-if="skuSheet.product.menuRules?.description">{{ skuSheet.product.menuRules.description }}</p>
          <div v-if="(skuSheet.product.skus || []).length" class="opt-group">
            <div class="opt-label">规格</div>
            <div class="opt-list">
              <button
                v-for="s in skuSheet.product.skus"
                :key="s.skuId"
                class="opt-pill"
                :class="{ active: skuSheet.skuId === s.skuId }"
                :disabled="s.stock === 0" @click="skuSheet.skuId = s.skuId; skuSheet.qty = 1"
              >
                {{ s.name }} {{ s.stock === 0 ? "已售罄" : "" }} <em>¥{{ money(s.price) }}</em>
              </button>
            </div>
          </div>
          <div v-for="g in groups" :key="g.name" class="opt-group">
            <div class="opt-label">{{ g.name }} · {{ g.required ? '必选' : '可选' }}{{ g.multiple ? ' · 多选' : '' }}</div>
            <div class="opt-list">
              <button v-for="c in g.choices" :key="c.name" class="opt-pill" :disabled="c.unavailable"
                :class="{active:picks.includes(g.name + ':' + c.name)}" @click="choose(g.name,c.name,g.multiple)">
                {{ c.name }}{{ c.qty > 1 ? ' ×' + c.qty : '' }}
                <em v-if="Number(c.extra)">+¥{{ money(c.extra) }}</em>{{ c.unavailable ? ' 已售罄' : '' }}
              </button>
            </div>
          </div>
          <div class="qty-row">
            <span>数量</span>
            <div class="stepper">
              <button @click="skuSheet.qty = Math.max(1, skuSheet.qty - 1)">−</button>
              <span>{{ skuSheet.qty }}</span>
              <button @click="skuSheet.qty = Math.min(Math.max(1,remaining(poolFor(skuSheet.product,skuSheet.skuId))),99, skuSheet.qty + 1)">＋</button>
            </div>
          </div>
        </div>
        <div class="sheet-foot">
          <button class="btn primary block" @click="confirmSku">加入购物车 ¥{{ money(skuSheetTotal) }}</button>
        </div>
      </div>
    </div>

    <!-- 购物车 -->
    <div v-if="cartOpen" class="overlay" @click.self="cartOpen = false">
      <div class="sheet">
        <div class="sheet-head">
          <div class="sheet-title">购物车</div>
          <button v-if="cart.length" class="clear-btn" @click="clearCart">清空</button>
          <button class="close" aria-label="关闭" @click="cartOpen = false">×</button>
        </div>
        <div class="sheet-body">
          <div v-if="!cart.length" class="empty-text">购物车是空的</div>
          <div v-for="it in cart" :key="it.key" class="cart-row">
            <DishImage class="cart-image" :image="it.image" :name="it.name" />
            <div class="cr-main">
              <div class="cr-name">{{ it.name }}</div>
              <div class="cr-spec">
                <span v-if="it.spec">{{ it.spec }}</span>
                <span class="price sm">¥{{ money(it.unitPrice) }}</span>
              </div>
            </div>
            <div class="stepper sm">
              <button @click="changeQty(it.key, -1)">−</button>
              <span>{{ it.qty }}</span>
              <button @click="changeQty(it.key, 1)">＋</button>
            </div>
          </div>
        </div>
        <div class="sheet-foot">
          <div class="foot-total">合计 <b>¥{{ money(cartTotal) }}</b></div>
          <button class="btn primary" :disabled="!cart.length" @click="openCheckout">去结算</button>
        </div>
      </div>
    </div>

    <!-- 确认订单 -->
    <div v-if="checkoutOpen" class="overlay">
      <div class="sheet full">
        <div class="sheet-head">
          <button class="close left" aria-label="返回菜单" @click="checkoutOpen = false">‹</button>
          <div class="sheet-title center">确认订单</div>
          <span class="head-holder"></span>
        </div>
        <div class="sheet-body">
          <section class="card">
            <div class="card-row">
              <span class="muted">桌台</span>
              <span>{{ session?.tableNo }} 号桌</span>
            </div>
            <div class="card-row">
              <span class="muted">就餐人数</span>
              <div class="stepper sm">
                <button @click="guestCount = Math.max(1, guestCount - 1)">−</button>
                <span>{{ guestCount }}</span>
                <button @click="guestCount = Math.min(99, guestCount + 1)">＋</button>
              </div>
            </div>
            <div class="card-row">
              <span class="muted">备注</span>
              <input class="text-input" v-model="remark" maxlength="200" placeholder="口味、忌口等（选填）" />
            </div>
          </section>

          <section class="card">
            <div class="card-title">已选菜品</div>
            <div v-for="it in cart" :key="it.key" class="cart-row readonly">
              <DishImage class="cart-image" :image="it.image" :name="it.name" />
              <div class="cr-main">
                <div class="cr-name">{{ it.name }}</div>
                <div class="cr-spec">
                  <span v-if="it.spec">{{ it.spec }}</span>
                </div>
              </div>
              <div class="cr-qty">×{{ it.qty }}</div>
              <div class="cr-amt">¥{{ money(it.unitPrice * it.qty) }}</div>
            </div>
          </section>

          <section v-if="member || session?.memberLoginEnabled" class="card">
            <template v-if="member">
              <div class="member-box">
                <div>
                  <div class="member-name">
                    {{ member.name || '会员' }}
                    <span class="tier">Lv.{{ member.tierNo ?? 1 }}</span>
                  </div>
                  <div class="muted sm-text">{{ member.phoneMask }}</div>
                </div>
                <div class="member-assets">
                  <div>积分 <b>{{ member.points ?? 0 }}</b></div>
                  <div>余额 <b>¥{{ money(member.balance) }}</b></div>
                </div>
              </div>

              <div v-if="(calc?.availableCoupons || []).length || selectedCouponId" class="coupon-list">
                <div class="opt-label">优惠券</div>
                <label class="coupon-row" :class="{ active: selectedCouponId === 0 }">
                  <input type="radio" v-model.number="selectedCouponId" :value="0" @change="recalc" />
                  <span class="grow">不使用优惠券</span>
                </label>
                <label
                  v-for="c in calc?.availableCoupons || []"
                  :key="c.instanceId"
                  class="coupon-row"
                  :class="{ active: selectedCouponId === c.instanceId }"
                >
                  <input type="radio" v-model.number="selectedCouponId" :value="c.instanceId" @change="recalc" />
                  <span class="grow">{{ c.title || '优惠券' }}</span>
                  <span class="coupon-deduct">-¥{{ money(c.deduct) }}</span>
                </label>
              </div>

              <div v-if="pointsAvailable > 0" class="points-box">
                <label class="switch-row">
                  <input type="checkbox" v-model="usePointsOn" @change="onPointsToggle" />
                  <span class="grow">使用积分抵扣</span>
                  <span class="muted">可用 {{ pointsAvailable }} 积分</span>
                </label>
                <div v-if="usePointsOn" class="points-input-row">
                  <span class="muted">使用积分</span>
                  <input
                    type="number"
                    class="text-input sm"
                    min="0"
                    :max="pointsAvailable"
                    v-model.number="pointsInput"
                    @change="onPointsChange"
                  />
                </div>
              </div>
            </template>
            <template v-else>
              <div class="join-box">
                <div>
                  <div class="join-title">手机号入会，享会员价</div>
                  <div class="muted sm-text">入会可用优惠券、积分抵扣；游客下单不支持用券与积分</div>
                </div>
                <button class="btn primary sm" @click="openLogin">手机号入会</button>
              </div>
            </template>
          </section>

          <section class="card calc-card">
            <div class="card-title">
              费用明细
              <span v-if="calcLoading" class="muted sm-text">计算中…</span>
            </div>
            <div class="card-row">
              <span class="muted">商品合计</span>
              <span>{{ calc ? '¥' + money(calc.totalAmount) : '—' }}</span>
            </div>
            <div v-if="Number(calc?.promoAmount || 0) > 0" class="card-row discount">
              <span>活动优惠</span>
              <span>-¥{{ money(calc?.promoAmount) }}</span>
            </div>
            <div v-if="Number(calc?.couponAmount || 0) > 0" class="card-row discount">
              <span>优惠券</span>
              <span>-¥{{ money(calc?.couponAmount) }}</span>
            </div>
            <div v-if="Number(calc?.pointsAmount || 0) > 0" class="card-row discount">
              <span>积分抵扣{{ calc?.usedPoints ? `（${calc.usedPoints} 积分）` : '' }}</span>
              <span>-¥{{ money(calc?.pointsAmount) }}</span>
            </div>
            <div class="card-row total">
              <span>应付金额</span>
              <span>{{ payableText }}</span>
            </div>
            <div v-if="calc?.degraded" class="warn-text">营销服务暂不可用，当前优惠结果可能不完整，请稍后重试</div>
          </section>
        </div>
        <div class="sheet-foot">
          <div class="foot-total">应付 <b>{{ payableText }}</b></div>
          <button class="btn primary" :disabled="submitting || calcLoading || !calc" @click="submitOrder">
            {{ submitting ? '提交中…' : '提交订单' }}
          </button>
        </div>
      </div>
    </div>

    <!-- 会员登录 / 入会 -->
    <div v-if="loginOpen" class="overlay" @click.self="loginOpen = false">
      <div class="sheet">
        <div class="sheet-head">
          <div class="sheet-title">{{ member ? '会员信息' : '会员登录 / 入会' }}</div>
          <button class="close" aria-label="关闭" @click="loginOpen = false">×</button>
        </div>
        <div v-if="member" class="sheet-body">
          <div class="member-box">
            <div>
              <div class="member-name">
                {{ member.name || '会员' }}
                <span class="tier">Lv.{{ member.tierNo ?? 1 }}</span>
              </div>
              <div class="muted sm-text">{{ member.phoneMask }}</div>
            </div>
            <div class="member-assets">
              <div>积分 <b>{{ member.points ?? 0 }}</b></div>
              <div>余额 <b>¥{{ money(member.balance) }}</b></div>
            </div>
          </div>
          <p class="muted sm-text" style="margin-top: 12px">已入会会员权益自动生效</p>
        </div>
        <template v-else>
          <div class="sheet-body">
            <p class="muted sm-text" style="margin: 0 0 12px">未注册的手机号验证后自动入会，成为本店会员</p>
            <input
              class="text-input block-input"
              v-model="loginForm.phone"
              maxlength="11"
              type="tel"
              placeholder="手机号"
            />
            <input
              class="text-input block-input"
              v-model="loginForm.code"
              maxlength="6"
              placeholder="验证码"
            />
            <input
              class="text-input block-input"
              v-model="loginForm.name"
              maxlength="32"
              placeholder="称呼（选填）"
            />
            <div v-if="session?.demoLogin" class="muted sm-text" style="margin-top: 8px">演示模式，请使用门店提供的演示验证码</div>
            <button v-else class="btn ghost" :disabled="sendingCode" @click="sendCode">
              {{ sendingCode ? '发送中…' : '获取短信验证码' }}
            </button>
          </div>
          <div class="sheet-foot">
            <button class="btn primary block" :disabled="loggingIn" @click="submitLogin">
              {{ loggingIn ? '登录中…' : '登录并入会' }}
            </button>
          </div>
        </template>
      </div>
    </div>

    <transition name="fade">
      <div v-if="toastText" class="toast">{{ toastText }}</div>
    </transition>
  </div>
</template>
