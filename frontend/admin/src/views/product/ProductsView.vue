<template>
  <div class="page">
    <div class="page-card">
      <div class="toolbar">
        <el-input
          v-model="query.keyword"
          placeholder="商品名称"
          clearable
          style="width: 180px"
          @keyup.enter="reload"
        />
        <el-select v-model="query.categoryId" clearable placeholder="全部分类" style="width: 170px" @change="reload">
          <el-option v-for="c in categoryOptions" :key="c.id" :label="c.label" :value="c.id" />
        </el-select>
        <el-select v-model="query.status" clearable placeholder="全部状态" style="width: 120px" @change="reload">
          <el-option label="在售" :value="1" />
          <el-option label="停售" :value="0" />
        </el-select>
        <el-select v-model="query.source" clearable placeholder="全部来源" style="width: 130px" @change="reload">
          <el-option label="连锁商品" value="CHAIN" />
          <el-option label="门店自建" value="STORE" />
        </el-select>
        <el-button type="primary" @click="reload">查询</el-button>
        <div class="spacer"></div>
        <el-button type="primary" @click="openCreate">新建连锁商品</el-button>
      </div>

      <el-table :data="list" v-loading="loading">
        <el-table-column label="商品名称" min-width="200">
          <template #default="{ row }">
            <div class="product-summary">
              <b>{{ row.name?.slice(0,1) }}</b>
              <div>{{ row.name }}<div class="muted">ID {{ row.id }}</div></div>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="规格 / 单位" width="130">
          <template #default="{ row }">
            {{ row.spec || '-' }} <span class="muted">/ {{ row.unit || '-' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="分类" width="120">
          <template #default="{ row }">{{ categoryName(row.categoryId) }}</template>
        </el-table-column>
        <el-table-column label="来源" width="100">
          <template #default="{ row }">
            <el-tag size="small" :type="row.source === 'CHAIN' ? 'info' : 'warning'">{{ row.source === 'CHAIN' ? '连锁商品' : '门店自建' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="建议价" width="110">
          <template #default="{ row }"><span class="money">¥{{ row.suggestPrice }}</span></template>
        </el-table-column>
        <el-table-column label="会员折扣" width="90">
          <template #default="{ row }">
            <el-tag size="small" :type="row.joinMemberDiscount === 1 ? 'success' : 'info'">
              {{ row.joinMemberDiscount === 1 ? '参与' : '不参与' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <el-tag size="small" :type="row.status === 1 ? 'success' : 'info'">
              {{ row.status === 1 ? '在售' : '停售' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="260" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
            <el-button link type="primary" @click="openSkus(row)">SKU</el-button>
            <el-button
              v-if="row.source === 'CHAIN'"
              link
              type="primary"
              :disabled="row.status !== 1"
              @click="openDistribute(row)"
            >
              铺货
            </el-button>
            <el-button
              v-if="row.source === 'CHAIN'"
              link
              :type="row.status === 1 ? 'warning' : 'success'"
              @click="toggleStatus(row)"
            >
              {{ row.status === 1 ? '停售' : '上架' }}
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
          @size-change="reload"
        />
      </div>
    </div>

    <!-- 新建 / 编辑商品 -->
    <el-dialog v-model="formVisible" :title="editingId ? '编辑连锁商品' : '新建连锁商品'" width="560px">
      <el-form label-width="100px">
        <el-form-item label="商品名称" required>
          <el-input v-model="form.name" maxlength="64" placeholder="如：招牌牛肉面" />
        </el-form-item>
        <el-form-item label="分类">
          <el-select v-model="form.categoryId" clearable placeholder="选择分类" style="width: 100%">
            <el-option v-for="c in categoryOptions" :key="c.id" :label="c.label" :value="c.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="规格">
          <el-input v-model="form.spec" placeholder="如：大份 / 500ml" />
        </el-form-item>
        <el-form-item label="单位">
          <el-input v-model="form.unit" placeholder="如：份 / 杯" style="width: 140px" />
        </el-form-item>
        <el-form-item label="建议价" required>
          <el-input-number v-model="form.suggestPrice" :min="0" :max="99999" :precision="2" :step="1" />
          <span class="muted" style="margin-left: 8px">元（两位小数）</span>
        </el-form-item>
        <el-form-item label="会员折扣">
          <el-switch
            v-model="form.joinMemberDiscount"
            :active-value="1"
            :inactive-value="0"
            active-text="参与"
            inactive-text="不参与"
          />
        </el-form-item>
        <template v-if="!editingId">
          <el-divider content-position="left">SKU（可选）</el-divider>
          <div v-for="(s, i) in form.skus" :key="i" class="sku-row">
            <el-input v-model="s.name" placeholder="SKU 名称，如：大份" style="width: 200px" />
            <el-input-number v-model="s.price" :min="0" :max="99999" :precision="2" :step="1" />
            <el-button link type="danger" @click="form.skus.splice(i, 1)">移除</el-button>
          </div>
          <el-button link type="primary" @click="form.skus.push({ name: '', price: 0 })">+ 添加 SKU</el-button>
          <div class="form-tip">不添加 SKU 时，门店生效价取商品建议价。</div>
        </template>
      </el-form>
      <template #footer>
        <el-button @click="formVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submitForm">保存</el-button>
      </template>
    </el-dialog>

    <!-- SKU 管理 -->
    <el-dialog v-model="skuVisible" :title="`SKU 管理 · ${skuProduct?.name || ''}`" width="560px">
      <el-table :data="skus" border size="small" v-loading="skuLoading">
        <el-table-column prop="id" label="ID" width="70" />
        <el-table-column prop="name" label="SKU 名称" min-width="120" />
        <el-table-column label="价格" width="110">
          <template #default="{ row }"><span class="money">¥{{ row.price }}</span></template>
        </el-table-column>
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <el-tag size="small" :type="row.status === 1 ? 'success' : 'info'">
              {{ row.status === 1 ? '启用' : '停用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="100">
          <template #default="{ row }">
            <el-button link type="primary" @click="openSkuForm(row)">编辑</el-button>
          </template>
        </el-table-column>
      </el-table>

      <el-divider content-position="left">{{ skuEditId ? '编辑 SKU' : '新增 SKU' }}</el-divider>
      <el-form inline>
        <el-form-item label="名称">
          <el-input v-model="skuForm.name" placeholder="SKU 名称" style="width: 150px" />
        </el-form-item>
        <el-form-item label="价格">
          <el-input-number v-model="skuForm.price" :min="0" :max="99999" :precision="2" :step="1" />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="skuForm.status" style="width: 100px">
            <el-option label="启用" :value="1" />
            <el-option label="停用" :value="0" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :loading="saving" @click="submitSku">
            {{ skuEditId ? '保存修改' : '添加' }}
          </el-button>
          <el-button v-if="skuEditId" @click="resetSkuForm">取消编辑</el-button>
        </el-form-item>
      </el-form>
    </el-dialog>

    <!-- 铺货下发 -->
    <el-dialog v-model="distVisible" :title="`铺货下发 · ${distProduct?.name || ''}`" width="520px">
      <el-form label-width="90px">
        <el-form-item label="目标门店">
          <el-checkbox-group v-model="distStoreIds">
            <el-checkbox v-for="s in stores" :key="s.id" :value="s.id">
              {{ s.name }}（{{ s.id }}）
            </el-checkbox>
          </el-checkbox-group>
          <div class="form-tip">仅可向数据范围内的门店下发；已下发过的门店会跳过（幂等）。</div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="distVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submitDistribute">下发</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.product-summary { display:flex; gap:12px; align-items:center; font-weight:600; }
.product-summary b { display:grid; place-items:center; flex:none; width:40px; height:40px; border-radius:12px; background:#e4f3e9; color:#11644b; font: bold 19px var(--app-font-display); }
.product-summary .muted { font-weight:400; }
</style>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  addSku,
  categoryTree,
  createProduct,
  distributeProduct,
  getProduct,
  listSkus,
  pageProducts,
  updateProduct,
  updateProductStatus,
  updateSku
} from '@/api/product'
import { listStores } from '@/api/org'
import { errMsg } from '@/api/request'
import type { CategoryNode, ProdProduct, ProdSku, StoreVO } from '@/types'

const query = reactive({
  pageNum: 1,
  pageSize: 10,
  keyword: '',
  categoryId: undefined as number | undefined,
  status: undefined as number | undefined,
  source: undefined as string | undefined
})
const list = ref<ProdProduct[]>([])
const total = ref(0)
const loading = ref(false)
const saving = ref(false)
const stores = ref<StoreVO[]>([])

// 分类树扁平化（带层级前缀）
const categoryOptions = ref<Array<{ id: number; label: string }>>([])
const categoryMap = computed(() => {
  const m: Record<number, string> = {}
  categoryOptions.value.forEach((c) => (m[c.id] = c.label.replace(/^[—\s]+/, '')))
  return m
})
function flatten(nodes: CategoryNode[], depth = 0, out: Array<{ id: number; label: string }> = []) {
  for (const n of nodes) {
    out.push({ id: n.id, label: (depth ? '— '.repeat(depth) : '') + n.name })
    if (n.children?.length) flatten(n.children, depth + 1, out)
  }
  return out
}
function categoryName(id?: number) {
  if (!id || id === 0) return '-'
  return categoryMap.value[id] || `分类 ${id}`
}

async function load() {
  loading.value = true
  try {
    const params: Record<string, unknown> = { pageNum: query.pageNum, pageSize: query.pageSize }
    if (query.keyword) params.keyword = query.keyword
    if (query.categoryId) params.categoryId = query.categoryId
    if (query.status !== undefined && query.status !== null && (query.status as unknown) !== '') {
      params.status = query.status
    }
    if (query.source) params.source = query.source
    const page = await pageProducts(params)
    list.value = page.list
    total.value = page.total
  } finally {
    loading.value = false
  }
}
function reload() {
  query.pageNum = 1
  load()
}

// ===== 新建 / 编辑 =====
const formVisible = ref(false)
const editingId = ref<number | null>(null)
const form = reactive({
  name: '',
  categoryId: undefined as number | undefined,
  spec: '',
  unit: '',
  suggestPrice: 0,
  joinMemberDiscount: 1,
  skus: [] as Array<{ name: string; price: number }>
})

function openCreate() {
  editingId.value = null
  Object.assign(form, {
    name: '',
    categoryId: undefined,
    spec: '',
    unit: '',
    suggestPrice: 0,
    joinMemberDiscount: 1,
    skus: []
  })
  formVisible.value = true
}

function openEdit(row: ProdProduct) {
  editingId.value = row.id
  Object.assign(form, {
    name: row.name,
    categoryId: row.categoryId && row.categoryId > 0 ? row.categoryId : undefined,
    spec: row.spec || '',
    unit: row.unit || '',
    suggestPrice: Number(row.suggestPrice),
    joinMemberDiscount: row.joinMemberDiscount ?? 1,
    skus: []
  })
  formVisible.value = true
}

async function submitForm() {
  if (!form.name.trim()) {
    ElMessage.warning('请输入商品名称')
    return
  }
  saving.value = true
  try {
    const payload: Record<string, unknown> = {
      name: form.name.trim(),
      categoryId: form.categoryId || 0,
      spec: form.spec,
      unit: form.unit,
      suggestPrice: form.suggestPrice,
      joinMemberDiscount: form.joinMemberDiscount
    }
    if (!editingId.value) {
      payload.skus = form.skus
        .filter((s) => s.name.trim())
        .map((s, i) => ({ name: s.name.trim(), price: s.price, status: 1, sort: i + 1 }))
      await createProduct(payload)
      ElMessage.success('商品已创建')
    } else {
      await updateProduct(editingId.value, payload)
      ElMessage.success('商品已更新')
    }
    formVisible.value = false
    load()
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    saving.value = false
  }
}

async function toggleStatus(row: ProdProduct) {
  const next = row.status === 1 ? 0 : 1
  try {
    await ElMessageBox.confirm(`确认${next === 1 ? '上架' : '停售'}商品「${row.name}」？`, '提示', {
      type: 'warning'
    })
  } catch {
    return
  }
  try {
    await updateProductStatus(row.id, next)
    ElMessage.success(next === 1 ? '已上架' : '已停售')
    load()
  } catch (e) {
    ElMessage.error(errMsg(e))
  }
}

// ===== SKU =====
const skuVisible = ref(false)
const skuLoading = ref(false)
const skuProduct = ref<ProdProduct | null>(null)
const skus = ref<ProdSku[]>([])
const skuEditId = ref<number | null>(null)
const skuForm = reactive({ name: '', price: 0, status: 1 })

async function loadSkus() {
  if (!skuProduct.value) return
  skuLoading.value = true
  try {
    skus.value = await listSkus(skuProduct.value.id)
  } finally {
    skuLoading.value = false
  }
}
async function openSkus(row: ProdProduct) {
  skuProduct.value = row
  resetSkuForm()
  skuVisible.value = true
  await loadSkus()
}
function resetSkuForm() {
  skuEditId.value = null
  skuForm.name = ''
  skuForm.price = 0
  skuForm.status = 1
}
function openSkuForm(sku: ProdSku) {
  skuEditId.value = sku.id
  skuForm.name = sku.name
  skuForm.price = Number(sku.price)
  skuForm.status = sku.status ?? 1
}
async function submitSku() {
  if (!skuProduct.value) return
  if (!skuForm.name.trim()) {
    ElMessage.warning('请输入 SKU 名称')
    return
  }
  saving.value = true
  try {
    const data = { name: skuForm.name.trim(), price: skuForm.price, status: skuForm.status }
    if (skuEditId.value) {
      await updateSku(skuProduct.value.id, skuEditId.value, data)
      ElMessage.success('SKU 已更新')
    } else {
      await addSku(skuProduct.value.id, { ...data, sort: skus.value.length + 1 })
      ElMessage.success('SKU 已添加')
    }
    resetSkuForm()
    await loadSkus()
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    saving.value = false
  }
}

// ===== 铺货 =====
const distVisible = ref(false)
const distProduct = ref<ProdProduct | null>(null)
const distStoreIds = ref<number[]>([])

function openDistribute(row: ProdProduct) {
  distProduct.value = row
  distStoreIds.value = []
  distVisible.value = true
}
async function submitDistribute() {
  if (!distProduct.value) return
  if (!distStoreIds.value.length) {
    ElMessage.warning('请选择至少一家门店')
    return
  }
  saving.value = true
  try {
    const r = await distributeProduct(distProduct.value.id, distStoreIds.value)
    const failText = r.failed.length
      ? `；失败 ${r.failed.length} 家：` + r.failed.map((f) => `${f.id}(${f.reason})`).join('、')
      : ''
    ElMessage.success(`下发完成：新增 ${r.created} 家，跳过 ${r.skipped} 家${failText}`)
    distVisible.value = false
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    saving.value = false
  }
}

onMounted(async () => {
  try {
    categoryOptions.value = flatten(await categoryTree())
  } catch {
    categoryOptions.value = []
  }
  try {
    stores.value = await listStores()
  } catch {
    stores.value = []
  }
  load()
})
</script>

<style scoped>
.sku-row {
  display: flex;
  gap: 10px;
  align-items: center;
  margin-bottom: 8px;
}
</style>
