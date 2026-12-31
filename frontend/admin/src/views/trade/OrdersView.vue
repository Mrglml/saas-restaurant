<template>
  <div class="page">
    <div class="page-card">
      <div class="toolbar filters">
        <div class="order-switch" role="group" aria-label="订单状态">
          <button v-for="s in [{ value: '', label: '全部订单' }, ...STATUSES]" :key="s.value"
            :aria-pressed="query.status === s.value" @click="query.status = s.value; search()">{{ s.label }}</button>
        </div>
        <el-select v-model="query.orderType" placeholder="订单类型" clearable style="width: 140px" @change="search">
          <el-option v-for="(name, type) in orderTypes" :key="type" :label="name" :value="type" />
        </el-select>
        <el-input v-model="query.memberId" placeholder="会员 ID" clearable style="width: 120px" @keyup.enter="search" />
        <el-input v-model="query.storeId" placeholder="门店 ID" clearable style="width: 120px" @keyup.enter="search" />
        <el-button type="primary" @click="search">查询</el-button>
        <el-button @click="reset">重置</el-button>
        <div class="spacer"></div>
        <span class="muted">共 {{ total }} 笔订单</span>
      </div>

      <el-table :data="list" v-loading="loading">
        <el-table-column label="订单号 / 下单时间" min-width="184">
          <template #default="{ row }">
            <el-button type="primary" link class="mono" @click="openDetail(row.orderNo)">{{ row.orderNo }}</el-button>
            <div class="muted">{{ row.createdAt?.replace('T',' ') }}</div>
          </template>
        </el-table-column>
        <el-table-column label="类型 / 桌台" min-width="115">
          <template #default="{ row }">
            {{ orderTypes[row.orderType] || row.orderType }}
            <template v-if="row.orderType === 'DINE_IN'">
              <b class="dining-table">{{ row.tableNo || '-' }} 桌</b>
              <div class="muted ellipsis" :title="remarkText(row)">
                {{ row.guestCount || 1 }} 人{{ row.remark ? ` · ${row.remark}` : '' }}
              </div>
            </template>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="84">
          <template #default="{ row }">
            <el-tag size="small" :type="statusType(row.status)">{{ statusLabel(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="门店 / 会员" min-width="112">
          <template #default="{ row }">
            门店 {{ row.storeId }}
            <div class="muted">{{ Number(row.memberId) ? '会员 ' + row.memberId : '非会员' }}</div>
          </template>
        </el-table-column>
        <el-table-column label="应付 / 实付" min-width="110">
          <template #default="{ row }">
            <span class="money">¥{{ row.payableAmount }}</span>
            <div class="muted">实付 ¥{{ row.paidAmount ?? '0.00' }}</div>
            <div v-if="Number(row.refundedAmount || 0) > 0" class="muted">已退 ¥{{ row.refundedAmount }}</div>
          </template>
        </el-table-column>
        <el-table-column label="优惠" min-width="112">
          <template #default="{ row }">
            <div class="muted" v-if="Number(row.promoAmount) || Number(row.couponAmount) || Number(row.pointsAmount)">
              <div v-if="Number(row.promoAmount)">促销 ¥{{ row.promoAmount }}</div>
              <div v-if="Number(row.couponAmount)">用券 ¥{{ row.couponAmount }}</div>
              <div v-if="Number(row.pointsAmount)">积分 ¥{{ row.pointsAmount }}</div>
            </div>
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="190" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDetail(row.orderNo)">详情</el-button>
            <el-button v-if="row.status === 'CREATED'" link type="success" @click="mockPay(row)">模拟支付</el-button>
            <el-button v-if="row.status === 'CREATED'" link type="warning" @click="cancel(row)">取消</el-button>
            <el-button v-if="row.status === 'PAID'" link type="success" @click="complete(row)">完成订单</el-button>
            <el-button v-if="row.status === 'PAID' || row.status === 'COMPLETED'" link type="danger" @click="refund(row)">
              退款
            </el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="pager">
        <el-pagination
          v-model:current-page="query.pageNum"
          v-model:page-size="query.pageSize"
          :total="total"
          :page-sizes="[10, 20, 50]"
          layout="total, sizes, prev, pager, next"
          @current-change="load"
          @size-change="search"
        />
      </div>
    </div>

    <el-drawer v-model="detailVisible" title="订单详情" size="760px">
      <div v-loading="detailLoading">
        <template v-if="detail">
          <div class="detail-head">
            <div>
              <span class="mono">{{ detail.orderNo }}</span>
              <el-tag size="small" :type="statusType(detail.status)" style="margin-left: 8px">
                {{ statusLabel(detail.status) }}
              </el-tag>
              <el-tag size="small" effect="plain" style="margin-left: 6px">{{ orderTypes[detail.orderType] || detail.orderType }}</el-tag>
            </div>
            <div class="detail-actions">
              <el-button v-if="detail.status==='CREATED' && Number(detail.memberId)>0 && canCharge()" :loading="paying" size="small" type="primary" @click="wallet(detail)">余额支付</el-button>
              <el-button v-if="detail.status === 'CREATED'" size="small" type="success" @click="mockPayDetail">模拟支付</el-button>
              <el-button v-if="detail.status === 'CREATED'" size="small" type="warning" @click="cancelDetail">取消订单</el-button>
              <el-button v-if="detail.status === 'PAID'" size="small" type="success" @click="completeDetail">完成订单</el-button>
              <el-button
                v-if="detail.status === 'PAID' || detail.status === 'COMPLETED'"
                size="small"
                type="danger"
                @click="refundDetail"
              >退款</el-button>
            </div>
          </div>

          <el-descriptions :column="3" border size="small">
            <el-descriptions-item label="门店">{{ detail.storeId ?? '-' }}</el-descriptions-item>
            <el-descriptions-item label="品牌">{{ detail.brandId ?? '-' }}</el-descriptions-item>
            <el-descriptions-item label="会员">{{ detail.memberId ?? '-' }}</el-descriptions-item>
            <template v-if="detail.orderType === 'DINE_IN'">
              <el-descriptions-item label="堂食桌台">
                <span class="dining-table">{{ detail.tableNo || '-' }} 桌</span>
              </el-descriptions-item>
              <el-descriptions-item label="就餐人数">{{ detail.guestCount || 1 }} 人</el-descriptions-item>
              <el-descriptions-item label="顾客备注" :span="2">{{ detail.remark || '-' }}</el-descriptions-item>
            </template>
            <el-descriptions-item label="原价合计">¥{{ detail.totalAmount }}</el-descriptions-item>
            <el-descriptions-item label="促销减免">¥{{ detail.promoAmount ?? '0.00' }}</el-descriptions-item>
            <el-descriptions-item label="券减免">¥{{ detail.couponAmount ?? '0.00' }}</el-descriptions-item>
            <el-descriptions-item label="积分抵扣">¥{{ detail.pointsAmount ?? '0.00' }}</el-descriptions-item>
            <el-descriptions-item label="应付金额">¥{{ detail.payableAmount }}</el-descriptions-item>
            <el-descriptions-item label="实付金额">¥{{ detail.paidAmount ?? '0.00' }}</el-descriptions-item>
            <el-descriptions-item label="已退金额">¥{{ detail.refundedAmount ?? '0.00' }}</el-descriptions-item>
            <el-descriptions-item label="剩余可退">¥{{ (Number(detail.paidAmount || 0) - Number(detail.refundedAmount || 0)).toFixed(2) }}</el-descriptions-item>
            <el-descriptions-item label="使用积分">{{ detail.usedPoints ?? 0 }}</el-descriptions-item>
            <el-descriptions-item label="券实例">{{ detail.couponInstanceId ?? '-' }}</el-descriptions-item>
            <el-descriptions-item label="释放完成">{{ detail.releaseDone === 1 ? '是' : '否' }}</el-descriptions-item>
            <el-descriptions-item label="下单时间">{{ detail.createdAt || '-' }}</el-descriptions-item>
            <el-descriptions-item label="支付时间">{{ detail.paidTime || '-' }}</el-descriptions-item>
            <el-descriptions-item label="过期时间">{{ detail.expireTime || '-' }}</el-descriptions-item>
            <el-descriptions-item label="关闭时间">{{ detail.closedTime || '-' }}</el-descriptions-item>
            <el-descriptions-item label="关闭原因" :span="2">{{ detail.closeReason || '-' }}</el-descriptions-item>
          </el-descriptions>

          <h4 class="sec-title">商品明细</h4>
          <el-table :data="detail.items || []" border stripe size="small">
            <el-table-column prop="productId" label="商品" width="70" />
            <el-table-column prop="productName" label="名称" min-width="130" />
            <el-table-column prop="spec" label="规格" width="80" />
            <el-table-column label="单价" width="90">
              <template #default="{ row }">¥{{ row.unitPrice }}</template>
            </el-table-column>
            <el-table-column label="生效单价" width="100">
              <template #default="{ row }">¥{{ row.finalUnitPrice ?? row.unitPrice }}</template>
            </el-table-column>
            <el-table-column prop="qty" label="数量" width="70" />
            <el-table-column label="金额" width="90">
              <template #default="{ row }">¥{{ row.amount }}</template>
            </el-table-column>
            <el-table-column label="赠品" width="60">
              <template #default="{ row }">{{ row.isGift === 1 ? '是' : '-' }}</template>
            </el-table-column>
          </el-table>

          <h4 class="sec-title">优惠明细</h4>
          <el-table :data="detail.promos || []" border stripe size="small">
            <el-table-column prop="promoStage" label="阶段" width="110" />
            <el-table-column prop="promoType" label="类型" width="150" />
            <el-table-column prop="activityId" label="活动" width="70" />
            <el-table-column prop="title" label="说明" min-width="150" />
            <el-table-column label="减免" width="90">
              <template #default="{ row }">¥{{ row.discountAmount ?? '0.00' }}</template>
            </el-table-column>
          </el-table>

          <h4 class="sec-title">计价步骤（8 步）</h4>
          <el-table :data="detail.steps || []" border stripe size="small">
            <el-table-column prop="stage" label="阶段" width="120" />
            <el-table-column label="基数" width="90">
              <template #default="{ row }">¥{{ row.base }}</template>
            </el-table-column>
            <el-table-column label="优惠" width="90">
              <template #default="{ row }">¥{{ row.discount }}</template>
            </el-table-column>
            <el-table-column label="小计" width="90">
              <template #default="{ row }">¥{{ row.after }}</template>
            </el-table-column>
            <el-table-column label="命中规则" min-width="200">
              <template #default="{ row }">
                <span v-if="!(row.hits || []).length" class="muted">无</span>
                <div v-for="(h, i) in row.hits || []" :key="i" class="muted">
                  {{ h.title || h.type }} {{ h.discountAmount ? `-¥${h.discountAmount}` : '' }}
                </div>
              </template>
            </el-table-column>
          </el-table>

          <template v-if="detail.review">
            <h4 class="sec-title">评价</h4>
            <el-descriptions :column="3" border size="small">
              <el-descriptions-item label="评分">{{ detail.review.rating }} 星</el-descriptions-item>
              <el-descriptions-item label="标签">{{ detail.review.tags || '-' }}</el-descriptions-item>
              <el-descriptions-item label="内容">{{ detail.review.content || '-' }}</el-descriptions-item>
            </el-descriptions>
          </template>
        </template>
      </div>
    </el-drawer>

    <!-- 退款弹窗：支持部分退款（可多次），不填金额默认退剩余可退 -->
    <el-dialog v-model="refundVisible" title="订单退款" width="480px">
      <el-form label-width="90px">
        <el-form-item label="订单号">
          <span class="mono">{{ refundOrderNo }}</span>
        </el-form-item>
        <el-form-item label="剩余可退">
          <span class="money">¥{{ refundRemaining }}</span>
          <span class="muted" style="margin-left: 8px">（已退 ¥{{ refundedSoFar }} / 实付 ¥{{ paidTotal }}）</span>
        </el-form-item>
        <el-form-item label="退款金额">
          <el-input v-model="refundForm.amount" placeholder="留空默认退剩余可退金额；支持部分退款" clearable />
        </el-form-item>
        <el-form-item label="退款原因">
          <el-input v-model="refundForm.reason" placeholder="选填（≤128 字）" maxlength="128" clearable />
        </el-form-item>
      </el-form>
      <div class="muted" style="line-height: 1.7">
        说明：部分退款后订单保持原状态，可多次退款直至退完（自动置为已退款并回补库存/抵扣积分）；
        每次退款按累计比例追回已发放的活动积分/成长值（券不退回）。
      </div>
      <template #footer>
        <el-button @click="refundVisible = false">取消</el-button>
        <el-button type="danger" :loading="refunding" @click="submitRefund">确认退款</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.mono.el-button { font-size:13px; font-weight:600; color:var(--app-text); padding:0; }
.mono.el-button:hover { color:var(--app-primary); }
.order-switch { display:flex; width:100%; gap:5px; overflow:auto; border-bottom:1px solid var(--app-border); margin-bottom:6px; }
.order-switch button { background:none; border:0; border-bottom:3px solid transparent; padding:8px 14px 14px; flex:none; color:var(--app-text-secondary); font-size:14px; }
.order-switch button:hover, .order-switch button[aria-pressed=true] { color:var(--app-primary); }
.order-switch button[aria-pressed=true] { border-color:currentColor; font-weight:650; }
@media (max-width:760px) {
  .filters > .el-input { flex:1 1 40% !important; }
  .filters > .muted { flex:auto; text-align:right; }
  .order-switch { display:grid; grid-template-columns:repeat(4,1fr); padding-bottom:10px; }
  .order-switch button { padding:9px 0; border:none; font-size:13px; border-radius:8px; }
  .order-switch button[aria-pressed=true] { background:var(--app-sidebar-active); }
}
</style>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { cancelOrder, completeOrder, getOrder, pageOrders, refundOrder } from '@/api/trade'
import { mockNotify } from '@/api/pay'
import { useAuthStore } from '@/stores/auth'
import { errMsg, post } from '@/api/request'
import type { OrderSummaryVO, OrderVO } from '@/types'

import { STATUSES, statusType, statusLabel } from '@/utils/orderStatus'

const orderTypes: Record<string, string> = { NORMAL: '普通', DINE_IN: '堂食', SECKILL: '秒杀', GROUP_BUY: '拼团' }

const query = reactive<{
  pageNum: number
  pageSize: number
  status: string
  orderType: string
  memberId: string
  storeId: string
}>({ pageNum: 1, pageSize: 10, status: '', orderType: '', memberId: '', storeId: '' })
const list = ref<OrderSummaryVO[]>([])
const total = ref(0)
const loading = ref(false)

let latestRequest = 0
async function load() {
  const request = ++latestRequest
  loading.value = true
  try {
    const params: Record<string, unknown> = { pageNum: query.pageNum, pageSize: query.pageSize }
    if (query.status) params.status = query.status
    if (query.orderType) params.orderType = query.orderType
    if (query.memberId) params.memberId = Number(query.memberId)
    if (query.storeId) params.storeId = Number(query.storeId)
    const r = await pageOrders(params)
    if (request !== latestRequest) return
    list.value = r.list
    total.value = r.total
  } finally {
    if (request === latestRequest) loading.value = false
  }
}
function search() {
  query.pageNum = 1
  load()
}
function reset() {
  query.status = ''
  query.orderType = ''
  query.memberId = ''
  query.storeId = ''
  search()
}

const detailVisible = ref(false)
const detailLoading = ref(false)
const detail = ref<OrderVO | null>(null)

async function openDetail(orderNo: string) {
  detailVisible.value = true
  detailLoading.value = true
  try {
    detail.value = await getOrder(orderNo)
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    detailLoading.value = false
  }
}

async function refreshAfterChange() {
  await load()
  if (detailVisible.value && detail.value) {
    detail.value = await getOrder(detail.value.orderNo)
  }
}

async function doMockPay(orderNo: string, amount: string) {
  const payNo = 'P' + orderNo.slice(1)
  try {
    await ElMessageBox.confirm(
      `将模拟支付回调：payNo=${payNo}，金额 ¥${amount}，确认？`,
      '模拟支付',
      { type: 'info', confirmButtonText: '确认支付' }
    )
  } catch {
    return
  }
  try {
    const r = await mockNotify({ payNo, amount, success: true })
    ElMessage.success(
      `回调成功：状态 ${r.status}，changed=${r.changed}，业务结果 ${r.bizResult || '-'}` +
        (r.orderPaidChanged ? '（订单已置为已支付）' : '')
    )
    refreshAfterChange()
  } catch (e) {
    ElMessage.error(errMsg(e))
  }
}

function remarkText(row: OrderSummaryVO) {
  return row.remark ? `备注：${row.remark}` : ''
}

async function doComplete(orderNo: string) {
  try {
    await ElMessageBox.confirm(
      `确认将订单 ${orderNo} 标记为已完成（堂食出餐/结单）？`,
      '完成订单',
      { type: 'info', confirmButtonText: '确认完成' }
    )
  } catch {
    return
  }
  try {
    await completeOrder(orderNo)
    ElMessage.success('订单已完成')
    refreshAfterChange()
  } catch (e) {
    ElMessage.error(errMsg(e))
  }
}

async function doCancel(orderNo: string) {
  let reason = '门店后台取消'
  try {
    const r = await ElMessageBox.prompt('请输入取消原因', '取消订单', {
      inputValue: '门店后台取消',
      confirmButtonText: '确认取消',
      cancelButtonText: '返回'
    })
    reason = r.value || reason
  } catch {
    return
  }
  try {
    await cancelOrder(orderNo, reason)
    ElMessage.success('订单已取消，库存 / 积分 / 券已释放')
    refreshAfterChange()
  } catch (e) {
    ElMessage.error(errMsg(e))
  }
}

let refundRequest: { amount: string; id: string } | undefined
const refundVisible = ref(false)
const refunding = ref(false)
const refundOrderNo = ref('')
const refundRemaining = ref('0.00')
const refundedSoFar = ref('0.00')
const paidTotal = ref('0.00')
const refundForm = reactive({ amount: '', reason: '' })

function openRefundDialog(orderNo: string, paid?: string | number, refunded?: string | number) {
  refundRequest = undefined
  refundOrderNo.value = orderNo
  const p = Number(paid || 0)
  const r = Number(refunded || 0)
  paidTotal.value = p.toFixed(2)
  refundedSoFar.value = r.toFixed(2)
  refundRemaining.value = Math.max(0, p - r).toFixed(2)
  refundForm.amount = ''
  refundForm.reason = ''
  refundVisible.value = true
}

async function submitRefund() {
  if (refunding.value) return
  const amt = refundForm.amount.trim()
  if (amt && !(Number(amt) > 0)) {
    ElMessage.warning('退款金额必须大于 0')
    return
  }
  if (amt && Number(amt) > Number(refundRemaining.value)) {
    ElMessage.warning(`退款金额不能超过剩余可退 ¥${refundRemaining.value}`)
    return
  }
  refunding.value = true
  try {
    if (refundRequest?.amount !== amt) {
      const bytes = crypto.getRandomValues(new Uint8Array(16))
      refundRequest = { amount: amt, id: Array.from(bytes, b => b.toString(16).padStart(2, '0')).join('') }
    }
    const data: { requestId: string; amount?: string; reason?: string } = {
      requestId: refundRequest.id,
      reason: refundForm.reason.trim() || '门店后台退款'
    }
    if (amt) data.amount = amt
    const r = await refundOrder(refundOrderNo.value, data)
    ElMessage.success(
      `退款成功：本次 ¥${r.amount}，退款单 ${r.refundNo}；累计已退 ¥${r.refundedAmount}，剩余可退 ¥${r.remainingRefundable}` +
        (r.fullRefund ? '（已全额退款，状态 REFUNDED）' : '（部分退款）')
    )
    refundVisible.value = false
    refreshAfterChange()
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    refunding.value = false
  }
}

function mockPay(row: OrderSummaryVO) {
  doMockPay(row.orderNo, row.payableAmount)
}
const paying=ref(false)
const auth=useAuthStore()
function canCharge(){
  return ['pay:payment:write','trade:order:write','member:member:list'].every(p=>auth.can(p))
}
async function wallet(order:OrderVO){
  if(paying.value)return
  const input=await ElMessageBox.prompt(
    '会员 #'+order.memberId+' · 订单 '+order.orderNo+' · 扣除 ¥'+order.payableAmount+'。请取得会员同意，核对手机号后四位后再确认。',
    '余额支付',{inputPattern:/^[0-9]{4}$/,inputErrorMessage:'请输入手机号后四位',confirmButtonText:'确认扣款'}
  ).catch(()=>null)
  if(!input || paying.value)return
  paying.value=true
  try{
    await post('/pay/balance-pay',{payNo:'P'+order.orderNo.slice(1),amount:order.payableAmount,phoneTail:input.value})
    ElMessage.success('已使用会员余额支付')
  }finally{
    paying.value=false
    await refreshAfterChange()
  }
}
function mockPayDetail() {
  if (detail.value) doMockPay(detail.value.orderNo, detail.value.payableAmount)
}
function cancel(row: OrderSummaryVO) {
  doCancel(row.orderNo)
}
function complete(row: OrderSummaryVO) {
  doComplete(row.orderNo)
}
function completeDetail() {
  if (detail.value) doComplete(detail.value.orderNo)
}
function cancelDetail() {
  if (detail.value) doCancel(detail.value.orderNo)
}
function refund(row: OrderSummaryVO) {
  openRefundDialog(row.orderNo, row.paidAmount, row.refundedAmount)
}
function refundDetail() {
  if (detail.value) openRefundDialog(detail.value.orderNo, detail.value.paidAmount, detail.value.refundedAmount)
}

onMounted(load)
</script>

<style scoped>
.detail-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 12px;
  flex-wrap: wrap;
  gap: 8px;
}
.detail-actions {
  display: flex;
  gap: 6px;
}
.sec-title {
  margin: 18px 0 10px;
  font-size: 14px;
}
.ellipsis {
  max-width: 132px;
  margin-top: 2px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.dining-table {
  color: #c2410c;
  font-weight: 700;
}
@media (max-width: 760px) {
  .detail-head {
    flex-direction: column;
    align-items: flex-start;
    gap: 8px;
  }
  .detail-actions {
    flex-wrap: wrap;
    width: 100%;
  }
  .detail-actions .el-button {
    margin-left: 0 !important;
  }
  .sec-title {
    margin: 14px 0 8px;
  }
}
</style>
