<template>
  <div class="page">
    <el-row :gutter="14">
      <el-col :xs="24" :sm="24" :md="11">
        <div class="page-card">
          <h3 class="card-title">创建充值支付单</h3>
          <p class="muted" style="margin-top: 0">
            对应接口 <span class="mono">POST /api/pay/payments</span>（bizType=TOPUP）。管理员代会员发起充值，生成模拟支付单（channel=MOCK，状态 INIT）。
          </p>
          <el-form label-width="96px">
            <el-form-item label="会员 ID">
              <el-input-number v-model="form.memberId" :min="1" style="width: 160px" />
              <span class="muted" style="margin-left: 8px">种子会员 1001（余额随充值回调增加）</span>
            </el-form-item>
            <el-form-item label="充值金额">
              <el-input-number v-model="form.amount" :min="0.01" :max="99999" :precision="2" :step="10" />
              <span class="muted" style="margin-left: 8px">元</span>
            </el-form-item>
            <el-form-item label="门店">
              <el-select v-model="form.storeId" clearable placeholder="可不选" style="width: 220px">
                <el-option v-for="s in stores" :key="s.id" :label="`${s.name}（${s.id}）`" :value="s.id" />
              </el-select>
            </el-form-item>
            <el-form-item label="业务单号">
              <el-input v-model="form.bizNo" placeholder="可留空（默认等于 payNo）" style="width: 260px" />
            </el-form-item>
            <el-form-item>
              <el-button type="primary" :loading="submitting" @click="createPayment">创建支付单</el-button>
              <span class="muted" style="margin-left: 10px">
                由 TOPUP_FIXED_GIFT / TOPUP_FULL_GIFT 规则结算赠送（如充 100 送 20）
              </span>
            </el-form-item>
          </el-form>
        </div>
      </el-col>

      <el-col :xs="24" :sm="24" :md="13">
        <div class="page-card">
          <h3 class="card-title">支付单与模拟回调</h3>
          <div class="toolbar">
            <el-input v-model="lookupPayNo" placeholder="输入支付单号查询" clearable style="width: 280px" @keyup.enter="lookup" />
            <el-button @click="lookup">查询支付单</el-button>
          </div>

          <template v-if="payment">
            <el-descriptions :column="2" border size="small">
              <el-descriptions-item label="支付单号"><span class="mono">{{ payment.payNo }}</span></el-descriptions-item>
              <el-descriptions-item label="状态">
                <el-tag size="small" :type="paymentStatusType(payment.status)">{{ payment.status }}</el-tag>
              </el-descriptions-item>
              <el-descriptions-item label="业务类型">{{ payment.bizType }}</el-descriptions-item>
              <el-descriptions-item label="业务单号"><span class="mono">{{ payment.bizNo }}</span></el-descriptions-item>
              <el-descriptions-item label="金额"><span class="money">¥{{ payment.amount }}</span></el-descriptions-item>
              <el-descriptions-item label="渠道">{{ payment.channel || 'MOCK' }}</el-descriptions-item>
              <el-descriptions-item label="会员 ID">{{ payment.memberId ?? '-' }}</el-descriptions-item>
              <el-descriptions-item label="门店 ID">{{ payment.storeId ?? '-' }}</el-descriptions-item>
              <el-descriptions-item label="创建时间">{{ payment.createdAt || '-' }}</el-descriptions-item>
              <el-descriptions-item label="回调时间">{{ payment.notifyTime || '-' }}</el-descriptions-item>
            </el-descriptions>

            <div class="action-row">
              <el-button
                type="success"
                :disabled="payment.status !== 'INIT'"
                :loading="submitting"
                @click="notify(true)"
              >
                模拟回调 · 支付成功
              </el-button>
              <el-button
                type="danger"
                plain
                :disabled="payment.status !== 'INIT'"
                :loading="submitting"
                @click="notify(false)"
              >
                模拟回调 · 支付失败
              </el-button>
              <span class="muted">
                调 <span class="mono">POST /api/pay/mock-notify</span>（网关白名单，按 amount 校验金额）
              </span>
            </div>

            <div v-if="notifyResult" class="result-panel">
              <h4 class="sub-title">回调结果</h4>
              <el-descriptions :column="2" border size="small">
                <el-descriptions-item label="状态变化">
                  {{ notifyResult.changed ? '本次已处理（changed=true）' : '幂等重放（changed=false）' }}
                </el-descriptions-item>
                <el-descriptions-item label="业务处理">{{ notifyResult.bizResult || '-' }}</el-descriptions-item>
                <el-descriptions-item label="赠送金额" v-if="notifyResult.giftAmount">
                  <span class="money">¥{{ notifyResult.giftAmount }}</span>
                </el-descriptions-item>
                <el-descriptions-item label="赠送积分" v-if="notifyResult.giftPoints">
                  {{ notifyResult.giftPoints }}
                </el-descriptions-item>
                <el-descriptions-item label="当前余额" v-if="notifyResult.balance">
                  <span class="money">¥{{ notifyResult.balance }}</span>
                </el-descriptions-item>
                <el-descriptions-item label="赠送券实例" v-if="notifyResult.couponInstanceIds && notifyResult.couponInstanceIds.length">
                  {{ notifyResult.couponInstanceIds.join(', ') }}
                </el-descriptions-item>
              </el-descriptions>
              <p class="muted" style="margin-bottom: 0">
                重复点击「支付成功」可验证回调幂等（changed=false 不重复入账）；已 CLOSED/FAILED 的支付单不可再回调（40904）。
              </p>
            </div>
          </template>
          <div v-else class="muted empty-hint">创建支付单后自动展示；或输入已有支付单号查询。</div>
        </div>
      </el-col>
    </el-row>
  </div>
</template>

<script setup lang="ts">
import { useRoute } from 'vue-router'
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { createTopupPayment, getPayment, mockNotify } from '@/api/pay'
import { listStores } from '@/api/org'
import { errMsg } from '@/api/request'
import type { NotifyResultVO, PaymentVO, StoreVO } from '@/types'

const stores = ref<StoreVO[]>([])
const submitting = ref(false)
const payment = ref<PaymentVO | null>(null)
const notifyResult = ref<NotifyResultVO | null>(null)
const lookupPayNo = ref('')
const form = reactive({
  memberId: Number(useRoute().query.memberId) || undefined as number | undefined,
  amount: 100,
  storeId: undefined as number | undefined,
  bizNo: ''
})

function paymentStatusType(s: string): 'info' | 'success' | 'warning' | 'danger' {
  if (s === 'SUCCESS') return 'success'
  if (s === 'INIT') return 'warning'
  if (s === 'CLOSED') return 'info'
  return 'danger'
}

async function createPayment() {
  if (!Number.isSafeInteger(form.memberId) || Number(form.memberId)<=0) return ElMessage.warning('请先选择会员')
  if (!form.amount || form.amount <= 0) {
    ElMessage.warning('请输入充值金额')
    return
  }
  submitting.value = true
  notifyResult.value = null
  try {
    const p = await createTopupPayment({
      amount: form.amount,
      memberId: form.memberId,
      storeId: form.storeId,
      bizNo: form.bizNo || undefined
    })
    payment.value = p
    lookupPayNo.value = p.payNo
    ElMessage.success('充值支付单已创建')
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    submitting.value = false
  }
}

async function lookup() {
  const no = lookupPayNo.value.trim()
  if (!no) {
    ElMessage.warning('请输入支付单号')
    return
  }
  try {
    payment.value = await getPayment(no)
    notifyResult.value = null
  } catch (e) {
    ElMessage.error(errMsg(e))
  }
}

async function notify(success: boolean) {
  if (!payment.value) return
  submitting.value = true
  try {
    const r = await mockNotify({ payNo: payment.value.payNo, amount: payment.value.amount, success })
    notifyResult.value = r
    ElMessage.success(success ? '已回调支付成功' : '已回调支付失败')
    payment.value = await getPayment(payment.value.payNo)
  } catch (e) {
    ElMessage.error(errMsg(e))
    try {
      payment.value = await getPayment(payment.value.payNo)
    } catch {
      /* ignore */
    }
  } finally {
    submitting.value = false
  }
}

onMounted(async () => {
  try {
    stores.value = await listStores()
    if (stores.value.length) form.storeId = stores.value[0].id
  } catch {
    stores.value = []
  }
})
</script>

<style scoped>
.action-row {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  align-items: center;
  margin: 14px 0 4px;
}
.result-panel {
  margin-top: 12px;
  padding: 10px 12px;
  border: 1px dashed var(--app-border);
  border-radius: 10px;
  background: var(--app-info-bg);
}
.sub-title {
  margin: 0 0 8px;
  font-size: 13px;
}
.empty-hint {
  padding: 26px 0;
  text-align: center;
}
.card-title {
  margin: 0 0 10px;
  font-size: 15px;
}
@media (max-width: 760px) {
  .action-row .el-button {
    flex: 1 1 auto;
    margin-left: 0 !important;
  }
  .action-row .muted {
    flex: 0 0 100%;
    line-height: 1.7;
  }
  .card-title {
    font-size: 14px;
  }
}
</style>
