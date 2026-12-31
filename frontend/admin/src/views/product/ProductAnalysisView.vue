<template>
  <main class="page">
    <div class="toolbar">
      <el-radio-group v-model="days" @change="load">
        <el-radio-button v-for="n in [7,30,90]" :key="n" :value="n">近 {{ n }} 天</el-radio-button>
      </el-radio-group>
      <div class="spacer" />
      <el-button :disabled="!rows.length" @click="download">导出 CSV</el-button>
      <el-button v-if="auth.can('insight:ai:use') && days !== 90" type="primary"
        @click="router.push({path:'/ai/insight',query:{focus:'products',days}})">AI 经营参谋分析</el-button>
    </div>
    <section class="page-card" v-loading="loading">
      <div v-if="rows.length" class="summary">
        <div><span>销量第一</span><strong>{{ rows[0].name }}</strong></div>
        <div><span>榜内销量</span><strong>{{ total }} 份</strong></div>
        <div><span>榜内分摊净收</span><strong>{{ money(rows.reduce((s,r)=>s+Number(r.net),0)) }}</strong></div>
      </div>
      <h3>商品销量榜</h3>
      <p class="muted">按支付时间统计销量前 100 款，排除赠品和全额退款订单。整单优惠、部分退款按商品原价占比分摊。参考毛利按下单时的单品参考成本估算，不含额外加料成本。仅总部和独立门店管理范围可见成本，无数据时显示「—」。</p>
      <el-table :data="rows" empty-text="该时间段暂无商品销量">
        <el-table-column prop="name" label="商品" min-width="150" />
        <el-table-column prop="qty" label="份数" sortable min-width="140">
          <template #default="{row}"><div class="bar"><i :style="{width:100*row.qty/rows[0].qty+'%'}" />{{ row.qty }}</div></template>
        </el-table-column>
        <el-table-column prop="orders" label="订单数" width="98" sortable />
        <el-table-column v-for="key in measures" :key="key" :prop="key" :label="labels[key]" min-width="126" sortable align="right">
          <template #default="{row}">{{ money(row[key]) }}</template>
        </el-table-column>
      </el-table>
    </section>
  </main>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { get } from '@/api/request'
import { useAuthStore } from '@/stores/auth'
import { exportCsv } from './csv'

interface Sale {
  productId:number; name:string; qty:number; orders:number; gross:number; net:number
  cost?:number; margin?:number
}
const days=ref(7)
const router=useRouter()
const auth=useAuthStore()
const rows=ref<Sale[]>([])
const labels={gross:'原价金额',net:'分摊净收',cost:'参考成本',margin:'参考毛利'}
const measures = computed<(keyof typeof labels)[]>(()=>auth.profile?.dataScope==='ALL' ? ['gross','net','cost','margin'] : ['gross','net'])
const total=computed(()=>rows.value.reduce((s,r)=>s+Number(r.qty),0))
const money=(n?:number)=>n == null ? '—' : '¥'+Number(n).toFixed(2)
const loading=ref(false)
let version=0
async function load(){
  const current=++version
  loading.value=true
  rows.value=[]
  try{
    const list=await get<Sale[]>('/trade/stats/products',{days:days.value})
    if(current===version) rows.value=list.map(r=>({...r,margin:r.cost==null?undefined:r.net-r.cost}))
  }finally{ if(current===version) loading.value=false }
}
function download(){
  exportCsv('商品销量-'+days.value+'天',[
    ['商品ID','商品','份数','订单数',...measures.value.map(k=>labels[k])],
    ...rows.value.map(r=>[r.productId,r.name,r.qty,r.orders,...measures.value.map(k=>r[k]==null?'':Number(r[k]).toFixed(2))])
  ])
}
onMounted(load)
</script>

<style scoped>
.summary { display:flex; gap:24px; padding:24px; background:linear-gradient(100deg,#fff4d7,#ffe9d9); border-radius:14px; flex-wrap:wrap; }
.summary div { display:grid; flex:1; gap:9px; }
strong { font-size:22px; color:var(--app-primary-strong); }
span { font-size:13px; }
p { line-height:1.75; }
.bar { isolation:isolate; position:relative; padding-left:6px; }
.bar i { position:absolute; inset:0 auto 0 0; background:#d9efe6; z-index:-1; border-radius:4px; }
</style>
