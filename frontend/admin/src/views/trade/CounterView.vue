<template>
  <div class="page counter" v-loading="loading">
    <header>
      <div><small>堂食服务 · {{ kitchen?'每 8 秒刷新':'按桌点餐 · 每 16 秒刷新' }}</small><h2>{{ kitchen?'后厨看板':'堂食收银台' }}</h2></div>
      <el-select v-model="store" filterable placeholder="选择门店" :disabled="busy || editing" @change="changeStore">
        <el-option v-for="s in stores" :key="s.id" :value="s.id" :label="s.name"/>
      </el-select>
      <el-button :disabled="!store || busy" @click="load()">刷新</el-button>
      <el-button v-if="!kitchen || auth.can('trade:table:list')" type="primary" :disabled="busy" @click="switchView">{{ kitchen?'返回收银台':'打开后厨' }}</el-button>
    </header>
    <el-alert v-if="failed" type="error" title="数据更新失败，请刷新重试" :closable="false"/>
    <el-empty v-else-if="!store" description="暂无可用门店"/>
    <template v-else-if="kitchen">
      <div class="row summary"><span>已付款堂食 · {{ paid.length }} 单 · {{ portions }} 份</span><small>等待超过 15 分钟以橙色标记</small></div>
      <div class="lanes">
        <section v-for="(name,stage) in steps" :key="stage" class="lane">
          <h3>{{ name }} <span>{{ byStage(stage).length }}</span></h3>
          <article v-for="o in byStage(stage)" :key="o.order_no" class="page-card">
            <div class="row"><strong>{{ o.table_no }} 桌</strong><b :class="{late:o.age_seconds>=900}">{{ Math.floor(o.age_seconds/60) }} 分钟</b></div>
            <small>{{ o.order_no }} · {{ o.guest_count }} 人</small>
            <p v-if="o.remark" class="note">{{ o.remark }}</p>
            <p v-if="Number(o.refunded_amount)>0" class="late">已部分退款，请与前台核对菜品</p>
            <div v-for="(line,i) in o.lines" :key="i" class="dish">
              <div>{{ line.is_gift?'赠 · ':'' }}{{ line.product_name }}<small>{{ line.spec }}</small></div><b>× {{ line.qty }}</b>
            </div>
            <el-button type="primary" :disabled="busy" @click="advance(o)">{{ actions[stage] }}</el-button>
          </article>
          <p v-if="!byStage(stage).length" class="quiet">暂无{{ name }}订单</p>
        </section>
      </div>
    </template>
    <template v-else>
      <section class="page-card">
        <div class="row">
          <h3>桌台　{{ tables.length }}</h3>
          <el-input v-model="filter" clearable placeholder="搜索桌号或名称" style="max-width:210px"/>
          <small>挂单 {{ tabs.length }}　待付款 {{ unpaid.length }}　后厨 {{ paid.length }}</small>
        </div>
        <el-empty v-if="!tables.length" description="请先在「桌台点餐码」创建并启用桌台"/>
        <div class="tables">
          <button v-for="t in shown" :key="t.id" :class="{occupied:active(t.id),selected:t.id===selected}" @click="selected=t.id">
            <strong>{{ t.tableNo }}</strong><small>{{ t.capacity }} 座</small>
            <span>{{ state(t.id) }}</span>
          </button>
        </div>
      </section>
      <section v-if="focus" class="page-card">
        <div class="row">
          <h3>{{ focus.tableNo }} 桌{{ focus.name && focus.name !== focus.tableNo ? ' · ' + focus.name : '' }}</h3>
          <el-button v-if="held" :disabled="busy" @click="discard(held)">撤销挂单</el-button>
          <el-button type="primary" :disabled="busy" @click="editing=true">{{ held?'取单改菜':active(selected)?'加菜另开单':'开台点餐' }}</el-button>
        </div>
        <p v-if="held">{{ held.guests }} 人 · 已挂 {{ count(held) }} 份　{{ held.remark }}</p>
        <small>挂单不锁库存，已下单后加菜单独结算。已付款退菜请到订单管理办理退款，并通知后厨。</small>
      </section>
      <section class="page-card">
        <div class="row"><h3>进行中的堂食单</h3><el-switch v-model="only" active-text="只看当前桌"/></div>
        <el-empty v-if="!shownOrders.length" description="暂无进行中的订单" :image-size="68"/>
        <article v-for="o in shownOrders" :key="o.order_no" class="receipt">
          <div><strong>{{ o.table_no }}</strong>　<el-tag :type="o.status==='CREATED'?'warning':'success'">{{ o.status==='CREATED'?'待付款':steps[o.stage] }}</el-tag>
            <small>{{ o.order_no }} · {{ o.guest_count }} 人</small></div>
          <div>{{ o.lines.map(x=>x.product_name+' '+(x.spec||'')+' ×'+x.qty).join('、') }}<small>{{ o.remark }}</small></div>
          <b>¥{{ Number(o.payable_amount).toFixed(2) }}</b>
          <div v-if="o.status==='CREATED'">
            <el-button :disabled="busy" @click="settle(o,false)">取消订单</el-button>
            <el-button v-if="auth.can('pay:payment:write')" type="primary" :disabled="busy" @click="settle(o,true)">模拟收款</el-button>
          </div>
          <el-button v-else-if="o.stage===2" :disabled="busy" @click="advance(o)">确认送达</el-button>
        </article>
      </section>
    </template>
    <TabEditor v-if="editing && focus" :key="store+'-'+focus.id" :store="store" :table="focus" :tab="held" @close="finish"/>
  </div>
</template>
<script setup lang="ts">
import {computed,ref,onMounted,onUnmounted,watch} from 'vue'
import {useRoute,useRouter} from 'vue-router'
import {ElMessage,ElMessageBox} from 'element-plus'
import {useAuthStore} from '@/stores/auth'
import {get,post} from '@/api/request'
import {listStores} from '@/api/org'
import {pageTables,cancelOrder} from '@/api/trade'
import {mockNotify} from '@/api/pay'
import type {StoreVO,DiningTableVO} from '@/types'
import TabEditor from './TabEditor.vue'
import type {Tab} from './counter'

type Line={product_name:string;spec:string;qty:number;is_gift:number}
type Ticket={table_no:string;table_id:number;order_no:string;pay_no:string;status:string;stage:number;age_seconds:number;remark:string;guest_count:number;payable_amount:string;refunded_amount:string}
type Order=Ticket & {lines:Line[]}
const auth=useAuthStore(),route=useRoute(),router=useRouter()
const kitchen=computed(()=>route.name==='kitchen')
const steps=['待接单','制作中','待送达'],actions=['接单制作','完成出餐','确认送达']
const stores=ref<StoreVO[]>([]),tables=ref<DiningTableVO[]>([]),tabs=ref<Tab[]>([]),orders=ref<Order[]>([])
const store=ref(0),selected=ref(0),filter=ref(''),only=ref(false),editing=ref(false)
const loading=ref(false),failed=ref(false),busy=ref(false)
const api=computed(()=>'/trade/counter/'+store.value)
const shown=computed(()=>tables.value.filter(t=>(t.tableNo+t.name).includes(filter.value.trim())))
const focus=computed(()=>tables.value.find(t=>t.id===selected.value))
const held=computed(()=>tabs.value.find(t=>t.tableId===selected.value))
const shownOrders=computed(()=>orders.value.filter(o=>!only.value||o.table_id===selected.value))
const unpaid=computed(()=>orders.value.filter(o=>o.status==='CREATED'))
const paid=computed(()=>orders.value.filter(o=>o.status==='PAID'))
const portions=computed(()=>paid.value.reduce((sum,o)=>sum+o.lines.reduce((s,x)=>s+x.qty,0),0))
const byStage=(stage:number)=>paid.value.filter(o=>o.stage===stage)
const count=(tab:Tab)=>tab.items.reduce((n,i)=>n+i.qty,0)
function state(id:number){
  const tab=tabs.value.find(x=>x.tableId===id)
  if(tab)return '挂单 · '+count(tab)+' 份'
  if(unpaid.value.some(o=>o.table_id===id))return '待付款'
  const ticket=paid.value.find(o=>o.table_id===id)
  return ticket?steps[ticket.stage]:'空闲'
}
function active(id:number){return state(id)!=='空闲'}
function changeStore(){
  tables.value=[]
  orders.value=[]
  tabs.value=[]
  selected.value=0
  filter.value=''
  only.value=false
  load()
}
function switchView(){router.push({path:kitchen.value?'/trade/pos':'/trade/kitchen',query:{store:store.value}})}
function finish(){editing.value=false;load()}
let generation=0,timer=0,ticks=0
let fetching=false
async function load(quiet=false){
  if(!store.value)return
  fetching=true
  const run=++generation
  loading.value=quiet!==true
  try{
    const [rows,desks,drafts]=await Promise.all([
      get<(Ticket&Line)[]>(api.value+'/tickets'),
      kitchen.value?[]:pageTables({storeId:store.value,status:1}),
      kitchen.value?[]:get<Tab[]>(api.value+'/tabs')
    ])
    if(run!==generation)return
    const map=new Map<string,Order>()
    for(const row of rows){
      if(!map.has(row.order_no))map.set(row.order_no,{...row,lines:[]})
      map.get(row.order_no)!.lines.push(row)
    }
    orders.value=[...map.values()]
    tables.value=desks
    tabs.value=drafts
    if(!focus.value)selected.value=desks[0]?.id||0
    failed.value=false
  }catch{if(run===generation)failed.value=true}
  finally{if(run===generation){loading.value=false;fetching=false}}
}
async function act(job:()=>Promise<unknown>,confirm?:string){
  if(busy.value)return
  busy.value=true
  try{
    if(confirm && !await ElMessageBox.confirm(confirm,'确认操作').then(()=>true,()=>false))return
    await job()
  }finally{await load(true);busy.value=false}
}
function discard(t:Tab){
  act(()=>post(api.value+'/tabs/'+t.tableId+'/'+t.revision+'/discard'),'撤销当前桌挂单？未提交的菜品将被清空。')
}
function advance(o:Order){
  act(()=>post(api.value+'/tickets/'+o.order_no+'/'+(o.stage+1)),o.stage===2?'确认 '+o.table_no+' 已送达并完成该订单？':undefined)
}
function settle(o:Order,pay:boolean){
  act(async()=>{
    if(!pay)return cancelOrder(o.order_no,'收银台取消')
    try{await mockNotify({payNo:o.pay_no,amount:o.payable_amount,success:true})}
    catch{ElMessage.error('收款未确认，请核对支付单和订单状态')}
  },pay?'模拟收款 ¥'+o.payable_amount+'，不会产生真实资金交易。确认后订单将进入后厨。':'取消 '+o.table_no+' 的未付款订单并释放库存？')
}
watch(kitchen,()=>{editing.value=false;load()})
onMounted(async()=>{
  try{
    stores.value=(await listStores()).filter(s=>s.status===1)
    store.value=stores.value.find(s=>s.id===Number(route.query.store))?.id||stores.value[0]?.id||0
    await load()
  }catch{failed.value=true}
})
timer=window.setInterval(()=>{
  ticks++
  if((kitchen.value || ticks%2===0) && !editing.value && !busy.value && !fetching && !document.hidden)load(true)
},8000)
onUnmounted(()=>window.clearInterval(timer))
</script>
<style scoped>
header,.row,.dish{display:flex;gap:12px;align-items:center;flex-wrap:wrap}
header>div:first-child,.row>:first-child,.dish>div{margin-right:auto}
header .el-select{width:min(100%,260px)}
h2,h3{margin:4px 0}
small,.quiet{display:block;font-size:13px;color:var(--app-text-muted);line-height:1.75}
.tables{display:grid;grid-template-columns:repeat(auto-fill,minmax(126px,1fr));gap:12px;margin-top:18px;max-height:36vh;overflow:auto}
.tables button{color:var(--app-text);display:grid;grid-template-columns:1fr auto;gap:8px;text-align:left;padding:16px;border-radius:14px;border:1px solid var(--app-border);background:var(--app-surface-alt);cursor:pointer}
.tables span{grid-column:span 2}
.tables .occupied{background:var(--app-sidebar-active);color:var(--app-primary)}
.tables button:hover,.tables .selected{border-color:var(--app-primary);box-shadow:inset 0 0 0 1px var(--app-primary)}
strong{font-size:19px;overflow-wrap:anywhere}
.counter{display:flex;flex-direction:column;gap:18px}
.summary { padding:14px 18px; background:white; border:1px solid var(--app-border); border-radius:14px; font-weight:600; }
.summary small { font-weight:400; }
.lanes { display:grid; grid-template-columns:repeat(3,minmax(0,1fr)); gap:16px; }
.lane { --accent:#b7650e; background:#fff4df; border-radius:16px; padding:16px; }
.lane:nth-child(2) { --accent:#2b65ad; background:#eaf1fc; }
.lane:nth-child(3) { --accent:#16825d; background:#e2f4eb; }
.lane h3 { color:var(--accent); display:flex; align-items:center; gap:8px; font-size:16px; }
.lane h3 span { background:#fffd; font:600 14px/24px var(--app-font-family); padding:0 8px; border-radius:9px; }
.lane .quiet { text-align:center; padding:28px 0; }
article{overflow-wrap:anywhere}
.lane article{margin-top:14px;padding:16px;border:1px solid var(--app-border);box-shadow:0 3px 12px #132e2308}
.lane .el-button{width:100%;margin-top:12px}
.note,.late{color:#c06513;font-weight:600}
.receipt,.dish{border-top:1px solid var(--app-border);padding:14px 0;margin-top:10px}
.receipt{display:grid;grid-template-columns:minmax(165px,1fr) 2fr auto auto;align-items:center;gap:14px}
.dish{font-weight:600;flex-wrap:nowrap;padding-bottom:0}
.dish b{white-space:nowrap}
@media(max-width:760px) {
  header { gap:8px; }
  header>div:first-child { flex:1 0 100%; }
  header h2 { display:none; }
  header .el-select { flex:1; min-width:106px; }
  header .el-button { padding-inline:10px; }
  .counter { gap:12px; }
  .summary { gap:3px; font-size:14px; }
  .lanes { grid-template-columns:1fr; gap:10px; }
  .lane { padding:12px; }
  .lane .quiet { padding:0; margin:4px 0; }
}
@media(max-width:1050px){.receipt{grid-template-columns:1fr}.counter .el-button+.el-button{margin-left:0}}
</style>
