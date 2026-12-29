<template>
  <div class="page overview">
    <section class="welcome">
      <div>
        <p>{{ dateLabel }}</p>
        <h1>{{ greeting }}，{{ auth.profile?.displayName || auth.profile?.username }}</h1>
        <div class="context">
          <span v-if="auth.profile?.brandId">品牌 {{ auth.profile.brandId }}</span>
          <span v-if="auth.profile?.storeIds?.length">门店 {{ auth.profile.storeIds.join('、') }}</span>
          <span v-else-if="stores !== undefined">{{ stores }} 家门店</span>
          <span v-if="stats">今日 {{ stats.todayOrders }} 笔订单</span>
          <span v-if="stats">今日支付 ¥{{ money(stats.todayPaidAmount) }}</span>
        </div>
      </div>
      <img src="@/assets/storefront.svg" alt="" />
    </section>
    <div class="heading">
      <h2>经营概览</h2>
      <el-button :icon="Refresh" :loading="loading" @click="load" size="small">刷新</el-button>
    </div>
    <p v-if="failed" role="alert">部分数据加载失败，请稍后刷新。</p>
    <section v-if="cards.length" class="metrics">
      <router-link v-for="c in cards" :key="c.label" :to="c.path" class="tile">
        <span><el-icon><component :is="c.icon" /></el-icon>{{ c.label }}</span>
        <strong>{{ c.value ?? '—' }}</strong>
      </router-link>
    </section>
    <div class="columns">
      <section v-if="stats" class="tile chart">
        <div class="heading">
          <h2>近 7 天趋势</h2>
          <el-radio-group v-model="metric" size="small">
            <el-radio-button value="paidAmount">支付金额</el-radio-button>
            <el-radio-button value="orderCount">订单数</el-radio-button>
          </el-radio-group>
        </div>
        <div class="bars">
          <div v-for="d in days" :key="d.date" class="day">
            <span>{{ metric === 'paidAmount' ? '¥' : '' }}{{ d.value.toLocaleString('zh-CN') }}</span>
            <i :style="{ height: (d.value / max * 73) + '%' }"></i>
            <small>{{ d.date.slice(5).replace('-', '/') }}</small>
          </div>
        </div>
      </section>
      <section v-if="links.length" class="tile quick">
        <h2>常用功能</h2>
        <div class="links">
          <router-link v-for="l in links" :key="l.path" :to="l.path">
            <el-icon><component :is="l.icon" /></el-icon>{{ l.label }}
          </router-link>
        </div>
      </section>
      <section v-if="allowed('/trade/orders')" class="tile recent">
        <div class="heading"><h2>最近订单</h2><router-link to="/trade/orders">全部订单 →</router-link></div>
        <el-table :data="orders" empty-text="暂无订单">
          <el-table-column prop="orderNo" label="订单号" min-width="190" />
          <el-table-column prop="storeId" label="门店 ID" min-width="84" />
          <el-table-column label="下单时间" min-width="165">
            <template #default="{ row }">{{ row.createdAt?.replace('T',' ') }}</template>
          </el-table-column>
          <el-table-column label="应付金额" min-width="110" align="right">
            <template #default="{ row }"><b>¥{{ money(row.payableAmount) }}</b></template>
          </el-table-column>
          <el-table-column label="状态" align="center" min-width="90">
            <template #default="{ row }">
              <el-tag :type="statusType(row.status)" size="small">{{ statusLabel(row.status) }}</el-tag>
            </template>
          </el-table-column>
        </el-table>
      </section>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Coin, List, User, Promotion, Grid, Shop, Ticket, CircleCheck, Refresh, Goods, TrendCharts } from '@element-plus/icons-vue'
import { useAuthStore } from '@/stores/auth'
import { pageMembers } from '@/api/member'
import { listStores } from '@/api/org'
import { pageActivities, pageCouponInstances } from '@/api/marketing'
import { getOrderStats, pageOrders } from '@/api/trade'
import type { OrderStatsVO, OrderSummaryVO } from '@/types'
import { statusType, statusLabel } from '@/utils/orderStatus'

const auth = useAuthStore()
const router = useRouter()
const allowed = (path: string) => auth.can(router.resolve(path).meta.permission)
const now = ref(new Date())
const dateLabel = computed(() => now.value.toLocaleDateString('zh-CN', { month:'long', day:'numeric', weekday:'long' }))
const greeting = computed(() => now.value.getHours() < 12 ? '上午好' : now.value.getHours() < 18 ? '下午好' : '晚上好')
const money = (value: string) => Number(value).toLocaleString('zh-CN', { minimumFractionDigits:2, maximumFractionDigits:2 })
const loading = ref(false)
const failed = ref(false)
const stats = ref<OrderStatsVO>()
const orders = ref<OrderSummaryVO[]>([])
const total = ref<number>()
const members = ref<number>()
const activities = ref<number>()
const coupons = ref<number>()
const stores = ref<number>()
const metric = ref<'paidAmount' | 'orderCount'>('paidAmount')
const days = computed(() => (stats.value?.daily ?? []).map(d => ({ date:d.date, value:Number(d[metric.value]) })))
const max = computed(() => Math.max(1, ...days.value.map(d => d.value)))
const cards = computed(() => [
  { path:'/report', label:'累计支付金额', icon:Coin, value:stats.value && '¥' + money(stats.value.paidAmount) },
  { path:'/trade/orders', label:'累计订单', icon:List, value:total.value },
  { path:'/member/members', label:'会员总数', icon:User, value:members.value },
  { path:'/marketing/activities', label:'营销活动', icon:Promotion, value:activities.value },
  { path:'/marketing/coupons', label:'已发优惠券', icon:Ticket, value:coupons.value }
].filter(c => allowed(c.path)))
const links = computed(() => [
  { path:'/trade/orders', label:'订单管理', icon:List },
  { path:'/trade/tables', label:'桌台码', icon:Grid },
  { path:'/trade/redeem', label:'核销台', icon:CircleCheck },
  { path:'/product/store-products', label:'门店商品', icon:Shop },
  { path:'/member/members', label:'会员管理', icon:User },
  { path:'/marketing/coupons', label:'优惠券', icon:Ticket },
  { path:'/product/products', label:'连锁商品', icon:Goods },
  { path:'/report', label:'数据报表', icon:TrendCharts }
].filter(l => allowed(l.path)).slice(0,6))

async function load() {
  if (loading.value) return
  loading.value = true
  now.value = new Date()
  const page = { pageNum:1, pageSize:1 }
  const results = await Promise.allSettled([
    allowed('/report') && getOrderStats().then(r => stats.value = r),
    allowed('/trade/orders') && pageOrders({ ...page, pageSize:5 }).then(r => {
      orders.value = r.list
      total.value = r.total
    }),
    allowed('/member/members') && pageMembers(page).then(r => members.value = r.total),
    allowed('/marketing/activities') && pageActivities(page).then(r => activities.value = r.total),
    allowed('/marketing/coupons') && pageCouponInstances(page).then(r => coupons.value = r.total),
    auth.can('org:store:list') && listStores().then(r => stores.value = r.length)
  ])
  failed.value = results.some(r => r.status === 'rejected')
  loading.value = false
}
onMounted(load)
</script>

<style scoped>
.overview { max-width:1600px; margin:auto; font-size:14px; }
.welcome { display:flex; align-items:center; background:linear-gradient(105deg,#fff4d5,#f6f4d9 55%,#d6edd5); border-radius:20px; position:relative; padding:24px 34% 24px 30px; min-height:168px; overflow:hidden; }
.welcome img { position:absolute; right:4%; bottom:-5%; height:108%; max-width:36%; object-fit:contain; object-position:bottom; }
.welcome p { margin:0; color:#746037; font-weight:500; }
h1 { font-size:clamp(22px,2vw,32px); margin:12px 0 16px; color:#144c3c; overflow-wrap:anywhere; }
.context { display:flex; flex-wrap:wrap; gap:6px 18px; color:#4c5b47; font-size:13px; }
.heading { display:flex; align-items:center; justify-content:space-between; margin:24px 0 14px; }
h2 { margin:0; font-size:17px; }
.tile { background:white; border:1px solid var(--app-border); border-radius:16px; padding:20px; box-shadow:var(--app-shadow-card); min-width:0; }
a { text-decoration:none; font-size:13px; }
.metrics { display:grid; grid-template-columns:repeat(auto-fit,minmax(145px,1fr)); gap:14px; }
.metrics .tile { display:grid; gap:14px; transition:box-shadow .2s; }
.metrics .tile:hover { box-shadow:var(--app-shadow-hover); border-color:#b8d3c4; }
.metrics span { display:flex; gap:9px; align-items:center; color:var(--app-text-secondary); }
.el-icon { background:#e3f3eb; color:#16775d; width:32px; height:32px; border-radius:10px; font-size:18px; }
a:nth-child(2) .el-icon,a:nth-child(6) .el-icon { background:#fff1d5;color:#a26015; }
a:nth-child(3) .el-icon { background:#e5effe;color:#456aa6; }
a:nth-child(4) .el-icon { background:#ffebe1;color:#bd5d32; }
a:nth-child(5) .el-icon { background:#f2eafe;color:#8052ac; }
strong { color:var(--app-text); font-size:clamp(21px,1.8vw,29px); overflow-wrap:anywhere; font-variant-numeric:tabular-nums; }
.columns { margin-top:18px; display:grid; grid-template-columns:1.8fr 1fr; gap:18px; }
.tile .heading { margin:0 0 18px; }
.recent, .quick:first-child, .chart:not(:has(+ .quick)) { grid-column:1/-1; }
.links { display:grid; grid-template-columns:repeat(3,1fr); gap:10px; margin-top:18px; }
.links a { display:grid; justify-items:center; gap:9px; padding:9px 0; color:var(--app-text); border-radius:12px; }
.links a:only-child { grid-column:1/-1; }
.links a:hover { background:var(--app-bg); color:var(--app-primary); }
.links .el-icon { height:40px; width:40px; font-size:21px; border-radius:13px; }
.bars { overflow-x:auto; height:175px; display:flex; background:repeating-linear-gradient(0deg,transparent 0 42px,#edf2ee 42px 43px); }
.day { flex:1; min-width:max-content; padding:0 3px; display:flex; flex-direction:column; align-items:center; justify-content:end; gap:7px; font-size:12px; color:var(--app-primary); }
.day i { background:#79b69b; border-radius:6px 6px 0 0; width:48%; max-width:42px; }
.day:last-child i, .day:hover i { background:var(--app-primary); }
.day small { font-size:11px; color:var(--app-text-muted); }
@media(max-width:1120px) {
 .metrics { gap:10px; }
 .metrics .tile { padding:14px; }
 .columns { grid-template-columns:1fr; }
 .links { grid-template-columns:repeat(6,1fr); }
}
@media(max-width:760px) {
 .metrics { grid-template-columns:repeat(2,minmax(0,1fr)); }
 .metrics .tile:first-child:nth-last-child(odd) { grid-column:1/-1; display:flex; align-items:center; justify-content:space-between; }
 .welcome { padding:20px 16px; min-height:150px; }
 .welcome img { max-width:42%; right:-1%; bottom:0; }
 .context { flex-direction:column; font-size:12px; max-width:58%; }
 .columns { gap:12px; margin-top:12px; grid-template-columns:minmax(0,1fr); }
 .tile { padding:14px; }
 .links { grid-template-columns:repeat(3,1fr); }
 .bars { height:144px; overflow-x:auto; }
 .day { min-width:max-content; font-size:10px; }
 h2 { font-size:15px; }
 .heading { margin:16px 0 12px; }
}
</style>
