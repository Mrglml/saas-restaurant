<template>
  <div class="page">
    <div class="page-card">
      <el-tabs v-model="tab" @tab-change="onTabChange">
        <!-- ===== 秒杀 ===== -->
        <el-tab-pane label="秒杀活动" name="seckill">
          <div class="toolbar">
            <el-select v-model="seckillQuery.status" placeholder="状态" clearable style="width: 130px" @change="searchSeckill">
              <el-option v-for="s in STATUSES" :key="s" :label="s" :value="s" />
            </el-select>
            <el-button type="primary" @click="searchSeckill">查询</el-button>
            <div class="spacer"></div>
            <span class="muted">秒杀库存与价格独立于日常库存（mkt_activity_sku）；下单走 /api/trade/seckill-orders</span>
            <el-button type="primary" @click="openSeckillCreate">新建秒杀</el-button>
          </div>
          <el-table :data="seckillList" v-loading="seckillLoading" border stripe>
            <el-table-column prop="id" label="ID" width="70" />
            <el-table-column prop="name" label="活动名称" min-width="150" />
            <el-table-column label="范围" width="120">
              <template #default="{ row }">{{ row.scopeType }} {{ row.scopeId ?? '' }}</template>
            </el-table-column>
            <el-table-column label="时间窗" width="200">
              <template #default="{ row }">
                <div class="muted">{{ row.startTime || '-' }}</div>
                <div class="muted">{{ row.endTime || '-' }}</div>
              </template>
            </el-table-column>
            <el-table-column label="规则" width="150">
              <template #default="{ row }">
                <span class="mono">{{ ruleSummary(row.ruleJson) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="100">
              <template #default="{ row }">
                <el-tag size="small" :type="statusType(row.status)">{{ row.status }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="190" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" @click="openSeckillDetail(row)">明细</el-button>
                <el-button link type="primary" @click="openSeckillEdit(row)">编辑</el-button>
                <el-button v-if="row.status !== 'ENABLED'" link type="success" @click="changeStatus(row, 'ENABLED')">启用</el-button>
                <el-button v-else link type="warning" @click="changeStatus(row, 'DISABLED')">停用</el-button>
              </template>
            </el-table-column>
          </el-table>
          <div class="pager">
            <el-pagination
              v-model:current-page="seckillQuery.pageNum"
              v-model:page-size="seckillQuery.pageSize"
              :total="seckillTotal"
              layout="total, prev, pager, next"
              @current-change="loadSeckill"
            />
          </div>
        </el-tab-pane>

        <!-- ===== 拼团 ===== -->
        <el-tab-pane label="拼团活动" name="groupbuy">
          <div class="toolbar">
            <el-select v-model="groupQuery.status" placeholder="状态" clearable style="width: 130px" @change="searchGroup">
              <el-option v-for="s in STATUSES" :key="s" :label="s" :value="s" />
            </el-select>
            <el-button type="primary" @click="searchGroup">查询</el-button>
            <div class="spacer"></div>
            <span class="muted">拼团：rule_json 存 teamSize/validMinutes/perLimit，团购价在 mkt_activity_item.activity_price</span>
            <el-button type="primary" @click="openGroupCreate">新建拼团</el-button>
          </div>
          <el-table :data="groupList" v-loading="groupLoading" border stripe>
            <el-table-column prop="id" label="ID" width="70" />
            <el-table-column prop="name" label="活动名称" min-width="150" />
            <el-table-column label="范围" width="120">
              <template #default="{ row }">{{ row.scopeType }} {{ row.scopeId ?? '' }}</template>
            </el-table-column>
            <el-table-column label="时间窗" width="200">
              <template #default="{ row }">
                <div class="muted">{{ row.startTime || '-' }}</div>
                <div class="muted">{{ row.endTime || '-' }}</div>
              </template>
            </el-table-column>
            <el-table-column label="规则" width="170">
              <template #default="{ row }">
                <span class="mono">{{ ruleSummary(row.ruleJson) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="100">
              <template #default="{ row }">
                <el-tag size="small" :type="statusType(row.status)">{{ row.status }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="190" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" @click="openGroupDetail(row)">明细</el-button>
                <el-button link type="primary" @click="openGroupEdit(row)">编辑</el-button>
                <el-button v-if="row.status !== 'ENABLED'" link type="success" @click="changeStatus(row, 'ENABLED')">启用</el-button>
                <el-button v-else link type="warning" @click="changeStatus(row, 'DISABLED')">停用</el-button>
              </template>
            </el-table-column>
          </el-table>
          <div class="pager">
            <el-pagination
              v-model:current-page="groupQuery.pageNum"
              v-model:page-size="groupQuery.pageSize"
              :total="groupTotal"
              layout="total, prev, pager, next"
              @current-change="loadGroup"
            />
          </div>
        </el-tab-pane>
      </el-tabs>
    </div>

    <!-- 秒杀新建/编辑 -->
    <el-dialog v-model="skuDialog" :title="skuEditingId ? '编辑秒杀活动' : '新建秒杀活动'" width="740px">
      <el-form label-width="96px">
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="活动名称" required>
              <el-input v-model="seckillForm.name" maxlength="80" placeholder="如：周三秒杀·牛肉面" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="作用范围">
              <el-select v-model="seckillForm.scopeType" style="width: 100%" :disabled="skuEditingEnabled">
                <el-option label="TENANT 租户级" value="TENANT" />
                <el-option label="BRAND 品牌级" value="BRAND" />
                <el-option label="STORE 门店级" value="STORE" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="范围对象" v-if="seckillForm.scopeType === 'STORE'">
          <el-select v-model="seckillForm.scopeId" placeholder="选择门店" style="width: 240px" :disabled="skuEditingEnabled">
            <el-option v-for="s in stores" :key="s.id" :label="`${s.name}（${s.id}）`" :value="s.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="范围对象" v-else-if="seckillForm.scopeType === 'BRAND'">
          <el-select v-model="seckillForm.scopeId" placeholder="选择品牌" style="width: 240px" :disabled="skuEditingEnabled">
            <el-option v-for="b in brands" :key="b.id" :label="`${b.name}（${b.id}）`" :value="b.id" />
          </el-select>
        </el-form-item>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="开始时间" required>
              <el-date-picker
                v-model="seckillForm.startTime"
                type="datetime"
                value-format="YYYY-MM-DD HH:mm:ss"
                style="width: 100%"
                :disabled="skuEditingEnabled"
              />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="结束时间" required>
              <el-date-picker
                v-model="seckillForm.endTime"
                type="datetime"
                value-format="YYYY-MM-DD HH:mm:ss"
                style="width: 100%"
              />
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="每人限购" v-if="!skuEditingEnabled">
          <el-input-number v-model="seckillForm.perLimit" :min="1" :max="999" />
          <span class="muted" style="margin-left: 8px">写入 rule_json.perLimit，按 JOINED 记录计数</span>
        </el-form-item>
        <el-form-item label="说明">
          <el-input v-model="seckillForm.description" maxlength="200" />
        </el-form-item>
        <template v-if="!skuEditingEnabled">
          <el-divider content-position="left">秒杀 SKU（活动价 / 秒杀库存 / 单人限购）</el-divider>
          <div v-for="(s, i) in seckillForm.skus" :key="i" class="sku-row">
            <el-select v-model="s.productId" filterable placeholder="商品" style="width: 210px">
              <el-option v-for="p in products" :key="p.id" :label="`${p.name}（${p.id}）`" :value="p.id" />
            </el-select>
            <el-input-number v-model="s.skuId" :min="0" :step="1" style="width: 110px" placeholder="skuId" />
            <el-input-number v-model="s.activityPrice" :min="0.01" :max="99999" :precision="2" style="width: 120px" />
            <el-input-number v-model="s.stockTotal" :min="1" :max="999999" style="width: 110px" />
            <el-input-number v-model="s.perLimit" :min="1" :max="999" style="width: 100px" />
            <el-button link type="danger" @click="seckillForm.skus.splice(i, 1)">移除</el-button>
          </div>
          <el-button link type="primary" @click="addSkuRow">+ 添加 SKU 行</el-button>
          <div class="form-tip">
            列顺序：商品 · skuId（无 SKU 商品填 0，同一活动内 skuId 不可重复）· 活动价 · 秒杀库存 · 单人限购。
            至少配置 1 行才能创建/启用。
          </div>
        </template>
        <el-alert
          v-if="skuEditingEnabled"
          type="info"
          :closable="false"
          show-icon
          title="活动启用中仅可修改名称 / 说明 / 结束时间；规则与 SKU 需先停用再编辑。"
          style="margin-top: 6px"
        />
      </el-form>
      <template #footer>
        <el-button @click="skuDialog = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submitSeckill">保存</el-button>
      </template>
    </el-dialog>

    <!-- 拼团新建/编辑 -->
    <el-dialog v-model="groupDialog" :title="groupEditingId ? '编辑拼团活动' : '新建拼团活动'" width="740px">
      <el-form label-width="96px">
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="活动名称" required>
              <el-input v-model="groupForm.name" maxlength="80" placeholder="如：双人拼酸梅汤" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="作用范围">
              <el-select v-model="groupForm.scopeType" style="width: 100%" :disabled="groupEditingEnabled">
                <el-option label="TENANT 租户级" value="TENANT" />
                <el-option label="BRAND 品牌级" value="BRAND" />
                <el-option label="STORE 门店级" value="STORE" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="范围对象" v-if="groupForm.scopeType === 'STORE'">
          <el-select v-model="groupForm.scopeId" placeholder="选择门店" style="width: 240px" :disabled="groupEditingEnabled">
            <el-option v-for="s in stores" :key="s.id" :label="`${s.name}（${s.id}）`" :value="s.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="范围对象" v-else-if="groupForm.scopeType === 'BRAND'">
          <el-select v-model="groupForm.scopeId" placeholder="选择品牌" style="width: 240px" :disabled="groupEditingEnabled">
            <el-option v-for="b in brands" :key="b.id" :label="`${b.name}（${b.id}）`" :value="b.id" />
          </el-select>
        </el-form-item>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="开始时间" required>
              <el-date-picker
                v-model="groupForm.startTime"
                type="datetime"
                value-format="YYYY-MM-DD HH:mm:ss"
                style="width: 100%"
                :disabled="groupEditingEnabled"
              />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="结束时间" required>
              <el-date-picker
                v-model="groupForm.endTime"
                type="datetime"
                value-format="YYYY-MM-DD HH:mm:ss"
                style="width: 100%"
              />
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="12" v-if="!groupEditingEnabled">
          <el-col :span="8">
            <el-form-item label="成团人数" required>
              <el-input-number v-model="groupForm.teamSize" :min="2" :max="99" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="有效分钟">
              <el-input-number v-model="groupForm.validMinutes" :min="1" :max="1440" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="每人限购">
              <el-input-number v-model="groupForm.perLimit" :min="1" :max="99" style="width: 100%" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="说明">
          <el-input v-model="groupForm.description" maxlength="200" />
        </el-form-item>
        <template v-if="!groupEditingEnabled">
          <el-divider content-position="left">团购商品（item_type=PRODUCT，activity_price=团购价）</el-divider>
          <div v-for="(it, i) in groupForm.items" :key="i" class="sku-row">
            <el-select v-model="it.productId" filterable placeholder="商品" style="width: 240px">
              <el-option v-for="p in products" :key="p.id" :label="`${p.name}（${p.id}）`" :value="p.id" />
            </el-select>
            <el-input-number v-model="it.activityPrice" :min="0.01" :max="99999" :precision="2" style="width: 130px" />
            <el-input-number v-model="it.qty" :min="1" :max="99" style="width: 110px" />
            <el-button link type="danger" @click="groupForm.items.splice(i, 1)">移除</el-button>
          </div>
          <el-button link type="primary" @click="groupForm.items.push({ productId: undefined, activityPrice: 1, qty: 1 })">
            + 添加团购商品
          </el-button>
          <div class="form-tip">列顺序：商品 · 团购价 · 商品数量（qty）。至少 1 个商品；成团人数 ≥ 2。</div>
        </template>
        <el-alert
          v-if="groupEditingEnabled"
          type="info"
          :closable="false"
          show-icon
          title="活动启用中仅可修改名称 / 说明 / 结束时间；规则与商品需先停用再编辑。"
          style="margin-top: 6px"
        />
      </el-form>
      <template #footer>
        <el-button @click="groupDialog = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submitGroup">保存</el-button>
      </template>
    </el-dialog>

    <!-- 明细抽屉 -->
    <el-drawer v-model="detailVisible" :title="`${detailTitle}`" size="560px">
      <div v-if="detail" class="detail-box">
        <el-descriptions :column="1" border size="small">
          <el-descriptions-item label="活动 ID">{{ detail.id }}</el-descriptions-item>
          <el-descriptions-item label="类型">{{ detail.activityType }}</el-descriptions-item>
          <el-descriptions-item label="范围">{{ detail.scopeType }} {{ detail.scopeId ?? '' }}</el-descriptions-item>
          <el-descriptions-item label="状态">{{ detail.status }}</el-descriptions-item>
          <el-descriptions-item label="时间窗">{{ detail.startTime }} ~ {{ detail.endTime }}</el-descriptions-item>
        </el-descriptions>
        <h4 class="sub-title">ruleJson</h4>
        <pre class="json-box">{{ pretty(detail.ruleJson) }}</pre>
        <template v-if="detail.skus && detail.skus.length">
          <h4 class="sub-title">秒杀 SKU（mkt_activity_sku）</h4>
          <el-table :data="detail.skus" border size="small">
            <el-table-column prop="id" label="行ID" width="70" />
            <el-table-column label="商品" min-width="130">
              <template #default="{ row }">{{ productName(row.productId) }}（{{ row.productId }}）</template>
            </el-table-column>
            <el-table-column prop="skuId" label="skuId" width="80" />
            <el-table-column label="活动价" width="90">
              <template #default="{ row }">¥{{ row.activityPrice }}</template>
            </el-table-column>
            <el-table-column label="库存 剩余/总" width="120">
              <template #default="{ row }">{{ row.stockLeft }} / {{ row.stockTotal }}</template>
            </el-table-column>
            <el-table-column prop="perLimit" label="限购" width="70" />
          </el-table>
        </template>
        <template v-if="detail.items && detail.items.length">
          <h4 class="sub-title">商品明细（mkt_activity_item）</h4>
          <el-table :data="detail.items" border size="small">
            <el-table-column prop="id" label="行ID" width="70" />
            <el-table-column prop="itemType" label="itemType" width="100" />
            <el-table-column label="商品" min-width="130">
              <template #default="{ row }">{{ productName(row.itemId) }}（{{ row.itemId }}）</template>
            </el-table-column>
            <el-table-column label="活动价" width="90">
              <template #default="{ row }">¥{{ row.activityPrice }}</template>
            </el-table-column>
            <el-table-column prop="qty" label="数量" width="70" />
            <el-table-column label="库存 剩余/总" width="120">
              <template #default="{ row }">{{ row.stockLeft ?? '-' }} / {{ row.stockTotal ?? '-' }}</template>
            </el-table-column>
          </el-table>
        </template>
      </div>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  createGroupBuy,
  createSeckill,
  getActivity,
  pageGroupBuy,
  pageSeckill,
  updateActivityStatus,
  updateGroupBuy,
  updateSeckill
} from '@/api/marketing'
import { pageProducts } from '@/api/product'
import { listBrands, listStores } from '@/api/org'
import { errMsg } from '@/api/request'
import type { ActivityVO, BrandVO, ProdProduct, StoreVO } from '@/types'

const STATUSES = ['DRAFT', 'ENABLED', 'DISABLED', 'EXPIRED']
const tab = ref<'seckill' | 'groupbuy'>('seckill')
const saving = ref(false)
const stores = ref<StoreVO[]>([])
const brands = ref<BrandVO[]>([])
const products = ref<ProdProduct[]>([])

function productName(id?: number) {
  if (!id) return '-'
  return products.value.find((p) => p.id === id)?.name || `商品 ${id}`
}
function statusType(s: string): 'info' | 'success' | 'warning' | 'danger' {
  if (s === 'ENABLED') return 'success'
  if (s === 'DISABLED') return 'warning'
  if (s === 'EXPIRED') return 'danger'
  return 'info'
}
function pretty(rule: unknown) {
  if (rule === null || rule === undefined) return '{}'
  if (typeof rule === 'string') {
    try {
      return JSON.stringify(JSON.parse(rule), null, 2)
    } catch {
      return rule
    }
  }
  return JSON.stringify(rule, null, 2)
}
function ruleSummary(rule: unknown) {
  if (!rule) return '{}'
  if (typeof rule === 'string') {
    try {
      const o = JSON.parse(rule)
      return JSON.stringify(o)
    } catch {
      return rule
    }
  }
  return JSON.stringify(rule)
}
function pad(n: number) {
  return String(n).padStart(2, '0')
}
function fmt(d: Date) {
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}
function defaultStart() {
  return fmt(new Date())
}
function defaultEnd(days = 7) {
  return fmt(new Date(Date.now() + days * 24 * 3600 * 1000))
}

// ===== 秒杀列表 =====
const seckillQuery = reactive({ pageNum: 1, pageSize: 10, status: '' })
const seckillList = ref<ActivityVO[]>([])
const seckillTotal = ref(0)
const seckillLoading = ref(false)

async function loadSeckill() {
  seckillLoading.value = true
  try {
    const params: Record<string, unknown> = { pageNum: seckillQuery.pageNum, pageSize: seckillQuery.pageSize }
    if (seckillQuery.status) params.status = seckillQuery.status
    const r = await pageSeckill(params as { pageNum?: number; pageSize?: number; status?: string })
    seckillList.value = r.list
    seckillTotal.value = r.total
  } finally {
    seckillLoading.value = false
  }
}
function searchSeckill() {
  seckillQuery.pageNum = 1
  loadSeckill()
}

// ===== 拼团列表 =====
const groupQuery = reactive({ pageNum: 1, pageSize: 10, status: '' })
const groupList = ref<ActivityVO[]>([])
const groupTotal = ref(0)
const groupLoading = ref(false)

async function loadGroup() {
  groupLoading.value = true
  try {
    const params: Record<string, unknown> = { pageNum: groupQuery.pageNum, pageSize: groupQuery.pageSize }
    if (groupQuery.status) params.status = groupQuery.status
    const r = await pageGroupBuy(params as { pageNum?: number; pageSize?: number; status?: string })
    groupList.value = r.list
    groupTotal.value = r.total
  } finally {
    groupLoading.value = false
  }
}
function searchGroup() {
  groupQuery.pageNum = 1
  loadGroup()
}

function onTabChange(name: string | number) {
  if (name === 'seckill') loadSeckill()
  else loadGroup()
}

async function changeStatus(row: ActivityVO, status: string) {
  try {
    await ElMessageBox.confirm(`确认将活动「${row.name}」${status === 'ENABLED' ? '启用' : '停用'}？`, '提示', {
      type: 'warning'
    })
  } catch {
    return
  }
  try {
    await updateActivityStatus(row.id, status)
    ElMessage.success('状态已更新')
    loadSeckill()
    loadGroup()
  } catch (e) {
    ElMessage.error(errMsg(e))
  }
}

// ===== 明细抽屉 =====
const detailVisible = ref(false)
const detail = ref<ActivityVO | null>(null)
const detailTitle = ref('')
async function showDetail(row: ActivityVO) {
  try {
    detail.value = await getActivity(row.id)
    detailTitle.value = `${row.name} · 明细`
    detailVisible.value = true
  } catch (e) {
    ElMessage.error(errMsg(e))
  }
}
function openSeckillDetail(row: ActivityVO) {
  showDetail(row)
}
function openGroupDetail(row: ActivityVO) {
  showDetail(row)
}

// ===== 秒杀表单 =====
const skuDialog = ref(false)
const skuEditingId = ref<number | null>(null)
const skuEditingEnabled = ref(false)
interface SeckillRow {
  productId?: number
  skuId: number
  activityPrice: number
  stockTotal: number
  perLimit: number
}
const seckillForm = reactive({
  name: '',
  scopeType: 'STORE',
  scopeId: undefined as number | undefined,
  startTime: '',
  endTime: '',
  perLimit: 1,
  description: '',
  skus: [] as SeckillRow[]
})

function parseRule(rule: unknown): Record<string, unknown> {
  if (!rule) return {}
  if (typeof rule === 'string') {
    try {
      return JSON.parse(rule)
    } catch {
      return {}
    }
  }
  return rule as Record<string, unknown>
}
function addSkuRow() {
  seckillForm.skus.push({ productId: undefined, skuId: 0, activityPrice: 9.9, stockTotal: 10, perLimit: 1 })
}

function openSeckillCreate() {
  skuEditingId.value = null
  skuEditingEnabled.value = false
  Object.assign(seckillForm, {
    name: '',
    scopeType: 'STORE',
    scopeId: stores.value[0]?.id,
    startTime: defaultStart(),
    endTime: defaultEnd(),
    perLimit: 1,
    description: '',
    skus: []
  })
  addSkuRow()
  skuDialog.value = true
}

async function openSeckillEdit(row: ActivityVO) {
  try {
    const full = await getActivity(row.id)
    const rule = parseRule(full.ruleJson)
    skuEditingId.value = row.id
    skuEditingEnabled.value = full.status === 'ENABLED'
    Object.assign(seckillForm, {
      name: full.name,
      scopeType: full.scopeType || 'STORE',
      scopeId: full.scopeId,
      startTime: full.startTime || '',
      endTime: full.endTime || '',
      perLimit: Number(rule.perLimit || 1),
      description: full.description || '',
      skus: (full.skus || []).map((s) => ({
        productId: s.productId,
        skuId: Number(s.skuId || 0),
        activityPrice: Number(s.activityPrice || 0),
        stockTotal: Number(s.stockTotal || 0),
        perLimit: Number(s.perLimit || 1)
      }))
    })
    skuDialog.value = true
  } catch (e) {
    ElMessage.error(errMsg(e))
  }
}

async function submitSeckill() {
  if (!seckillForm.name.trim()) {
    ElMessage.warning('请填写活动名称')
    return
  }
  if (!seckillForm.startTime || !seckillForm.endTime) {
    ElMessage.warning('请选择开始/结束时间')
    return
  }
  if (seckillForm.scopeType !== 'TENANT' && !seckillForm.scopeId) {
    ElMessage.warning('请选择范围对象')
    return
  }
  if (!skuEditingEnabled.value) {
    if (!seckillForm.skus.length) {
      ElMessage.warning('至少配置 1 行秒杀 SKU')
      return
    }
    if (seckillForm.skus.some((s) => !s.productId || !s.activityPrice || s.activityPrice <= 0)) {
      ElMessage.warning('请完整填写每行 SKU 的商品与活动价')
      return
    }
  }
  const payload: Record<string, unknown> = {
    name: seckillForm.name.trim(),
    scopeType: skuEditingEnabled.value ? undefined : seckillForm.scopeType,
    scopeId: skuEditingEnabled.value || seckillForm.scopeType === 'TENANT' ? undefined : seckillForm.scopeId,
    startTime: skuEditingEnabled.value ? undefined : seckillForm.startTime,
    endTime: seckillForm.endTime,
    description: seckillForm.description
  }
  if (!skuEditingEnabled.value) {
    payload.activityType = 'SECKILL'
    payload.ruleJson = { perLimit: seckillForm.perLimit, stockMode: 'SKU' }
    payload.priority = 0
    payload.quotaTotal = 0
    payload.skus = seckillForm.skus.map((s) => ({
      productId: s.productId,
      skuId: Number(s.skuId) || 0,
      activityPrice: s.activityPrice,
      stockTotal: s.stockTotal,
      perLimit: s.perLimit
    }))
  }
  saving.value = true
  try {
    if (skuEditingId.value) {
      await updateSeckill(skuEditingId.value, payload)
      ElMessage.success('秒杀活动已更新')
    } else {
      await createSeckill(payload)
      ElMessage.success('秒杀活动已创建（草稿），启用后方可下单')
    }
    skuDialog.value = false
    loadSeckill()
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    saving.value = false
  }
}

// ===== 拼团表单 =====
const groupDialog = ref(false)
const groupEditingId = ref<number | null>(null)
const groupEditingEnabled = ref(false)
interface GroupRow {
  productId?: number
  activityPrice: number
  qty: number
}
const groupForm = reactive({
  name: '',
  scopeType: 'STORE',
  scopeId: undefined as number | undefined,
  startTime: '',
  endTime: '',
  teamSize: 2,
  validMinutes: 30,
  perLimit: 1,
  description: '',
  items: [] as GroupRow[]
})

function openGroupCreate() {
  groupEditingId.value = null
  groupEditingEnabled.value = false
  Object.assign(groupForm, {
    name: '',
    scopeType: 'STORE',
    scopeId: stores.value[0]?.id,
    startTime: defaultStart(),
    endTime: defaultEnd(),
    teamSize: 2,
    validMinutes: 30,
    perLimit: 1,
    description: '',
    items: [{ productId: undefined, activityPrice: 19.9, qty: 1 }]
  })
  groupDialog.value = true
}

async function openGroupEdit(row: ActivityVO) {
  try {
    const full = await getActivity(row.id)
    const rule = parseRule(full.ruleJson)
    groupEditingId.value = row.id
    groupEditingEnabled.value = full.status === 'ENABLED'
    Object.assign(groupForm, {
      name: full.name,
      scopeType: full.scopeType || 'STORE',
      scopeId: full.scopeId,
      startTime: full.startTime || '',
      endTime: full.endTime || '',
      teamSize: Number(rule.teamSize || 2),
      validMinutes: Number(rule.validMinutes || 30),
      perLimit: Number(rule.perLimit || 1),
      description: full.description || '',
      items: (full.items || []).map((it) => ({
        productId: it.itemId,
        activityPrice: Number(it.activityPrice || 0),
        qty: Number(it.qty || 1)
      }))
    })
    groupDialog.value = true
  } catch (e) {
    ElMessage.error(errMsg(e))
  }
}

async function submitGroup() {
  if (!groupForm.name.trim()) {
    ElMessage.warning('请填写活动名称')
    return
  }
  if (!groupForm.startTime || !groupForm.endTime) {
    ElMessage.warning('请选择开始/结束时间')
    return
  }
  if (groupForm.scopeType !== 'TENANT' && !groupForm.scopeId) {
    ElMessage.warning('请选择范围对象')
    return
  }
  if (!groupEditingEnabled.value) {
    if (!groupForm.items.length) {
      ElMessage.warning('至少配置 1 个团购商品')
      return
    }
    if (groupForm.items.some((it) => !it.productId || !it.activityPrice || it.activityPrice <= 0)) {
      ElMessage.warning('请完整填写团购商品的商品与团购价')
      return
    }
  }
  const payload: Record<string, unknown> = {
    name: groupForm.name.trim(),
    scopeType: groupEditingEnabled.value ? undefined : groupForm.scopeType,
    scopeId: groupEditingEnabled.value || groupForm.scopeType === 'TENANT' ? undefined : groupForm.scopeId,
    startTime: groupEditingEnabled.value ? undefined : groupForm.startTime,
    endTime: groupForm.endTime,
    description: groupForm.description
  }
  if (!groupEditingEnabled.value) {
    payload.activityType = 'GROUP_BUY'
    payload.ruleJson = {
      teamSize: groupForm.teamSize,
      validMinutes: groupForm.validMinutes,
      perLimit: groupForm.perLimit
    }
    payload.priority = 0
    payload.quotaTotal = 0
    payload.items = groupForm.items.map((it, i) => ({
      itemType: 'PRODUCT',
      itemId: it.productId,
      qty: it.qty,
      activityPrice: it.activityPrice,
      sort: i
    }))
  }
  saving.value = true
  try {
    if (groupEditingId.value) {
      await updateGroupBuy(groupEditingId.value, payload)
      ElMessage.success('拼团活动已更新')
    } else {
      await createGroupBuy(payload)
      ElMessage.success('拼团活动已创建（草稿），启用后方可开团')
    }
    groupDialog.value = false
    loadGroup()
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    saving.value = false
  }
}

onMounted(async () => {
  loadSeckill()
  try {
    stores.value = await listStores()
  } catch {
    stores.value = []
  }
  try {
    brands.value = await listBrands()
  } catch {
    brands.value = []
  }
  try {
    const page = await pageProducts({ pageNum: 1, pageSize: 100 })
    products.value = page.list
  } catch {
    products.value = []
  }
})
</script>

<style scoped>
.sku-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: center;
  margin-bottom: 8px;
}
.sub-title {
  margin: 14px 0 6px;
  font-size: 13px;
}
</style>
