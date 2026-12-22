<template>
  <div class="page">
    <div class="page-card">
      <div class="toolbar">
        <el-input v-model="storeId" placeholder="门店 ID" style="width: 110px" @keyup.enter="loadCart" />
        <el-input v-model="memberId" placeholder="会员 ID" style="width: 120px" @keyup.enter="loadCart" />
        <el-button type="primary" :loading="loading" @click="loadCart">加载购物车</el-button>
        <el-button :loading="loadingProducts" @click="loadProducts">加载门店商品</el-button>
        <el-button :disabled="!cart.items.length" @click="doClear">清空购物车</el-button>
        <div class="spacer"></div>
        <span class="muted">共 {{ cart.totalQty }} 件 · 合计 <span class="money">¥{{ cart.totalAmount }}</span></span>
      </div>

      <div class="add-row">
        <span class="muted">加入商品：</span>
        <el-select v-model="addForm.productId" placeholder="选择门店在售商品" filterable style="width: 300px">
          <el-option
            v-for="p in products"
            :key="p.productId"
            :label="`${p.productName}（¥${p.effectivePrice}${p.storeStatus === 1 ? '' : ' · 已下架'}）`"
            :value="p.productId"
          />
        </el-select>
        <el-input-number v-model="addForm.qty" :min="1" :max="99" />
        <el-button type="success" :loading="adding" :disabled="!addForm.productId" @click="doAdd">加入购物车</el-button>
        <span class="muted">同商品同规格自动合并数量（上限 99）</span>
      </div>

      <el-table :data="cart.items" v-loading="loading" border stripe>
        <el-table-column label="商品" min-width="200">
          <template #default="{ row }">
            <div class="pname">{{ row.productName || '商品 #' + row.productId }}</div>
            <div class="muted">商品 ID {{ row.productId }}<template v-if="row.skuId"> · SKU {{ row.skuId }}</template></div>
          </template>
        </el-table-column>
        <el-table-column prop="spec" label="规格" width="110" />
        <el-table-column label="单价" width="110">
          <template #default="{ row }">
            <span v-if="row.price" class="money">¥{{ row.price }}</span>
            <span v-else class="muted">-</span>
          </template>
        </el-table-column>
        <el-table-column label="数量" width="170">
          <template #default="{ row }">
            <el-input-number
              :model-value="row.qty"
              :min="0"
              :max="99"
              size="small"
              @change="(val: number | undefined) => doUpdateQty(row, val)"
            />
          </template>
        </el-table-column>
        <el-table-column label="小计" width="120">
          <template #default="{ row }">
            <span v-if="row.amount" class="money">¥{{ row.amount }}</span>
            <span v-else class="muted">-</span>
          </template>
        </el-table-column>
        <el-table-column label="可售" width="90">
          <template #default="{ row }">
            <el-tag size="small" :type="row.saleable ? 'success' : 'danger'">{{ row.saleable ? '可售' : '不可售' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="90">
          <template #default="{ row }">
            <el-button link type="danger" @click="doRemove(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="checkout">
        <div class="checkout-head">
          <span class="section-title">结算试算</span>
          <span class="muted">调用真实试算与下单链路（会员优惠 / 活动 / 券 / 积分由服务端计算）</span>
        </div>
        <div class="toolbar">
          <el-input v-model="checkout.couponInstanceId" placeholder="优惠券实例 ID（可选）" clearable style="width: 190px" />
          <el-input v-model="checkout.usePoints" placeholder="使用积分（可选）" clearable style="width: 160px" />
          <el-button :loading="calculating" :disabled="!cart.items.length" @click="doCalculate">算价试算</el-button>
          <el-button type="primary" :loading="submitting" :disabled="!cart.items.length || !calcResult" @click="doCreateOrder">
            提交订单
          </el-button>
          <template v-if="calcResult">
            <el-tag size="small" type="success" effect="plain">已算价 · 应付 ¥{{ calcResult.payableAmount }}</el-tag>
            <el-tag size="small" effect="plain">calcHash {{ (calcResult.calcHash || '').slice(0, 10) }}…</el-tag>
          </template>
        </div>
        <el-descriptions v-if="calcResult" :column="4" border size="small" style="margin-top: 8px">
          <el-descriptions-item label="原价合计">¥{{ calcResult.totalAmount }}</el-descriptions-item>
          <el-descriptions-item label="促销减免">¥{{ calcResult.promoAmount ?? '0.00' }}</el-descriptions-item>
          <el-descriptions-item label="券减免">¥{{ calcResult.couponAmount ?? '0.00' }}</el-descriptions-item>
          <el-descriptions-item label="积分抵扣">¥{{ calcResult.pointsAmount ?? '0.00' }}（{{ calcResult.usedPoints ?? 0 }} 分）</el-descriptions-item>
          <el-descriptions-item label="应付金额">
            <span class="money">¥{{ calcResult.payableAmount }}</span>
          </el-descriptions-item>
        </el-descriptions>
        <el-alert
          v-if="orderResult"
          type="success"
          :closable="false"
          style="margin-top: 10px"
          :title="`下单成功：订单 ${orderResult.orderNo}，状态 ${orderResult.status}，应付 ¥${orderResult.payableAmount}，支付单 ${orderResult.payNo || '-'}`"
        />
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import {
  addCartItem,
  calculateOrder,
  clearCart,
  createOrder,
  getCart,
  removeCartItem,
  updateCartItemQty
} from '@/api/trade'
import { listStoreProducts } from '@/api/product'
import { errMsg } from '@/api/request'
import type { CalculateResultVO, CartItemVO, CartVO, OrderCreateVO, StoreProductVO } from '@/types'

const route = useRoute()
const storeId = ref('101')
const memberId = ref('1001')
const loading = ref(false)
const loadingProducts = ref(false)
const adding = ref(false)
const calculating = ref(false)
const submitting = ref(false)
const products = ref<StoreProductVO[]>([])
const addForm = reactive<{ productId: number | undefined; qty: number }>({ productId: undefined, qty: 1 })
const checkout = reactive<{ couponInstanceId: string; usePoints: string }>({ couponInstanceId: '', usePoints: '' })
const cart = ref<CartVO>({ storeId: 101, memberId: 1001, totalQty: 0, totalAmount: '0.00', allSaleable: false, items: [] })
const calcResult = ref<CalculateResultVO | null>(null)
const orderResult = ref<OrderCreateVO | null>(null)

function num(v: string): number | undefined {
  const n = Number(v)
  return v !== '' && Number.isFinite(n) && n > 0 ? n : undefined
}

function cartItemsPayload() {
  return cart.value.items.map((it) => ({ productId: it.productId, skuId: it.skuId || 0, qty: it.qty }))
}

async function loadCart() {
  const sid = num(storeId.value)
  if (!sid) {
    ElMessage.warning('请输入门店 ID')
    return
  }
  loading.value = true
  try {
    cart.value = await getCart(sid, num(memberId.value))
    calcResult.value = null
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    loading.value = false
  }
}

async function loadProducts() {
  const sid = num(storeId.value)
  if (!sid) {
    ElMessage.warning('请输入门店 ID')
    return
  }
  loadingProducts.value = true
  try {
    products.value = await listStoreProducts(sid)
    if (!products.value.length) ElMessage.info('该门店暂无在售商品')
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    loadingProducts.value = false
  }
}

async function doAdd() {
  const sid = num(storeId.value)
  if (!sid || !addForm.productId) return
  adding.value = true
  try {
    cart.value = await addCartItem({
      storeId: sid,
      productId: addForm.productId,
      qty: addForm.qty,
      memberId: num(memberId.value)
    })
    calcResult.value = null
    orderResult.value = null
    ElMessage.success('已加入购物车')
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    adding.value = false
  }
}

async function doUpdateQty(row: CartItemVO, val: number | undefined) {
  const qty = val === undefined || val === null ? 0 : Number(val)
  try {
    cart.value = await updateCartItemQty(row.id, qty)
    calcResult.value = null
    if (qty <= 0) ElMessage.success('已移除该商品')
  } catch (e) {
    ElMessage.error(errMsg(e))
    loadCart()
  }
}

async function doRemove(row: CartItemVO) {
  try {
    cart.value = await removeCartItem(row.id)
    calcResult.value = null
  } catch (e) {
    ElMessage.error(errMsg(e))
  }
}

async function doClear() {
  const sid = num(storeId.value)
  if (!sid) return
  try {
    cart.value = await clearCart(sid, num(memberId.value))
    calcResult.value = null
    ElMessage.success('购物车已清空')
  } catch (e) {
    ElMessage.error(errMsg(e))
  }
}

async function doCalculate(): Promise<CalculateResultVO | null> {
  const sid = num(storeId.value)
  if (!sid || !cart.value.items.length) return null
  calculating.value = true
  try {
    const r = await calculateOrder({
      storeId: sid,
      memberId: num(memberId.value),
      items: cartItemsPayload(),
      couponInstanceId: num(checkout.couponInstanceId),
      usePoints: num(checkout.usePoints)
    })
    calcResult.value = r
    return r
  } catch (e) {
    ElMessage.error(errMsg(e))
    return null
  } finally {
    calculating.value = false
  }
}

function idemKey(): string {
  const rand = Math.random().toString(36).slice(2, 10)
  return 'cart-' + Date.now() + '-' + rand
}

async function doCreateOrder() {
  const sid = num(storeId.value)
  if (!sid || !cart.value.items.length) return
  // 重新算价拿最新 calcHash，避免价格变动 40904
  const calc = await doCalculate()
  if (!calc) return
  submitting.value = true
  try {
    const r = await createOrder(idemKey(), {
      storeId: sid,
      memberId: num(memberId.value),
      items: cartItemsPayload(),
      couponInstanceId: num(checkout.couponInstanceId),
      usePoints: num(checkout.usePoints),
      calcHash: calc.calcHash
    })
    orderResult.value = r
    ElMessage.success(`下单成功：${r.orderNo}，应付 ¥${r.payableAmount}`)
    // 下单后清空购物车并重新加载
    try {
      cart.value = await clearCart(sid, num(memberId.value))
    } catch {
      // 忽略清空失败
    }
    calcResult.value = null
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    submitting.value = false
  }
}

onMounted(async () => {
  // 支持从 AI 客服推荐结果跳转带入门店/会员，并自动试算
  const q = route.query
  if (typeof q.storeId === 'string' && q.storeId.trim()) storeId.value = q.storeId.trim()
  if (typeof q.memberId === 'string' && q.memberId.trim()) memberId.value = q.memberId.trim()
  await loadCart()
  if (q.auto === '1' && cart.value.items.length) {
    const calc = await doCalculate()
    if (calc) ElMessage.success('已带入 AI 推荐商品，请核对后点击「提交订单」')
  }
  loadProducts()
})
</script>

<style scoped>
.add-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 12px;
  padding: 10px 12px;
  border: 1px dashed var(--app-border);
  border-radius: var(--app-radius-md);
  background: var(--app-info-bg);
}
.pname {
  font-weight: 600;
}
.checkout {
  margin-top: 16px;
  padding-top: 12px;
  border-top: 1px dashed var(--app-border);
}
.checkout-head {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 8px;
  flex-wrap: wrap;
}
.section-title {
  font-weight: 700;
}
@media (max-width: 760px) {
  .add-row {
    gap: 7px;
    padding: 9px 10px;
    margin-bottom: 10px;
  }
  .add-row .el-select {
    flex: 1 1 100%;
    width: 100% !important;
  }
  .add-row > .muted {
    flex: 0 0 100%;
    line-height: 1.6;
  }
  .checkout {
    margin-top: 12px;
    padding-top: 10px;
  }
  .checkout-head {
    align-items: flex-start;
    gap: 4px;
  }
  .checkout-head .muted {
    flex: 0 0 100%;
    line-height: 1.6;
  }
}
</style>
