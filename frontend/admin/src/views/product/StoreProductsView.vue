<template>
  <div class="page">
    <div class="page-card">
      <div class="toolbar">
        <span class="label">门店</span>
        <el-select v-if="stores.length>1" v-model="storeId" style="width: 220px" placeholder="选择门店" @change="load">
          <el-option v-for="s in stores" :key="s.id" :label="`${s.name}（${s.id}）`" :value="s.id" />
        </el-select>
        <span v-else>{{ stores[0]?.name || '未分配门店' }}</span>
        <el-input v-model="keyword" placeholder="商品名称" clearable style="width: 180px" @keyup.enter="load" />
        <el-select v-model="status" placeholder="门店状态" clearable style="width: 130px" @change="load">
          <el-option label="已上架" :value="1" />
          <el-option label="已下架" :value="0" />
        </el-select>
        <el-button type="primary" @click="load">查询</el-button>
        <el-button v-if="storeId && auth.can('product:store:write') && auth.profile?.dataScope!=='BRAND' && auth.profile?.tenantMode!=='SINGLE'" type="primary" @click="newLocal">新建本店商品</el-button>
        <div class="spacer"></div>
        <span class="muted">共 {{ list.length }} 款 · 优先使用门店规格价，其次为门店统一价、默认规格价和建议价</span>
      </div>

      <el-table :data="list" v-loading="loading">
        <el-table-column prop="productId" label="ID" width="70" />
        <el-table-column prop="productName" label="商品" min-width="150" />
        <el-table-column prop="spec" label="规格" width="100">
          <template #default="{ row }">{{ row.spec || '-' }}</template>
        </el-table-column>
        <el-table-column label="来源" width="90">
          <template #default="{ row }">
            <el-tag size="small" :type="row.source === 'STORE' ? 'warning' : 'info'">{{ row.source }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="建议 / 门店价" width="120">
          <template #default="{ row }">
            <span class="muted">¥{{ row.suggestPrice }}</span>
            <div v-if="row.salePrice" class="muted">门店 ¥{{ row.salePrice }}</div>
          </template>
        </el-table-column>
        <el-table-column label="生效价" width="140">
          <template #default="{ row }">
            <span class="money">¥{{ row.effectivePrice }}</span>
            <el-tag size="small" :type="priceSourceType(row.priceSource)" style="margin-left: 6px">
              {{ sourceName(row.priceSource) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="会员折扣" width="90">
          <template #default="{ row }">
            <el-tag size="small" :type="row.joinMemberDiscount ? 'success' : 'info'">
              {{ row.joinMemberDiscount ? '参与' : '不参与' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="共享库存" width="104">
          <template #default="{row}">
            <span :class="{ low: row.stock <= 5 }">{{ row.stock }}</span>
            <div class="muted" v-if="row.variants?.length">{{ row.variants.length }} 个规格</div>
          </template>
        </el-table-column>
        <el-table-column label="门店状态" width="100">
          <template #default="{ row }">
            <el-tag size="small" :type="row.storeStatus === 1 ? 'success' : 'info'">
              {{ row.storeStatus === 1 ? '已上架' : '已下架' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column v-if="auth.can('product:store:write')" label="操作" width="316" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="editLocal(row)">门店设置</el-button>
            <el-button v-if="row.variants?.length" link type="primary" @click="openVariants(row)">规格价库存</el-button>
            <el-button link type="primary" @click="openPrice(row)">改价</el-button>
            <el-button link :type="row.storeStatus === 1 ? 'warning' : 'success'" @click="toggleStatus(row)">
              {{ row.storeStatus === 1 ? '下架' : '上架' }}
            </el-button>
            <el-button link type="primary" @click="openStock(row)">改库存</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <CatalogEditor v-if="creatingAt" :store-id="creatingAt" :copy="false" :initial-skus="[]" :categories="categories"
      @close="creatingAt=undefined" @saved="created" />
    <el-dialog v-model="localVisible" title="门店商品设置" width="min(480px, 94vw)">
      <p class="muted">默认名称 · {{ localRow?.defaultName }}</p>
      <el-form label-position="top">
        <el-form-item label="门店显示名称">
          <el-input v-model.trim="localName" maxlength="64" clearable placeholder="留空跟随默认名称" />
        </el-form-item>
        <el-form-item label="本店菜单分类">
          <el-select v-model="localCategory" clearable filterable allow-create default-first-option placeholder="选择或输入分类，留空跟随默认">
            <el-option v-for="c in localCategories" :key="c" :label="c" :value="c" />
          </el-select>
        </el-form-item>
        <el-form-item label="售卖时段">
          <el-radio-group v-model="mode">
            <el-radio-button value="">跟随默认</el-radio-button>
            <el-radio-button value="ALL">全天</el-radio-button>
            <el-radio-button value="custom">自定义</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-if="mode==='custom'" label="结束早于开始时按跨天处理">
          <input type="time" v-model="start" /> 至 <input type="time" v-model="end" />
        </el-form-item>
      </el-form>
      <p>仅修改当前门店。自定义项将保留，其他项自动同步。</p>
      <template #footer>
        <el-button @click="localName='';localCategory='';mode=''">三项恢复默认</el-button>
        <el-button type="primary" :loading="saving" @click="saveLocal">保存</el-button>
      </template>
    </el-dialog>
    <el-dialog :model-value="!!variantTarget" title="门店规格价与库存" width="600px" @close="variantTarget=undefined">
      <h3>{{ variantTarget?.productName }}</h3>
      <p>留空时跟随门店定价或共享库存。独立库存单独盘点，不会从共享库存自动划拨。库存为 0 时该规格售罄。</p>
      <div v-for="v in variantTarget?.variants" :key="v.skuId" class="variant">
        <b>{{ v.name }}</b>
        <span class="muted">默认 ¥{{ v.basePrice }}</span>
        <label>独立价格<el-input-number v-model="v.price" :min="0" :max="999999" :precision="2" :controls="false" placeholder="跟随默认" /></label>
        <label>独立库存<el-input-number v-model="v.stock" :min="0" :max="999999" :precision="0" :controls="false" placeholder="共享" /></label>
        <el-button type="primary" :loading="saving" @click="saveVariant(v)">保存</el-button>
      </div>
    </el-dialog>

    <el-dialog v-model="priceVisible" title="门店改价" width="460px">
      <el-form label-width="100px">
        <el-form-item label="商品">
          {{ priceTarget?.productName }}（{{ priceTarget?.productId }}）
          <span class="muted">当前生效价 ¥{{ priceTarget?.effectivePrice }}</span>
        </el-form-item>
        <el-form-item label="门店售价">
          <el-input-number v-model="priceForm.salePrice" :min="0.01" :max="99999" :precision="2" :step="1" />
        </el-form-item>
        <el-form-item label="覆盖生效">
          <el-switch v-model="priceForm.override" active-text="统一改价" inactive-text="跟随默认" />
          <div class="form-tip">开启后生效价取门店售价；关闭保存后生效价回到 SKU 价 / 建议价。</div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="priceVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submitPrice">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="stockVisible" title="调整门店库存" width="420px">
      <el-form label-width="100px">
        <el-form-item label="商品">
          {{ stockTarget?.productName }}（当前库存 {{ stockTarget?.stock }}）
        </el-form-item>
        <el-form-item label="库存数量">
          <el-input-number v-model="stockValue" :min="0" :max="999999" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="stockVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submitStock">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed,onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { listStores } from '@/api/org'
import {
  listStoreProducts,
  setStoreStock,
  updateStorePrice,
  updateStoreVariant,
  updateStoreProductStatus
} from '@/api/product'
import { errMsg, put } from '@/api/request'
import { useAuthStore } from '@/stores/auth'
import type { StoreVariant, StoreProductVO, StoreVO } from '@/types'

const auth = useAuthStore()
const stores = ref<StoreVO[]>([])
const storeId = ref<number | undefined>(undefined)
const keyword = ref('')
const status = ref<number | undefined>(undefined)
const list = ref<StoreProductVO[]>([])
const loading = ref(false)
const saving = ref(false)

function priceSourceType(s: string): 'warning' | 'success' | 'info' {
  if (s === 'OVERRIDE') return 'warning'
  if (s === 'SKU') return 'success'
  return 'info'
}

async function load() {
  if (!storeId.value) return
  loading.value = true
  try {
    const params: Record<string, unknown> = {}
    if (keyword.value) params.keyword = keyword.value
    if (status.value !== undefined) params.status = status.value
    list.value = await listStoreProducts(storeId.value, params)
  } finally {
    loading.value = false
  }
}

const variantTarget = ref<StoreProductVO>()
function sourceName(s:string) {
  return ({STORE_SKU:'规格改价',OVERRIDE:'统一改价',SKU:'规格价',SUGGEST:'建议价'} as Record<string,string>)[s] || s
}
function openVariants(row:StoreProductVO) {
  variantTarget.value = JSON.parse(JSON.stringify(row))
}
async function saveVariant(v:StoreVariant) {
  if (!storeId.value || !variantTarget.value) return
  const id = variantTarget.value.productId
  const prev = list.value.find(p=>p.productId===id)?.variants?.find(s=>s.skuId===v.skuId)
  saving.value = true
  try {
    await updateStoreVariant(storeId.value,id,{ skuId:v.skuId,price:v.price ?? null,stock:v.stock ?? null,previousStock:prev?.stock ?? null })
    ElMessage.success('规格已更新')
    await load()
  } catch(e) {
    ElMessage.error(errMsg(e))
    variantTarget.value=undefined
    await load()
  } finally { saving.value=false }
}

import CatalogEditor from './CatalogEditor.vue'
import { categoryTree } from '@/api/product'
import type { CategoryNode } from '@/types'
const creatingAt = ref<number>()
const categories = ref<{id:number;label:string}[]>([])
function flattenCategories(nodes: CategoryNode[],prefix='') {
  for(const node of nodes) {
    categories.value.push({id:node.id,label:prefix+node.name})
    if(node.children) flattenCategories(node.children,prefix+'— ')
  }
}
async function newLocal() {
  categories.value = []
  if(auth.can('product:category:list')) flattenCategories(await categoryTree())
  creatingAt.value = storeId.value
}
async function created() {
  creatingAt.value = undefined
  keyword.value = ''
  status.value = undefined
  await load()
  ElMessage.success('本店商品已创建，请设置库存')
}
const localVisible = ref(false)
const localRow = ref<StoreProductVO>()
const localCategory = ref('')
const localCategories = computed(()=>Array.from(new Set(list.value.map(p=>p.localCategory || '').filter(Boolean))))
const localName = ref(''), mode = ref(''), start = ref(''), end = ref('')
function editLocal(row: StoreProductVO) {
  localRow.value = row
  localCategory.value = row.localCategory || ''
  localName.value = row.localName || ''
  const hours = row.localHours || ''
  mode.value = hours.includes('-') ? 'custom' : hours
  start.value = mode.value === 'custom' ? hours.slice(0,5) : '09:00'
  end.value = mode.value === 'custom' ? hours.slice(6) : '21:00'
  localVisible.value = true
}
async function saveLocal() {
  if (!localRow.value || !storeId.value) return
  if (mode.value === 'custom' && (!start.value || !end.value || start.value === end.value))
    return ElMessage.warning('请选择不同的开始和结束时间')
  saving.value = true
  try {
    await put('/product/stores/'+storeId.value+'/products/'+localRow.value.productId+'/settings',{
      localName: localName.value, localCategory:localCategory.value || '', localHours: mode.value === 'custom' ? start.value+'-'+end.value : mode.value
    })
    localVisible.value = false
    ElMessage.success('门店设置已保存')
    await load()
  } catch(e) { ElMessage.error(errMsg(e)) }
  finally { saving.value = false }
}
const priceVisible = ref(false)
const priceTarget = ref<StoreProductVO | null>(null)
const priceForm = reactive({ salePrice: 0, override: true })

function openPrice(row: StoreProductVO) {
  priceTarget.value = row
  priceForm.salePrice = Number(row.effectivePrice)
  priceForm.override = !!row.priceOverride
  if (row.priceOverride && row.salePrice) priceForm.salePrice = Number(row.salePrice)
  priceVisible.value = true
}

async function submitPrice() {
  if (!priceTarget.value || !storeId.value) return
  saving.value = true
  try {
    await updateStorePrice(storeId.value, priceTarget.value.productId, {
      salePrice: priceForm.salePrice,
      override: priceForm.override
    })
    ElMessage.success('改价成功')
    priceVisible.value = false
    load()
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    saving.value = false
  }
}

async function toggleStatus(row: StoreProductVO) {
  if (!storeId.value) return
  const next = row.storeStatus === 1 ? 0 : 1
  try {
    await ElMessageBox.confirm(
      `确认${next === 1 ? '上架' : '下架'}商品「${row.productName}」？`,
      '提示',
      { type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await updateStoreProductStatus(storeId.value, row.productId, next)
    ElMessage.success(next === 1 ? '已上架' : '已下架')
    load()
  } catch (e) {
    ElMessage.error(errMsg(e))
  }
}

const stockVisible = ref(false)
const stockTarget = ref<StoreProductVO | null>(null)
const stockValue = ref(0)

function openStock(row: StoreProductVO) {
  stockTarget.value = row
  stockValue.value = row.stock
  stockVisible.value = true
}

async function submitStock() {
  if (!stockTarget.value || !storeId.value) return
  saving.value = true
  try {
    await setStoreStock(storeId.value, stockTarget.value.productId, stockValue.value)
    ElMessage.success('库存已更新')
    stockVisible.value = false
    load()
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    saving.value = false
  }
}

onMounted(async () => {
  try {
    stores.value = await listStores()
  } catch {
    stores.value = []
  }
  if (stores.value.length) {
    const preferred = stores.value.find((s) => s.id === 101) || stores.value[0]
    storeId.value = preferred.id
    await load()
  }
})

</script>

<style scoped>
.variant { display:flex; align-items:center; flex-wrap:wrap; gap:10px; padding:14px 0; border-top:1px solid var(--app-border); }
.variant label { display:grid; gap:6px; font-size:12px; }
.variant b { flex:1; min-width:70px; }
.variant .el-input-number { width:112px; }
.low { color:var(--app-danger); font-weight:600; }
</style>

<style scoped>
.label {
  font-size: 13px;
  color: var(--app-text-secondary);
}
</style>
