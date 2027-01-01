<template>
  <div class="audit">
    <p v-for="warning in audit.warnings" :key="warning" class="caution">{{ warning }}</p>
    <template v-if="audit.steps.length">
      <div class="decision" :class="{hold: caution}">
        <div class="caption"><el-icon><CircleCheck/></el-icon>店长复核　·　{{ audit.steps.join(' / ') }}</div>
        <h3>{{ decision }}</h3>
        <p v-if="caution">{{ caution }}</p>
        <p v-if="focus && !urgent">先核对{{ focus.name }}的接单时段、售罄与退款，确认原因后再决定是否做活动。</p>
        <p v-else-if="!caution">{{ run.report?.highlights?.[0] || '暂未发现可定位到单店的营收损失。' }}</p>
      </div>

      <div class="evidence">
        <section v-if="bridge">
          <h4>净营收变化 <strong>{{ signed(bridge.delta) }}</strong></h4>
          <div v-for="row in drivers" :key="row.name" class="bar">
            <span>{{ row.name }}</span>
            <div><i :class="{loss:row.value<0}" :style="{width:Math.abs(row.value)*100/peak+'%'}"/></div>
            <b>{{ signed(row.value) }}</b>
          </div>
          <small>先固定上期客单价，剩余差额计入客单价影响。订单变化不能单独证明客流变化。</small>
          <div v-if="focus" class="detail">
            <b>{{ focus.name }}</b> 减少 {{ money(focus.loss) }}，有效订单{{ focus.ordersLost===0?'持平':(focus.ordersLost>0?'减少':'增加')+Math.abs(focus.ordersLost)+' 单' }}。
            <span v-if="focus.dish">两期金额前十中，{{ focus.dish }}。</span>
            <button @click="emit('visit',focus.id)">查看本店后厨与备料 →</button>
          </div>
        </section>
        <section v-else><h4>净营收变化</h4><p>上期没有足够的可比数据，暂不拆分单量和客单价影响。</p></section>
        <section v-if="c">
          <h4>优惠券复核 <strong>期间核销 {{ c.used }} 张</strong></h4>
          <p>本期发放 {{ c.granted }} 张，上期发放 {{ c.prevGranted }} 张、核销 {{ c.prevUsed }} 张。</p>
          <template v-if="b && b.sample">
            <div class="distribution">
              <i v-for="s in segments" :key="s.name" :style="{flex:s.n,background:s.color}"/>
            </div>
            <div class="legend">
              <span v-for="s in segments" :key="s.name"><i :style="{background:s.color}"/>{{ s.name }} {{ s.n }}</span>
            </div>
            <small>本期发出的券抽查 {{ b.sample }} / {{ b.expected }} 张，状态截至 {{ b.now }}。期间核销可能包含往期券。</small>
            <p v-if="b.highThreshold">有效期内的未用券中，{{ b.highThreshold }} 张门槛高于本期净客单价。请核实实际结算门槛。</p>
          </template>
          <small v-else>发放和核销分别按各自发生时间统计，不能据此计算同一批券的转化。</small>
          <router-link v-if="canInspect" to="/marketing/coupons">核对优惠券 →</router-link>
        </section>
      </div>

      <section v-if="bridge && bridge.delta<0 && scenario" class="scenario">
        <div class="choices">
          <b>追回营收缺口</b>
          <button v-for="n in [25,50,100]" :key="n" :aria-pressed="n===percent" @click="percent=n">{{ n }}%</button>
        </div>
        <p>要追回 <strong>{{ money(scenario.amount) }}</strong>，按本期客单价 {{ money(ticket) }}，至少要新增 <strong>{{ scenario.orders }} 单</strong>。</p>
        <small>这是目标试算，不含额外折扣和成本。{{ (run.report?.overview?.orderCount || 0)<20?'本期不足 20 单，请留意小样本波动。':'' }}</small>
        <button class="add" @click="saveScenario">将目标加入交班单 ＋</button>
      </section>
      <p v-else-if="bridge && bridge.delta<0">本期没有可用客单价，暂不估算需要新增的订单量。</p>
    </template>
  </div>
</template>
<script setup lang="ts">
import { computed,ref } from 'vue'
import { CircleCheck } from '@element-plus/icons-vue'
import type { InsightAgentRunVO } from '@/types'
import { couponCaution, recovery, type Investigation } from './investigation'
import { money } from './operations'
import type { Task } from './shift'

const props = defineProps<{audit:Investigation;run:InsightAgentRunVO;canInspect:boolean}>()
const emit = defineEmits<{visit:[id:number];add:[task:Task]}>()
const focus = computed(()=>props.audit.focus)
const bridge = computed(()=>props.audit.bridge)
const c = computed(()=>props.run.report?.couponEffect)
const b = computed(()=>props.audit.batch)
const caution = computed(()=>props.audit.tasks.some(t=>t.code==='CHECK_COUPON') ? couponCaution(props.run.report) : '')
const urgent = computed(()=>!!caution.value && (c.value?.granted || 0)>=5)
const decision = computed(()=>urgent.value ? '先查核销，再决定是否发券' :
  focus.value ? '优先巡查'+focus.value.name : caution.value ? '暂缺足够的券效果证据' : '先核对本期经营表现')
const signed = (v:number)=>(v>0?'+':v<0?'−':'')+money(Math.abs(v))
const drivers = computed(()=>[
  {name:'单量影响',value:bridge.value?.volume || 0},
  {name:'客单影响',value:bridge.value?.ticket || 0}
])
const peak = computed(()=>Math.max(0.01,...drivers.value.map(r=>Math.abs(r.value))))
const segments = computed(()=>[
  {name:'已核销',n:b.value?.used,color:'#168367'},
  {name:'有效期内未用',n:b.value?.valid,color:'#e77c38'},
  {name:'未生效',n:b.value?.upcoming,color:'#7286c0'},
  {name:'已过期',n:b.value?.ended,color:'#858580'},
  {name:'锁定',n:b.value?.locked,color:'#bf5464'},
  {name:'待核对',n:b.value?.unknown,color:'#ad9057'}
].filter(s=>s.n))
const percent = ref(50)
const ticket = computed(()=>Number(props.run.report?.overview?.avgTicket))
const scenario = computed(()=>recovery(-(bridge.value?.delta || 0),ticket.value,percent.value))
function saveScenario() {
  if (!scenario.value) return
  emit('add',{code:'RECOVERY_TARGET',title:'店长 · 追回营收缺口的 '+percent.value+'%',
    detail:'按净客单价 '+money(ticket.value)+' 试算，至少新增 '+scenario.value.orders+' 单，目标增加 '+money(scenario.value.amount)+'。下个等长周期复核，非预测。'})
}
</script>
<style scoped>
.audit{margin:16px 0;font-size:14px;line-height:1.65}
h3,h4,p{margin:0}
h3{font-size:19px;color:inherit;margin-top:4px}
h4,.choices,.caption,.bar,.legend,.legend span,.distribution{display:flex;align-items:center;gap:9px}
h4,.choices,.legend{flex-wrap:wrap}
h4{justify-content:space-between;font-size:14px;margin-bottom:10px}
p{font-size:13px;margin-top:6px}
small{font-size:12px;display:block;color:var(--app-text-muted);margin-top:9px}
.decision,.caution,.scenario{border-radius:13px;padding:15px 18px}
.decision{background:#eef7f1;color:#195844}
.decision.hold,.caution{background:#fff4e3;color:#86430a}
.caution{margin-bottom:8px}
.caption{font-size:12px}
.evidence{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,315px),1fr));gap:14px;margin:14px 0}
.evidence section{padding:16px;border:1px solid var(--app-border);border-radius:13px;min-width:0}
.bar{font-size:13px;margin-top:6px;font-variant-numeric:tabular-nums}
.bar div{height:7px;flex:1;background:#f3f2ed;border-radius:6px}
.bar i{display:block;height:100%;background:#168367;border-radius:6px}
.bar i.loss{background:#d45032}
.bar b{text-align:right;min-width:85px}
.detail{margin-top:12px;padding-top:10px;border-top:1px solid var(--app-border);font-size:13px}
button,a{display:block;font:inherit;border:none;background:none;padding:0;cursor:pointer;color:var(--app-primary-strong);font-size:13px;text-decoration:none;font-weight:600;margin-top:10px}
button:hover,a:hover{text-decoration:underline}
.distribution{height:8px;gap:2px;margin:14px 0 8px;border-radius:6px;overflow:hidden}
.distribution i{height:100%}
.legend{font-size:12px;gap:4px 14px}
.legend span{gap:5px}
.legend i{width:7px;height:7px;border-radius:50%}
.scenario{background:var(--app-surface-alt)}
.scenario strong{color:var(--app-primary-strong);font-size:17px}
.choices button{padding:3px 10px;border:1px solid var(--app-border);border-radius:7px;background:white;color:inherit;margin:0}
.choices button[aria-pressed=true]{background:#35312a;color:white}
</style>
