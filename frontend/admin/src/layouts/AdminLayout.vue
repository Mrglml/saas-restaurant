<template>
  <el-container class="layout" :class="{ compact }">
    <div v-if="drawerOpen" class="sidebar-mask" @click="drawerOpen = false"></div>
    <el-aside id="navigation" class="sidebar" :class="{ open: drawerOpen }">
      <div class="brand">
        <img src="/mark.svg" alt="" width="38" />
        <div>
          <div class="brand-name">食刻云</div>
          <div class="brand-sub">{{ auth.operator ? '平台运营工作台' : '商家工作台' }}</div>
        </div>
      </div>
      <el-input ref="search" v-model="filter" class="filter" :prefix-icon="Search" placeholder="查找功能"
        clearable aria-label="查找功能" @keydown.enter="openFirst">
        <template v-if="!filter" #suffix><kbd>Ctrl K</kbd></template>
      </el-input>
      <div v-if="!visibleGroups.length" class="empty">未找到相关功能</div>
      <nav class="menu" aria-label="工作台导航">
        <div v-for="g in visibleGroups" :key="g.title" class="group">
          <button v-if="g.title !== '经营概览' && !filter.trim()" class="group-toggle" type="button"
            :class="{ current: g.title === section }" :aria-expanded="expanded === g.title"
            @click="expanded = expanded === g.title ? '' : g.title">
            <el-icon><component :is="g.icon" /></el-icon>{{ g.title }}
            <el-icon class="caret"><ArrowDown /></el-icon>
          </button>
          <div v-show="g.title === '经营概览' || filter.trim() || expanded === g.title" :class="{ nested:g.title !== '经营概览' && !filter.trim() }">
            <router-link v-for="item in g.items" :key="item.path" :to="item.path" @click="drawerOpen = false">
              <el-icon><component :is="item.icon" /></el-icon>{{ item.label }}
            </router-link>
          </div>
        </div>
      </nav>
    </el-aside>

    <el-container class="body">
      <el-header class="header">
        <div class="header-left">
          <button class="menu-btn" type="button" aria-label="展开或收起导航" aria-controls="navigation" @click="toggleMenu">
            <el-icon :size="19"><component :is="compact ? Expand : Fold" /></el-icon>
          </button>
          <span class="section" v-if="section">{{ section }} <el-icon><ArrowRight /></el-icon></span>
          <div class="header-title">{{ route.meta.title || '商家后台' }}</div>
        </div>
        <div class="header-right">
          <span v-if="profile?.dataScope" class="scope"><el-icon><Shop /></el-icon>{{ profile.tenantMode === 'SINGLE' ? '本店' : scopeLabel(profile.dataScope) }}</span>
          <el-dropdown @command="onCommand">
            <span class="user-chip">
              <el-avatar :size="26" class="avatar">{{ avatarText }}</el-avatar>
              <span class="user-name">{{ profile?.displayName || profile?.username || '未登录' }}</span>
              <el-icon><ArrowDown /></el-icon>
            </span>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item disabled>
                  {{ profile?.roleCodes?.join(" / ") }} · 租户 {{ profile?.tenantId }} · 用户 {{ profile?.userId }}
                </el-dropdown-item>
                <el-dropdown-item divided command="logout">退出登录</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </el-header>
      <el-main ref="main" class="main">
        <router-view />
      </el-main>
    </el-container>
  </el-container>
</template>

<script setup lang="ts">
import { computed, markRaw, ref, watch, nextTick, onMounted, onUnmounted, type Component } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessageBox } from 'element-plus'
import {
  Aim,
  ArrowDown,
  Search,
  Box,
  ChatDotRound,
  CircleCheck,
  Coin,
  DataBoard,
  Document,
  FolderOpened,
  Goods,
  Grid,
  List,
  MagicStick,
  Fold,
  Expand,
  ArrowRight,
  Odometer,
  OfficeBuilding,
  Present,
  PriceTag,
  Promotion,
  Setting,
  Shop,
  ShoppingCart,
  Ticket,
  Timer,
  Tools,
  TrendCharts,
  User,
  UserFilled,
  Wallet
} from '@element-plus/icons-vue'
import { useAuthStore } from '@/stores/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const profile = computed(() => auth.profile)
const compact = ref(false)
const drawerOpen = ref(false)

interface MenuItem {
  path: string
  label: string
  icon: Component
}

interface MenuGroup {
  icon: Component
  title: string
  items: MenuItem[]
}

/** 侧栏菜单可见性统一取路由 meta.permission（由路由守卫与菜单共用同一份权限配置） */
const MENU_GROUPS: MenuGroup[] = [
  {
    title: '经营概览', icon: DataBoard,
    items: [
      { path: '/dashboard', label: '概览看板', icon: markRaw(DataBoard) },
      { path: '/finance', label: '经营与财务', icon: markRaw(Wallet) },
      { path: '/report', label: '数据报表', icon: markRaw(TrendCharts) }
    ]
  },
  {
    title: 'AI 助手', icon: MagicStick,
    items: [
      { path: '/ai/manager', label: 'AI 值班店长', icon: markRaw(MagicStick) },
      { path: '/ai/center', label: 'AI 智能经营中心', icon: markRaw(TrendCharts) },
      { path: '/ai/order', label: 'AI 智能客服', icon: markRaw(ChatDotRound) },
      { path: '/ai/campaign', label: 'AI 营销助手', icon: markRaw(MagicStick) },
      { path: '/ai/insight', label: '经营参谋', icon: markRaw(Odometer) }
    ]
  },
  {
    title: '交易中心', icon: ShoppingCart,
    items: [
      { path: '/trade/pos', label: '堂食收银台', icon: markRaw(Wallet) },
      { path: '/trade/kitchen', label: '后厨看板', icon: markRaw(Grid) },
      { path: '/trade/cart', label: '购物车', icon: markRaw(ShoppingCart) },
      { path: '/trade/orders', label: '订单管理', icon: markRaw(List) },
      { path: '/trade/tables', label: '桌台点餐码', icon: markRaw(Grid) },
      {
        path: '/trade/topup',
        label: '充值与模拟支付',
        icon: markRaw(Wallet)
      },
      { path: '/trade/redeem', label: '核销台', icon: markRaw(CircleCheck) }
    ]
  },
  {
    title: '商品中心', icon: Goods,
    items: [
      { path: '/product/products', label: '商品库', icon: markRaw(Goods) },
      { path: '/product/menus', label: '菜单管理', icon: markRaw(Goods) },
      { path: '/product/categories', label: '商品分类', icon: markRaw(FolderOpened) },
      { path: '/product/store-products', label: '门店商品', icon: markRaw(Shop) },
      { path: '/product/analysis', label: '商品分析', icon: markRaw(TrendCharts) }
    ]
  },
  {
    title: '供应链中心', icon: Shop,
    items: [
      { path: '/supply', label: '采购与库存', icon: markRaw(Goods) }
    ]
  },
  {
    title: '会员运营', icon: User,
    items: [
      { path: '/member/rules', label: '会员规则', icon: markRaw(Setting) },
      { path: '/member/assets', label: '会员资产中心', icon: markRaw(Wallet) },
      { path: '/member/members', label: '会员管理', icon: markRaw(User) },
      { path: '/member/tags', label: '会员标签', icon: markRaw(PriceTag) },
      { path: '/member/segments', label: '会员分群', icon: markRaw(UserFilled) }
    ]
  },
  {
    title: '营销中心', icon: Promotion,
    items: [
      { path: '/marketing/activities', label: '营销活动', icon: markRaw(Promotion) },
      { path: '/marketing/coupons', label: '优惠券', icon: markRaw(Ticket) },
      { path: '/marketing/coupon-packs', label: '券包管理', icon: markRaw(Box) },
      { path: '/marketing/campaigns', label: '精准营销', icon: markRaw(Aim) },
      {
        path: '/marketing/seckill-group',
        label: '秒杀与拼团',
        icon: markRaw(Timer)
      },
      { path: '/marketing/points-mall', label: '积分商城', icon: markRaw(Present) },
      {
        path: '/marketing/rewards',
        label: '奖励与充值',
        icon: markRaw(Coin)
      }
    ]
  },
  {
    title: '组织与系统', icon: Setting,
    items: [
      { path: '/billing', label: '套餐与订阅', icon: markRaw(Wallet) },
      { path: '/product/releases', label: '连锁运营中心', icon: markRaw(OfficeBuilding) },
      { path: '/org/stores', label: '门店与品牌', icon: markRaw(OfficeBuilding) },
      {
        path: '/system',
        label: '系统管理',
        icon: markRaw(Tools)
      },
      {
        path: '/system/logs',
        label: '审计日志',
        icon: markRaw(Document)
      }
    ]
  }
]

const main = ref<{ $el: HTMLElement }>()
const filter = ref('')
const section = computed(() => MENU_GROUPS.find(g => g.items.some(i => i.path === route.path))?.title)
const visibleGroups = computed(() =>
  MENU_GROUPS.map((g) => ({
    title: g.title, icon: g.icon,
    items: g.items.filter((item) => {
      if (!auth.available(item.path)) return false
      if (item.path === '/finance' && !auth.can('pay:payment:list')) return false
      if (['/trade/pos','/trade/kitchen'].includes(item.path) && !auth.can('trade:order:list')) return false
      if (item.path === '/trade/pos' && !auth.can('trade:table:list')) return false
      if (item.path === '/supply' && !auth.can('product:store:list')) return false
      if (item.path === '/product/menus' && auth.profile?.dataScope !== 'ALL') return false
      if (item.path === '/product/releases' && (auth.profile?.tenantMode !== 'CHAIN' || auth.profile?.dataScope !== 'ALL')) return false
      if (item.path === '/org/stores' && auth.profile?.tenantMode === 'SINGLE') return false
      return (g.title + item.label).toLowerCase().includes(filter.value.trim().toLowerCase()) && auth.can(router.resolve(item.path).meta.permission)
    })
  })).filter((g) => g.items.length > 0)
)

const expanded = ref(section.value || '')
const search = ref<{ focus():void; blur():void }>()
const mobile = window.matchMedia('(max-width: 920px)')
function toggleMenu() {
  if (mobile.matches) drawerOpen.value = !drawerOpen.value
  else compact.value = !compact.value
}
function openFirst(event: KeyboardEvent) {
  if (event.isComposing) return
  const first = visibleGroups.value[0]?.items[0]
  if (filter.value.trim() && first) {
    filter.value = ''
    drawerOpen.value = false
    search.value?.blur()
    router.push(first.path)
  }
}
function shortcut(e: KeyboardEvent) {
  if (e.key === 'Escape') drawerOpen.value = false
  if (!(e.metaKey || e.ctrlKey) || e.key.toLowerCase() !== 'k') return
  if (Array.from(document.querySelectorAll('[role="dialog"]')).some(el => el.getClientRects().length)) return
  e.preventDefault()
  if (mobile.matches) drawerOpen.value = true
  else compact.value = false
  nextTick(() => search.value?.focus())
}
onMounted(() => window.addEventListener('keydown', shortcut))
onUnmounted(() => window.removeEventListener('keydown', shortcut))

watch(
  () => route.fullPath,
  () => {
    drawerOpen.value = false
    filter.value = ''
    expanded.value = section.value || ''
    main.value?.$el.scrollTo(0, 0)
  }
)
const avatarText = computed(() => {
  const n = profile.value?.displayName || profile.value?.username || '客'
  return n.slice(0, 1).toUpperCase()
})

function scopeLabel(s: string) {
  const map: Record<string, string> = { ALL: '全部门店', BRAND: '所属品牌', STORE: '所属门店', CUSTOM: '指定门店' }
  return map[s] || s
}

async function onCommand(cmd: string) {
  if (cmd === 'logout') {
    await ElMessageBox.confirm('确认退出当前账号？', '提示', { type: 'warning' })
    auth.logout()
    router.push('/login')
  }
}
</script>

<style scoped>
.layout { height:100%; }
.sidebar { display:flex; flex-direction:column; background:white; border-right:1px solid var(--app-border); width:var(--app-sidebar-width); }
.brand { display:flex; gap:11px; padding:23px 24px; align-items:center; }
.brand-name { font-size:21px; font-weight:800; letter-spacing:2px; color:var(--app-text); }
.brand-sub { font-size:11px; color:var(--app-text-muted); letter-spacing:.14em; margin-top:2px; }
.filter { width:auto; margin:0 16px 12px; }
.filter :deep(.el-input__wrapper) { background:var(--app-bg); box-shadow:none; min-height:36px; }
.empty { text-align:center; font-size:13px; color:var(--app-text-muted); margin-top:24px; }
kbd { font:11px var(--app-font-family); border:1px solid #dededb; border-radius:5px; padding:2px 4px; color:#787975; background:white; }
.filter :deep(.is-focus) { box-shadow:0 0 0 1px var(--app-primary) inset; }
.menu { overflow-y:auto; padding:0 13px 24px; scrollbar-width:thin; }
.group { margin-bottom:3px; }
.group:first-child:has(+ .group) { padding-bottom:9px; margin-bottom:10px; border-bottom:1px solid var(--app-border); }
.menu a, .group-toggle {
  display:flex;
  align-items:center;
  gap:13px;
  font-size:14px;
  font-weight:500;
  min-height:44px;
  width:100%;
  text-decoration:none;
  color:var(--app-sidebar-text);
  padding:8px 14px;
  margin:2px 0;
  border:none;
  background:transparent;
  border-radius:10px;
  transition:background .15s;
}
.menu .el-icon { font-size:18px; }
.menu .caret { margin-left:auto; font-size:13px; transition:transform .18s; color:#878982; }
.group-toggle[aria-expanded=true] .caret { transform:rotate(180deg); }
.menu a:hover,.group-toggle:hover { background:var(--app-surface-alt); }
.group-toggle.current { color:var(--app-primary); font-weight:650; }
.nested a { padding-left:28px; font-size:13px; min-height:37px; gap:10px; }
.nested .el-icon { font-size:15px; }
.menu .router-link-active { background:var(--app-sidebar-active); font-weight:650; color:var(--app-primary); }
.menu .router-link-active::after { content:''; width:6px; height:6px; background:currentColor; margin-left:auto; border-radius:50%; }
.body { min-width:0; flex-direction:column; }
.header,.header-left,.header-right,.user-chip,.scope { display:flex; align-items:center; gap:14px; }
.header { flex-shrink:0; height:var(--app-header-height); justify-content:space-between; padding:0 clamp(18px,2.3vw,42px); background:#fff; border-bottom:1px solid var(--app-border); }
.header-title { font-size:17px; font-weight:650; }
.section,.scope { font-size:13px; color:var(--app-text-muted); }
.scope { gap:6px; border-right:1px solid var(--app-border); padding-right:18px; }
.user-chip { cursor:pointer; font-weight:600; gap:9px; }
.avatar { background:#ffe8ba; color:#854916; }
.main { padding:0; }
.section { display:flex; align-items:center; gap:12px; }
.menu-btn { display:flex; background:none; border:0; color:var(--app-text-secondary); padding:7px; margin-left:-7px; border-radius:7px; }
.menu-btn:hover { background:var(--app-bg); }
@media(min-width:921px) {
 .compact .sidebar { display:none; }
 .sidebar-mask { display:none; }
}
@media(max-width:920px) {
 .sidebar { position:fixed; left:0; inset-block:0; z-index:1101; visibility:hidden; transform:translateX(-100%); transition:transform .2s; }
 .sidebar.open { visibility:visible; transform:none; }
 .sidebar-mask { position:fixed; inset:0; background:#17352c59; z-index:1100; }
 .menu-btn { margin-left:0; }
 .header { height:55px; padding:0 14px 0 6px; }
 .header-left { gap:5px; }
 .scope,.section,kbd { display:none; }
 .user-name { max-width:23vw; overflow:hidden; white-space:nowrap; text-overflow:ellipsis; }
 .header-title { font-size:15px; }
}
</style>
