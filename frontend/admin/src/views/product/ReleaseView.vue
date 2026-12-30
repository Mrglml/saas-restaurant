<template>
  <div class="page releases" v-loading="loading">
    <header>
      <div><small>总部运营 / 商品配置</small><h2>菜单下发</h2></div>
      <div class="metric"><strong>{{ stores.length }}</strong>家可选门店</div>
      <div class="metric"><strong>{{ products.length }}</strong>款在售商品</div>
      <el-button @click="openJobs">下发记录 {{ jobs.filter(j=>j.state==='WAITING').length || '' }}</el-button>
    </header>
    <el-alert v-if="failed" type="error" :closable="false">
      数据加载失败，请刷新后重试。<el-button link @click="init">重新加载</el-button>
    </el-alert>
    <div class="pair">
      <section class="page-card" v-for="k in kinds" :key="k">
        <div class="row">
          <h3>{{ k==='STORE'?'01　选择门店':'02　选择商品' }}</h3>
          <b>已选 {{ chosen[k].length }}</b>
          <el-button link type="primary" @click="openLibrary(k)">{{ k==='STORE'?'门店分组':'菜单模板' }}</el-button>
        </div>
        <div class="filters">
          <el-input v-model="query[k]" clearable :placeholder="k==='STORE'?'搜索区域、地址、店名或编码':'搜索商品名或编码'" />
          <el-select v-if="k==='STORE' && cities.length" v-model="city" clearable filterable placeholder="全部城市">
            <el-option v-for="c in cities" :key="c" :label="c" :value="c"/>
          </el-select>
          <el-select v-model="filter[k]" clearable :placeholder="k==='STORE'?'所有品牌':'所有分类'">
            <el-option v-if="k==='STORE'" label="直属门店" :value="0"/>
            <el-option v-for="x in k==='STORE'?brands:categories" :key="x.id" :label="x.name" :value="x.id"/>
          </el-select>
        </div>
        <div class="row tools">
          <el-checkbox :model-value="allChecked(k)" :indeterminate="partial(k)" :disabled="!visible[k].length" @change="toggleAll(k)">
            全选匹配项（{{ visible[k].length }}）
          </el-checkbox>
          <el-switch v-model="only[k]" active-text="仅已选" size="small" />
          <el-button link @click="chosen[k]=[]">清空</el-button>
        </div>
        <div class="choices">
          <el-checkbox-group v-model="chosen[k]">
            <el-checkbox v-for="item in visible[k]" :key="item.id" :value="item.id" class="choice">
              <span><strong>{{ item.name }}</strong><small>{{ item.code }}</small></span>
              <span>{{ item.note }}</span>
            </el-checkbox>
          </el-checkbox-group>
          <el-empty v-if="!visible[k].length" :image-size="56" description="没有匹配项"/>
        </div>
      </section>
    </div>
    <section class="page-card">
      <div class="row"><h3>03　下发规则</h3><span>新铺商品默认上架，初始库存为 0</span></div>
      <div class="settings">
        <el-input v-model.trim="title" maxlength="64" placeholder="任务名称，例如 夏季上新"/>
        <el-date-picker v-model="date" type="datetime" clearable placeholder="立即执行，或选择定时时间" />
      </div>
      <el-radio-group v-model="force">
        <el-radio :value="false">仅新增，保留门店设置</el-radio>
        <el-radio :value="true">新增并恢复指定字段为总部默认</el-radio>
      </el-radio-group>
      <el-checkbox-group v-if="force" v-model="fields">
        <el-checkbox v-for="(label,key) in labels" :key="key" :value="key">{{ label }}</el-checkbox>
      </el-checkbox-group>
      <p>保留原有库存、上下架状态及独立规格价。单次最多 500 家店、500 款商品、20,000 条组合。</p>
      <div class="row foot">
        <div>{{ chosen.STORE.length }} 家门店 × {{ chosen.MENU.length }} 款商品　<b>{{ count.toLocaleString() }} 条</b></div>
        <el-button type="primary" :disabled="!count || count>20000 || failed || (force && !fields.length)" :loading="busy" @click="preview">预览下发</el-button>
      </div>
    </section>

    <el-dialog v-model="library" width="min(520px,96vw)" :title="kind==='STORE'?'门店分组':'菜单模板'">
      <p>保存当前勾选的 {{ chosen[kind].length }} 项，以后可一键载入。载入将替换当前选择。</p>
      <div class="row"><el-input v-model.trim="name" maxlength="48" placeholder="输入名称"/><el-button type="primary" :loading="busy" :disabled="!name || !chosen[kind].length" @click="save">保存</el-button></div>
      <div v-for="set in selections.filter(x=>x.kind===kind)" :key="set.id" class="row saved">
        <strong>{{ set.name }}</strong><span>{{ JSON.parse(set.selected_ids).length }} 项</span>
        <el-button link type="primary" @click="useSelection(set)">载入</el-button>
        <el-popconfirm title="删除此模板？不影响已下发商品。" @confirm="remove(set.id)">
          <template #reference><el-button link type="danger">删除</el-button></template>
        </el-popconfirm>
      </div>
    </el-dialog>
    <el-dialog v-model="showPreview" width="min(800px,96vw)" :title="plan?.title" :close-on-click-modal="false">
      <template v-if="diff && plan">
        <div class="summary"><span>新增 <b>{{ diff.added }}</b></span><span>保留 <b>{{ diff.kept }}</b></span><span>恢复默认 <b>{{ diff.changed }}</b></span></div>
        <p>{{ plan.runAt ? fmt(plan.runAt) : '立即执行' }} · {{ plan.reset.length ? '恢复 '+plan.reset.map(k=>labels[k]).join('、') : '保留全部门店设置' }}</p>
        <h4>已有门店差异（最多展示 500 条）</h4>
        <el-table :data="diff.differences" max-height="340" empty-text="所选范围没有门店覆盖值">
          <el-table-column prop="store" label="门店" min-width="128"/>
          <el-table-column prop="product" label="商品" min-width="124"/>
          <el-table-column label="门店自定义值" min-width="190"><template #default="{row}">
            <div v-for="f in row.fields" :key="f" :class="{warn:plan.reset.includes(f)}">{{ fieldLabel(f) }} · {{ fieldValue(row,f) }}</div>
          </template></el-table-column>
          <el-table-column label="操作" width="108"><template #default="{row}">{{ row.change?'恢复勾选项':'保留' }}</template></el-table-column>
        </el-table>
      </template>
      <template #footer><el-button @click="showPreview=false">返回调整</el-button><el-button type="primary" :loading="busy" :disabled="!diff || !(diff.added+diff.changed)" @click="publish">确认下发</el-button></template>
    </el-dialog>
    <el-drawer v-model="records" title="最近 50 次下发" size="min(800px,100vw)">
      <el-button @click="refresh">刷新记录</el-button>
      <article v-for="job in jobs" :key="job.id">
        <div class="row"><h3>{{ job.title }}</h3><el-tag :type="job.state==='FAILED'?'danger':job.state==='DONE'?'success':'info'">{{ states[job.state] }}</el-tag></div>
        <p>#{{ job.id }} · 操作人 {{ job.operator_id }} · {{ fmt(job.run_at) }} · 新增 {{ job.added }} / 恢复 {{ job.changed }} / 保留 {{ job.kept }}</p>
        <p v-if="job.reason" class="warn">{{ job.reason }}</p>
        <el-button link type="primary" @click="reuse(job)">{{ job.state==='FAILED'?'载入后重新预览':'载入配置' }}</el-button>
        <el-button v-if="job.state==='WAITING'" link type="warning" @click="manage(job,'cancel')">取消定时</el-button>
        <el-button v-if="job.state==='DONE'" link type="danger" @click="manage(job,'undo')">回滚本批</el-button>
        <el-button v-if="job.state==='DONE'||job.state==='UNDONE'" link @click="details(job)">查看变更</el-button>
        <el-table v-if="expanded===job.id" :data="lines" max-height="260">
          <el-table-column label="门店"><template #default="{row}">{{ lookup('STORE',row.store_id) }}</template></el-table-column>
          <el-table-column label="商品"><template #default="{row}">{{ lookup('MENU',row.product_id) }}</template></el-table-column>
          <el-table-column label="变更（前 500 条）"><template #default="{row}">{{ row.action==='ADD'?'新铺货':'恢复默认' }}</template></el-table-column>
        </el-table>
      </article>
      <el-empty v-if="!jobs.length" description="暂无下发记录"/>
    </el-drawer>
  </div>
</template>
<script setup lang="ts">
import { computed, onMounted, ref, reactive } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { get, post, del } from '@/api/request'
import { listBrands,listStores } from '@/api/org'
import { categoryTree,pageProducts } from '@/api/product'
import type { CategoryNode,StoreVO,BrandVO,ProdProduct } from '@/types'

const api='/product/releases'
const kinds=['STORE','MENU'] as const
type Kind=typeof kinds[number]
const labels={name:'商品名称',category:'菜单分类',hours:'售卖时段',price:'门店统一价'}
type Field=keyof typeof labels
type Plan={title:string;stores:number[];products:number[];key:string;reset:Field[];runAt:number;stamp?:string}
type Diff={added:number;kept:number;changed:number;stamp:string;differences:Record<string,unknown>[]}
type Saved={id:number;kind:Kind;selected_ids:string;name:string}
type Job={id:number;config:string;title:string;state:string;added:number;changed:number;kept:number;run_at:number;operator_id:number;reason:string}
const states:Record<string,string>={DONE:'已完成',WAITING:'待执行',FAILED:'失败',CANCELLED:'已取消',UNDONE:'已回滚'}
const loading=ref(false),failed=ref(false),busy=ref(false),records=ref(false),library=ref(false),showPreview=ref(false)
const stores=ref<StoreVO[]>([]),brands=ref<BrandVO[]>([]),products=ref<ProdProduct[]>([]),categories=ref<CategoryNode[]>([])
const chosen=reactive<Record<Kind,number[]>>({STORE:[],MENU:[]})
const query=reactive({STORE:'',MENU:''}),only=reactive({STORE:false,MENU:false})
const filter=reactive<Record<Kind,number|undefined>>({STORE:undefined,MENU:undefined})
const title=ref(''),date=ref<Date>(),force=ref(false),fields=ref<Field[]>([])
const jobs=ref<Job[]>([]),selections=ref<Saved[]>([]),name=ref(''),kind=ref<Kind>('STORE')
const plan=ref<Plan>(),diff=ref<Diff>(),lines=ref<Record<string,unknown>[]>([]),expanded=ref<number>()
const count=computed(()=>chosen.STORE.length*chosen.MENU.length)
const city=ref('')
function cityName(address:string) {
  return address.match(/^(?:[^省]+省)?([^市省]{2,8}市)/)?.[1] || '未识别城市'
}
const cities=computed(()=>Array.from(new Set(stores.value.map(s=>cityName(s.address||'')))).sort())
const rows=computed(()=>({
  STORE:stores.value.map(s=>({id:s.id,name:s.name,code:s.code,scope:s.brandId,extra:s.address||'',note:s.brandId?brands.value.find(b=>b.id===s.brandId)?.name||'品牌 '+s.brandId:'直属'})),
  MENU:products.value.map(p=>({id:p.id,name:p.name,code:p.itemCode||'#'+p.id,scope:p.categoryId,extra:'',note:'¥'+Number(p.suggestPrice).toFixed(2)}))
}))
function matches(k:Kind){
  const search=query[k].trim().toLowerCase()
  return rows.value[k].filter(x=>(filter[k]==null || x.scope===filter[k]) && (k!=='STORE'||!city.value||cityName(x.extra)===city.value) &&
      (!only[k] || chosen[k].includes(x.id)) && (x.name+x.code+x.extra).toLowerCase().includes(search))
}
const visible=computed(()=>({STORE:matches('STORE'),MENU:matches('MENU')}))
function lookup(k:Kind,id:number){return rows.value[k].find(x=>x.id===id)?.name || '#'+id}
function allChecked(k:Kind){return visible.value[k].length>0 && visible.value[k].every(x=>chosen[k].includes(x.id))}
function partial(k:Kind){return !allChecked(k) && visible.value[k].some(x=>chosen[k].includes(x.id))}
function toggleAll(k:Kind){
  const ids=visible.value[k].map(x=>x.id)
  chosen[k]=allChecked(k)?chosen[k].filter(id=>!ids.includes(id)):Array.from(new Set([...chosen[k],...ids]))
}
function flatten(nodes:CategoryNode[]):CategoryNode[]{return nodes.flatMap(x=>[x,...flatten(x.children||[])])}
async function refresh(){jobs.value=await get<Job[]>(api)}
async function loadSets(){selections.value=await get<Saved[]>(api+'/selections')}
async function init(){
  loading.value=true
  try{
    const [shops,bs,cats]=await Promise.all([listStores(),listBrands(),categoryTree(),refresh(),loadSets()])
    stores.value=shops.filter(s=>s.status===1)
    brands.value=bs
    categories.value=flatten(cats)
    const items:ProdProduct[]=[]
    for(let pageNum=1;;pageNum++){
      const page=await pageProducts({pageNum,pageSize:100,status:1,source:'CHAIN'})
      items.push(...page.list)
      if(!page.list.length || items.length>=page.total) break
    }
    products.value=items
    failed.value=false
  }catch{failed.value=true}finally{loading.value=false}
}
function openLibrary(k:Kind){kind.value=k;name.value='';library.value=true}
async function confirm(text:string){return ElMessageBox.confirm(text,'请确认',{type:'warning'}).then(()=>true,()=>false)}
async function save(){
  if(selections.value.some(s=>s.kind===kind.value && s.name===name.value) && !await confirm('更新同名模板？不会影响已提交的任务。'))return
  busy.value=true
  try{
    await post(api+'/selections',{kind:kind.value,name:name.value,ids:chosen[kind.value]})
    await loadSets()
    name.value=''
    ElMessage.success('保存成功')
  }finally{busy.value=false}
}
async function remove(id:number){await del(api+'/selections/'+id);await loadSets()}
function select(k:Kind,ids:number[]){
  if(k==='STORE')city.value=''
  const allowed=new Set(rows.value[k].map(x=>x.id))
  chosen[k]=ids.filter(x=>allowed.has(x))
  if(ids.length!==chosen[k].length) ElMessage.warning('已排除失效或停用项，请核对数量')
  query[k]='';filter[k]=undefined;only[k]=false
}
function useSelection(s:Saved){select(s.kind,JSON.parse(s.selected_ids));library.value=false}
function fmt(ms:number){return new Date(Number(ms)).toLocaleString('zh-CN',{hour12:false})}
function fieldLabel(k:Field){return labels[k]}
function fieldValue(row:Record<string,unknown>,key:Field){
  if(key==='price')return '¥'+row.sale_price
  const v=row['local_'+key]
  return v==='ALL'?'全天':v
}
async function preview(){
  if(chosen.STORE.length>500 || chosen.MENU.length>500)return ElMessage.warning('单项最多选择 500 条')
  if(date.value && date.value.getTime()<=Date.now())return ElMessage.warning('请选择未来的时间')
  const p:Plan={key:Date.now()+'-'+Math.random().toString(36).slice(2),title:title.value||'商品下发 '+fmt(Date.now()),
    stores:[...chosen.STORE],products:[...chosen.MENU],reset:force.value?[...fields.value]:[],runAt:date.value?.getTime()||0}
  busy.value=true
  try{
    diff.value=await post<Diff>(api+'/preview',p,{timeout:45000})
    plan.value={...p,stamp:diff.value.stamp}
    showPreview.value=true
  }finally{busy.value=false}
}
async function publish(){
  if(!plan.value||!diff.value)return
  if(diff.value.changed && !await confirm('确认清除 '+diff.value.changed+' 条门店商品中所选字段的自定义值？'))return
  busy.value=true
  try{
    await post(api,plan.value,{timeout:60000})
    ElMessage.success('下发任务已提交')
    showPreview.value=false
    await openJobs()
  }finally{busy.value=false}
}
async function openJobs(){await refresh();records.value=true}
function reuse(job:Job){
  const p:Plan=JSON.parse(job.config)
  select('STORE',p.stores);select('MENU',p.products)
  fields.value=p.reset;force.value=!!p.reset.length;date.value=undefined;title.value=p.title
  records.value=false
}
async function manage(job:Job,action:'cancel'|'undo'){
  if(!await confirm(action==='cancel'?'取消该定时任务？':'恢复本批覆盖值并撤回新增铺货？任一门店已更改相关设置时整批停止。'))return
  await post(api+'/'+job.id+'/'+action,{}, {timeout:60000})
  await refresh()
}
async function details(job:Job){
  if(expanded.value===job.id){expanded.value=undefined;return}
  const res=await get<{lines:Record<string,unknown>[]}>(api+'/'+job.id)
  lines.value=res.lines
  expanded.value=job.id
}
onMounted(init)
</script>
<style scoped>
.releases{display:grid;gap:18px;grid-template-columns:minmax(0,1fr)}
header,.row,.summary,.filters,.settings{display:flex;align-items:center;gap:14px}
header{background:linear-gradient(105deg,#123f36,#106653);color:white;padding:23px 28px;border-radius:16px;gap:34px;flex-wrap:wrap}
header>div:first-child,.row h3,.row strong,.tools .el-checkbox,.foot>div{margin-right:auto}
h2,h3{margin:0;letter-spacing:.02em}
h2{font-size:24px;margin-top:5px;color:white}
h3{color:var(--app-text);font-size:16px}
small{display:block;font-size:12px;opacity:.78}
.metric{font-size:12px;color:#cdeae1}
.metric strong{display:block;font:600 26px/1.3 system-ui;color:white}
.pair{display:grid;grid-template-columns:1fr 1fr;gap:18px}
section{min-width:0;padding:20px}
.row{flex-wrap:wrap}
.row,p{font-size:13px;color:var(--app-text-muted)}
b{color:var(--app-primary)}
.filters,.settings{margin:18px 0 10px}
.filters .el-select{max-width:145px}
.filters .el-input{min-width:124px}
@media(max-width:1250px){.filters{flex-wrap:wrap}.filters .el-select{flex:1;max-width:none}}
.tools{padding:0 2px 8px}
.choices{border-block:1px solid var(--app-border);height:310px;overflow:auto}
.choice{display:flex;height:auto;padding:11px 9px;margin:0;border-bottom:1px solid var(--app-border);transition:background .15s}
.choice:hover,.choice.is-checked{background:var(--app-sidebar-active)}
.choice :deep(.el-checkbox__label){flex:1;display:flex;align-items:center;justify-content:space-between;gap:10px;white-space:normal}
.choice span:last-child{font-size:12px;color:var(--app-text-muted)}
.choice small{margin-top:4px}
.settings>.el-input{max-width:400px}
.foot,article,.saved{padding:16px 0;border-top:1px solid var(--app-border)}
.foot{padding-bottom:0}
.summary{background:var(--app-surface-alt);border-radius:10px;padding:18px;justify-content:space-around;flex-wrap:wrap}
.summary b{font-size:21px;margin-left:8px}
.warn{color:var(--app-danger)}
@media(max-width:960px){.pair{grid-template-columns:minmax(0,1fr)}header{gap:18px;padding:18px}.choices{height:235px}.settings{flex-wrap:wrap}.row{gap:8px}}
</style>
