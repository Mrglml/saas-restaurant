<template>
  <div class="page menus" v-loading="loading">
    <header>
      <div><small>商品中心 / 分时经营</small><h2>菜单管理</h2></div>
      <el-button v-if="chain" @click="$router.push('/product/releases')">前往铺货</el-button>
      <el-button type="primary" :disabled="failed" @click="edit()">新建菜单</el-button>
    </header>
    <section class="page-card">
      <div class="row">
        <strong>已启用 {{ rows.filter(x=>x.enabled).length }} / {{ rows.length }}</strong>
        <el-input v-model="query" clearable placeholder="搜索菜单名称" style="max-width:230px"/>
      </div>
      <p>同一商品同时匹配多个菜单时，优先级数字大的生效，同级取最新创建的菜单。原有分类和商品售卖限制保留。</p>
      <el-button v-if="failed" @click="load">加载失败，点击重试</el-button>
      <el-empty v-else-if="!visible.length" :description="query?'没有匹配的菜单':'创建第一份菜单，例如工作日午市或周末夜宵'"/>
      <article v-for="m in visible" :key="m.id">
        <div>
          <el-tag :type="m.enabled?'success':'info'">{{ m.enabled?'已启用':'未启用' }}</el-tag>
          <strong>{{ m.name }}</strong>
          <p>{{ channels[m.channel] }} · 优先级 {{ m.priority }} · V{{ m.version }}</p>
        </div>
        <div>{{ schedule(m) }}<p>{{ m.fromDate||'不限' }} 至 {{ m.toDate||'不限' }}</p></div>
        <div><b>{{ m.percent }}%</b><p>{{ m.stores.length }} 家店 · {{ m.products.length }} 款商品</p></div>
        <div class="actions">
          <el-button link type="primary" @click="edit(m)">编辑</el-button>
          <el-button link @click="edit(m,true)">复制</el-button>
          <el-button link @click="history(m)">版本</el-button>
          <el-button link :disabled="busy" :type="m.enabled?'danger':'primary'" @click="save(m,!m.enabled)">{{ m.enabled?'停用':'启用' }}</el-button>
        </div>
      </article>
    </section>
    <el-drawer v-model="open" size="min(740px,100%)" :title="form.id?'编辑菜单':'新建菜单'" :close-on-click-modal="false">
      <div class="grid">
        <label>菜单名称<el-input v-model="form.name" maxlength="60" placeholder="例如 工作日午市"/></label>
        <label>销售渠道<el-select v-model="form.channel"><el-option v-for="(title,key) in channels" :key="key" :label="title" :value="key"/></el-select></label>
        <label>起始日期<el-date-picker v-model="form.fromDate" value-format="YYYY-MM-DD" placeholder="不限"/></label>
        <label>结束日期<el-date-picker v-model="form.toDate" value-format="YYYY-MM-DD" placeholder="不限"/></label>
        <label>开始时间<el-time-picker v-model="form.start" format="HH:mm" value-format="HH:mm" placeholder="全天"/></label>
        <label>结束时间<el-time-picker v-model="form.end" format="HH:mm" value-format="HH:mm" placeholder="全天"/></label>
      </div>
      <el-checkbox-group v-model="form.days">
        <el-checkbox v-for="(d,i) in week" :key="i" :value="i+1">周{{ d }}</el-checkbox>
      </el-checkbox-group>
      <p>北京时间，跨午夜按开始日计算，结束时刻恢复常规定价。</p>
      <div class="grid">
        <label>售价比例（%）<el-input-number v-model="form.percent" :precision="0" :min="1" :max="300"/></label>
        <label>优先级<el-input-number v-model="form.priority" :precision="0" :min="0" :max="999"/></label>
      </div>
      <p>90 表示九折。下方按建议价预估，实际按商品或规格基础价计算，门店自定价优先，加料费另计。</p>
      <section v-for="kind in kinds" :key="kind">
        <div class="row">
          <strong>{{ kind==='stores'?'适用门店':'菜单商品' }} · {{ form[kind].length }}</strong>
          <el-select v-if="chain" :model-value="null" style="width:150px" :placeholder="kind==='stores'?'套用门店分组':'套用商品模板'" @change="apply(kind,$event)">
            <el-option v-for="s in sets.filter(x=>x.kind===(kind==='stores'?'STORE':'MENU'))" :key="s.id" :label="s.name" :value="s.id"/>
          </el-select>
          <el-button link @click="form[kind]=options[kind].map(x=>x.id)">全选</el-button>
          <el-button link @click="form[kind]=[]">清空</el-button>
        </div>
        <el-select v-model="form[kind]" multiple filterable collapse-tags collapse-tags-tooltip :max-collapse-tags="2" placeholder="输入名称搜索或从列表选择">
          <el-option v-for="x in options[kind]" :key="x.id" :value="x.id" :label="x.name"/>
        </el-select>
      </section>
      <div class="preview">
        <div class="row" v-for="p in products.filter(p=>form.products.includes(p.id))" :key="p.id">
          <span>{{ p.name }}</span><b>¥{{ p.suggestPrice }} → ¥{{ estimate(p) }}</b>
        </div>
      </div>
      <template #footer>
        <el-button :disabled="busy" @click="save(form,false)">{{ form.enabled?'保存并停用':'保存草稿' }}</el-button>
        <el-button type="primary" :loading="busy" @click="save(form,true)">保存并启用</el-button>
      </template>
    </el-drawer>
    <el-dialog v-model="versionsOpen" title="最近 30 个版本" width="min(550px,94%)">
      <div v-for="m in versions" :key="m.version" class="row">
        <div>V{{ m.version }} · {{ m.name }} · {{ m.percent }}%<p>{{ channels[m.channel] }} · {{ schedule(m) }} · {{ m.products.length }} 款</p></div>
        <el-button @click="restore(m)">载入编辑</el-button>
      </div>
    </el-dialog>
  </div>
</template>
<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { get, post } from '@/api/request'
import { listStores } from '@/api/org'
import { pageProducts } from '@/api/product'
import { useAuthStore } from '@/stores/auth'
import type { StoreVO, ProdProduct } from '@/types'

const api='/product/menus'
const channels={ALL:'全部渠道',DINE_IN:'扫码堂食',NORMAL:'普通订单'}
const week=[...'一二三四五六日']
type Menu={
  id?:number; version:number; enabled:boolean; priority:number; percent:number
  name:string; channel:keyof typeof channels; start:string; end:string; fromDate:string; toDate:string
  days:number[]; stores:number[]; products:number[]
}
type Selection={id:number;name:string;kind:string;selected_ids:string}
const chain=useAuthStore().profile?.tenantMode==='CHAIN'
const rows=ref<Menu[]>([]), versions=ref<Menu[]>([]), sets=ref<Selection[]>([])
const stores=ref<StoreVO[]>([]), products=ref<ProdProduct[]>([])
const kinds=['stores','products'] as const
const options=computed(()=>({stores:stores.value,products:products.value}))
const open=ref(false), busy=ref(false), loading=ref(false), failed=ref(false), versionsOpen=ref(false)
const query=ref('')
const visible=computed(()=>rows.value.filter(m=>m.name.includes(query.value.trim())))
function blank():Menu{
  return {version:0,enabled:false,name:'',channel:'ALL',priority:0,percent:100,start:'',end:'',fromDate:'',toDate:'',
    days:[1,2,3,4,5,6,7],stores:chain?[]:stores.value.map(s=>s.id),products:[]}
}
const form=ref<Menu>(blank())
function schedule(m:Menu){
  const days=week.filter((_,i)=>m.days.includes(i+1))
  return (days.length===7?'每天':'周'+days.join('、'))+' '+(m.start?m.start+' – '+(m.start>m.end?'次日':'')+m.end:'全天')
}
function estimate(p:ProdProduct){
  const cents=Math.round(Number(p.suggestPrice)*100)
  return (cents?Math.max(1,Math.round(cents*form.value.percent/100))/100:0).toFixed(2)
}
async function load(){
  loading.value=true
  try{
    const [menus,shops,saved]=await Promise.all([get<Menu[]>(api),listStores(),chain?get<Selection[]>('/product/releases/selections'):[]])
    rows.value=menus
    stores.value=shops.filter(s=>s.status===1)
    sets.value=saved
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
function apply(kind:typeof kinds[number],id:number){
  const ids:number[]=JSON.parse(sets.value.find(s=>s.id===id)!.selected_ids)
  form.value[kind]=options.value[kind].filter(x=>ids.includes(x.id)).map(x=>x.id)
  if(ids.length!==form.value[kind].length) ElMessage.warning('已跳过不可用项，请核对范围')
}
function edit(m=blank(),copy=false){
  form.value={...m,stores:[...m.stores],products:[...m.products],days:[...m.days]}
  if(copy) Object.assign(form.value,{id:undefined,version:0,enabled:false,name:(m.name+' 副本').slice(0,60)})
  open.value=true
}
async function history(m:Menu){
  versions.value=await get<Menu[]>(api+'/'+m.id+'/history')
  versionsOpen.value=true
}
function restore(m:Menu){
  const current=rows.value.find(x=>x.id===m.id)!
  versionsOpen.value=false
  edit({...m,enabled:current.enabled,version:current.version})
}
async function save(m:Menu,enabled:boolean){
  if(busy.value) return
  if(!m.name.trim() || !m.days.length || !m.stores.length || !m.products.length || !m.percent || m.priority==null)
    return ElMessage.warning('请补全名称、生效日、定价、门店和商品')
  if(enabled && (m.stores.length*m.products.length>20000 || m.stores.length>500 || m.products.length>500))
    return ElMessage.warning('门店和商品各限 500 项，组合最多 2 万条')
  const payload=JSON.parse(JSON.stringify({...m,enabled}))
  busy.value=true
  try{
    if(enabled || m.enabled){
      const action=enabled?'启用':'停用'
      const ok=await ElMessageBox.confirm(action+'「'+m.name+'」将影响 '+m.stores.length+' 家门店、'+m.products.length+' 款商品。'+(enabled?channels[m.channel]+' · '+schedule(m)+' · 售价比例 '+m.percent+'%，请确认已铺货。':''),'确认'+action).then(()=>true,()=>false)
      if(!ok)return
    }
    await post(api,payload)
    open.value=false
    ElMessage.success(enabled?'菜单已启用':'已保存为未启用菜单')
    await load()
  }finally{busy.value=false}
}
onMounted(load)
</script>
<style scoped>
header,.row,.actions{display:flex;align-items:center;gap:10px;flex-wrap:wrap}
header>div,.row>:first-child{margin-right:auto}
h2{margin:5px 0}
small,p{color:var(--app-text-muted);font-size:13px;line-height:1.65}
p{margin:6px 0 12px}
article{display:grid;grid-template-columns:1.3fr 1.2fr .8fr auto;gap:18px;align-items:center;padding:20px 0 12px;border-top:1px solid var(--app-border);overflow-wrap:anywhere}
.el-tag{margin-right:10px}
b{color:var(--app-primary)}
.grid{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:14px}
label,.row{font-size:14px;line-height:32px}
label :deep(.el-date-editor),label :deep(.el-input-number){width:100%}
section .row{margin:14px 0 6px}
.preview{margin-top:14px;padding-inline:14px;border-radius:12px;max-height:190px;overflow:auto;background:var(--app-surface-alt)}
@media(max-width:980px){article{grid-template-columns:1fr 1fr}}
@media(max-width:570px){article{grid-template-columns:1fr;gap:0}.grid{gap:8px}.el-button+.el-button{margin:0}.el-checkbox{margin-right:10px}}
</style>
