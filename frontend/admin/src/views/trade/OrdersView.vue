<template>
  <div class="page">
    <div class="page-card">
      <div class="toolbar">
        <el-select v-model="query.status" placeholder="订单状态" clearable style="width: 140px" @change="search">
          <el-option v-for="s in STATUSES" :key="s.value" :label="s.label" :value="s.value" />
        </el-select>
        <el-select v-model="query.orderType" placeholder="订单类型" clearable style="width: 140px" @change="search">
          <el-option label="NORMAL 普通" value="NORMAL" />
          <el-option label="SECKILL 秒杀" value="SECKILL" />
          <el-option label="GROUP_BUY 拼团" value="GROUP_BUY" />
        </el-select>
        <el-input v-model="query.memberId" placeholder="会员 ID" clearable style="width: 120px" @keyup.enter="search" />
        <el-input v-model="query.storeId" placeholder="门店 ID" clearable style="width: 120px" @keyup.enter="search" />
        <el-button type="primary" @click="search">查询</el-button>
        <el-button @click="reset">重置</el-button>
        <div class="spacer"></div>
        <span class="muted">共 {{ total }} 笔订单（按数据范围收敛）</span>
      </div>

      <el-table :data="list" v-loading="loading" border stripe>
        <el-table-column label="订单号" width="215">
          <template #default="{ row }">
            <span class="mono">{{ row.orderNo }}</span>
          </template>
        </el-table-column>
        <el-table-column label="类型" width="100">
          <template #default="{ row }">
            <el-tag size="small" effect="plain">{{ row.orderType }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag size="small" :type="statusType(row.status)">{{ statusLabel(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="storeId" label="门店" width="80" />
        <el-table-column prop="memberId" label="会员" width="80" />
        <el-table-column label="应付 / 实付" width="150">
          <template #default="{ row }">
            <span class="money">¥{{ row.payableAmount }}</span>
            <div class="muted">实付 ¥{{ row.paidAmount ?? '0.00' }}</div>
          </template>
        </el-table-column>
        <el-table-column label="优惠" width="120">
          <template #default="{ row }">
            <span class="muted">
              促 {{ row.promoAmount ?? '0.00' }} / 券 {{ row.couponAmount ?? '0.00' }} / 分
              {{ row.pointsAmount ?? '0.00' }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="createdAt" label="下单时间" width="165" />
        <el-table-column label="操作" width="260" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDetail(row.orderNo)">详情</el-button>
            <el-button v-if="row.status === 'CREATED'" link type="success" @click="mockPay(row)">模拟支付</el-button>
            <el-button v-if="row.status === 'CREATED'" link type="warning" @click="cancel(row)">取消</el-button>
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
              <el-tag size="small" effect="plain" style="margin-left: 6px">{{ detail.orderType }}</el-tag>
            </div>
            <div class="detail-actions">
              <el-button v-if="detail.status === 'CREATED'" size="small" type="success" @click="mockPayDetail">模拟支付</el-button>
              <el-button v-if="detail.status === 'CREATED'" size="small" type="warning" @click="cancelDetail">取消订单</el-button>
              <el-button
                v-if="detail.status === 'PAID' || detail.status === 'COMPLETED'"
                size="small"
                type="danger"
                @click="refundDetail"
              >全额退款</el-button>
            </div>
          </div>

          <el-descriptions :column="3" border size="small">
            <el-descriptions-item label="门店">{{ detail.storeId ?? '-' }}</el-descriptions-item>
            <el-descriptions-item label="品牌">{{ detail.brandId ?? '-' }}</el-descriptions-item>
            <el-descriptions-item label="会员">{{ detail.memberId ?? '-' }}</el-descriptions-item>
            <el-descriptions-item label="原价合计">¥{{ detail.totalAmount }}</el-descriptions-item>
            <el-descriptions-item label="促销减免">¥{{ detail.promoAmount ?? '0.00' }}</el-descriptions-item>
            <el-descriptions-item label="券减免">¥{{ detail.couponAmount ?? '0.00' }}</el-descriptions-item>
            <el-descriptions-item label="积分抵扣">¥{{ detail.pointsAmount ?? '0.00' }}</el-descriptions-item>
            <el-descriptions-item label="应付金额">¥{{ detail.payableAmount }}</el-descriptions-item>
            <el-descriptions-item label="实付金额">¥{{ detail.paidAmount ?? '0.00' }}</el-descriptions-item>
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
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { cancelOrder, getOrder, pageOrders, refundOrder } from '@/api/trade'
import { mockNotify } from '@/api/pay'
import { errMsg } from '@/api/request'
import type { OrderSummaryVO, OrderVO } from '@/types'

const STATUSES = [
  { value: 'CREATED', label: '待支付' },
  { value: 'PAID', label: '已支付' },
  { value: 'COMPLETED', label: '已完成' },
  { value: 'CLOSED', label: '已关闭' },
  { value: 'REFUNDING', label: '退款中' },
  { value: 'REFUNDED', label: '已退款' }
]
function statusLabel(s: string) {
  return STATUSES.find((x) => x.value === s)?.label || s
}
function statusType(s: string): 'warning' | 'success' | 'primary' | 'info' | 'danger' {
  if (s === 'CREATED') return 'warning'
  if (s === 'PAID' || s === 'COMPLETED') return 'success'
  if (s === 'REFUNDING') return 'warning'
  if (s === 'REFUNDED') return 'danger'
  return 'info'
}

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

async function load() {
  loading.value = true
  try {
    const params: Record<string, unknown> = { pageNum: query.pageNum, pageSize: query.pageSize }
    if (query.status) params.status = query.status
    if (query.orderType) params.orderType = query.orderType
    if (query.memberId) params.memberId = Number(query.memberId)
    if (query.storeId) params.storeId = Number(query.storeId)
    const r = await pageOrders(params)
    list.value = r.list
    total.value = r.total
  } finally {
    loading.value = false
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

async function doRefund(orderNo: string) {
  try {
    await ElMessageBox.confirm('将发起全额退款（模拟通道），券不退回、已发奖励不追回，确认？', '退款确认', {
      type: 'warning',
      confirmButtonText: '确认退款'
    })
  } catch {
    return
  }
  try {
    const r = await refundOrder(orderNo, { reason: '门店后台退款' })
    ElMessage.success(`退款成功：退款单 ${r.refundNo ?? '-'}，状态 ${r.refundStatus ?? 'SUCCESS'}`)
    refreshAfterChange()
  } catch (e) {
    ElMessage.error(errMsg(e))
  }
}

function mockPay(row: OrderSummaryVO) {
  doMockPay(row.orderNo, row.payableAmount)
}
function mockPayDetail() {
  if (detail.value) doMockPay(detail.value.orderNo, detail.value.payableAmount)
}
function cancel(row: OrderSummaryVO) {
  doCancel(row.orderNo)
}
function cancelDetail() {
  if (detail.value) doCancel(detail.value.orderNo)
}
function refund(row: OrderSummaryVO) {
  doRefund(row.orderNo)
}
function refundDetail() {
  if (detail.value) doRefund(detail.value.orderNo)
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
</style>
