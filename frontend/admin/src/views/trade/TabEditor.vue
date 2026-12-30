<template>
  <el-drawer :model-value="true" size="min(1080px,100%)" :title="table.tableNo+' 桌 · 堂食点餐'" :before-close="close" :close-on-click-modal="false">
    <div class="workspace" v-loading="busy">
      <section>
        <div class="row">
          <el-input placeholder="搜索菜名" v-model="search" clearable/>
          <el-select v-model="category" placeholder="全部分类" clearable>
            <el-option v-for="c in categories" :key="c.id" :value="c.id" :label="c.name"/>
          </el-select>
        </div>
        <div class="catalog">
          <button v-for="p in visible" :key="p.productId" :disabled="p.soldOut" @click="pick(p)">
            <img v-if="p.image" :src="p.image" alt=""/>
            <strong>{{ p.name }}</strong>
            <span>{{ p.soldOut?'售罄':'¥'+p.price+(p.skus?.length?' 起':'') }}</span>
          </button>
        </div>
        <el-empty v-if="!visible.length" description="暂无可选菜品"/>
      </section>
      <aside>
        <div class="row"><strong>本桌已选 · {{ qty }} 份</strong>
          <el-input-number v-model="draft.guests" :min="1" :max="99" :precision="0" size="small"/> 人
        </div>
        <el-input v-model="draft.remark" maxlength="200" placeholder="后厨备注，例如少盐" clearable/>
        <el-empty v-if="!qty" description="从菜单点菜，也可先挂空单开台" :image-size="70"/>
        <article v-for="(line,i) in draft.items" :key="i">
          <strong>{{ find(line)?.name || '不可售商品 #'+line.productId }}</strong>
          <small>{{ sku(line)?.name }} {{ line.choices?.join('、') }}</small>
          <div class="row">
            <el-input-number v-model="line.qty" :min="1" :max="200" :precision="0" size="small"/>
            <el-button link type="danger" @click="draft.items.splice(i,1)">退菜</el-button>
          </div>
        </article>
        <small>挂单时不扣库存，结账以服务端实时试算为准。</small>
      </aside>
    </div>
    <template #footer>
      <el-button :disabled="busy" @click="save(false)">保存挂单</el-button>
      <el-button type="primary" :disabled="busy || !qty" @click="save(true)">试算结账 · {{ qty }} 份</el-button>
    </template>
  </el-drawer>
  <el-dialog v-model="selecting" :title="product?.name" width="min(460px,95%)">
    <template v-if="product">
      <h4 v-if="product.skus?.length">规格</h4>
      <el-radio-group v-model="spec">
        <el-radio-button v-for="s in product.skus" :key="s.skuId" :value="s.skuId" :disabled="s.stock===0">{{ s.name }} ¥{{ s.price }}</el-radio-button>
      </el-radio-group>
      <section v-for="g in product.menuRules?.groups" :key="g.name">
        <h4>{{ g.name }} · {{ g.required?'必选':'可选' }}{{ g.multiple?' · 多选':'' }}</h4>
        <el-checkbox-group v-model="choices[g.name]" :max="g.multiple?undefined:1">
          <el-checkbox v-for="c in g.choices" :key="c.name" :value="c.name" :disabled="c.unavailable">
            {{ c.name }} {{ Number(c.extra)?'+¥'+c.extra:'' }}
          </el-checkbox>
        </el-checkbox-group>
      </section>
    </template>
    <template #footer><el-button type="primary" @click="add">加入本桌</el-button></template>
  </el-dialog>
</template>
<script setup lang="ts">
import {computed,onMounted,ref} from 'vue'
import {ElMessage,ElMessageBox} from 'element-plus'
import type {DiningTableVO,CalculateResultVO,OrderCreateVO} from '@/types'
import {get,post} from '@/api/request'
import type {Tab,Item} from './counter'
type Group={name:string;multiple:boolean;required:boolean;choices:{name:string;extra:number;unavailable:boolean}[]}
type Product={productId:number;name:string;price:number;image?:string;soldOut:boolean;skus:{skuId:number;name:string;price:number;stock:number}[];menuRules?:{groups:Group[]}}
type Category={id:number;name:string;products:Product[]}
const props=defineProps<{store:number;table:DiningTableVO;tab?:Tab}>()
const emit=defineEmits<{close:[]}>()
const draft=ref<Tab>(props.tab?JSON.parse(JSON.stringify(props.tab)):{tableId:props.table.id,guests:1,items:[],remark:''})
const api='/trade/counter/'+props.store
const original=ref(JSON.stringify(draft.value))
const search=ref(''),category=ref<number>(),categories=ref<Category[]>([])
const busy=ref(false),selecting=ref(false),product=ref<Product>(),spec=ref<number>()
const choices=ref<Record<string,string[]>>({})
const all=computed(()=>categories.value.flatMap(c=>c.products))
const visible=computed(()=>categories.value.filter(c=>category.value==null || category.value===c.id).flatMap(c=>c.products).filter(p=>p.name.includes(search.value.trim())))
const qty=computed(()=>draft.value.items.reduce((sum,i)=>sum+i.qty,0))
const find=(i:Item)=>all.value.find(p=>p.productId===i.productId)
const sku=(i:Item)=>find(i)?.skus?.find(s=>s.skuId===i.skuId)
function pick(p:Product){
  product.value=p
  spec.value=p.skus?.find(s=>s.stock!==0)?.skuId
  const groups=p.menuRules?.groups||[]
  choices.value=Object.fromEntries(groups.map(g=>[g.name,[]]))
  if((p.skus?.length||0)>1 || groups.length)selecting.value=true
  else add()
}
function add(){
  const p=product.value!
  if(p.skus?.length && !spec.value)return ElMessage.warning('请选择可售规格')
  const groups=p.menuRules?.groups||[]
  if(groups.some(g=>g.required && !choices.value[g.name].length))return ElMessage.warning('请补全必选项')
  const selected=groups.flatMap(g=>choices.value[g.name].map(c=>g.name+':'+c))
  const line=draft.value.items.find(x=>x.productId===p.productId && (x.skuId||0)===(spec.value||0) && JSON.stringify(x.choices)===JSON.stringify(selected))
  if(qty.value>=200)return ElMessage.warning('单次最多 200 份')
  if(line)line.qty++
  else draft.value.items.push({productId:p.productId,skuId:spec.value,qty:1,choices:selected})
  selecting.value=false
}
async function close(){
  if(busy.value)return
  if(original.value!==JSON.stringify(draft.value) && !await ElMessageBox.confirm('放弃未保存的改菜？','关闭点餐').then(()=>true,()=>false))return
  emit('close')
}
async function save(checkout:boolean){
  if(busy.value)return
  if(!draft.value.guests || draft.value.items.some(i=>!i.qty) || qty.value>200)return ElMessage.warning('请检查就餐人数和菜品数量')
  busy.value=true
  try{
    draft.value=await post<Tab>(api+'/tabs',draft.value)
    original.value=JSON.stringify(draft.value)
    if(!checkout){ElMessage.success('已挂单');emit('close');return}
    const path=api+'/tabs/'+draft.value.tableId+'/'+draft.value.revision
    const q=await post<CalculateResultVO>(path+'/quote')
    if(!await ElMessageBox.confirm(props.table.tableNo+' 桌 · '+qty.value+' 份，原价 ¥'+q.totalAmount+'，应付 ¥'+q.payableAmount+'。下单后请在待付款列表收款。','确认下单',{confirmButtonText:'确认下单',cancelButtonText:'继续改菜'}).then(()=>true,()=>false))return
    try{
      const order=await post<OrderCreateVO>(path+'/submit',{calcHash:q.calcHash})
      ElMessage.success('已下单 '+order.orderNo)
    }finally{emit('close')}
  }finally{busy.value=false}
}
onMounted(async()=>{
  busy.value=true
  try{categories.value=(await get<{categories:Category[]}>(api+'/menu')).categories}
  finally{busy.value=false}
})
</script>
<style scoped>
.workspace{display:grid;grid-template-columns:minmax(0,1fr) 340px;gap:22px}
.row{display:flex;align-items:center;gap:8px;margin-bottom:12px}
.row>:first-child{margin-right:auto}
.catalog{display:grid;grid-template-columns:repeat(auto-fill,minmax(136px,1fr));gap:12px;max-height:70vh;overflow:auto}
.catalog button{background:var(--app-surface-alt);border:1px solid var(--app-border);border-radius:12px;padding:14px;text-align:left;cursor:pointer;color:var(--app-text);overflow-wrap:anywhere}
.catalog img{width:100%;height:90px;object-fit:cover;border-radius:8px;margin-bottom:10px}
.catalog span{display:block;color:var(--app-primary);margin-top:10px;font-weight:600}
.catalog button:hover{border-color:var(--app-primary)}
.catalog button:disabled{opacity:.5}
aside{background:var(--app-surface-alt);border-radius:14px;padding:16px}
article{border-top:1px solid var(--app-border);padding-top:14px;margin-top:14px}
small{display:block;color:var(--app-text-muted);margin:8px 0;line-height:1.6}
@media(max-width:760px){.workspace{grid-template-columns:1fr}.catalog{max-height:36vh}.row{flex-wrap:wrap}.row .el-input,.row .el-select{flex:1}}
</style>
