<template>
  <div class="page">
    <header class="catalog-heading">
      <div><h2>商品库</h2><span class="muted">符合当前筛选的商品共 {{ total }} 款</span></div>
      <div class="toolbar">
        <el-button v-if="canManage" @click="priceLogs">调价记录</el-button>
        <el-button :disabled="!list.length" @click="exportPage">导出本页</el-button>
        <el-button v-if="canManage" @click="importVisible=true">批量导入</el-button>
        <el-button v-if="canManage" type="primary" @click="openCreate">＋ {{ single ? '新建商品' : '新建连锁商品' }}</el-button>
      </div>
    </header>
    <div class="page-card">
      <div class="toolbar">
        <el-input
          v-model="query.keyword"
          placeholder="名称或编码"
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
        <el-select v-model="query.source" :placeholder="single ? '本店商品' : '连锁商品'" style="width: 130px" @change="reload">
          <el-option :label="single ? '本店商品' : '连锁商品'" value="CHAIN" />
          <el-option label="门店自建" value="STORE" />
        </el-select>
        <el-button type="primary" @click="reload">查询</el-button>
        <div class="spacer"></div>
        <el-radio-group v-model="mode" size="small">
          <el-radio-button value="table">列表</el-radio-button>
          <el-radio-button value="cards">图册</el-radio-button>
        </el-radio-group>
      </div>

      <div v-if="selected.length && mode==='table'" class="batch">
        已选择 {{ selected.length }} 款
        <el-button size="small" @click="openPrices">批量调价</el-button>
        <el-button size="small" @click="batch(1)" :loading="saving">批量上架</el-button>
        <el-button size="small" @click="batch(0)" :loading="saving">批量停售</el-button>
      </div>
      <section v-if="mode === 'cards'" class="gallery" v-loading="loading">
        <article v-for="p in list" :key="p.id">
          <img v-if="p.image" :src="p.image" alt="" />
          <div v-else-if="menuArt(p.name)" class="art-bg"><span class="dish-art" :style="menuArt(p.name)"></span></div>
          <b v-else>{{ p.name.slice(0,1) }}</b>
          <div class="info">
            <div class="muted">{{ categoryName(p.categoryId) }} · {{ p.status ? '在售' : '停售' }}</div>
            <h3>{{ p.name }}</h3>
            <span class="money">¥{{ p.suggestPrice }}</span> / {{ p.unit }}
            <p>{{ p.menuRules?.description || (p.spec !== p.unit ? p.spec : '') }}</p>
            <el-tag v-for="t in p.menuRules?.tags" :key="t" size="small">{{ t }}</el-tag>
            <div v-if="canManage && p.source==='CHAIN'" class="actions">
              <el-button link type="primary" @click="openEdit(p)">编辑</el-button>
              <el-button link type="primary" @click="openEdit(p,true)">复制</el-button>
              <el-button v-if="!single" link type="primary" @click="openDistribute(p)" :disabled="!p.status">铺货</el-button>
            </div>
          </div>
        </article>
        <el-empty v-if="!list.length && !loading" description="暂无商品" />
      </section>
      <el-table v-else :data="list" v-loading="loading" @selection-change="onSelection">
        <el-table-column v-if="canManage && query.source!=='STORE'" type="selection" width="44" />
        <el-table-column label="商品名称" min-width="200">
          <template #default="{ row }">
            <div class="product-summary">
              <img v-if="row.image" :src="row.image" alt="" />
              <span v-else-if="menuArt(row.name)" class="dish-art" :style="menuArt(row.name)"></span>
              <b v-else>{{ row.name?.slice(0,1) }}</b>
              <div>{{ row.name }}<div class="muted">{{ row.itemCode || "ID " + row.id }}</div></div>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="售卖时段" width="120">
          <template #default="{row}">{{ row.menuRules?.start ? row.menuRules.start + '–' + row.menuRules.end : '全天' }}</template>
        </el-table-column>
        <el-table-column label="规格 / 单位" width="110">
          <template #default="{ row }">
            {{ row.spec || '-' }} <span class="muted">/ {{ row.unit || '-' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="分类" width="120">
          <template #default="{ row }">{{ categoryName(row.categoryId) }}</template>
        </el-table-column>
        <el-table-column label="来源" width="100">
          <template #default="{ row }">
            <el-tag size="small" :type="row.source === 'CHAIN' ? 'info' : 'warning'">{{ row.source === 'CHAIN' ? (single ? '本店商品' : '连锁商品') : '门店自建' }}</el-tag>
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
            <template v-if="canManage && row.source==='CHAIN'">
              <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
              <el-button link type="primary" @click="openEdit(row,true)">复制</el-button>
            </template>
            <el-button link type="primary" @click="openSkus(row)">SKU</el-button>
            <el-button
              v-if="!single && canManage && row.source === 'CHAIN'"
              link
              type="primary"
              :disabled="row.status !== 1"
              @click="openDistribute(row)"
            >
              铺货
            </el-button>
            <el-button
              v-if="canManage && row.source === 'CHAIN'"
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

    <el-dialog v-model="importVisible" :title="single ? '批量新建商品' : '批量新建连锁商品'" width="660px" :close-on-click-modal="false">
      <p>从 Excel 复制以下五列，粘贴到这里。每行一款，最多 50 款。请勿包含表头。{{ single ? '导入后自动加入本店，请设置库存。' : '导入后需要另行铺货。' }}</p>
      <p><b>编码　商品名称　单位　建议价　参考成本（可选）</b></p>
      <el-input type="textarea" v-model="paste" :rows="7" :disabled="saving" placeholder="请粘贴用制表符分隔的单元格" />
      <div class="muted">{{ lines.length }} 行待导入。已成功的行会移除，仅保留失败行。</div>
      <template #footer>
        <el-button @click="importVisible=false">关闭</el-button>
        <el-button type="primary" :disabled="!lines.length" :loading="saving" @click="importRows">确认新建</el-button>
      </template>
    </el-dialog>

    <CatalogEditor v-if="formVisible" :product="current" :copy="copying" :initial-skus="initialSkus"
      :categories="categoryOptions" @close="formVisible=false" @saved="formVisible=false;reload()" />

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
        <el-table-column v-if="canManage && skuProduct?.source==='CHAIN'" label="操作" width="100">
          <template #default="{ row }">
            <el-button link type="primary" @click="openSkuForm(row)">编辑</el-button>
          </template>
        </el-table-column>
      </el-table>

      <template v-if="canManage && skuProduct?.source==='CHAIN'">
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
      </template>
    </el-dialog>

    <el-dialog v-model="pricesOpen" width="min(670px,96vw)" title="批量调整建议价">
      <p>只修改建议价。规格价格和门店独立价格保持不变。</p>
      <div class="toolbar">
        <span>按原价百分比</span>
        <el-input-number v-model="rate" :min="1" :max="300" :precision="0" />
        <el-button @click="applyRate">填入新价</el-button>
      </div>
      <el-table :data="adjustments" max-height="360">
        <el-table-column label="商品" prop="name"/>
        <el-table-column label="原价" prop="before" width="90"/>
        <el-table-column label="新价" width="190"><template #default="{row}">
          <el-input-number v-model="row.after" :precision="2" :min="0.01" :max="999999.99" :controls="false"/>
        </template></el-table-column>
      </el-table>
      <template #footer><el-button type="primary" :loading="saving" @click="submitPrices">确认调价</el-button></template>
    </el-dialog>
    <el-drawer v-model="logsOpen" title="最近 100 条批量调价记录" size="min(720px,100vw)">
      <el-table :data="logs">
        <el-table-column label="商品" prop="name" min-width="140"/>
        <el-table-column label="原价" prop="old_price" width="85"/>
        <el-table-column label="新价" prop="new_price" width="85"/>
        <el-table-column label="操作人" prop="operator_id" width="75"/>
        <el-table-column label="时间" prop="created_at" min-width="154"/>
      </el-table>
    </el-drawer>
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
.catalog-heading,.batch { display:flex; align-items:center; gap:12px; margin-bottom:18px; flex-wrap:wrap; }
.catalog-heading { justify-content:space-between; }
.catalog-heading .toolbar { margin-bottom:0; }
.catalog-heading h2 { margin:0 0 5px; font-size:22px; }
.batch { padding:10px 14px; background:var(--app-sidebar-active); color:var(--app-primary); font-size:13px; border-radius:12px; }
.gallery { display:grid; grid-template-columns:repeat(auto-fill,minmax(min(100%,208px),1fr)); gap:16px; }
.gallery article { overflow:hidden; border-radius:14px; border:1px solid var(--app-border); }
.gallery .art-bg { background:#fff4e1; padding:8px; }
.dish-art { display:block; aspect-ratio:1; flex:none; }
.gallery .dish-art { margin:auto; width:min(100%,139px); }
.gallery article { transition:box-shadow .18s; }
.gallery article:hover { box-shadow:var(--app-shadow-hover); }
.gallery img,.gallery b { display:grid; place-items:center; width:100%; height:155px; object-fit:cover; background:linear-gradient(120deg,#fff1cf,#ffebdf); color:var(--app-primary); font: bold 46px var(--app-font-display); }
.info { padding:16px; font-size:13px; }
.info p,.info h3 { overflow:hidden; white-space:nowrap; text-overflow:ellipsis; margin:10px 0; }
.info p { color:var(--app-text-secondary); min-height:1.4em; }
.actions { padding-top:10px; }
.product-summary img, .product-summary .dish-art { width:46px; height:46px; object-fit:cover; border-radius:10px; }
.product-summary b { display:grid; place-items:center; flex:none; width:40px; height:40px; border-radius:12px; background:#fff0e5; color:var(--app-primary-strong); font: bold 19px var(--app-font-display); }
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

  updateProductStatus,
  updateSku
} from '@/api/product'
import { listStores } from '@/api/org'
import { get,post,errMsg } from '@/api/request'
import type { CategoryNode, ProdProduct, ProdSku, StoreVO } from '@/types'

import { menuArt } from '../../../../shared/menuArt'
import { exportCsv } from './csv'
import CatalogEditor from './CatalogEditor.vue'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const single = computed(() => auth.profile?.tenantMode === 'SINGLE')
const canManage = computed(() => auth.can('product:product:write') && auth.profile?.dataScope === 'ALL')
const query = reactive({
  pageNum: 1,
  pageSize: 10,
  keyword: '',
  categoryId: undefined as number | undefined,
  status: undefined as number | undefined,
  source: 'CHAIN'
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

const importVisible=ref(false)
const paste=ref('')
const lines=computed(()=>paste.value.split(/\r?\n/).filter(s=>s.trim()))
async function importRows(){
  if (lines.value.length>50) return ElMessage.warning('每次最多 50 款')
  const parsed=lines.value.map(s=>s.split('\t').map(value=>value.trim()))
  const price=/^\d{1,5}(\.\d{1,2})?$/
  const bad=parsed.findIndex(a=>a.length<4 || a.length>5 || !a[1] || a[0].length>48 || a[1].length>64 ||
    !a[2] || a[2].length>12 || !price.test(a[3]) || (!!a[4] && !price.test(a[4])))
  if (bad>=0) return ElMessage.warning('请检查第 '+(bad+1)+' 行的名称、单位和价格')
  const failures:string[]=[]
  saving.value=true
  try {
    for (const values of parsed) {
      const [itemCode,name,unit,suggestPrice,costPrice]=values
      try { await createProduct({itemCode,name,unit,suggestPrice,costPrice:costPrice || undefined}) }
      catch { failures.push(values.join('\t')) }
    }
    paste.value=failures.join('\n')
    if (failures.length) ElMessage.warning('有 '+failures.length+' 行未确认成功，请核对商品库后再试')
    else { ElMessage.success('已导入 '+parsed.length+' 款商品'); importVisible.value=false }
    query.source='CHAIN'
    reload()
  } finally { saving.value=false }
}
function exportPage(){
  exportCsv('商品库-第'+query.pageNum+'页',[
    ['编码','商品名称','单位','建议价','参考成本','分类','状态','商品ID'],
    ...list.value.map(p=>[p.itemCode||'',p.name,p.unit||'',p.suggestPrice,p.costPrice??'',categoryName(p.categoryId),p.status?'在售':'停售',p.id])
  ])
}
const formVisible = ref(false)
const current = ref<ProdProduct>()
const initialSkus = ref<ProdSku[]>([])
const copying = ref(false)
const mode = ref('table')
const selected = ref<ProdProduct[]>([])
const rate=ref(100), pricesOpen=ref(false),logsOpen=ref(false)
const logs=ref<Record<string,unknown>[]>([])
const adjustments=ref<{name:string;id:number;before:number;after:number}[]>([])
function openPrices(){
  rate.value=100
  adjustments.value=selected.value.map(p=>({name:p.name,id:p.id,before:Number(p.suggestPrice),after:Number(p.suggestPrice)}))
  pricesOpen.value=true
}
function applyRate(){
  if(!rate.value)return
  adjustments.value.forEach(p=>p.after=Math.round(Math.round(p.before*100)*rate.value/100)/100)
}
async function priceLogs(){
  logs.value=await get('/product/menus/prices')
  logsOpen.value=true
}
async function submitPrices(){
  const items=adjustments.value.filter(p=>p.after!==p.before)
  if(!items.length || items.some(p=>!p.after || p.after>999999.99))return ElMessage.warning('请填写有效的新价')
  if(!await ElMessageBox.confirm('确认修改 '+items.length+' 款商品的建议价？').then(()=>true,()=>false))return
  saving.value=true
  try{
    await post('/product/menus/prices',items.map(({id,before,after})=>({id,before,after})))
    pricesOpen.value=false
    await load()
    ElMessage.success('已调价')
  }finally{saving.value=false}
}
function onSelection(rows:ProdProduct[]) { selected.value = rows }
function openCreate() {
  current.value = undefined
  copying.value = false
  initialSkus.value = []
  formVisible.value = true
}
async function openEdit(row:ProdProduct, copy=false) {
  const detail = await getProduct(row.id)
  current.value = detail.product
  initialSkus.value = detail.skus || []
  copying.value = copy
  formVisible.value = true
}
async function batch(status:number) {
  const rows = selected.value.filter(p => p.status !== status && p.source === 'CHAIN')
  if (!rows.length) return ElMessage.info('所选商品已经是目标状态')
  try {
    await ElMessageBox.confirm('确认' + (status ? '上架' : '停售') + ' ' + rows.length + ' 款商品？', '批量修改')
  } catch { return }
  saving.value = true
  const failures:string[] = []
  try {
    for (const row of rows) {
      try { await updateProductStatus(row.id,status) } catch { failures.push(row.name) }
    }
    if (failures.length) ElMessage.warning('以下商品修改失败：' + failures.join('、'))
    else ElMessage.success('已更新 ' + rows.length + ' 款商品')
    await load()
  } finally { saving.value = false }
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
