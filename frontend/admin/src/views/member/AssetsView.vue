<template>
  <div class="page wallet">
    <header><div><small>会员运营 / 账户明细</small><h2>会员资产中心</h2></div>
      <el-button @click="search">刷新账户</el-button>
    </header>
    <main>
      <section class="page-card" v-loading="loading">
        <el-input v-model="keyword" clearable placeholder="搜索姓名或手机号" @keyup.enter="search" @clear="search">
          <template #append><el-button @click="search">查询</el-button></template>
        </el-input>
        <button v-for="m in members" :key="m.id" :class="{active:m.id===current?.id}" @click="select(m)">
          <div>{{ m.name||m.nickname||'会员' }} <small>#{{ m.id }} · {{ m.phoneMask }}</small></div>
          <b>¥{{ money(m.balance) }}</b>
        </button>
        <el-empty v-if="!members.length" description="没有匹配会员"/>
        <el-pagination v-model:current-page="page" :page-size="10" :total="total" layout="prev, pager, next" :pager-count="5" small @current-change="load"/>
      </section>
      <div v-if="current" class="details">
        <section class="account">
          <header>
            <div>{{ current.name||current.nickname||'会员' }} · #{{ current.id }}　{{ current.phoneMask }}</div>
            <el-button v-if="auth.can('pay:payment:write')" :disabled="current.status!==1" @click="$router.push({path:'/trade/topup',query:{memberId:current.id}})">{{ current.status===1?'会员充值':'已停用' }}</el-button>
          </header>
          <div class="stats">
            <div>可用余额（元）<strong>{{ money(current.balance) }}</strong></div>
            <div>积分<strong>{{ current.points }}</strong></div>
            <div>成长值<strong>{{ current.growth }}</strong></div>
          </div>
        </section>
        <section class="page-card" v-loading="fetching">
          <el-radio-group v-model="kind" @change="resetLogs">
            <el-radio-button value="balance">余额流水</el-radio-button>
            <el-radio-button value="points">积分与成长</el-radio-button>
          </el-radio-group>
          <article v-for="r in logs" :key="r.id">
            <div><b>{{ labels[r.bizType]||r.bizType }}</b>
              <small>{{ r.createdAt?.replace('T',' ') }} · {{ r.bizNo }}</small>
              <small>{{ r.remark }}</small>
            </div>
            <div v-if="kind==='balance'" class="amount">
              <b :class="{out:Number(r.balanceDelta)<0}">{{ Number(r.balanceDelta)>0?'+':'' }}{{ money(r.balanceDelta) }}</b>
              <small>余额 ¥{{ money(r.balanceAfter) }}</small>
            </div>
            <div v-else class="amount">
              积分 {{ signed(r.pointsDelta) }} · 成长 {{ signed(r.growthDelta) }}
              <small>变动后 {{ r.pointsAfter }} 分 · {{ r.growthAfter }} 成长</small>
            </div>
          </article>
          <el-empty v-if="!logs.length" description="暂无流水" :image-size="80"/>
          <el-pagination v-model:current-page="logPage" :total="logTotal" :page-size="10" layout="prev, pager, next" :pager-count="5" @current-change="history"/>
        </section>
      </div>
    </main>
  </div>
</template>
<script setup lang="ts">
import {ref,onMounted} from 'vue'
import {pageMembers} from '@/api/member'
import {get} from '@/api/request'
import {useAuthStore} from '@/stores/auth'
import type {PageResult,MemberVO} from '@/types'
type Entry={id:number;bizType:string;bizNo:string;remark:string;createdAt:string;balanceDelta:number;balanceAfter:number;pointsDelta:number;pointsAfter:number;growthDelta:number;growthAfter:number}
const auth=useAuthStore()
const members=ref<MemberVO[]>([]),current=ref<MemberVO>(),logs=ref<Entry[]>([])
const loading=ref(false),fetching=ref(false),keyword=ref(''),kind=ref('balance')
const page=ref(1),total=ref(0),logPage=ref(1),logTotal=ref(0)
const labels:Record<string,string>={TOPUP:'储值充值',TOPUP_GIFT:'充值赠金',ORDER_PAY:'余额消费',ORDER_REFUND:'订单退款',TOPUP_REVOKE:'充值冲正',TOPUP_GIFT_REVOKE:'赠金追回',ACTIVITY_REWARD:'活动奖励'}
const money=(n:number|string)=>Number(n).toFixed(2)
const signed=(n:number)=>n>0?'+'+n:String(n||0)
let listRequest=0,logRequest=0
function search(){page.value=1;load()}
async function load(){
  const id=++listRequest
  loading.value=true
  try{
    const data=await pageMembers({pageNum:page.value,pageSize:10,keyword:keyword.value.trim()})
    if(id!==listRequest)return
    members.value=data.list
    total.value=data.total
    select(data.list.find(x=>x.id===current.value?.id)||data.list[0])
  }finally{if(id===listRequest)loading.value=false}
}
function select(m?:MemberVO){current.value=m;resetLogs()}
function resetLogs(){logPage.value=1;logTotal.value=0;history()}
async function history(){
  const id=++logRequest
  logs.value=[]
  if(!current.value)return
  fetching.value=true
  try{
    const data=await get<PageResult<Entry>>('/member/members/'+current.value.id+'/'+kind.value+'-logs',{pageNum:logPage.value,pageSize:10})
    if(id===logRequest){logs.value=data.list;logTotal.value=data.total}
  }finally{if(id===logRequest)fetching.value=false}
}
onMounted(load)
</script>
<style scoped>
.wallet{display:grid;gap:18px}
header,article,button.active,section>button,.stats{display:flex;align-items:center;justify-content:space-between;gap:12px}
header{flex-wrap:wrap}
h2{margin:5px 0}
main{display:grid;grid-template-columns:minmax(300px,32%) minmax(0,1fr);gap:18px;align-items:start}
section>button{background:none;width:100%;color:var(--app-text);border:0;padding:14px 10px;text-align:left;border-radius:10px;cursor:pointer}
section>button:hover,button.active{background:var(--app-sidebar-active);color:var(--app-primary)}
small{display:block;font-size:12px;line-height:1.8;color:var(--app-text-muted)}
.account{background:linear-gradient(115deg,#093d38,#10735c);border-radius:18px;padding:24px;color:#fff;margin-bottom:18px}
.stats{margin-top:26px;font-size:13px;flex-wrap:wrap}
.stats strong{display:block;margin-top:8px;font-size:clamp(20px,2vw,32px);font-variant-numeric:tabular-nums}
article{padding:18px 0;border-bottom:1px solid var(--app-border);overflow-wrap:anywhere;flex-wrap:wrap}
.amount{text-align:right;color:var(--app-primary)}
.out{color:var(--app-danger)}
.el-pagination,.el-input{margin:10px 0}
@media(max-width:920px){main{grid-template-columns:minmax(0,1fr)}main>section{max-height:280px;overflow:auto}.account{padding:16px}.wallet{grid-template-columns:minmax(0,1fr)}}
</style>
