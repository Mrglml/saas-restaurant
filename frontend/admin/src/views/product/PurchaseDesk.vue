<template>
  <div v-loading="busy" class="desk">
    <div class="toolbar">
      <div class="segments">
        <button :aria-pressed="!ordersMode" @click="ordersMode=false">补货建议</button>
        <button :aria-pressed="ordersMode" @click="ordersMode=true">采购单</button>
      </div>
      <el-select v-if="ordersMode" v-model="filter" aria-label="采购单状态" @change="reload()">
        <el-option label="全部状态" value=""/>
        <el-option v-for="(title,key) in states" :key="key" :label="title" :value="key"/>
      </el-select>
      <el-select v-else v-model="days" aria-label="备货天数" @change="reload()">
        <el-option v-for="d in [1,2,3,5,7]" :key="d" :value="d" :label="d===1?'明日备货':'备货 '+d+' 天'"/>
      </el-select>
      <el-button type="primary" :disabled="!ready || !canCreate" @click="openForm([])">＋ 新建采购单</el-button>
    </div>
    <el-alert v-if="failed" type="error" :closable="false" title="采购数据加载失败，请刷新后再操作"/>
    <template v-else-if="ready && !ordersMode">
      <section v-if="!canCreate || !configured" class="setup">
        <div><small>开店准备 · {{ storeName }}</small><h3>{{ !canCreate ? '先把进货信息备齐' : '配好每道菜的用量，让订单自动扣料' }}</h3>
          <p>{{ manage ? '原料和供应商由各店共用。首次收货后再配方，避免原料不足影响点单。' : '原料和供应商由总部维护，请联系总部补齐档案。首次收货后再配置配方。' }}</p>
        </div>
        <div class="setup-steps">
          <button v-for="(s,i) in steps" :key="i" :disabled="s.disabled" @click="emit('setup',s.key)">
            <span>{{ s.done?'✓':i+1 }}</span>{{ s.title }}<el-icon><ArrowRight/></el-icon>
          </button>
        </div>
      </section>

      <template v-if="plan.length">
        <div class="summary">
          <div><small>建议补货</small><strong>{{ summary.gaps.length }} 种</strong></div>
          <div><small>已知价格估算</small><strong>{{ money(summary.estimate) }}</strong>
            <em v-if="summary.unpriced">另有 {{ summary.unpriced }} 种缺价</em>
          </div>
          <div><small>待核实采购</small><strong>{{ summary.attention.length }} 种</strong></div>
          <div><small>近 7 天报损</small><strong>{{ money(summary.waste) }}</strong></div>
        </div>
        <div class="toolbar">
          <h3>{{ days===1?'明天买什么':'未来 '+days+' 天的补货清单' }}</h3>
          <el-switch v-model="onlyGaps" active-text="只看缺口"/>
          <el-button v-if="summary.gaps.length && canCreate" plain type="primary" @click="openForm(summary.gaps)">按缺口建单</el-button>
        </div>
        <p>建议量 = 近 7 天日均订单用料 × 备货天数 + 安全量 − 可用量 − 期内预计到货。用料按未释放的订单预扣统计，包含待付款预扣，不含未配方菜品。</p>
        <el-alert v-if="!plan.some(m=>m.used>0)" type="warning" :closable="false" title="近 7 天暂无订单用料记录，仅按安全量估算。请核对配方和实际需求。"/>
        <p v-if="summary.attention.length" class="warn">待批、逾期和晚于备货期的货物未抵扣，请先核对，避免重复下单。</p>
        <el-table :data="onlyGaps?summary.gaps:plan" empty-text="当前没有算出的缺口，仍需核对未配置配方的菜品。" max-height="535">
          <el-table-column label="原料 / 单位" min-width="135" fixed><template #default="{row:r}"><b>{{ r.name }}</b> / {{ r.unit }}
            <small v-if="r.waste">报损 {{ r.waste }} · {{ money(r.wasteCost) }}</small>
          </template></el-table-column>
          <el-table-column label="预计用量" min-width="104"><template #default="{row:r}">{{ r.demand }}<small>7 天用 {{ r.used }}</small></template></el-table-column>
          <el-table-column label="可用 / 安全量" min-width="112"><template #default="{row:r}">{{ r.qty }} / {{ r.minimum }}</template></el-table-column>
          <el-table-column label="预计到货" min-width="120"><template #default="{row:r}">{{ r.incoming }}
            <small class="warn" v-if="r.pending">待批 {{ r.pending }}</small>
            <small class="warn" v-if="r.overdue">逾期 {{ r.overdue }}</small>
            <small v-if="r.later">后续 {{ r.later }}</small>
          </template></el-table-column>
          <el-table-column label="建议采购" min-width="102"><template #default="{row:r}"><b :class="{warn:r.gap}">{{ r.gap }} {{ r.unit }}</b></template></el-table-column>
          <el-table-column label="参考进价" min-width="176"><template #default="{row:r}">
            <details v-if="r.quotes.length"><summary>¥{{ r.quotes[0].price }} · {{ r.quotes.length }} 家比价</summary>
              <small v-for="q in r.quotes" :key="q.supplier">{{ q.name }} ¥{{ q.price }} · {{ q.date }}</small>
            </details>
            <span v-else>{{ r.avgCost==null?'暂无价格':'库存均价 ¥'+r.avgCost }}</span>
          </template></el-table-column>
          <el-table-column width="84"><template #default="{row:r}">
            <el-button type="primary" link :disabled="!canCreate" @click="openForm([r])">采购</el-button>
          </template></el-table-column>
        </el-table>
        <p>比价按本店近 90 天每家启用供应商的最近一次入库单价排序。按最低参考价估算，无记录时用库存均价。请先向供应商确认实际价格。</p>
      </template>
    </template>

    <template v-else-if="ready">
      <p>申请由总部或单店老板审批。批准后请自行联系供应商，按实际到货验收。已验收的库存不会因关闭余单而撤回。</p>
      <el-empty v-if="!orders.length" description="当前没有符合条件的采购单" :image-size="62"/>
      <article v-for="o in orders" :key="o.id">
        <div class="order-title">
          <div><span class="badge" :class="o.state">{{ states[o.state] }}</span> <b>{{ o.supplier_name }}</b></div>
          <div>{{ o.items.length }} 种 · {{ money(amount(o)) }} <small>已收 {{ money(amount(o,true)) }}</small></div>
          <div :class="{warn:receiving(o) && o.due<dueDate(0)}">{{ o.due }} {{ receiving(o) && o.due<dueDate(0)?'已逾期':'预计到货' }}</div>
        </div>
        <small>{{ o.order_no }} · {{ o.created }} · 申请人 #{{ o.actor }}</small>
        <p v-if="o.note">{{ o.note }}</p>
        <details @toggle="toggle($event,o)">
          <summary>采购明细及验收记录</summary>
          <div v-for="x in o.items" :key="x.material_id" class="item">
            <b>{{ x.material_name }}</b><span>{{ x.qty }} {{ x.unit }} × ¥{{ x.price }}</span>
            <span>已收 {{ x.received }} {{ x.unit }}</span><span>{{ o.state==='CLOSED'||o.state==='REJECTED'?'未收':'剩余' }} {{ outstanding(x) }} {{ x.unit }}</span>
          </div>
          <small v-if="o.reviewed">审核人 #{{ o.reviewer }} · {{ o.reviewed }}</small>
          <small v-if="o.closed">关闭人 #{{ o.closed_by }} · {{ o.closed }}</small>
          <p v-if="history[o.id]===null">验收记录读取失败，收起后可重试。</p>
          <div v-for="r in history[o.id]||[]" :key="r.receipt_no+'-'+r.material_name+'-'+r.unit" class="receipt">
            {{ r.created }} · 验收人 #{{ r.actor }} · {{ r.material_name }} +{{ r.delta }} {{ r.unit }} · ¥{{ r.unit_cost }}/{{ r.unit }}
            <small>{{ r.receipt_no }} {{ r.note }}</small>
          </div>
        </details>
        <p v-if="o.reason">处理说明 · {{ o.reason }}</p>
        <footer>
          <el-button v-if="o.state==='PENDING' && admin" type="primary" @click="choose(o,'approve')">批准采购</el-button>
          <el-button v-if="o.state==='PENDING' && admin" @click="choose(o,'reject')">驳回</el-button>
          <el-button v-if="receiving(o)" type="primary" @click="choose(o,'receive')">验收入库</el-button>
          <el-button v-if="(o.state==='PENDING' && (admin || o.actor===auth.profile?.userId)) || (receiving(o)&&admin)"
            @click="choose(o,'close')">{{ o.state==='PENDING'?'撤回申请':'关闭余单' }}</el-button>
        </footer>
      </article>
      <el-button v-if="more" :disabled="busy" @click="reload(true)">加载更多采购单</el-button>
    </template>

    <PurchaseForm v-if="creating" :store-name="storeName" :seed="seed" :suppliers="suppliers" :plan="plan" :days="days"
      :saving="saving" @cancel="creating=false" @submit="save('', $event)"/>
    <el-dialog v-if="selected" :model-value="true" :title="labels[action]+' · '+storeName" width="min(570px,94vw)"
       :close-on-click-modal="false" :show-close="!saving" :close-on-press-escape="!saving" @close="selected=undefined">
      <b>{{ selected.supplier_name }} · {{ money(amount(selected)) }}</b>
      <p>{{ selected.order_no }} · 预计 {{ selected.due }} 到货</p>
      <p v-if="action==='receive'">只填写本批合格数量，未到货或拒收部分填 0。按审批单价入账，价格变化请关闭余单后重新申请。</p>
      <p v-if="action==='approve'">确认以下数量与单价。审批不会自动下单或通知供应商。</p>
      <p class="warn" v-if="action==='close'">仅关闭未收部分，库存中保留已收原料。此操作不可撤销。</p>
      <div class="check-list">
        <div v-for="x in selected.items" :key="x.material_id" class="item">
          <div><b>{{ x.material_name }}</b><small>单价 ¥{{ x.price }} · 未收 {{ outstanding(x) }} {{ x.unit }}</small></div>
          <el-input-number v-if="action==='receive' && outstanding(x)>0" :aria-label="x.material_name+'实收数量'" :controls="false"
             v-model="counts[x.material_id]" :min="0" :precision="3" placeholder="本次实收"/>
        </div>
      </div>
      <p v-if="action==='receive'">本次 {{ received.length }} 种 · {{ money(batchAmount) }} <b v-if="excess" class="warn">超出未收数量</b></p>
      <el-input v-model="note" maxlength="160" show-word-limit :placeholder="required?'请填写原因（必填）':'备注，如送货单号或缺货原因'"/>
      <template #footer>
        <el-button :disabled="saving" @click="selected=undefined">取消</el-button>
        <el-button type="primary" :loading="saving" :disabled="(required&&!note.trim()) || (action==='receive' && (!received.length||excess))"
          @click="save('/'+selected.id+'/'+action,{version:selected.version,ref:batch,note,items:received})">确认{{ labels[action] }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import {ref,computed,onMounted,watch} from 'vue'
import {ElMessage} from 'element-plus'
import {ArrowRight} from '@element-plus/icons-vue'
import {useAuthStore} from '@/stores/auth'
import {get,post} from '@/api/request'
import PurchaseForm from './PurchaseForm.vue'
import {dueDate,refNo,states,totals,outstanding,type Purchase,type Receipt,type Plan,type Supplier} from './purchase'

const props=defineProps<{
  store:number;storeName:string;suppliers:Supplier[];configured:number;manage:boolean;revision:number
}>()
const emit=defineEmits<{setup:[key:string];refresh:[];saving:[value:boolean]}>()
const auth=useAuthStore(), admin=auth.profile?.dataScope==='ALL'
const base='/product/supply/'+props.store+'/purchases'
const busy=ref(false),saving=ref(false),failed=ref(false),ready=ref(false),ordersMode=ref(false)
const plan=ref<Plan[]>([]),orders=ref<Purchase[]>([]),history=ref<Record<number,Receipt[]|null>>({})
const canCreate=computed(()=>plan.value.length && props.suppliers.length)
const days=ref(1),onlyGaps=ref(false),more=ref(false),filter=ref('')
const summary=computed(()=>totals(plan.value))
const steps=computed(()=>[
  {key:'supplier',title:props.suppliers.length?'已有供应商':'新增供应商',disabled:!props.manage,done:props.suppliers.length>0},
  {key:'material',title:plan.value.length?'已有原料':'新增原料',disabled:!props.manage,done:plan.value.length>0},
  {key:'stock',title:'首次入库',disabled:!canCreate.value,done:plan.value.some(r=>r.avgCost!=null)},
  {key:'recipe',title:'配置配方',disabled:!plan.value.length,done:props.configured>0}
])
const money=(v:number)=>'¥'+v.toFixed(2)
const amount=(o:Purchase,actual=false)=>o.items.reduce((n,x)=>n+(actual?x.received:x.qty)*x.price,0)
const receiving=(o:Purchase)=>o.state==='ORDERED'||o.state==='PARTIAL'
const creating=ref(false),seed=ref<Plan[]>([])
function openForm(items:Plan[]) {
  if(items.length>80) return ElMessage.info('一次最多申请80种，请按供应商分单采购')
  seed.value=items
  creating.value=true
}

let seq=0
async function reload(append=false) {
  const id=++seq
  busy.value=true
  failed.value=false
  try {
    const [rows,docs]=await Promise.all([
      append ? plan.value : get<Plan[]>(base+'/plan',{days:days.value}),
      get<Purchase[]>(base,{state:filter.value || undefined,before:append?orders.value[orders.value.length-1]?.id:undefined})
    ])
    if(id!==seq)return
    plan.value=rows
    orders.value=append?[...orders.value,...docs]:docs
    more.value=docs.length===20
    ready.value=true
  }catch{
    if(id===seq){failed.value=true;ready.value=false}
  }finally{if(id===seq)busy.value=false}
}
onMounted(()=>reload())
watch(()=>props.revision,()=>reload())
async function toggle(event:Event,o:Purchase){
  if(!(event.target as HTMLDetailsElement).open)return
  try{history.value[o.id]=await get<Receipt[]>(base+'/'+o.id+'/receipts')}
  catch{history.value[o.id]=null}
}
const labels={approve:'批准采购',reject:'驳回',close:'关闭',receive:'验收入库'}
const selected=ref<Purchase>(),action=ref<keyof typeof labels>('receive'),note=ref(''),batch=ref('')
const counts=ref<Record<number,number|undefined>>({})
const required=computed(()=>['reject','close'].includes(action.value))
const received=computed(()=>(selected.value?.items || []).map(x=>({material:x.material_id,qty:counts.value[x.material_id]||0})).filter(x=>x.qty>0))
const batchAmount=computed(()=>(selected.value?.items||[]).reduce((n,x)=>n+(counts.value[x.material_id]||0)*x.price,0))
const excess=computed(()=>selected.value?.items.some(x=>(counts.value[x.material_id]||0)>outstanding(x)))
function choose(o:Purchase,kind:keyof typeof labels){
  action.value=kind
  selected.value=o
  note.value=''
  batch.value=refNo()
  counts.value={}
}
async function save(path:string,body:unknown) {
  if(saving.value)return
  saving.value=true
  emit('saving',true)
  try{
    await post(base+path,body)
    if(selected.value)delete history.value[selected.value.id]
    creating.value=false
    selected.value=undefined
    ordersMode.value=true
    filter.value=''
    ElMessage.success(path?labels[action.value]+'成功':'采购申请已提交')
    emit('refresh')
  }catch{
    await reload()
  }finally{
    saving.value=false
    emit('saving',false)
  }
}
</script>

<style scoped>
.desk{min-height:160px;padding:6px 0}
.toolbar,.order-title,.setup,.setup-steps,footer,.item{display:flex;align-items:center;gap:12px;flex-wrap:wrap}
.toolbar{margin:8px 0 16px}
.toolbar>:first-child,.order-title>:first-child{margin-right:auto}
.toolbar .el-select{width:130px}
.segments{display:flex;background:var(--app-surface-alt);padding:4px;border-radius:12px}
button{font:inherit;cursor:pointer}
.segments button{background:none;border:none;border-radius:9px;font-weight:600;font-size:14px;color:var(--app-text-muted);padding:7px 16px}
.segments button[aria-pressed=true]{background:white;color:var(--app-primary-strong);box-shadow:0 2px 5px #47291216}
.setup{background:linear-gradient(115deg,#fff1df,#fff9ef);border:1px solid #f6dec5;border-radius:16px;padding:24px;margin:12px 0 20px;justify-content:space-between}
.setup h3{font-size:21px;color:#3b281b;margin:6px 0}
.setup small{color:#a34820;font-weight:600}
.setup p{color:#80583f;margin:6px 0}
.setup-steps{width:100%;margin-top:8px}
.setup-steps button{flex:1;min-width:146px;background:#fff;border:1px solid #eddbc7;color:#563423;display:flex;gap:9px;align-items:center;padding:14px;border-radius:12px;font-weight:600}
.setup-steps button:disabled{opacity:.6;cursor:default}
.setup-steps button:not(:disabled):hover{border-color:var(--app-primary)}
.setup-steps span{background:#fbefe3;color:#b94813;border-radius:50%;font-size:13px;width:24px;line-height:24px}
.setup-steps .el-icon{margin-left:auto}
.summary{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:12px;background:var(--app-surface-alt);border-radius:14px;margin:16px 0 24px;padding:17px}
.summary strong{font-size:21px;letter-spacing:-.5px;display:block}
.summary em{font-size:12px;color:var(--app-danger);font-style:normal}
h3{font-size:17px;margin:0}
summary{cursor:pointer;font-weight:550;color:var(--app-primary-strong);font-size:13px}
article, .check-list{border:1px solid var(--app-border);border-radius:15px;padding:17px 20px;margin:14px 0;font-size:14px;overflow-wrap:anywhere}
article details{margin-top:12px}
.order-title b{font-size:16px}
.order-title>div{display:flex;gap:9px;align-items:center;flex-wrap:wrap}
.order-title small{margin:0}
.badge{font-size:12px;font-weight:600;color:var(--app-info);background:#f1f2f4;padding:5px 9px;border-radius:7px}
.badge.PENDING{background:#fff2da;color:#8d5616}
.badge.RECEIVED{background:#e4f6ec;color:var(--app-success)}
.badge.ORDERED,.badge.PARTIAL{background:#e8f0ff;color:#2458ab}
small,p{display:block;font-size:13px;color:var(--app-text-muted);line-height:1.7;margin:7px 0}
.warn{color:var(--app-danger)}
.item,.receipt{justify-content:space-between;border-top:1px solid var(--app-border);padding:11px 0;font-size:13px}
.item:first-child{border:0}
.item b{min-width:100px}
.check-list{max-height:43vh;overflow:auto}
footer:not(:empty){margin-top:12px;justify-content:flex-end}
footer .el-button+.el-button{margin:0}
@media(max-width:740px){
  .toolbar{gap:8px}.segments{width:100%}.segments button{flex:1}
  .toolbar .el-select{flex:1;min-width:100px}
  .setup,article,.check-list{padding:14px}.setup-steps{gap:8px}.setup-steps button{min-width:116px;padding:10px;font-size:12px}
  .setup h3{font-size:18px}.summary{grid-template-columns:repeat(2,minmax(0,1fr))}
  .summary strong{font-size:18px}
}
</style>
