<template>
  <div class="page finance" v-loading="busy">
    <header>
      <div><small>经营概览 / 财务分析</small><h2>经营与财务</h2></div>
      <el-select v-model="store" clearable filterable placeholder="全部授权门店" @change="load">
        <el-option v-for="s in shops" :key="s.id" :value="s.id" :label="s.name"/>
      </el-select>
      <template v-if="tab!=='交接班'">
        <el-date-picker type="date" v-model="from" value-format="YYYY-MM-DD" :clearable="false" @change="load"/>
        至
        <el-date-picker type="date" v-model="to" value-format="YYYY-MM-DD" :clearable="false" @change="load"/>
      </template>
      <el-button type="primary" @click="load">刷新</el-button>
    </header>
    <el-alert v-if="failed" title="未获取到完整账目，请检查时间和门店后刷新" type="error" :closable="false"/>
    <template v-if="!failed && tab!=='交接班'">
      <div class="metrics">
        <section v-for="(x,i) in metrics" :key="x.label" class="page-card" :class="{hero:i===0}">
          {{ x.label }}<strong>{{ x.value }}</strong><span>{{ x.sub }}</span>
        </section>
      </div>
      <div class="panels">
        <section class="page-card">
          <header><h3>营业净额趋势</h3><small>最近 {{ chart.length }} 天 · 元</small></header>
          <div class="bars">
            <el-tooltip v-for="r in chart" :key="r.day" :content="r.day+'　¥'+money(r.value)">
              <div><i :style="{height:Math.max(2,r.value/peak*100)+'%'}" :class="{empty:!r.value}"/><small>{{ r.day.slice(5) }}</small></div>
            </el-tooltip>
          </div>
        </section>
        <section class="page-card">
          <header><h3>门店净额前五</h3><small>元</small></header>
          <div v-for="(r,i) in ranking.slice(0,5)" :key="r.name" class="rank">
            <b>0{{ i+1 }}</b><span>{{ shop(Number(r.name)) }}</span><strong>{{ money(r.net) }}</strong>
          </div>
          <el-empty v-if="!ranking.length" description="期间无已付订单" :image-size="50"/>
        </section>
      </div>
    </template>
    <section class="page-card">
      <el-tabs v-model="tab" @tab-change="changeTab">
        <el-tab-pane v-for="name in tabs" :key="name" :name="name" :label="name"/>
      </el-tabs>
      <template v-if="!failed">
        <template v-if="tab==='交接班'">
          <el-alert v-if="!store" title="请选择一家门店查看或办理交接班" :closable="false"/>
          <template v-else>
            <header>
              <h3>{{ active?'营业中 · '+time(active.opened_at)+' 开班':'当前未开班' }}</h3>
              <el-button v-if="!active && writable" type="primary" @click="operate()">开班</el-button>
              <el-button v-if="active && writable" type="primary" @click="prepare">办理交班</el-button>
            </header>
            <p>按班次内收退款发生时间统计。外部应收 = 订单收款 + 充值 − 全部退款 − 余额净支付。当前外部渠道为模拟支付。保留最近 30 班供查看。</p>
          </template>
        </template>
        <p v-else>{{ notes[tab] }}</p>
        <header v-if="tab!=='交接班' || store" class="tools">
          <div>共 {{ filtered.length }} 条</div>
          <el-switch v-if="tab==='支付对账'" v-model="only" active-text="仅差异" @change="page=1"/>
          <el-input v-model="keyword" placeholder="搜索明细" clearable @input="page=1"/>
          <el-button :disabled="!filtered.length" @click="download">导出 CSV</el-button>
        </header>
        <template v-if="filtered.length">
          <el-table :data="filtered.slice((page-1)*20,page*20)" stripe>
            <el-table-column v-for="k in columns" :key="k" :label="k" :prop="k" :min-width="width(k)" show-overflow-tooltip/>
          </el-table>
          <el-pagination v-model:current-page="page" :page-size="20" :total="filtered.length" :pager-count="5" layout="prev,pager,next"/>
        </template>
        <el-empty v-else-if="tab!=='交接班'||store" description="暂无匹配记录" :image-size="64"/>
      </template>
    </section>
    <el-dialog v-model="dialog" title="交班核对" width="min(460px,95%)" :close-on-click-modal="false">
      <template v-if="active">
        <p>{{ shop(store!) }} · 系统外部应收 ¥{{ money(expected(active)) }}</p>
        <label>实际外部净收（元）<el-input-number v-model="counted" :precision="2" :controls="false"/></label>
        <p v-if="counted!=null">预计差额 ¥{{ money(cents(counted)-expected(active)) }}</p>
        <el-input v-model="note" type="textarea" maxlength="200" placeholder="说明差额或交接事项"/>
        <p>提交时重新统计，交班后本班记录不可编辑。</p>
      </template>
      <template #footer><el-button type="primary" :disabled="counted==null || busy" @click="operate(active)">确认交班</el-button></template>
    </el-dialog>
  </div>
</template>
<script setup lang="ts">
import {ref,computed,onMounted} from 'vue'
import {ElMessageBox,ElMessage} from 'element-plus'
import {useAuthStore} from '@/stores/auth'
import {get,post} from '@/api/request'
import {listStores} from '@/api/org'
import type {StoreVO} from '@/types'
import {aggregate,cents,expected,money,net,reconcile,type Product,type Receipt,type Sale,type Shift} from './finance'
const auth=useAuthStore(),writable=auth.can('pay:payment:write')
const tabs=['营业日报','门店排名','商品毛利','会员储值','支付对账','交接班']
const notes:Record<string,string>={
  营业日报:'按订单付款日汇总，扣除截至查询时的累计退款。营业净额含余额消费，不含会员充值。',
  门店排名:'按期间营业净额降序排列，仅展示有付款记录的门店。客单价按含退款订单的全部付款笔数计算。',
  商品毛利:'净额按原价占比分摊，排除赠品和全退单，部分退款仍按原销售数量计成本。仅全域账号可见完整成本快照对应的估算毛利。',
  会员储值:'按充值支付成功日统计本金和累计退款，不含赠送金额。未指定门店的充值仅在全域汇总中展示。',
  支付对账:'逐笔核对内部订单与成功支付单。按双方入账日筛选，跨日或数据同步延迟可能造成差异，请扩大日期复查。'
}
const day=(d:Date)=>d.getFullYear()+'-'+String(d.getMonth()+1).padStart(2,'0')+'-'+String(d.getDate()).padStart(2,'0')
const today=new Date(),start=new Date()
start.setDate(start.getDate()-6)
const from=ref(day(start)),to=ref(day(today)),tab=ref('营业日报'),keyword=ref(''),only=ref(false)
const page=ref(1),store=ref<number>(),shops=ref<StoreVO[]>([])
const orders=ref<Sale[]>([]),products=ref<Product[]>([]),receipts=ref<Receipt[]>([]),shifts=ref<Shift[]>([])
const busy=ref(false),failed=ref(false),dialog=ref(false),counted=ref<number>(),note=ref('')
const shop=(id:number)=>shops.value.find(s=>s.id===id)?.name||(id?'门店 #'+id:'未指定门店')
const time=(s:string)=>s?.replace('T',' ')||'—'
const active=computed(()=>shifts.value.find(x=>x.active))
const ranking=computed(()=>aggregate(orders.value,o=>String(o.store)).sort((a,b)=>b.net-a.net))
const daily=computed(()=>aggregate(orders.value,o=>o.day))
const topups=computed(()=>receipts.value.filter(r=>r.kind==='TOPUP'))
const checks=computed(()=>reconcile(orders.value,receipts.value))
const chart=computed(()=>{
  const entries=[]
  const d=new Date(to.value+'T12:00:00')
  for(let i=0;i<7 && day(d)>=from.value;i++,d.setDate(d.getDate()-1)){
    const date=day(d)
    entries.unshift({day:date,value:daily.value.find(r=>r.name===date)?.net||0})
  }
  return entries
})
const peak=computed(()=>Math.max(1,...chart.value.map(d=>d.value)))
const metrics=computed(()=>{
  const value=orders.value.reduce((a,o)=>a+net(o),0)
  return [
    {label:'营业净额',value:'¥'+money(value),sub:orders.value.length+' 笔付款订单'},
    {label:'订单累计退款',value:'¥'+money(orders.value.reduce((s,o)=>s+cents(o.returned),0)),sub:'按原订单日归属'},
    {label:'储值净充值',value:'¥'+money(topups.value.reduce((s,o)=>s+net(o),0)),sub:topups.value.length+' 笔充值'},
    {label:'对账差异',value:checks.value.filter(r=>r.reason!=='一致').length,sub:'订单与支付单逐笔核对'}
  ]
})
const rows=computed<Record<string,string|number>[]>(()=>{
  if(tab.value==='商品毛利')return products.value.map(p=>({
    商品:p.name,编号:p.id,销量:p.qty,分摊净额:money(cents(p.net)),成本:p.cost==null?'—':money(cents(p.cost)),
    估算毛利:p.cost==null?'—':money(cents(p.net)-cents(p.cost)),毛利率:p.cost==null||!Number(p.net)?'—':((1-p.cost/p.net)*100).toFixed(1)+'%'
  }))
  if(tab.value==='会员储值')return topups.value.map(r=>({日期:r.day,门店:shop(r.store),支付单号:r.payment,充值本金:money(cents(r.paid)),退款:money(cents(r.returned)),净充值:money(net(r))}))
  if(tab.value==='支付对账')return checks.value.filter(x=>!only.value||x.reason!=='一致').map(r=>({
    核对结果:r.reason,门店:shop(r.store),订单号:r.number,支付单号:r.payment||'—',渠道:r.channel==='BALANCE'?'余额':r.channel==='MOCK'?'模拟':r.channel||'—',
    交易净额:money(r.trade),支付净额:money(r.pay),差额:money(r.trade-r.pay)
  }))
  if(tab.value==='交接班')return shifts.value.map(s=>({
    班次:s.id,开班时间:time(s.opened_at),开班人:s.opened_by,订单收款:money(cents(s.sales)),充值:money(cents(s.topups)),退款:money(cents(s.refunds)),
    余额净付:money(cents(s.wallet_net)),外部应收:money(expected(s)),外部实收:s.active?'—':money(cents(s.counted)),差额:s.active?'—':money(cents(s.counted)-expected(s)),
    交班时间:time(s.closed_at),交班人:s.closed_by||'—',备注:s.note
  }))
  const rank=tab.value==='门店排名'
  return (rank?ranking.value:daily.value).map((r,i)=>({
    [rank?'排名':'日期']:rank?i+1:r.name,...(rank?{门店:shop(Number(r.name))}:{}),付款单数:r.count,实付:money(r.paid),退款:money(r.refund),营业净额:money(r.net),客单价:money(r.net/r.count)
  }))
})
const filtered=computed(()=>rows.value.filter(r=>Object.values(r).join(' ').includes(keyword.value.trim())))
const columns=computed(()=>Object.keys(filtered.value[0]||{}))
const width=(k:string)=>k.includes('单号')?220:k.includes('时间')?180:['门店','商品','备注'].includes(k)?160:110
function download(){
  const escape=(v:unknown)=>'"'+String(v).replace(/^([\s]*[=+@-])/,"'$1").replace(/"/g,'""')+'"'
  const csv=[columns.value,...filtered.value.map(r=>columns.value.map(k=>r[k]))].map(r=>r.map(escape).join(',')).join('\r\n')
  const a=document.createElement('a')
  a.href=URL.createObjectURL(new Blob(['\uFEFF'+csv],{type:'text/csv;charset=utf-8'}))
  a.download=tab.value+'-'+(tab.value==='交接班'?store.value:from.value+'至'+to.value)+'.csv'
  a.click()
  setTimeout(()=>URL.revokeObjectURL(a.href),1000)
}
let request=0
async function load(){
  const id=++request
  busy.value=true
  page.value=1
  try{
    if(!shops.value.length)shops.value=await listStores()
    if(tab.value==='交接班'){
      const result=store.value?await get<Shift[]>('/pay/finance/shifts/'+store.value):[]
      if(request===id)shifts.value=result
    }else{
      const params={from:from.value,to:to.value,storeId:store.value||undefined}
      const [a,b]=await Promise.all([get<{orders:Sale[];products:Product[]}>('/trade/finance',params),get<Receipt[]>('/pay/finance',params)])
      if(request!==id)return
      orders.value=a.orders
      products.value=a.products
      receipts.value=b
    }
    if(request===id)failed.value=false
  }catch{if(id===request)failed.value=true}
  finally{if(request===id)busy.value=false}
}
function changeTab(){keyword.value='';page.value=1;load()}
function prepare(){counted.value=undefined;note.value='';dialog.value=true}
async function operate(s?:Shift){
  if(!store.value||busy.value)return
  if(!s && !await ElMessageBox.confirm('确认在 '+shop(store.value)+' 开班？','开班').then(()=>true,()=>false))return
  busy.value=true
  try{
    await post('/pay/finance/shifts/'+store.value+(s?'/close':'/open'),s?{id:s.id,counted:counted.value,note:note.value}:{})
    ElMessage.success(s?'交班已记录':'已开班')
  }finally{dialog.value=false;await load()}
}
onMounted(load)
</script>
<style scoped>
.finance{display:grid;grid-template-columns:minmax(0,1fr);gap:18px}
header,.rank{display:flex;align-items:center;gap:10px;flex-wrap:wrap}
header>:first-child,.rank span{margin-right:auto}
h2,h3{margin:5px 0}
header .el-select,.tools .el-input{width:190px}
header :deep(.el-date-editor){width:150px}
small,p,.rank b{color:var(--app-text-muted);font-size:13px;line-height:1.7}
.metrics,.panels{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:16px}
.metrics section{display:grid;gap:10px;font-size:14px;overflow-wrap:anywhere}
.metrics strong{font-size:clamp(19px,2vw,30px);font-variant-numeric:tabular-nums}
.metrics span{opacity:.75;font-size:12px}
.hero{background:linear-gradient(120deg,#073c35,#0b7560);color:white}
.panels{grid-template-columns:1.4fr 1fr}
.bars{display:flex;gap:6px;height:156px;margin-top:26px}
.bars div{flex:1;text-align:center;display:flex;flex-direction:column;align-items:center;justify-content:flex-end;gap:6px}
.bars i{background:linear-gradient(#27ad92,#087061);border-radius:6px 6px 0 0;width:min(38px,76%);min-height:3px}
.bars i.empty{background:var(--app-border)}
.rank{font-size:14px;padding:9px 0;border-bottom:1px solid var(--app-border)}
.tools,.el-pagination{margin:14px 0}
@media(max-width:1050px){.metrics{grid-template-columns:repeat(2,minmax(0,1fr))}.panels{grid-template-columns:minmax(0,1fr)}}
@media(max-width:560px){.bars{gap:0}.bars small{font-size:10px}.finance .page-card{padding:12px}.metrics{gap:8px}header :deep(.el-date-editor){width:43%}}
</style>
