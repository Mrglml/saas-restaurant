<template>
  <div class="page overview">
    <section class="welcome">
      <div class="copy">
        <div class="date"><el-icon><Calendar /></el-icon>{{ dateLabel }}
          <span v-if="auth.profile?.brandId">品牌 {{ auth.profile.brandId }}</span>
          <span v-if="auth.profile?.storeIds?.length">门店 {{ auth.profile.storeIds.join('、') }}</span>
          <span v-else-if="stores !== undefined">{{ stores }} 家门店</span>
        </div>
        <h1>{{ greeting }}，{{ displayName }}</h1>
        <div v-if="stats" class="context">
          <span>今日支付 <b>¥{{ money(stats.todayPaidAmount) }}</b></span>
          <span>今日订单 <b>{{ stats.todayOrders }}</b> 笔</span>
        </div>
      </div>
      <img src="@/assets/kitchen.webp" alt="" />
    </section>
    <div class="heading">
      <h2>经营概览</h2>
      <el-button :icon="Refresh" :loading="loading" @click="load" text>刷新数据</el-button>
    </div>
    <p v-if="failed" role="alert">部分数据加载失败，请稍后刷新。</p>
    <section v-if="cards.length" class="metrics">
      <router-link v-for="c in cards" :key="c.label" :to="c.path" class="tile">
        <span><el-icon class="symbol"><component :is="c.icon" /></el-icon>{{ c.label }}<el-icon class="go"><TopRight /></el-icon></span>
        <strong>{{ c.value ?? '—' }}</strong>
      </router-link>
    </section>
    <div class="columns">
      <section v-if="stats" class="tile chart" :class="{ volume:metric === 'orderCount' }">
        <div class="heading">
          <h2>近 7 天趋势</h2>
          <el-radio-group v-model="metric" size="small">
            <el-radio-button value="paidAmount">支付金额</el-radio-button>
            <el-radio-button value="orderCount">订单数</el-radio-button>
          </el-radio-group>
        </div>
        <div v-if="days.length" class="plot" @mouseleave="focusDay = null">
          <div v-for="n in 5" :key="n" class="grid-line" :style="{bottom:(n-1)*25+'%'}">
            <span>{{ tick((n-1)*max/4) }}</span>
          </div>
          <svg v-if="days.length > 1" viewBox="0 0 600 100" preserveAspectRatio="none" aria-hidden="true">
            <defs>
              <linearGradient id="salesFill" x1="0" y1="0" x2="0" y2="1">
                <stop stop-color="currentColor" stop-opacity=".25" />
                <stop offset="1" stop-color="currentColor" stop-opacity=".02" />
              </linearGradient>
            </defs>
            <path :d="curve + ' L600 100 H0 Z'" fill="url(#salesFill)" />
            <path :d="curve" fill="none" stroke="currentColor" stroke-width="2.5" vector-effect="non-scaling-stroke" />
          </svg>
          <button v-for="(d,i) in days" :key="d.date" class="day" :class="{ selected: selected === i }"
            :style="{left: d.x / 6 + '%', '--point': d.y + '%', width: 'min(64px, ' + 100/days.length + '%)'}"
            :aria-label="d.date + ' ' + formatDay(d.value)" @mouseenter="focusDay = i" @focus="focusDay = i"
            @blur="focusDay = null" @click="focusDay = i">
            <i></i>
            <span v-if="selected === i" :class="{ last:i === days.length-1, first:i === 0 }">{{ formatDay(d.value) }}</span>
            <small>{{ d.date.slice(-5).replace('-', '/') }}</small>
          </button>
        </div>
        <el-empty v-else description="暂无趋势数据" :image-size="72" />
      </section>
      <section v-if="links.length" class="tile quick">
        <h2>常用功能</h2>
        <div class="links">
          <router-link v-for="l in links" :key="l.path" :to="l.path">
            <el-icon class="symbol"><component :is="l.icon" /></el-icon>{{ l.label }}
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
import { Calendar, TopRight, Dish, Coin, List, User, Promotion, Grid, Shop, Ticket, CircleCheck, Refresh, Goods, TrendCharts } from '@element-plus/icons-vue'
import { useAuthStore } from '@/stores/auth'
import { pageMembers } from '@/api/member'
import { listStores } from '@/api/org'
import { pageActivities, pageCouponInstances } from '@/api/marketing'
import { getOrderStats, pageOrders } from '@/api/trade'
import type { OrderStatsVO, OrderSummaryVO } from '@/types'
import { statusType, statusLabel } from '@/utils/orderStatus'

const auth = useAuthStore()
const router = useRouter()
const displayName = computed(() => (auth.profile?.displayName || auth.profile?.username || '').replace(/（[^）]+）$/, ''))
function allowed(path: string) {
  if (!auth.available(path) || !auth.can(router.resolve(path).meta.permission)) return false
  if (path === '/trade/pos' && !auth.can('trade:table:list')) return false
  return !['/trade/pos','/trade/kitchen'].includes(path) || auth.can('trade:order:list')
}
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
const focusDay = ref<number | null>(null)
const series = computed(() => (stats.value?.daily ?? []).map(d => ({ date:d.date, value:Number(d[metric.value]) })))
const selected = computed(() => focusDay.value ?? series.value.length-1)
const max = computed(() => {
  const peak = Math.max(1, ...series.value.map(d => d.value))
  const unit = Math.max(1, 10 ** Math.floor(Math.log10(peak / 4)))
  return Math.ceil(peak / 4 / unit) * unit * 4
})
const tick = (value: number) => value >= 10000 ? (value / 10000) + '万' : value
const formatDay = (value: number) => metric.value === 'paidAmount' ? '¥' + money(String(value)) : value + ' 笔'
const days = computed(() => series.value.map((d,i,list) => ({
  ...d, x:600 * i / Math.max(1,list.length-1), y:100 - 100 * d.value / max.value
})))
// 水平控制点保证曲线不越过两日数据的上下界。
const curve = computed(() => days.value.map(({x,y},i,list) => {
  if (!i) return 'M0 ' + y
  const prev = list[i-1]
  const mid = (prev.x + x)/2
  return ['C',mid,prev.y,mid,y,x,y].join(' ')
}).join(' '))
const cards = computed(() => [
  { path:'/report', label:'累计支付金额', icon:Coin, value:stats.value && '¥' + money(stats.value.paidAmount) },
  { path:'/trade/orders', label:'累计订单', icon:List, value:total.value },
  { path:'/member/members', label:'会员总数', icon:User, value:members.value },
  { path:'/marketing/activities', label:'营销活动', icon:Promotion, value:activities.value },
  { path:'/marketing/coupons', label:'已发优惠券', icon:Ticket, value:coupons.value }
].filter(c => allowed(c.path)))
const links = computed(() => [
  { path:'/trade/pos', label:'堂食收银', icon:Coin },
  { path:'/trade/kitchen', label:'后厨看板', icon:Dish },
  { path:'/trade/orders', label:'订单管理', icon:List },
  { path:'/trade/tables', label:'桌台码', icon:Grid },
  { path:'/product/store-products', label:'门店商品', icon:Shop },
  { path:'/member/members', label:'会员管理', icon:User },
  { path:'/trade/redeem', label:'核销台', icon:CircleCheck },
  { path:'/marketing/coupons', label:'优惠券', icon:Ticket },
  { path:'/product/products', label:'连锁商品', icon:Goods },
  { path:'/report', label:'数据报表', icon:TrendCharts }
].filter(l => allowed(l.path)).slice(0,8))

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
.overview { max-width:1640px; margin:auto; font-size:14px; }
.welcome {
  position:relative;
  overflow:hidden;
  display:flex;
  align-items:center;
  min-height:clamp(156px,12.5vw,200px);
  border-radius:18px;
  background:linear-gradient(110deg,#fff1da,#ffeac9 65%);
}
.welcome img {
  position:absolute;
  right:0;
  bottom:0;
  height:100%;
  max-width:52%;
  object-fit:cover;
  object-position:55% bottom;
  mask-image:linear-gradient(90deg,transparent,#000 16%);
}
.copy { padding:20px 0 20px 3%; max-width:50%; }
.date,.context { display:flex; flex-wrap:wrap; align-items:center; gap:6px; font-size:13px; color:#785135; }
.date span,.context span+span { border-left:1px solid #af733857; padding-left:14px; margin-left:8px; }
h1 { font-size:clamp(24px,2.15vw,36px); margin:10px 0 14px; overflow-wrap:anywhere; }
.context b { margin-left:4px; color:#3d281b; font-size:18px; font-variant-numeric:tabular-nums; }
.heading { display:flex; align-items:center; justify-content:space-between; margin:14px 0 9px; }
.heading .el-button { padding-inline:10px; color:var(--app-text-secondary); font-size:13px; }
.heading .el-button:hover { color:var(--app-primary); background:#fff; }
h2 { font-size:17px; margin:0; }
.tile { background:white; border:1px solid var(--app-border); border-radius:16px; padding:20px; box-shadow:var(--app-shadow-card); min-width:0; }
a { text-decoration:none; font-size:13px; }
.metrics { display:grid; grid-template-columns:repeat(auto-fit,minmax(132px,1fr)); gap:14px; }
.metrics .tile { display:grid; gap:11px; padding:16px 18px; transition:border-color .2s, box-shadow .2s; }
.metrics .tile:hover { box-shadow:var(--app-shadow-hover); border-color:var(--el-color-primary-light-7); }
.metrics span { display:flex; gap:9px; align-items:center; color:var(--app-text-secondary); }
.go { margin-left:auto; color:#a6a7a2; }
.metrics a:hover .go { color:var(--app-primary); }
.symbol { background:#ffede2; color:#dc4717; width:31px; height:31px; border-radius:10px; font-size:18px; transition:transform .2s; }
a:nth-child(2) .symbol,a:nth-child(5) .symbol { background:#fff4d9; color:#b67510; }
a:nth-child(3) .symbol,a:nth-child(7) .symbol { background:#e4f5ee; color:#198561; }
a:nth-child(4) .symbol,a:nth-child(8) .symbol { background:#f0eaff; color:#7952c0; }
a:nth-child(6) .symbol,.metrics a:nth-child(5) .symbol { background:#e8f1ff; color:#3e72c6; }
strong { color:var(--app-text); font-size:clamp(22px,1.9vw,30px); overflow-wrap:anywhere; font-variant-numeric:tabular-nums; }
.columns { display:grid; grid-template-columns:1.65fr 1fr; gap:16px; margin-top:16px; }
.tile .heading { margin:0 0 16px; }
.recent, .quick:first-child, .chart:not(:has(+ .quick)) { grid-column:1/-1; }
.quick { display:flex; flex-direction:column; }
.links { flex:1; display:grid; grid-template-columns:repeat(4,minmax(0,1fr)); margin:16px -10px -8px; }
.links a { display:grid; align-content:center; justify-items:center; gap:9px; padding:12px 0; color:var(--app-text); border-radius:12px; }
.links a:only-child { grid-column:1/-1; }
.links a:hover { background:var(--app-surface-alt); color:var(--app-primary); }
.links a:hover .symbol { transform:translateY(-2px); }
.links .symbol { height:42px; width:42px; font-size:22px; border-radius:14px; }
.chart { --series:#ef5a21; }
.chart.volume { --series:#138064; }
.chart :deep(.el-radio-group) { padding:3px; border-radius:9px; background:var(--app-bg); }
.chart :deep(.el-radio-button__inner) { border:none; background:none; box-shadow:none; color:var(--app-text-secondary); border-radius:7px; padding:6px 12px; }
.chart :deep(.is-active .el-radio-button__inner) { background:white; box-shadow:0 1px 4px #2b21131c; color:var(--app-text); font-weight:600; }
.plot { margin:34px 26px 31px 50px; height:142px; position:relative; color:var(--series); }
.plot svg { position:absolute; inset:0; width:100%; height:100%; overflow:visible; }
.grid-line { position:absolute; width:100%; border-top:1px dashed #e9e9e6; }
.grid-line span,.day small { font-size:12px; color:var(--app-text-muted); position:absolute; white-space:nowrap; }
.grid-line span { right:calc(100% + 12px); transform:translateY(-50%); }
.day { position:absolute; height:100%; transform:translateX(-50%); background:none; border:none; padding:0; color:inherit; }
.day small { top:calc(100% + 12px); left:50%; transform:translateX(-50%); }
.day i { position:absolute; top:var(--point); left:50%; transform:translate(-50%,-50%); width:8px; height:8px; background:white; border:2px solid; border-radius:50%; }
.day.selected i { background:currentColor; border-color:white; box-shadow:0 0 0 4px color-mix(in srgb,currentColor 18%,transparent); width:12px; height:12px; }
.day span { position:absolute; left:50%; transform:translateX(-50%); bottom:calc(100% - var(--point) + 12px); white-space:nowrap; font-size:12px; font-weight:600; background:white; box-shadow:0 2px 12px #52270614; padding:4px 8px; border-radius:6px; }
.day .last { transform:translateX(calc(-100% + 16px)); }
.day .first { transform:translateX(-16px); }
@media(max-width:1150px) {
 .columns { grid-template-columns:1.45fr 1fr; }
 .links a { font-size:12px; }
 .metrics { gap:9px; }
 .metrics .tile { padding:14px 12px; }
 .go { display:none; }
}
@media(max-width:760px) {
 .metrics { grid-template-columns:repeat(2,minmax(0,1fr)); }
 .metrics .tile:first-child:nth-last-child(odd) { grid-column:1/-1; display:flex; align-items:center; justify-content:space-between; }
 .copy { padding:18px 14px; max-width:75%; z-index:1; }
 .welcome { min-height:132px; }
 .welcome img { max-width:45%; height:auto; mask-image:linear-gradient(90deg,transparent,black 32%); }
 .context { display:grid; gap:4px; }
 .context span+span { border:0; padding:0; margin:0; }
 .date,.context { font-size:12px; }
 .context b { font-size:14px; }
 h1 { font-size:20px; margin:8px 0; }
 .context { max-width:80%; }
 .columns { gap:12px; margin-top:12px; grid-template-columns:minmax(0,1fr); }
 .tile { padding:14px; }
 .plot { height:124px; margin:38px 18px 30px 39px; }
 .grid-line span { right:calc(100% + 7px); }
 .day small,.grid-line span { font-size:10px; }
 .heading { margin:8px 0; }
 h2 { font-size:16px; }
}
</style>
