<template>
  <div class="page center" v-loading="loading">
    <header>
      <div><small>AI 助手 / 门店经营</small><h2>AI 智能经营中心</h2></div>
      <el-select v-model="selected" filterable clearable placeholder="全部授权门店" :disabled="asking" @change="load">
        <el-option v-for="(name,id) in stores" :key="id" :value="Number(id)" :label="name"/>
      </el-select>
      <el-select v-model="period" :disabled="asking" @change="load">
        <el-option v-for="(name,k) in periods" :key="k" :label="name" :value="k"/>
      </el-select>
      <el-button :disabled="asking" @click="load">刷新</el-button>
    </header>
    <el-alert v-if="error" type="error" :title="error" :closable="false"/>
    <template v-if="data">
      <section class="brief">
        <div class="summary">
          <div class="stamp">{{ selected?stores[selected]:'全部授权门店' }}　·　{{ data.trade.current.from }} 至 {{ data.trade.current.to }}</div>
          <h2>{{ headline(data) }}</h2>
          <p>对比 {{ data.trade.previous.from }} 至 {{ data.trade.previous.to }}，有效订单不含全额退款。</p>
        </div>
        <div class="trend">
          <small>每日净营收 · 元</small>
          <div class="bars">
            <el-tooltip v-for="d in data.trade.daily" :key="d.date" :content="d.date+' · '+money(d.paidAmount)+' · '+d.orderCount+' 单'">
              <span :style="{height:Math.max(3,100*d.paidAmount/peak)+'%'}"/>
            </el-tooltip>
          </div>
          <div class="ends"><small>{{ data.trade.current.from }}</small><small>{{ data.trade.current.to }}</small></div>
        </div>
      </section>
      <div class="metrics">
        <section class="page-card" v-for="m in metrics" :key="m.name">
          {{ m.name }}<strong>{{ m.value }}</strong><small>环比 {{ m.delta }}</small>
        </section>
      </div>
      <section class="page-card">
        <header><h3>问经营数据</h3><el-button link type="primary" @click="$router.push('/ai/insight')">巡检、执行与复盘 →</el-button></header>
        <div class="ask">
          <el-input v-model="question" :disabled="asking" maxlength="300" clearable placeholder="例如，近 7 天哪家店营收下滑？" @keyup.enter="ask(false)"/>
          <el-button type="primary" :loading="asking" @click="ask(false)">查询</el-button>
          <el-button v-if="!selected" :loading="asking" @click="ask(true)">AI 深度分析</el-button>
        </div>
        <div class="chips">
          <button v-for="q in prompts" :key="q" :disabled="asking" @click="question=q;ask(false)">{{ q }}</button>
        </div>
        <small>快捷查询按所选范围计算。{{ selected?'单店只使用本店数据，清空门店筛选后可使用全范围分析。':'AI 深度分析会调用经营参谋，使用账号授权范围，记录分析历史。' }}</small>
        <div v-if="answer" class="answer"><b>{{ source }}</b><p>{{ answer }}</p></div>
      </section>
      <el-alert v-if="data.warning" type="warning" :title="data.warning" :closable="false"/>
      <div class="columns">
        <section class="page-card">
          <header><h3>经营预警 · {{ alerts.length }}</h3><small>按风险排序</small></header>
          <el-empty v-if="!alerts.length" description="未触发本期交易预警" :image-size="60"/>
          <article v-for="a in alerts" :key="a.code">
            <el-tag :type="a.level==='HIGH'?'danger':a.level==='INFO'?'info':'warning'" size="small">{{ a.level==='HIGH'?'优先':a.level==='INFO'?'提示':'关注' }}</el-tag>
            <b>{{ a.title }}</b><p>{{ a.evidence }}</p><div class="advice">{{ a.advice }}</div>
          </article>
        </section>
        <section class="page-card">
          <header><h3>商品优化</h3><small>按商品明细金额前十</small></header>
          <el-empty v-if="!products.length" description="本期没有商品成交记录" :image-size="60"/>
          <div class="scroll">
            <article v-for="(p,index) in products" :key="p.productId">
              <header><b>{{ index+1 }}　{{ p.productName }}</b><span>{{ p.qty }} 份 · {{ money(p.amount) }}</span></header>
              <small>销量环比 {{ p.delta }}</small><p>{{ p.action }}</p>
            </article>
          </div>
          <small>明细金额未分摊整单优惠和退款。上期未进入前十时不推断销量增减。</small>
        </section>
      </div>
      <section v-if="!selected" class="page-card">
        <header><h3>门店诊断 · {{ comparisons.length }} 家</h3>
          <el-switch v-model="onlyRisk" :disabled="!data.priorStores" :active-text="'仅看下滑预警 '+risks.length"/>
          <el-input v-model="search" placeholder="查找门店" clearable/>
        </header>
        <p>上期至少 5 单且净营收下降 20% 及以上触发预警。无单不代表停业。</p>
        <el-table :data="shown" max-height="450" empty-text="没有匹配门店">
          <el-table-column prop="name" label="门店" min-width="160"/>
          <el-table-column prop="qty" label="有效单" width="85"/>
          <el-table-column label="本期净营收" min-width="110"><template #default="{row}">{{ money(row.sales) }}</template></el-table-column>
          <el-table-column label="上期净营收" min-width="110"><template #default="{row}">{{ data.priorStores?money(row.base):'—' }}</template></el-table-column>
          <el-table-column label="环比" min-width="110"><template #default="{row}"><span :class="{risk:row.risk}">{{ row.delta }}</span></template></el-table-column>
          <el-table-column prop="action" label="建议" min-width="165"/>
          <el-table-column width="84" fixed="right"><template #default="{row}"><el-button link type="primary" :disabled="asking||!stores[row.id]" @click="drill(row.id)">诊断</el-button></template></el-table-column>
        </el-table>
      </section>
    </template>
  </div>
</template>
<script setup lang="ts">
import { routeQuestion } from './routeQuestion'
import {computed,onMounted,ref} from 'vue'
import {get,errMsg} from '@/api/request'
import {runInsightAgent} from '@/api/ai'
import {headline,compareStores,compareProducts,change,money,quickAnswer,type Snapshot} from './operations'
const periods:Record<string,string>={last_7_days:'近7天',last_14_days:'近14天',last_30_days:'近30天',this_week:'本周',last_week:'上周',this_month:'本月',last_month:'上月'}
const stores=ref<Record<string,string>>({}),selected=ref<number>(),period=ref('last_7_days')
const data=ref<Snapshot>(),loading=ref(false),asking=ref(false),onlyRisk=ref(false)
const question=ref(''),answer=ref(''),source=ref(''),error=ref(''),search=ref('')
const prompts=computed(()=>[selected.value?'本店有哪些异常？':'哪家店营收下滑？','最近热销商品怎么备货？','退款多少？','会员复购率是多少？'])
const peak=computed(()=>Math.max(1,...(data.value?.trade.daily.map(d=>d.paidAmount)||[])))
const comparisons=computed(()=>data.value?compareStores(data.value):[])
const risks=computed(()=>comparisons.value.filter(r=>r.risk).sort((a,b)=>(b.base-b.sales)-(a.base-a.sales)))
const shown=computed(()=>(onlyRisk.value?risks.value:comparisons.value).filter(r=>r.name.includes(search.value.trim())))
const products=computed(()=>data.value?compareProducts(data.value):[])
const alerts=computed(()=>{
  const list=[...(data.value?.diagnosis.anomalies||[])]
  if(!selected.value && risks.value.length)list.push({code:'stores',level:'HIGH',title:risks.value.length+' 家门店净营收下滑',
    evidence:risks.value.slice(0,3).map(r=>r.name+' '+r.delta).join('、'),advice:'下方切换至仅看下滑预警，逐店查看单量和客单价。'})
  const levels=['HIGH','MEDIUM','LOW','INFO']
  return list.sort((a,b)=>levels.indexOf(a.level)-levels.indexOf(b.level))
})
const metrics=computed(()=>{
  if(!data.value)return []
  const {current:a,previous:b}=data.value.trade
  return [
    {name:'净营收',value:money(a.paidAmount),delta:change(a.paidAmount,b.paidAmount)},
    {name:'有效订单',value:a.orderCount+' 单',delta:change(a.orderCount,b.orderCount)},
    {name:'客单价',value:money(a.avgTicket),delta:change(a.avgTicket,b.avgTicket)},
    {name:'订单退款',value:money(a.refundAmount),delta:change(a.refundAmount,b.refundAmount)}
  ]
})
let seq=0
async function load(){
  const id=++seq
  loading.value=true
  data.value=undefined
  answer.value=error.value=''
  onlyRisk.value=false
  try{
    const result=await get<Snapshot>('/insight/ai/center',{period:period.value,storeId:selected.value||undefined},{timeout:45000})
    if(id!==seq)return
    stores.value=result.stores
    data.value=result
  }catch(e){if(id===seq)error.value=errMsg(e)}
  finally{if(id===seq)loading.value=false}
}
function drill(id:number){selected.value=id;question.value='';load();document.querySelector('.center')?.scrollIntoView()}
async function ask(deep:boolean){
  if(asking.value||!data.value)return
  const q=question.value.trim()
  if(!q){ source.value='经营中心';answer.value='想看哪个指标？可以输入“近 7 天营收是多少？”';return }
  asking.value=true
  answer.value=''
  try{
    const guide=await routeQuestion('CENTER',q)
    if(guide){source.value='经营中心助手';answer.value=guide.text;return}
    const compact=q.replace(/\s/g,'').replace('上个月','上月')
    const key=Object.keys(periods).find(k=>compact.includes(periods[k]))
    if(key && key!==period.value){period.value=key;await load()}
    const d=data.value
    if(!d)return
    const label=(selected.value?stores.value[selected.value]:'授权范围')+' · '+periods[period.value]
    if(deep && !selected.value){
      const res=await runInsightAgent({goal:q,period:period.value})
      source.value=(res.sourceLabel||res.source)+' · '+(res.periodLabel||label)
      answer.value=res.reply||'尚未生成结论，请查看经营参谋执行历史。'
      return
    }
    source.value=label+' · 指标查询'
    if(!key && /昨天|昨日|今天|今日|\d+天|上季度|去年/.test(compact)){
      answer.value='该时间范围暂不支持，请从顶部选择查询周期。'
    }else if(/哪家|哪些店|排名|门店排行/.test(q)){
      const drop=/下滑|下降|跌/.test(q)
      const list=drop?comparisons.value.filter(r=>r.sales<r.base).sort((a,b)=>(b.base-b.sales)-(a.base-a.sales)):comparisons.value.filter(r=>r.qty)
      answer.value=selected.value?'请清空门店筛选再做跨店比较。':drop&&!d.priorStores?'上期明细不可用。':
        list.slice(0,5).map(r=>r.name+'　'+money(r.sales)+'，环比 '+r.delta).join('\n')||'未找到符合条件的门店。'
    }else answer.value=quickAnswer(q,d)||'快捷查询支持营收、单量、客单价、退款、复购、热销商品和预警。复杂问题请使用全范围 AI 深度分析。'
  }catch(e){source.value='查询失败';answer.value=errMsg(e)}
  finally{asking.value=false}
}
onMounted(load)
</script>
<style scoped>
.center{scroll-margin-top:84px;display:grid;grid-template-columns:minmax(0,1fr);gap:18px}
header,.chips,.ends,.ask{display:flex;align-items:center;gap:10px;flex-wrap:wrap}
header>:first-child,.ends>:first-child{margin-right:auto}
h2,h3,p{margin:5px 0}
header .el-select,header .el-input{width:185px}
small,p{color:var(--app-text-muted);font-size:13px;line-height:1.75}
.brief,.columns,.metrics{display:grid;gap:16px;grid-template-columns:repeat(2,minmax(0,1fr))}
.brief{grid-template-columns:1.5fr 1fr;padding:26px 30px;border-radius:18px;color:#fff;align-items:center;background:var(--app-feature-bg)}
.stamp,.brief small,.brief p{color:#ffe0c1;font-size:13px}
.summary h2{color:#fff;line-height:1.6;font-size:clamp(17px,1.6vw,24px);margin:12px 0}
.trend{padding-left:24px;border-left:1px solid #ffffff26}
.bars{display:flex;justify-content:space-around;align-items:flex-end;gap:5px;height:90px;margin:8px 0}
.bars span{flex:1;max-width:36px;background:#ff9659;border-radius:5px 5px 0 0}
.bars span:hover{background:#ffe3a1}
.metrics{grid-template-columns:repeat(4,minmax(0,1fr));font-size:14px}
.metrics strong{display:block;margin:8px 0;font-size:clamp(19px,2vw,28px);overflow-wrap:anywhere}
.ask,.chips{margin:14px 0}
.ask .el-input{flex:1;min-width:200px}
.chips button{border:1px solid var(--app-border);border-radius:24px;background:var(--app-surface-alt);color:var(--app-text);padding:8px 14px;cursor:pointer}
.chips button:hover{color:var(--app-primary);border-color:currentColor}
.answer,.advice{background:var(--app-sidebar-active);color:var(--app-primary);padding:14px;border-radius:12px;font-size:14px;line-height:1.6}
.answer{margin-top:14px;white-space:pre-wrap;overflow-wrap:anywhere}
.answer p{color:var(--app-text)}
article{padding:16px 0;border-top:1px solid var(--app-border);font-size:14px;overflow-wrap:anywhere}
article .el-tag{margin-right:10px}
.scroll{max-height:360px;overflow:auto}
.risk{color:var(--app-danger)}
@media(max-width:900px){.brief,.columns{grid-template-columns:minmax(0,1fr)}.metrics{grid-template-columns:repeat(2,minmax(0,1fr))}.trend{padding:0;border:0}}
@media(max-width:520px){.center .page-card,.brief{padding:14px}.metrics,.chips{gap:8px}.chips button{font-size:12px}.ask .el-input{flex-basis:100%}header .el-select{width:46%}}
</style>
