<template>
  <main class="page manager">
    <header class="tools">
      <div class="identity"><el-icon><MagicStick/></el-icon>AI 值班店长</div>
      <el-select aria-label="巡查范围" :model-value="store" filterable :disabled="busy" @change="changeStore">
        <el-option label="全部授权门店" :value="0"/>
        <el-option v-for="(name,id) in stores" :key="id" :label="name" :value="Number(id)"/>
      </el-select>
      <el-select aria-label="统计周期" v-model="period" :disabled="busy" @change="refresh">
        <el-option v-for="n in [7,14,30]" :key="n" :value="'last_'+n+'_days'" :label="'近 '+n+' 天'"/>
      </el-select>
      <el-button :icon="Refresh" :disabled="busy" aria-label="刷新值班数据" @click="refresh">刷新</el-button>
    </header>

    <section class="stage">
      <img src="./cloche.svg" alt=""/>
      <div class="greet"><i/> 食刻云　/　{{ store ? '单店值班' : '经营分析' }}　·　{{ scope }}</div>
      <h1>{{ store ? '下一班，准备好了吗？' : '今天，先忙哪件事？' }}</h1>
      <form class="command" @submit.prevent="send">
        <el-icon><MagicStick/></el-icon>
        <input v-model="goal" maxlength="300" :disabled="busy || !data" :aria-label="store?'单店指令':'经营分析目标'"
          :placeholder="store?'试试「明天预计 120 单」或「哪些桌在等？」':'问我营收、复购、券核销，或直接开始经营诊断'"/>
        <button :aria-label="store?'查询':'分析'" :disabled="busy || !data"><span>{{ store ? '查询' : '分析' }}</span><el-icon><Right/></el-icon></button>
      </form>
      <div class="shortcuts">
        <button v-if="!store" :disabled="busy || !shops.length" @click="changeStore(shops[0].id)"><el-icon><Shop/></el-icon>巡查重点店</button>
        <button v-else :disabled="busy || !data" @click="focusPrep"><el-icon><Bowl/></el-icon>测算备料</button>
        <button v-if="!store" :disabled="busy || !data" @click="analyze('分析会员复购、沉睡情况与优惠券核销，给出可验证的召回建议。')"><el-icon><User/></el-icon>找回老顾客</button>
        <button v-else :disabled="busy || !data" @click="queryStore('后厨')"><el-icon><Timer/></el-icon>查后厨进度</button>
        <button :disabled="busy || !data" @click="showNote=true"><el-icon><Document/></el-icon>生成交班单</button>
      </div>
      <small>{{ store ? '本店数据 · 指标查询与备料试算，不调用全店分析' : '分析由经营参谋执行并记入历史。只读诊断，不自动发券。' }}</small>
    </section>

    <div v-if="loading || analyzing" class="notice" role="status"><el-icon class="is-loading"><Loading/></el-icon>
      {{ analyzing ? '经营参谋正在跨服务取数与诊断，请稍候…' : store ? '正在核对本店交易、堂食进度与原料…' : '正在对比两期门店表现…' }}
    </div>
    <el-alert v-if="error" type="error" :title="error" :closable="false"/>
    <el-alert v-for="w in warnings" :key="w" :title="w" type="warning" :closable="false"/>
    <section v-if="result || reply" class="panel answer" aria-live="polite">
      <header><h2>{{ lastGoal }}</h2><button aria-label="收起回答" @click="clearReply"><el-icon><Close/></el-icon></button></header>
      <template v-if="result">
        <div class="source">{{ result.sourceLabel || result.source }} · {{ result.periodLabel }} · {{ result.success?'分析完成':'分析未完成' }}</div>
        <div class="steps"><span v-for="s in result.steps" :key="s.index" :class="{warn:s.ok===false}">
          {{ s.ok===false?'×':'·' }} {{ toolNames[s.tool || ''] || s.tool || '规划' }}
        </span></div>
        <article class="proposal" v-for="item in proposals" :key="item.code">
          <div><strong>{{ item.title }}</strong><p>{{ item.detail }}</p></div>
          <button :disabled="added.some(t=>t.code===item.code)" @click="added.push(item)">
            {{ added.some(t=>t.code===item.code) ? '已加入交班单' : '＋ 加入交班单' }}
          </button>
        </article>
        <details v-if="proposals.length && result.source!=='INSIGHT_LLM'">
          <summary>展开完整规则报告</summary><p>{{ result.reply }}</p>
        </details>
        <p v-else>{{ result.reply || '没有可显示的结论，请查看报告。' }}</p>
        <small v-for="w in result.report?.dataWarnings" :key="w">{{ w }}</small>
        <div v-if="result.runId" class="links">
          <router-link :to="{path:'/ai/insight',query:{run:result.runId}}">查看报告与待确认建议 #{{ result.runId }} →</router-link>
        </div>
      </template>
      <p v-else>{{ reply }}</p>
    </section>

    <template v-if="data">
      <div class="rowline"><span>{{ data.trade.current.from }} 至 {{ data.trade.current.to }} · {{ scope }}</span>
        <span>取数 {{ stamp }}　<router-link to="/ai/center">经营数据 →</router-link></span>
      </div>
      <section class="metrics panel">
        <div v-for="m in metrics" :key="m.label">
          <small>{{ m.label }}</small><strong>{{ m.value }}</strong><small>{{ m.hint }}</small>
        </div>
      </section>
      <div class="workspace">
        <section v-if="!store" class="panel patrol">
          <header><h2><el-icon><Location/></el-icon>巡店顺序</h2><span>{{ shops.length }} 家门店</span></header>
          <p>{{ !data.priorStores?'上期明细缺失，按本期净营收排序。':risks ? risks+' 家需关注。先查上期至少 5 单且净营收下降 ≥20% 的门店，按减少金额排序。':'暂无明显下滑预警，先看净营收较高的门店。' }}</p>
          <div class="shoplist">
            <button v-for="(s,i) in shops" :key="s.id" :disabled="busy" @click="changeStore(s.id)">
              <span class="rank">{{ String(i+1).padStart(2,'0') }}</span>
              <span class="shop"><b>{{ s.name }}</b><small>{{ s.qty }} 单 · {{ s.action }}</small></span>
              <span class="sale"><b>{{ money(s.sales) }}</b><small :class="{warn:s.risk}">{{ s.delta }}</small></span>
              <el-icon><ArrowRight/></el-icon>
            </button>
            <p v-if="!shops.length">当前没有可巡查的门店。</p>
          </div>
        </section>
        <PrepPlan v-else-if="plan" ref="prep" :plan="plan" :orders="orders" :base="defaultOrders(data)"
          :supply="!!supply" :total="data.trade.current.orderCount" :days="data.trade.daily.length"
          @update="setTarget"/>
        <section class="panel todo">
          <header><h2><el-icon><List/></el-icon>值班清单</h2><span>{{ done.length }} / {{ tasks.length }} 已核对</span></header>
          <div class="track"><div :style="{width:(done.length/tasks.length)*100+'%'}"/></div>
          <div class="task" v-for="(task,i) in tasks" :key="i">
            <label :class="{checked:done.includes(i)}"><input type="checkbox" v-model="done" :value="i"/>{{ task.title }}</label>
            <p>{{ task.detail }}</p>
            <button v-if="task.store" :disabled="busy" @click="changeStore(task.store)">进入巡店 →</button>
            <button v-if="task.action==='prep'" @click="focusPrep">调整备料 →</button>
            <button v-if="task.code" @click="removeTask(task.code,i)">移出交班单</button>
            <router-link v-if="task.action==='kitchen'" :to="{path:'/trade/kitchen',query:{store}}">查看后厨 →</router-link>
            <router-link v-if="task.action==='supply'" :to="{path:'/product/supply',query:{store}}">核对库存 →</router-link>
          </div>
          <small>勾选仅用于本次交班。刷新、切店或调整试算会重置。</small>
          <button class="handoff" @click="showNote=true"><el-icon><Document/></el-icon>生成交班单</button>
        </section>
      </div>
      <footer><span>根据交易{{ line?'、堂食单':'' }}{{ supply?'、库存与配方':'' }}生成 · 仅供核对</span>
        <router-link to="/ai/insight">定时巡检与效果复盘 →</router-link></footer>
    </template>
    <el-dialog v-model="showNote" title="交班单" width="min(540px, 94vw)" append-to-body>
      <textarea ref="noteBox" :value="note" readonly aria-label="交班内容" class="note"/>
      <template #footer><el-button @click="download">下载文本</el-button><el-button type="primary" @click="copy">复制交班单</el-button></template>
    </el-dialog>
  </main>
</template>

<script lang="ts" setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { MagicStick, Refresh, Right, Shop, Bowl, User, Timer, Document, Loading, Close, Location, List, ArrowRight } from '@element-plus/icons-vue'
import { useAuthStore } from '@/stores/auth'
import { get, errMsg } from '@/api/request'
import { runInsightAgent } from '@/api/ai'
import type { InsightAgentRunVO } from '@/types'
import { change, money, quickAnswer, type Snapshot } from './operations'
import { kitchen, patrol, prepare, defaultOrders, priorities, prepTarget, suggestions, type TicketRow, type Supply, type Task } from './shift'
import PrepPlan from './PrepPlan.vue'

const auth = useAuthStore()
const store = ref(0), period = ref('last_7_days'), stores = ref<Record<string,string>>({})
const data = ref<Snapshot>(), supply = ref<Supply>(), line = ref<ReturnType<typeof kitchen>>()
const loading = ref(false), analyzing = ref(false), busy = computed(() => loading.value || analyzing.value)
const stamp = ref(''), warnings = ref<string[]>([]), error = ref('')
const result = ref<InsightAgentRunVO>(), goal = ref(''), lastGoal = ref(''), reply = ref('')
const prep = ref<InstanceType<typeof PrepPlan>>(), orders = ref(0), done = ref<number[]>([])
const showNote = ref(false), noteBox = ref<HTMLTextAreaElement>()
const scope = computed(() => store.value ? stores.value[store.value] || '所选门店' : '全部授权门店')
const shops = computed(() => data.value ? patrol(data.value) : [])
const risks = computed(() => shops.value.filter(s => s.risk).length)
const plan = computed(() => data.value && store.value ? prepare(data.value, supply.value, orders.value) : undefined)
const proposals = computed(() => suggestions(result.value))
const added = ref<Task[]>([])
const tasks = computed(() => data.value ? [...priorities(data.value,store.value,line.value,plan.value), ...added.value] : [])
function removeTask(code:string,index:number) {
  added.value = added.value.filter(t => t.code!==code)
  done.value = done.value.filter(i=>i!==index).map(i=>i>index?i-1:i)
}
const toolNames:Record<string,string> = {
  get_business_overview:'交易概览', get_store_ranking:'门店排名', get_member_health:'会员健康',
  get_coupon_effect:'优惠券效果', get_product_insight:'商品洞察', diagnose:'异常诊断'
}
const metrics = computed(() => {
  if (!data.value) return []
  const {current:a, previous:b} = data.value.trade
  const k = line.value
  return [
    {label:'净营收', value:money(a.paidAmount), hint:'环比 '+change(a.paidAmount,b.paidAmount)},
    {label:'有效订单', value:a.orderCount+' 单', hint:'环比 '+change(a.orderCount,b.orderCount)},
    {label:'客单价', value:money(a.avgTicket), hint:'环比 '+change(a.avgTicket,b.avgTicket)},
    k ? {label:'堂食未送达', value:k.count+' 单', hint:'已等 ≥15 分钟 · '+k.late+' 单'} :
        {label:'退款金额', value:money(a.refundAmount), hint:'环比 '+change(a.refundAmount,b.refundAmount)}
  ]
})

function clearReply() {
  result.value = undefined
  reply.value = ''
  error.value = ''
}
function changeStore(id:number) {
  if (busy.value) return
  store.value = id
  goal.value = ''
  refresh()
}
async function refresh() {
  if (busy.value) return
  loading.value = true
  clearReply()
  added.value = []
  done.value = []
  warnings.value = []
  data.value = supply.value = line.value = undefined
  const id = store.value
  try {
    const snapshot = await get<Snapshot>('/insight/ai/center',{period:period.value,storeId:id || undefined},{timeout:45000,silent:true})
    stores.value = snapshot.stores
    if (snapshot.warning) warnings.value.push(snapshot.warning)
    if (id) {
      if (!Object.prototype.hasOwnProperty.call(snapshot.stores,id)) throw Error('当前门店不在授权范围内。')
      const canRead = (prefix:string) => auth.can(prefix+':list') && auth.can(prefix+':write')
      const [tickets,stock] = await Promise.allSettled([
        canRead('trade:order') ? get<TicketRow[]>('/trade/counter/'+id+'/tickets',{}, {silent:true}) : undefined,
        canRead('product:store') ? get<Supply>('/product/supply/'+id,{}, {silent:true}) : undefined
      ])
      if (tickets.status==='fulfilled' && tickets.value) line.value = kitchen(tickets.value)
      else warnings.value.push(tickets.status==='rejected'?'本店后厨取数失败，请刷新重试。':'当前角色没有后厨看板权限。')
      if (stock.status==='fulfilled' && stock.value) supply.value = stock.value
      else warnings.value.push(stock.status==='rejected'?'库存取数失败，仅估算份数。':'当前角色没有库存中心权限，仅估算份数。')
    }
    orders.value = defaultOrders(snapshot)
    stamp.value = new Date().toLocaleString('zh-CN',{hour12:false})
    data.value = snapshot
  } catch(e) { error.value = errMsg(e) }
  finally { loading.value = false }
}
onMounted(refresh)

function focusPrep() {
  prep.value?.focus()
}
function setTarget(value:number) {
  if (!Number.isInteger(value) || value<1 || value>99999 || value===orders.value) return
  orders.value = value
  done.value = []
  clearReply()
}
function send() {
  if (busy.value || !data.value) return
  if (store.value) queryStore(goal.value.trim() || '备料')
  else analyze(goal.value.trim() || '诊断本期经营情况，选出优先巡查的门店，给出有数据依据的行动与复盘指标。')
}
function queryStore(text:string) {
  if (!data.value) return
  const target = prepTarget(text)
  clearReply()
  lastGoal.value = text
  if (target) {
    if (!defaultOrders(data.value)) reply.value = '本期无有效订单，无法估算份数。'
    else { setTarget(target); focusPrep() }
  } else if (/交班|交接/.test(text)) showNote.value = true
  else if (/后厨|等餐|等了|在等|接单|催单|出餐/.test(text)) {
    const k = line.value
    reply.value = k ? '截至 '+stamp.value+'，有 '+k.count+' 笔堂食单未送达，'+k.late+' 笔已等至少 15 分钟。\n'+k.queue.join('\n') : '后厨数据不可用。'
  } else if (/\d+单|昨[天日]|今[天日]|上周|上月|\d+天/.test(text)) {
    reply.value = '请在顶部选择统计周期，或输入「明天预计 120 单」测算备料。'
  } else if (/备料|备餐|备货|库存/.test(text)) focusPrep()
  else reply.value = quickAnswer(text,data.value) || '单店可查营收、客单价、退款、复购、等餐和备料。跨店诊断请切回全部授权门店。'
}
async function analyze(text:string) {
  if (busy.value || store.value || !data.value) return
  clearReply()
  lastGoal.value = text
  analyzing.value = true
  try {
    result.value = await runInsightAgent({goal:text,period:period.value})
  } catch(e) { error.value = errMsg(e) }
  finally { analyzing.value = false }
}

const note = computed(() => {
  const d = data.value
  if (!d) return ''
  const a = d.trade.current, p = plan.value
  const rows = [scope.value+' ｜ 交班单', '取数 '+stamp.value, a.from+' 至 '+a.to+' · 净营收 '+money(a.paidAmount)+' · '+a.orderCount+' 笔有效订单',
    ...warnings.value, '', '【值班清单】', ...tasks.value.map((t,i) => (done.value.includes(i)?'☑ ':'□ ')+t.title+'\n  '+t.detail)]
  if (p) {
    rows.push('', '【下一天备料试算】按 '+orders.value+' 单 · 仅含本期销售额前十')
    if (p.warning) rows.push(p.warning)
    for (const dish of p.dishes) rows.push(dish.name+' '+dish.portions+' 份'+(dish.covered?'':'（未计原料）'))
    if (!p.dishes.length) rows.push('销售样本不足，无法估算菜品份数。')
    if (supply.value) {
      rows.push('已计配方 '+p.covered+'/'+p.dishes.length+'，含安全库存，需现场复核')
      for (const m of p.gaps) rows.push(m.name+' 建议补 '+m.gap+m.unit)
    }
  }
  return rows.join('\n')
})
async function copy() {
  try {
    if (navigator.clipboard?.writeText) await navigator.clipboard.writeText(note.value)
    else {
      noteBox.value?.select()
      if (!document.execCommand('copy')) throw Error()
    }
    ElMessage.success('交班单已复制')
  } catch { noteBox.value?.select(); ElMessage.info('请手动复制选中的交班内容') }
}
function download() {
  const url = URL.createObjectURL(new Blob([note.value],{type:'text/plain;charset=utf-8'}))
  const a = document.createElement('a')
  a.href = url
  a.download = '交班单-'+(store.value || '汇总')+'.txt'
  a.click()
  setTimeout(() => URL.revokeObjectURL(url),1000)
}
</script>

<style scoped src="./shift.css"></style>
