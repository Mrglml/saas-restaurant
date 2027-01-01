<template>
  <div class="page supply" v-loading="loading">
    <header>
      <div><small>商品中心 / 原料管理</small><h2>供应链与库存中心</h2></div>
      <el-select v-model="store" filterable placeholder="选择门店" :disabled="saving" @change="switchStore">
        <el-option v-for="s in shops" :key="s.id" :label="s.name" :value="s.id"/>
      </el-select>
      <el-button :disabled="saving" @click="load">刷新</el-button>
      <el-button type="primary" :disabled="!ready || !materials.length || !enabled.length" @click="move('BUY')">零星入库</el-button>
    </header>
    <el-alert v-if="failed" title="加载失败，请刷新后再操作" type="error" :closable="false"/>
    <el-empty v-else-if="!store" description="暂无授权门店"/>
    <template v-if="ready">
      <div class="stats">
        <section class="page-card value">库存估值<strong>¥{{ value }}</strong><span>按本店移动加权均价</span></section>
        <section class="page-card">原材料<strong>{{ materials.length }} 种</strong><span>已入库 {{ stocked }} 种</span></section>
        <section class="page-card">安全库存预警<strong :class="{warn:low}">{{ low }} 种</strong><el-button link type="primary" @click="tab='原料库存';only=true;query=''">查看待补货 →</el-button></section>
        <section class="page-card">菜品配方<strong>{{ configured }} / {{ products.length }}</strong><span>已配置 / 本店商品</span></section>
      </div>
      <section class="page-card">
        <el-tabs v-model="tab" @tab-change="query=''">
          <el-tab-pane v-for="k in ['采购工作台','原料库存','供应商','菜品配方','出入库流水']" :key="k" :name="k" :label="k"/>
        </el-tabs>
        <PurchaseDesk v-if="store" v-show="tab==='采购工作台'" :key="store" :store="store" :store-name="storeName"
          :suppliers="enabled" :configured="configured" :manage="manage" :revision="revision"
          @setup="setup" @refresh="load" @saving="saving=$event"/>
        <header v-if="tab!=='采购工作台'" class="tools">
          <el-input v-if="tab!=='出入库流水'" v-model="query" placeholder="搜索名称" clearable/>
          <el-select v-else v-model="materialFilter" filterable clearable placeholder="全部原料" @change="loadFlows(false)">
            <el-option v-for="m in materials" :key="m.id" :value="m.id" :label="m.name+' / '+m.unit"/>
          </el-select>
          <el-switch v-if="tab==='原料库存'" v-model="only" active-text="仅看预警"/>
          <el-button v-if="manage && tab==='原料库存'" @click="catalog(false)">新增原料</el-button>
          <el-button v-if="manage && tab==='供应商'" @click="catalog(true)">新增供应商</el-button>
        </header>
        <template v-if="tab==='原料库存'">
          <p v-if="!materials.length || !enabled.length">{{ manage?'先建原料和供应商档案，再选择门店采购入库。':'请联系总部建立原料和供应商档案。' }}</p>
          <el-table :data="materials.filter(m=>match(m)&&(!only||warning(m)))" max-height="560">
            <el-table-column label="原料" min-width="145"><template #default="{row}"><b>{{ row.name }}</b> / {{ row.unit }}</template></el-table-column>
            <el-table-column label="可用库存" min-width="115"><template #default="{row}"><b :class="{warn:warning(row)}">{{ Number(row.qty) }}</b> {{ warning(row)?' · 待补':'' }}</template></el-table-column>
            <el-table-column label="安全库存" width="108"><template #default="{row}"><el-button link type="primary" @click="move('MIN',row)">{{ Number(row.minimum)||'设置' }}</el-button></template></el-table-column>
            <el-table-column label="平均单价" min-width="105"><template #default="{row}">{{ row.avg_cost==null?'—':'¥'+Number(row.avg_cost) }}</template></el-table-column>
            <el-table-column label="库存金额" min-width="105"><template #default="{row}">¥{{ (row.qty*row.avg_cost).toFixed(2) }}</template></el-table-column>
            <el-table-column label="库存操作" min-width="280"><template #default="{row}">
              <el-button link type="primary" :disabled="!enabled.length" @click="move('BUY',row)">入库</el-button>
              <el-button link :disabled="row.avg_cost==null" @click="move('COUNT',row)">盘点</el-button>
              <el-button link :disabled="!Number(row.qty)||shops.length<2" @click="move('TRANSFER',row)">调拨</el-button>
              <el-button link type="danger" :disabled="!Number(row.qty)" @click="move('WASTE',row)">报损</el-button>
              <el-button link v-if="manage" @click="catalog(false,row)">编辑</el-button>
            </template></el-table-column>
          </el-table>
          <p>安全库存设为 0 时关闭预警。盘点请填写扣除待付款订单预占量后的可用库存。</p>
        </template>
        <template v-if="tab==='供应商'">
          <el-table :data="suppliers.filter(match)">
            <el-table-column prop="name" label="供应商" min-width="160"/>
            <el-table-column prop="contact" label="联系方式" min-width="160"/>
            <el-table-column label="采购状态"><template #default="{row}">{{ row.enabled?'可采购':'已停用' }}</template></el-table-column>
            <el-table-column v-if="manage" label="操作"><template #default="{row}"><el-button link type="primary" @click="catalog(true,row)">编辑</el-button></template></el-table-column>
          </el-table>
        </template>
        <template v-if="tab==='菜品配方'">
          <p>本店每份商品的原料用量，各规格共用。套餐主品和子品分别扣料，请勿重复配置。保存后新订单按配方预扣原料，未配置的商品继续使用原库存规则。</p>
          <el-table :data="products.filter(match)" max-height="560">
            <el-table-column prop="name" label="门店商品" min-width="145"/>
            <el-table-column label="每份用料" min-width="220"><template #default="{row}">{{ parts(row.id).map(describe).join('、')||'未配置' }}</template></el-table-column>
            <el-table-column label="原料成本" min-width="115"><template #default="{row}">{{ cost(parts(row.id)) }}</template></el-table-column>
            <el-table-column label="操作" width="105" fixed="right"><template #default="{row}"><el-button link type="primary" @click="recipe(row)">编辑配方</el-button></template></el-table-column>
          </el-table>
        </template>
        <template v-if="tab==='出入库流水'">
          <el-table :data="flows" max-height="560">
            <el-table-column prop="created_at" label="时间" width="178"/>
            <el-table-column label="类型" width="110"><template #default="{row}">{{ names[row.kind] }}</template></el-table-column>
            <el-table-column label="原料" min-width="140"><template #default="{row}">{{ byId(row.material_id)?.name }} / {{ byId(row.material_id)?.unit }}</template></el-table-column>
            <el-table-column label="数量变化" width="105"><template #default="{row}"><b :class="{warn:row.delta<0}">{{ row.delta>0?'+':'' }}{{ Number(row.delta) }}</b></template></el-table-column>
            <el-table-column prop="after_qty" label="结余" width="110"/>
            <el-table-column prop="unit_cost" label="单价" width="110"/>
            <el-table-column label="来源 / 去向" min-width="140"><template #default="{row}">{{ supplierName(row) }}</template></el-table-column>
            <el-table-column prop="ref_no" label="单据号" min-width="220"/>
            <el-table-column label="操作人" width="92"><template #default="{row}">{{ row.actor||'系统' }}</template></el-table-column>
            <el-table-column prop="note" label="备注" min-width="180"/>
          </el-table>
          <el-button v-if="more" :loading="fetching" @click="loadFlows(true)">加载更早记录</el-button>
        </template>
      </section>
    </template>
    <el-dialog v-model="showCatalog" :title="isSupplier?'供应商档案':'原料档案'" width="min(430px,94%)">
      <p>同一租户的门店共用此档案。</p>
      <label>名称<el-input v-model="file.name" maxlength="64"/></label>
      <template v-if="isSupplier">
        <label>联系方式<el-input v-model="file.contact" maxlength="80"/></label>
        <el-switch v-if="file.id" v-model="file.enabled" active-text="允许采购"/>
      </template>
      <label v-else>计量单位（创建后不可修改）<el-input v-model="file.unit" :disabled="!!file.id" placeholder="例如 千克、升、个" maxlength="12"/></label>
      <template #footer><el-button type="primary" :loading="saving" @click="saveCatalog">保存档案</el-button></template>
    </el-dialog>
    <el-dialog v-model="showMove" :title="names[form.kind]+' · '+storeName" width="min(490px,94%)" :close-on-click-modal="false">
      <p v-if="form.kind==='BUY'">仅用于没有采购单的现货。已有采购单请从采购工作台验收，避免重复入库。</p>
      <label>原料<el-select v-model="form.material" filterable :disabled="form.kind!=='BUY'">
        <el-option v-for="m in materials" :key="m.id" :value="m.id" :label="m.name+' / '+m.unit"/>
      </el-select></label>
      <template v-if="form.kind==='BUY'">
        <label>供应商<el-select v-model="form.supplier" filterable><el-option v-for="s in enabled" :key="s.id" :value="s.id" :label="s.name"/></el-select></label>
        <label>采购单价（元 / {{ current?.unit }}）<el-input-number v-model="form.price" :min="0" :precision="6" :controls="false"/></label>
      </template>
      <label v-if="form.kind==='TRANSFER'">调入门店<el-select v-model="form.target" filterable><el-option v-for="s in shops.filter(x=>x.id!==store)" :key="s.id" :value="s.id" :label="s.name"/></el-select></label>
      <label>{{ form.kind==='COUNT'?'实盘可用数量':form.kind==='MIN'?'预警线':'数量' }}（{{ current?.unit }}）<el-input-number v-model="form.qty" :precision="3" :min="0" :controls="false"/></label>
      <p v-if="current">当前可用 {{ Number(current.qty) }} {{ current.unit }}
        <b v-if="form.kind==='BUY'">　采购金额 ¥{{ ((form.qty||0)*(form.price||0)).toFixed(2) }}</b>
        <b v-if="form.kind==='COUNT' && form.qty!=null">　盘盈亏 {{ (form.qty-current.qty).toFixed(3) }}</b>
      </p>
      <label v-if="form.kind!=='MIN'">备注<el-input v-model="form.note" maxlength="160" placeholder="盘点、报损必填，可记录采购凭证号"/></label>
      <template #footer><el-button type="primary" :loading="saving" @click="commit">确认{{ names[form.kind] }}</el-button></template>
    </el-dialog>
    <el-dialog v-model="showRecipe" width="min(600px,96%)" :title="dish?.name+' · 每份配方'" :close-on-click-modal="false">
      <div v-for="(r,i) in editor" :key="i" class="line">
        <el-select v-model="r.material" filterable placeholder="选择原料"><el-option v-for="m in materials" :key="m.id" :value="m.id" :label="m.name+' / '+m.unit"/></el-select>
        <el-input-number v-model="r.qty" :min="0.001" :precision="3" :controls="false"/>
        <el-button link type="danger" @click="editor.splice(i,1)">移除</el-button>
      </div>
      <el-button @click="editor.push({material:0,qty:1})">添加用料</el-button>
      <p>预计原料成本 {{ cost(editor) }}。配方为空时停止新单扣料。未采购的原料会阻止下单。</p>
      <template #footer><el-button type="primary" :loading="saving" @click="saveRecipe">保存配方</el-button></template>
    </el-dialog>
  </div>
</template>
<script setup lang="ts">
import {ref,computed,onMounted} from 'vue'
import {useRoute} from 'vue-router'
import PurchaseDesk from './PurchaseDesk.vue'
import {ElMessage,ElMessageBox} from 'element-plus'
import {useAuthStore} from '@/stores/auth'
import {get,post} from '@/api/request'
import {listStores} from '@/api/org'
import type {StoreVO} from '@/types'
type Material={id:number;name:string;unit:string;qty:number;revision:number;minimum:number;avg_cost:number|null}
type Supplier={id:number;name:string;contact:string;enabled:number}
type Product={id:number;name:string;recipe_version:number}
type Part={material:number;qty:number}
type Snapshot={materials:Material[];suppliers:Supplier[];products:Product[];parts:{product_id:number;material_id:number;usage_qty:number}[]}
type Flow={id:number;supplier_id:number;peer_id:number}
type Form={kind:string;ref:string;material?:number;revision?:number;qty?:number;price?:number;supplier?:number;target?:number;note:string}
const auth=useAuthStore(),manage=auth.profile?.dataScope==='ALL'&&auth.can('product:product:write')
const base='/product/supply'
const initialStore=Number(useRoute().query.store)
const names:Record<string,string>={BUY:'采购入库',COUNT:'库存盘点',MIN:'安全库存',TRANSFER:'门店调拨',OUT:'调出',IN:'调入',SALE:'订单预扣',RETURN:'订单回补',WASTE:'报损'}
const store=ref<number>(),shops=ref<StoreVO[]>([]),data=ref<Snapshot>()
const storeName=computed(()=>shops.value.find(s=>s.id===store.value)?.name||'')
const query=ref(''),only=ref(false),tab=ref('采购工作台'),revision=ref(0)
const ready=computed(()=>!!data.value&&!failed.value)
const loading=ref(false),saving=ref(false),failed=ref(false),fetching=ref(false)
const materials=computed(()=>data.value?.materials||[]),suppliers=computed(()=>data.value?.suppliers||[])
const enabled=computed(()=>suppliers.value.filter(s=>s.enabled))
const products=computed(()=>data.value?.products||[])
const value=computed(()=>materials.value.reduce((n,m)=>n+m.qty*(m.avg_cost||0),0).toFixed(2))
const stocked=computed(()=>materials.value.filter(m=>m.avg_cost!=null).length)
const warning=(m:Material)=>m.minimum>0&&Number(m.qty)<=Number(m.minimum)
const low=computed(()=>materials.value.filter(warning).length)
const configured=computed(()=>products.value.filter(p=>parts(p.id).length).length)
const match=(m:{name:string})=>m.name.includes(query.value.trim())
const byId=(id:number)=>materials.value.find(m=>m.id===id)
const flows=ref<Flow[]>([]),materialFilter=ref<number>(),more=ref(false)
const supplierName=(r:Flow)=>r.peer_id?shops.value.find(s=>s.id===r.peer_id)?.name||'门店 #'+r.peer_id:suppliers.value.find(s=>s.id===r.supplier_id)?.name||'—'
const showCatalog=ref(false),showMove=ref(false),showRecipe=ref(false),isSupplier=ref(false)
const file=ref({id:undefined as number|undefined,name:'',unit:'',contact:'',enabled:true})
const form=ref<Form>({kind:'BUY',ref:'',note:''})
const current=computed(()=>byId(form.value.material||0))
const dish=ref<Product>(),editor=ref<Part[]>([])
let seq=0,flowSeq=0
function switchStore(){
  data.value=undefined
  materialFilter.value=undefined
  query.value=''
  only.value=false
  load()
}
function setup(key:string){
  if(key==='supplier'||key==='material')catalog(key==='supplier')
  else if(key==='stock')move('BUY')
  else tab.value='菜品配方'
}
async function load(){
  const id=++seq
  loading.value=true
  try{
    if(!shops.value.length){
      shops.value=await listStores()
      store.value=initialStore ? shops.value.find(s=>s.id===initialStore)?.id : shops.value[0]?.id
    }
    if(!store.value)return
    const result=await get<Snapshot>(base+'/'+store.value)
    if(id!==seq)return
    data.value=result
    revision.value++
    await loadFlows(false)
    failed.value=false
  }catch{if(id===seq)failed.value=true}
  finally{if(id===seq)loading.value=false}
}
async function loadFlows(append:boolean){
  const id=++flowSeq
  if(!append){flows.value=[];more.value=false}
  fetching.value=true
  try{
    const rows=await get<Flow[]>(base+'/'+store.value+'/flows',{material:materialFilter.value||undefined,before:append?flows.value[flows.value.length-1]?.id:undefined})
    if(id===flowSeq){flows.value.push(...rows);more.value=rows.length===50}
  }finally{if(id===flowSeq)fetching.value=false}
}
async function save(path:string,payload:unknown){
  if(saving.value)return
  saving.value=true
  try{
    await post(base+'/'+path,payload)
    showCatalog.value=showMove.value=showRecipe.value=false
    ElMessage.success('已保存')
    await load()
  }finally{saving.value=false}
}
function catalog(supplier:boolean,row?:Supplier|Material){
  isSupplier.value=supplier
  file.value={id:row?.id,name:row?.name||'',contact:row&&'contact'in row?row.contact:'',unit:row&&'unit'in row?row.unit:'',enabled:row&&'enabled'in row?!!row.enabled:true}
  showCatalog.value=true
}
function saveCatalog(){save(isSupplier.value?'suppliers':'materials',file.value)}
function move(kind:string,m?:Material){
  const refNo=Array.from(crypto.getRandomValues(new Uint32Array(4)),v=>v.toString(16).padStart(8,'0')).join('')
  form.value={kind,ref:refNo,material:m?.id||materials.value[0]?.id,revision:m?.revision,note:'',supplier:enabled.value[0]?.id,qty:kind==='MIN'?Number(m?.minimum):undefined}
  showMove.value=true
}
async function commit(){
  const r=form.value
  if(!current.value||r.qty==null||(!r.qty&&!['MIN','COUNT'].includes(r.kind)))return ElMessage.warning('请填写有效数量')
  if(r.kind==='BUY'&&(!r.price||!r.supplier))return ElMessage.warning('请选择供应商并填写单价')
  if(['COUNT','WASTE'].includes(r.kind)&&!r.note.trim())return ElMessage.warning('请填写说明')
  if(r.kind==='TRANSFER'){
    const target=shops.value.find(s=>s.id===r.target)
    if(!target)return ElMessage.warning('请选择调入门店')
    if(!await ElMessageBox.confirm('将 '+current.value.name+' '+r.qty+current.value.unit+' 从 '+storeName.value+' 直接转入 '+target.name+'？','确认调拨').then(()=>true,()=>false))return
  }
  await save(store.value+'/movements',r)
}
function parts(id:number):Part[]{return (data.value?.parts||[]).filter(r=>r.product_id===id).map(r=>({material:r.material_id,qty:Number(r.usage_qty)}))}
function describe(r:Part){const m=byId(r.material);return m?.name+' '+r.qty+m?.unit}
function cost(list:Part[]){
  if(!list.length)return '—'
  if(list.some(p=>byId(p.material)?.avg_cost==null||!p.qty))return '待核算'
  return '¥'+list.reduce((n,p)=>n+(byId(p.material)?.avg_cost||0)*p.qty,0).toFixed(2)
}
function recipe(p:Product){dish.value=p;editor.value=parts(p.id);showRecipe.value=true}
async function saveRecipe(){
  if(editor.value.some(p=>!p.material||!p.qty)||new Set(editor.value.map(p=>p.material)).size!==editor.value.length)return ElMessage.warning('请检查重复原料和用量')
  if(!await ElMessageBox.confirm('将更新 '+storeName.value+' 的 '+dish.value?.name+' 配方，影响新订单库存及成本。','确认保存').then(()=>true,()=>false))return
  await save(store.value+'/recipe',{product:dish.value?.id,version:dish.value?.recipe_version,parts:editor.value})
}
onMounted(load)
</script>
<style scoped>
.supply{display:grid;grid-template-columns:minmax(0,1fr);gap:18px}
header,.line{display:flex;align-items:center;gap:12px;flex-wrap:wrap}
header>:first-child{margin-right:auto}
header .el-select,.tools .el-input{width:210px}
h2{margin:6px 0}
small,p{font-size:13px;line-height:1.7;color:var(--app-text-muted)}
.stats{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:16px}
.stats section{display:grid;gap:9px;justify-items:start;font-size:14px}
.stats span{opacity:.78;font-size:12px}
.stats strong{font-size:clamp(20px,2vw,30px);overflow-wrap:anywhere;max-width:100%}
.stats .value{background:var(--app-feature-bg);color:white}
.warn{color:var(--app-danger)}
.tools,.line,label{margin:14px 0}
label{display:block;line-height:2.2}
label :deep(.el-input-number){display:flex;width:100%}
.line .el-select{flex:1;min-width:130px}
@media(max-width:900px){.stats{grid-template-columns:repeat(2,minmax(0,1fr));gap:10px}}
@media(max-width:530px){.supply .page-card{padding:13px}header .el-select,.tools .el-input{width:155px}.line .el-input-number{width:100px}}
</style>
