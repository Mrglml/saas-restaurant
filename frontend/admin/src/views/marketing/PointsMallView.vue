<template>
  <div class="page">
    <div class="page-card">
      <div class="toolbar">
        <span class="muted">
          积分商城（mkt_activity type=POINTS_MALL）兑换品列表 · refType=PRODUCT/GIFT 填商品 ID，COUPON 填券模板活动 ID ·
          stockTotal=0 表示不限库存（需设置每人限兑）
        </span>
        <div class="spacer"></div>
        <el-button @click="load">刷新</el-button>
        <el-button @click="exchangeVisible = true">模拟会员兑换</el-button>
        <el-button type="primary" @click="openCreate">新增兑换品</el-button>
      </div>

      <el-table :data="list" v-loading="loading" border stripe>
        <el-table-column prop="id" label="行ID" width="70" />
        <el-table-column prop="activityId" label="商城活动" width="90" />
        <el-table-column label="兑换品" min-width="160">
          <template #default="{ row }">
            <span>{{ row.refType }} · {{ row.itemId }}</span>
            <span v-if="row.refType === 'PRODUCT'" class="muted">（{{ productName(row.itemId) }}）</span>
          </template>
        </el-table-column>
        <el-table-column label="类型" width="110">
          <template #default="{ row }">
            <el-tag size="small" :type="row.itemType === 'POINTS_ITEM' ? 'success' : 'info'">{{ row.itemType }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="qty" label="数量" width="70" />
        <el-table-column label="积分价" width="100">
          <template #default="{ row }"><span class="money">{{ row.pointsPrice }} 积分</span></template>
        </el-table-column>
        <el-table-column label="现金价" width="90">
          <template #default="{ row }">¥{{ row.cashPrice ?? '0.00' }}</template>
        </el-table-column>
        <el-table-column label="库存 剩余/总" width="120">
          <template #default="{ row }">
            {{ row.stockTotal === 0 ? '不限' : `${row.stockLeft} / ${row.stockTotal}` }}
          </template>
        </el-table-column>
        <el-table-column prop="perLimit" label="每人限兑" width="90">
          <template #default="{ row }">{{ row.perLimit ? row.perLimit : '-' }}</template>
        </el-table-column>
        <el-table-column prop="sort" label="排序" width="70" />
        <el-table-column label="操作" width="100" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <!-- 新增/编辑兑换品 -->
    <el-dialog v-model="formVisible" :title="editingId ? '编辑兑换品' : '新增兑换品'" width="520px">
      <el-form label-width="100px">
        <el-form-item label="兑换类型" required>
          <el-select v-model="form.refType" style="width: 200px" :disabled="!!editingId">
            <el-option label="PRODUCT 实物/商品" value="PRODUCT" />
            <el-option label="COUPON 优惠券" value="COUPON" />
            <el-option label="GIFT 赠品" value="GIFT" />
          </el-select>
        </el-form-item>
        <el-form-item label="兑换品 ID" required>
          <el-input-number v-model="form.itemId" :min="1" style="width: 200px" :disabled="!!editingId" />
          <div class="form-tip">
            PRODUCT/GIFT 填商品 ID（如 502）；COUPON 填券模板活动 ID（如 1）。编辑时不可修改引用。
          </div>
        </el-form-item>
        <el-form-item label="兑换数量">
          <el-input-number v-model="form.qty" :min="1" :max="99" />
        </el-form-item>
        <el-form-item label="积分价" required>
          <el-input-number v-model="form.pointsPrice" :min="1" :max="999999" :step="10" />
          <span class="muted" style="margin-left: 8px">每人每次兑换扣减积分</span>
        </el-form-item>
        <el-form-item label="现金价">
          <el-input-number v-model="form.cashPrice" :min="0" :max="99999" :precision="2" />
        </el-form-item>
        <el-form-item label="总库存">
          <el-input-number v-model="form.stockTotal" :min="0" :max="999999" />
          <div class="form-tip">0 表示不限库存，此时必须设置每人限兑 &gt; 0；已产生兑换后不可修改总库存。</div>
        </el-form-item>
        <el-form-item label="每人限兑">
          <el-input-number v-model="form.perLimit" :min="0" :max="999" />
          <span class="muted" style="margin-left: 8px">0 表示不限</span>
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="form.sort" :min="0" :max="999" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="formVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submitForm">保存</el-button>
      </template>
    </el-dialog>

    <!-- 模拟兑换 -->
    <el-dialog v-model="exchangeVisible" title="模拟会员积分兑换" width="520px">
      <el-form label-width="96px">
        <el-form-item label="会员 ID">
          <el-input-number v-model="exchangeForm.memberId" :min="1" style="width: 160px" />
          <span class="muted" style="margin-left: 8px">种子会员 1001（300 积分）/ 1002</span>
        </el-form-item>
        <el-form-item label="兑换品">
          <el-select v-model="exchangeForm.itemId" placeholder="选择兑换品" style="width: 100%">
            <el-option
              v-for="it in list"
              :key="it.id"
              :label="`${it.refType}·${it.itemId}（行 ${it.id}） ${it.pointsPrice} 积分`"
              :value="it.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="数量">
          <el-input-number v-model="exchangeForm.qty" :min="1" :max="99" />
        </el-form-item>
      </el-form>
      <div v-if="exchangeResult" class="result-box">
        <el-descriptions :column="1" border size="small">
          <el-descriptions-item label="兑换单号">{{ exchangeResult.exchangeNo }}</el-descriptions-item>
          <el-descriptions-item label="状态">{{ exchangeResult.status }}</el-descriptions-item>
          <el-descriptions-item label="扣减积分">{{ exchangeResult.pointsCost }}</el-descriptions-item>
          <el-descriptions-item label="现金成本">¥{{ exchangeResult.cashCost ?? '0.00' }}</el-descriptions-item>
          <el-descriptions-item label="券实例" v-if="exchangeResult.couponInstanceId">
            #{{ exchangeResult.couponInstanceId }} · {{ exchangeResult.couponCode || '-' }}
          </el-descriptions-item>
          <el-descriptions-item label="核销码" v-if="exchangeResult.redeemCode">
            <span class="mono">{{ exchangeResult.redeemCode }}</span>
            <span class="muted">（可到「核销台」核销）</span>
          </el-descriptions-item>
        </el-descriptions>
      </div>
      <template #footer>
        <el-button @click="exchangeVisible = false">关闭</el-button>
        <el-button type="primary" :loading="saving" @click="submitExchange">确认兑换</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { addPointsItem, exchangePoints, listPointsItems, updatePointsItem } from '@/api/marketing'
import { pageProducts } from '@/api/product'
import { errMsg } from '@/api/request'
import type { ExchangeResultVO, PointsItemVO, ProdProduct } from '@/types'

const list = ref<PointsItemVO[]>([])
const products = ref<ProdProduct[]>([])
const loading = ref(false)
const saving = ref(false)

function productName(id: number) {
  return products.value.find((p) => p.id === id)?.name || `商品 ${id}`
}

async function load() {
  loading.value = true
  try {
    list.value = await listPointsItems()
  } finally {
    loading.value = false
  }
}

// ===== 新增/编辑 =====
const formVisible = ref(false)
const editingId = ref<number | null>(null)
const form = reactive({
  refType: 'PRODUCT',
  itemId: 502,
  qty: 1,
  pointsPrice: 100,
  cashPrice: 0,
  stockTotal: 10,
  perLimit: 1,
  sort: 0
})
const editingRow = ref<PointsItemVO | null>(null)

function openCreate() {
  editingId.value = null
  editingRow.value = null
  Object.assign(form, {
    refType: 'PRODUCT',
    itemId: 502,
    qty: 1,
    pointsPrice: 100,
    cashPrice: 0,
    stockTotal: 10,
    perLimit: 1,
    sort: list.value.length
  })
  formVisible.value = true
}

function openEdit(row: PointsItemVO) {
  editingId.value = row.id
  editingRow.value = row
  Object.assign(form, {
    refType: row.refType,
    itemId: row.itemId,
    qty: row.qty ?? 1,
    pointsPrice: row.pointsPrice,
    cashPrice: Number(row.cashPrice ?? 0),
    stockTotal: row.stockTotal ?? 0,
    perLimit: row.perLimit ?? 0,
    sort: row.sort ?? 0
  })
  formVisible.value = true
}

async function submitForm() {
  if (!form.itemId || form.itemId <= 0) {
    ElMessage.warning('请填写兑换品 ID')
    return
  }
  saving.value = true
  try {
    if (editingId.value) {
      const payload: Record<string, unknown> = {
        pointsPrice: form.pointsPrice,
        cashPrice: form.cashPrice,
        qty: form.qty,
        perLimit: form.perLimit,
        sort: form.sort
      }
      if (!editingRow.value || form.stockTotal !== (editingRow.value.stockTotal ?? 0)) {
        payload.stockTotal = form.stockTotal
      }
      await updatePointsItem(editingId.value, payload)
      ElMessage.success('兑换品已更新')
    } else {
      await addPointsItem({
        itemId: form.itemId,
        refType: form.refType,
        qty: form.qty,
        pointsPrice: form.pointsPrice,
        cashPrice: form.cashPrice,
        stockTotal: form.stockTotal,
        perLimit: form.perLimit,
        sort: form.sort
      })
      ElMessage.success('兑换品已添加')
    }
    formVisible.value = false
    load()
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    saving.value = false
  }
}

// ===== 模拟兑换 =====
const exchangeVisible = ref(false)
const exchangeResult = ref<ExchangeResultVO | null>(null)
const exchangeForm = reactive({ memberId: 1001, itemId: undefined as number | undefined, qty: 1 })

async function submitExchange() {
  if (!exchangeForm.itemId) {
    ElMessage.warning('请选择兑换品')
    return
  }
  saving.value = true
  exchangeResult.value = null
  try {
    exchangeResult.value = await exchangePoints({
      itemId: exchangeForm.itemId,
      qty: exchangeForm.qty,
      memberId: exchangeForm.memberId
    })
    ElMessage.success('兑换成功')
    load()
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    saving.value = false
  }
}

onMounted(async () => {
  load()
  try {
    const page = await pageProducts({ pageNum: 1, pageSize: 100 })
    products.value = page.list
  } catch {
    products.value = []
  }
})
</script>

<style scoped>
.result-box {
  margin-top: 6px;
}
</style>
