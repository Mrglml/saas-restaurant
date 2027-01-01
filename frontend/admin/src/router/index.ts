import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import { ElMessage } from 'element-plus'
import { getToken } from '@/utils/auth'
import { useAuthStore } from '@/stores/auth'

/** 默认落地页：所有登录角色均可访问 */
const HOME_PATH = '/dashboard'

const routes: RouteRecordRaw[] = [
  {
    path: '/login',
    name: 'login',
    component: () => import('@/views/login/LoginView.vue'),
    meta: { public: true, title: '登录' }
  },
  {
    path: '/',
    component: () => import('@/layouts/AdminLayout.vue'),
    redirect: HOME_PATH,
    children: [
      {
        path: 'billing',
        name: 'billing',
        component: () => import('@/views/system/BillingView.vue'),
        meta: { title: '套餐与订阅' }
      },
      {
        path: 'dashboard',
        name: 'dashboard',
        component: () => import('@/views/dashboard/DashboardView.vue'),
        meta: { title: '概览看板' }
      },
      {
        path: 'finance',
        name: 'finance',
        component: () => import('@/views/report/FinanceView.vue'),
        meta: { title: '经营与财务', permission: 'trade:stats:read' }
      },
      {
        path: 'report',
        name: 'report',
        component: () => import('@/views/report/ReportView.vue'),
        meta: { title: '数据报表', permission: 'trade:stats:read' }
      },
      {
        path: 'ai/order',
        name: 'ai-order',
        component: () => import('@/views/ai/OrderAssistantView.vue'),
        meta: { title: 'AI 智能客服', permission: 'product:ai:use' }
      },
      {
        path: 'ai/campaign',
        name: 'ai-campaign',
        component: () => import('@/views/ai/CampaignAssistantView.vue'),
        meta: { title: 'AI 营销助手', permission: 'marketing:ai:use' }
      },
      {
        path: 'ai/manager',
        name: 'ai-manager',
        component: () => import('@/views/ai/ShiftManager.vue'),
        meta: { title: 'AI 值班店长', permission: 'insight:ai:use' }
      },
      {
        path: 'ai/center',
        name: 'ai-center',
        component: () => import('@/views/ai/OperatingCenter.vue'),
        meta: { title: 'AI 智能经营中心', permission: 'insight:ai:use' }
      },
      {
        path: 'ai/insight',
        name: 'ai-insight',
        component: () => import('@/views/ai/InsightAssistantView.vue'),
        meta: { title: '经营参谋', permission: 'insight:ai:use' }
      },
      {
        path: 'member/rules',
        name: 'member-rules',
        component: () => import('@/views/member/MemberRulesView.vue'),
        meta: { title: '会员规则', permission: 'member:rule:list' }
      },
      {
        path: 'member/assets',
        name: 'member-assets',
        component: () => import('@/views/member/AssetsView.vue'),
        meta: { title: '会员资产中心', permission: 'member:member:list' }
      },
      {
        path: 'member/members',
        name: 'members',
        component: () => import('@/views/member/MembersView.vue'),
        meta: { title: '会员管理', permission: 'member:member:list' }
      },
      {
        path: 'member/tags',
        name: 'member-tags',
        component: () => import('@/views/member/TagsView.vue'),
        meta: { title: '会员标签', permission: 'member:tag:list' }
      },
      {
        path: 'member/segments',
        name: 'segments',
        component: () => import('@/views/member/SegmentsView.vue'),
        meta: { title: '会员分群', permission: 'member:segment:list' }
      },
      {
        path: 'product/menus',
        name: 'sales-menus',
        component: () => import('@/views/product/MenusView.vue'),
        meta: { title: '菜单管理', permission: 'product:product:write' }
      },
      {
        path: 'product/releases',
        name: 'chain-releases',
        component: () => import('@/views/product/ReleaseView.vue'),
        meta: { title: '连锁运营中心', permission: 'product:product:write' }
      },
      {
        path: 'product/analysis',
        name: 'product-analysis',
        component: () => import('@/views/product/ProductAnalysisView.vue'),
        meta: { title: '商品分析', permission: 'trade:stats:read' }
      },
      {
        path: 'product/products',
        name: 'products',
        component: () => import('@/views/product/ProductsView.vue'),
        // 连锁商品属于连锁总部配置：仅具备配置权限（product:product:write，仅连锁管理员/单店老板）的角色可见可进，门店只使用下发的门店商品
        meta: { title: '商品库', permission: 'product:product:write' }
      },
      {
        path: 'product/categories',
        name: 'categories',
        component: () => import('@/views/product/CategoriesView.vue'),
        // 商品分类同属连锁配置：仅 product:category:write 可见可进
        meta: { title: '商品分类', permission: 'product:category:write' }
      },
      {
        path: 'product/supply',
        name: 'supply',
        component: () => import('@/views/product/SupplyView.vue'),
        meta: { title: '供应链与库存中心', permission: 'product:store:write' }
      },
      {
        path: 'product/store-products',
        name: 'store-products',
        component: () => import('@/views/product/StoreProductsView.vue'),
        meta: { title: '门店商品', permission: 'product:store:list' }
      },
      {
        path: 'org/stores',
        name: 'org-stores',
        component: () => import('@/views/org/StoresView.vue'),
        meta: { title: '门店与品牌', permission: 'org:store:list' }
      },
      {
        path: 'marketing/activities',
        name: 'activities',
        component: () => import('@/views/marketing/ActivitiesView.vue'),
        meta: { title: '营销活动', permission: 'marketing:activity:list' }
      },
      {
        path: 'marketing/coupons',
        name: 'coupons',
        component: () => import('@/views/marketing/CouponsView.vue'),
        meta: { title: '优惠券', permission: 'marketing:coupon:list' }
      },
      {
        path: 'marketing/coupon-packs',
        name: 'coupon-packs',
        component: () => import('@/views/marketing/CouponPacksView.vue'),
        meta: { title: '券包管理', permission: 'marketing:coupon:list' }
      },
      {
        path: 'marketing/campaigns',
        name: 'campaigns',
        component: () => import('@/views/marketing/CampaignsView.vue'),
        meta: { title: '精准营销', permission: 'marketing:campaign:list' }
      },
      {
        path: 'marketing/seckill-group',
        name: 'seckill-group',
        component: () => import('@/views/marketing/SeckillGroupView.vue'),
        meta: { title: '秒杀与拼团', permission: ['marketing:seckill:list', 'marketing:groupbuy:list'] }
      },
      {
        path: 'marketing/points-mall',
        name: 'points-mall',
        component: () => import('@/views/marketing/PointsMallView.vue'),
        meta: { title: '积分商城', permission: 'marketing:points:list' }
      },
      {
        path: 'marketing/rewards',
        name: 'rewards',
        component: () => import('@/views/marketing/RewardsView.vue'),
        meta: { title: '奖励与充值', permission: ['marketing:reward:list', 'marketing:topup:list'] }
      },
      {
        path: 'trade/pos',
        name: 'pos',
        component: () => import('@/views/trade/CounterView.vue'),
        meta: { title: '堂食收银台', permission: 'trade:order:write' }
      },
      {
        path: 'trade/kitchen',
        name: 'kitchen',
        component: () => import('@/views/trade/CounterView.vue'),
        meta: { title: '后厨看板', permission: 'trade:order:write' }
      },
      {
        path: 'trade/cart',
        name: 'cart',
        component: () => import('@/views/trade/CartView.vue'),
        meta: { title: '购物车', permission: 'trade:cart:list' }
      },
      {
        path: 'trade/orders',
        name: 'orders',
        component: () => import('@/views/trade/OrdersView.vue'),
        meta: { title: '订单管理', permission: 'trade:order:list' }
      },
      {
        path: 'trade/tables',
        name: 'trade-tables',
        component: () => import('@/views/trade/TablesView.vue'),
        // 桌台与点餐二维码：品牌管理员、门店店长可维护（trade:table:list/write），门店店员不参与桌台配置
        meta: { title: '桌台点餐码', permission: 'trade:table:list' }
      },
      {
        path: 'trade/topup',
        name: 'topup',
        component: () => import('@/views/trade/TopupView.vue'),
        meta: { title: '充值与模拟支付', permission: ['pay:payment:list', 'pay:payment:write'] }
      },
      {
        path: 'trade/redeem',
        name: 'redeem',
        component: () => import('@/views/trade/RedeemVerifyView.vue'),
        meta: { title: '核销台', permission: 'trade:order:verify' }
      },
      {
        path: 'system',
        name: 'system',
        component: () => import('@/views/system/SystemView.vue'),
        meta: {
          title: '系统管理',
          permission: ['system:staff:local', 'system:user:list', 'system:role:list', 'system:config:list', 'system:menu:list']
        }
      },
      {
        path: 'system/logs',
        name: 'system-logs',
        component: () => import('@/views/system/LogsView.vue'),
        meta: { title: '审计日志', permission: ['infra:operlog:list', 'infra:loginlog:list'] }
      }
    ]
  },
  { path: '/:pathMatch(.*)*', redirect: HOME_PATH }
]

const router = createRouter({
  history: createWebHistory(),
  routes
})

router.beforeEach(async (to) => {
  const auth = useAuthStore()
  const loggedIn = !!getToken()
  if (to.meta.public) {
    if (loggedIn && to.path === '/login') return HOME_PATH
    return true
  }
  if (!loggedIn) return { path: '/login', query: { redirect: to.fullPath } }
  // 旧会话缓存可能缺少 permissions：先向后端刷新身份与权限点
  if (!auth.profile || auth.profile.permissions === undefined) {
    await auth.refreshMe()
    if (!getToken()) return { path: '/login', query: { redirect: to.fullPath } }
  }
  if (!auth.available(to.path)) return auth.operator ? '/billing' : HOME_PATH
  if (to.name === 'finance' && !auth.can('pay:payment:list')) return HOME_PATH
  if ((to.name === 'pos' || to.name === 'kitchen') && !auth.can('trade:order:list')) return HOME_PATH
  if (to.name === 'pos' && !auth.can('trade:table:list')) return HOME_PATH
  if (to.name === 'supply' && !auth.can('product:store:list')) return HOME_PATH
  if (to.name === 'sales-menus' && auth.profile?.dataScope !== 'ALL') return HOME_PATH
  if (to.name === 'chain-releases' && (auth.profile?.tenantMode !== 'CHAIN' || auth.profile?.dataScope !== 'ALL')) return HOME_PATH
  if (auth.profile?.tenantMode === 'SINGLE' && to.path === '/org/stores') return HOME_PATH
  if (!auth.can(to.meta.permission)) {
    ElMessage.warning('当前角色无权访问该页面')
    return to.path === HOME_PATH ? false : HOME_PATH
  }
  return true
})

router.afterEach((to) => {
  document.title = `${to.meta.title || '商家后台'} · 食刻云`
})

export default router
