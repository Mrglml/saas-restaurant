<template>
  <div class="page billing" v-loading="loading">
    <header>
      <div><small>{{ admin?'平台运营':'商户服务' }}　/　订阅管理</small>
        <h2>{{ admin?'SaaS 平台运营中心':'我的套餐与订阅' }}</h2></div>
      <div><el-button @click="load">刷新</el-button>
        <el-button v-if="admin" @click="open('onboard')">开通商户</el-button>
        <el-button v-if="admin" type="primary" @click="open('plan')">新建套餐</el-button>
        <el-button v-if="initialize" type="primary" @click="open('store')">初始化单店</el-button>
      </div>
    </header>
    <template v-if="data">
      <section v-if="admin" class="metrics">
        <article>本月线下实收<strong>¥{{ money(data.received) }}</strong>另有模拟支付 ¥{{ money(data.simulated) }}，未计入实收</article>
        <article>商户总数<strong>{{ data.tenants.length }}</strong>后台启用 {{ data.tenants.filter(t=>t.status).length }} 家</article>
        <article>订阅有效期内<strong>{{ active.length }}</strong>30 天内到期 {{ active.filter(t=>t.days_left<=30).length }} 家</article>
        <article>待处理申请<strong>{{ pending.length }}</strong><el-button link @click="tab='订阅台账'">查看台账 →</el-button></article>
      </section>
      <article v-else-if="mine" class="hero">
        {{ mine.name }} · {{ mine.mode==='CHAIN'?'连锁':'单店' }}
        <strong>{{ state(mine) }}</strong>
        {{ detail(mine) }}
        <small v-if="mine.days_left>0" style="color:#fff">{{ rights(mine) }}</small>
      </article>
      <div class="page-card">
        <el-tabs v-model="tab">
          <el-tab-pane v-if="admin" label="商户管理" name="商户管理"/>
          <el-tab-pane label="套餐目录" name="套餐目录"/>
          <el-tab-pane :label="'订阅台账 · '+pending.length+' 待处理'" name="订阅台账"/>
        </el-tabs>
        <template v-if="tab==='商户管理'">
          <div class="line"><el-input v-model="search" clearable placeholder="商户名称或租户编码" style="max-width:280px"/>
            <el-checkbox v-model="due">仅看 30 天内到期</el-checkbox></div>
          <el-table :data="filtered">
            <el-table-column label="商户" min-width="190"><template #default="{row}">{{ row.name }}<small>{{ row.code }} · {{ row.mode==='CHAIN'?'连锁':'单店' }}</small></template></el-table-column>
            <el-table-column label="当前套餐" min-width="155"><template #default="{row}">{{ state(row) }}</template></el-table-column>
            <el-table-column label="订阅期限" min-width="200"><template #default="{row}">{{ detail(row) }}</template></el-table-column>
            <el-table-column label="后台访问" width="100"><template #default="{row}"><el-tag :type="row.status?'success':'info'">{{ row.status?'已启用':'已停用' }}</el-tag></template></el-table-column>
            <el-table-column label="管理" width="144" fixed="right"><template #default="{row}">
              <el-button link type="primary" @click="open('request',row)">订阅 / 续费</el-button>
              <el-button link :type="row.status?'danger':'primary'" @click="toggle('tenant',row)">{{ row.status?'停用':'启用' }}</el-button>
            </template></el-table-column>
          </el-table>
        </template>
        <template v-else-if="tab==='套餐目录'">
          <p>基础功能含点餐、收银和库存。{{ data.mockPayEnabled ? '提交申请后，商户可在订阅台账模拟支付开通，也可由平台确认线下收款' : '新增订阅以线下确认收款为准' }}，到期后恢复基础功能。有效期内仅可续原套餐。</p>
          <div class="plans">
            <article v-for="p in data.plans" :key="p.id">
              <b>{{ p.name }}</b> <el-tag v-if="!p.enabled" type="info">已下架</el-tag>
              <strong>¥{{ money(p.price) }} <span>/ 月</span></strong>
              <p>{{ rights(p) }}</p>
              <el-button v-if="admin" @click="toggle('plan',p)">{{ p.enabled?'下架':'上架' }}</el-button>
              <el-button v-else type="primary" :disabled="!!pending.length||!eligible(mine,p)" @click="open('request',mine,p.id)">申请订阅 / 续费</el-button>
            </article>
          </div>
          <el-empty v-if="!data.plans.length" :description="admin?'尚无套餐，点击右上方新建套餐':'暂无可订阅套餐，请联系平台'"/>
        </template>
        <template v-else>
          <el-table :data="data.orders" max-height="540">
            <el-table-column label="申请" min-width="175"><template #default="{row}">#{{ row.id }} · {{ row.merchant }}<small>{{ String(row.created_at).slice(0,10) }}</small></template></el-table-column>
            <el-table-column label="套餐" min-width="160"><template #default="{row}">{{ row.plan_name }} · {{ row.months }} 个月</template></el-table-column>
            <el-table-column label="金额" min-width="115"><template #default="{row}">¥{{ money(row.amount) }}</template></el-table-column>
            <el-table-column label="状态" min-width="140"><template #default="{row}">{{ row.state==='PENDING'?'待确认':row.state==='MOCK_PAID'?'模拟已支付':row.state==='PAID'?'线下已收款':'已驳回' }}<small v-if="row.ends">{{ row.ends }} 到期</small></template></el-table-column>
            <el-table-column label="凭证 / 操作" min-width="170" fixed="right"><template #default="{row}">
              <template v-if="admin&&row.state==='PENDING'"><el-button type="primary" link @click="open('decide',row)">确认收款</el-button><el-button link @click="reject(row)">驳回</el-button></template>
              <el-button v-else-if="!admin&&data.mockPayEnabled&&row.state==='PENDING'" type="primary" link @click="open('mock-pay',row)">模拟支付</el-button>
              <span v-else>{{ row.receipt||'—' }}</span>
            </template></el-table-column>
          </el-table>
        </template>
      </div>
    </template>
    <el-dialog v-model="show" width="min(470px,94vw)" :title="titles[kind]" :close-on-click-modal="false" destroy-on-close @closed="form.password=''">
      <div class="editor">
        <template v-if="kind==='onboard'">
          <el-radio-group v-model="form.mode"><el-radio value="CHAIN">连锁</el-radio><el-radio value="SINGLE">单店</el-radio></el-radio-group>
          <el-input v-model.trim="form.code" placeholder="租户编码 · 小写英文开头，3 至 32 位"/>
          <el-input v-model.trim="form.name" placeholder="商户名称" maxlength="64"/>
          <el-input type="password" v-model="form.password" placeholder="管理员初始密码 · 12 至 64 位" autocomplete="new-password" show-password/>
          <small>初始账号 admin，首次登录后由负责人建立门店。新商户默认使用基础功能。</small>
        </template>
        <template v-if="kind==='store'">
          <el-input v-model.trim="form.name" placeholder="门店名称" maxlength="64"/>
          <small>仅可创建一家门店，创建后立即营业。</small>
        </template>
        <template v-if="kind==='plan'">
          <el-input v-model.trim="form.name" placeholder="套餐名称" maxlength="48"/>
          <label>月费（元） <el-input-number v-model="form.price" :min="0.01" :precision="2"/></label>
          <el-checkbox v-model="form.ai">AI 智能经营中心和经营参谋</el-checkbox>
          <el-checkbox v-model="form.finance">经营与财务</el-checkbox>
          <small>创建后立即上架。调价请新建套餐，下架不影响已受理的申请和已购权益。</small>
        </template>
        <template v-if="kind==='request'">
          <b>{{ selected.name }}</b>
          <el-select v-model="form.plan" placeholder="选择在售套餐">
            <el-option v-for="p in data?.plans.filter(p=>p.enabled&&eligible(selected,p))" :key="p.id" :value="p.id" :label="p.name+' · ¥'+money(p.price)+'/月'"/>
          </el-select>
          <label>订阅月数 <el-input-number v-model="form.months" :min="1" :max="36" :precision="0"/></label>
          <b>应付 ¥{{ money((chosen?.price||0)*form.months) }}</b>
          <small>{{ chosen?rights(chosen):'' }}　确认收款后按所选套餐授权，原有保留权益将被替换。</small>
        </template>
        <template v-if="kind==='mock-pay'">
          <b>#{{ selected.id }} · {{ selected.plan_name }} · {{ selected.months }} 个月</b>
          <strong>¥{{ money(selected.amount) }}</strong>
          <el-alert type="warning" :closable="false" title="仅模拟支付，不会实际扣款。确认后立即更新套餐权益和有效期。"/>
        </template>
        <template v-if="kind==='decide'">
          <b>{{ selected.merchant }} · {{ selected.plan_name }} · ¥{{ money(selected.amount) }}</b>
          <el-input v-model.trim="form.receipt" placeholder="线下收款凭证号，至少 6 位"/>
          <small>请核实已实际到账。确认后立即生效，不会发起扣款。</small>
        </template>
      </div>
      <template #footer><el-button @click="show=false">取消</el-button><el-button type="primary" :loading="saving" @click="submit">{{ titles[kind] }}</el-button></template>
    </el-dialog>
  </div>
</template>
<script setup lang="ts">
import {computed,onMounted,ref} from 'vue'
import {ElMessage,ElMessageBox} from 'element-plus'
import {get,post} from '@/api/request'
import {listStores} from '@/api/org'
import {useAuthStore} from '@/stores/auth'
interface Plan {id:number;name:string;price:number;enabled:number;ai:number;finance:number}
interface Tenant {id:number;code:string;name:string;mode:string;status:number;plan_id:number;plan_name:string;days_left:number;ends:string;ai:number;finance:number}
interface Snapshot {mockPayEnabled:boolean;simulated:number;operator:boolean;tenants:Tenant[];plans:Plan[];orders:{state:string}[];received:number}
const auth=useAuthStore(),admin=auth.operator,base='/system/billing'
const data=ref<Snapshot>(),loading=ref(false),saving=ref(false),initialize=ref(false),show=ref(false)
const tab=ref(admin?'商户管理':'套餐目录'),search=ref(''),due=ref(false)
const titles:Record<string,string>={'mock-pay':'确认模拟支付',request:'提交订阅申请',decide:'确认收款',onboard:'开通商户',plan:'新建套餐',store:'创建并营业'}
const kind=ref(''),form=ref<Record<string,any>>({}),selected=ref<Record<string,any>>({})
const mine=computed(()=>data.value?.tenants[0])
const active=computed(()=>data.value?.tenants.filter(t=>t.days_left>0)||[])
const filtered=computed(()=>(due.value?active.value.filter(t=>t.days_left<=30):data.value?.tenants||[]).filter(t=>(t.name+t.code).includes(search.value.trim())))
const pending=computed(()=>data.value?.orders.filter(o=>o.state==='PENDING')||[])
const chosen=computed(()=>data.value?.plans.find(p=>p.id===form.value.plan))
const money=(n:number)=>Number(n).toFixed(2)
const state=(t:Tenant)=>!t.ends?'原有权益':!t.plan_id?'基础版':t.days_left>0?t.plan_name:'基础版 · 已到期'
const detail=(t:Tenant)=>!t.ends?'保留原有功能':!t.plan_id?'未订阅':t.ends+' 到期'+(t.days_left>0?' · 剩 '+t.days_left+' 天':'')
const rights=(p:Pick<Plan,'ai'|'finance'>)=>['基础功能',p.ai?'AI 经营':'',p.finance?'经营与财务':''].filter(Boolean).join(' · ')
const eligible=(t:Partial<Tenant>|undefined,p:Plan)=>!t?.days_left||t.days_left<=0||t.plan_id===p.id
async function load(){
  loading.value=true
  try{
    data.value=await get<Snapshot>(base)
    if(!admin)await auth.refreshMe()
    if(!admin&&mine.value?.mode==='SINGLE')initialize.value=!(await listStores()).length
  }finally{loading.value=false}
}
function open(k:string,row:Record<string,any>={},plan?:number){
  kind.value=k
  selected.value=row
  form.value=k==='mock-pay'?{id:row.id}:k==='request'?{tenant:row.id,months:1,plan:plan||(row.days_left>0?row.plan_id:undefined)}:k==='decide'?{id:row.id,enabled:true}:k==='onboard'?{mode:'CHAIN'}:{enabled:true}
  show.value=true
}
async function save(k:string,payload:object){
  if(saving.value)return
  saving.value=true
  try{
    await post(k==='store'?'/org/single-store':base+'/'+k,payload)
    show.value=false
    if(k==='request'||k==='decide')tab.value='订阅台账'
    if(k==='plan')tab.value='套餐目录'
    ElMessage.success(k==='mock-pay'?'模拟支付成功，套餐已生效':'操作成功')
    await load()
  }finally{saving.value=false}
}
function submit(){return save(kind.value,form.value)}
async function toggle(k:string,row:Record<string,any>){
  const plan=k==='plan',enabled=!(plan?row.enabled:row.status)
  const action=plan?(enabled?'上架':'下架'):(enabled?'启用后台':'停用后台')
  if(await ElMessageBox.confirm(row.name+' · 确认'+action+'？'+(plan?'':'不影响顾客扫码点餐。'),'确认操作').then(()=>true,()=>false))await save(k,{id:row.id,enabled})
}
async function reject(row:{id:number}){
  if(await ElMessageBox.confirm('确认驳回申请 #'+row.id+'？','驳回申请').then(()=>true,()=>false))await save('decide',{id:row.id,enabled:false})
}
onMounted(load)
</script>
<style scoped>
.billing,.editor{display:grid;gap:18px;grid-template-columns:minmax(0,1fr)}
header,.line{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:12px}
h2{margin:5px 0 0;font-size:23px}
small,p,span{color:var(--el-text-color-secondary);font-size:13px;line-height:1.7}
small{display:block}
.metrics,.plans{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(210px,100%),1fr));gap:14px}
article{padding:22px;border:1px solid var(--el-border-color-lighter);border-radius:16px;background:var(--el-bg-color);font-size:13px;overflow-wrap:anywhere}
.metrics article:first-child,.hero{background:linear-gradient(115deg,#083b36,#107661);color:#fff;border:0}
strong{display:block;font-size:26px;letter-spacing:-.6px;margin:10px 0;font-variant-numeric:tabular-nums}
.page-card{min-width:0}
.line{margin:0 0 14px}
@media(max-width:650px){.metrics{grid-template-columns:repeat(2,minmax(0,1fr));gap:8px}article{padding:14px}strong{font-size:20px}}
</style>
