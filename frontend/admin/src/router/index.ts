import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import { getToken } from '@/utils/auth'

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
    redirect: '/dashboard',
    children: [
      {
        path: 'dashboard',
        name: 'dashboard',
        component: () => import('@/views/dashboard/DashboardView.vue'),
        meta: { title: '概览看板' }
      },
      {
        path: 'report',
        name: 'report',
        component: () => import('@/views/report/ReportView.vue'),
        meta: { title: '数据报表' }
      },
      {
        path: 'ai/order',
        name: 'ai-order',
        component: () => import('@/views/ai/OrderAssistantView.vue'),
        meta: { title: 'AI 智能客服' }
      },
      {
        path: 'ai/campaign',
        name: 'ai-campaign',
        component: () => import('@/views/ai/CampaignAssistantView.vue'),
        meta: { title: 'AI 营销助手' }
      },
      {
        path: 'ai/insight',
        name: 'ai-insight',
        component: () => import('@/views/ai/InsightAssistantView.vue'),
        meta: { title: '经营参谋' }
      },
      {
        path: 'member/rules',
        name: 'member-rules',
        component: () => import('@/views/member/MemberRulesView.vue'),
        meta: { title: '会员规则' }
      },
      {
        path: 'member/members',
        name: 'members',
        component: () => import('@/views/member/MembersView.vue'),
        meta: { title: '会员管理' }
      },
      {
        path: 'member/tags',
        name: 'member-tags',
        component: () => import('@/views/member/TagsView.vue'),
        meta: { title: '会员标签' }
      },
      {
        path: 'member/segments',
        name: 'segments',
        component: () => import('@/views/member/SegmentsView.vue'),
        meta: { title: '会员分群' }
      },
      {
        path: 'product/products',
        name: 'products',
        component: () => import('@/views/product/ProductsView.vue'),
        meta: { title: '连锁商品' }
      },
      {
        path: 'product/categories',
        name: 'categories',
        component: () => import('@/views/product/CategoriesView.vue'),
        meta: { title: '商品分类' }
      },
      {
        path: 'product/store-products',
        name: 'store-products',
        component: () => import('@/views/product/StoreProductsView.vue'),
        meta: { title: '门店商品' }
      },
      {
        path: 'org/stores',
        name: 'org-stores',
        component: () => import('@/views/org/StoresView.vue'),
        meta: { title: '门店与品牌' }
      },
      {
        path: 'marketing/activities',
        name: 'activities',
        component: () => import('@/views/marketing/ActivitiesView.vue'),
        meta: { title: '营销活动' }
      },
      {
        path: 'marketing/coupons',
        name: 'coupons',
        component: () => import('@/views/marketing/CouponsView.vue'),
        meta: { title: '优惠券' }
      },
      {
        path: 'marketing/coupon-packs',
        name: 'coupon-packs',
        component: () => import('@/views/marketing/CouponPacksView.vue'),
        meta: { title: '券包管理' }
      },
      {
        path: 'marketing/campaigns',
        name: 'campaigns',
        component: () => import('@/views/marketing/CampaignsView.vue'),
        meta: { title: '精准营销' }
      },
      {
        path: 'marketing/seckill-group',
        name: 'seckill-group',
        component: () => import('@/views/marketing/SeckillGroupView.vue'),
        meta: { title: '秒杀与拼团' }
      },
      {
        path: 'marketing/points-mall',
        name: 'points-mall',
        component: () => import('@/views/marketing/PointsMallView.vue'),
        meta: { title: '积分商城' }
      },
      {
        path: 'marketing/rewards',
        name: 'rewards',
        component: () => import('@/views/marketing/RewardsView.vue'),
        meta: { title: '奖励与充值' }
      },
      {
        path: 'trade/cart',
        name: 'cart',
        component: () => import('@/views/trade/CartView.vue'),
        meta: { title: '购物车' }
      },
      {
        path: 'trade/orders',
        name: 'orders',
        component: () => import('@/views/trade/OrdersView.vue'),
        meta: { title: '订单管理' }
      },
      {
        path: 'trade/topup',
        name: 'topup',
        component: () => import('@/views/trade/TopupView.vue'),
        meta: { title: '充值与模拟支付' }
      },
      {
        path: 'trade/redeem',
        name: 'redeem',
        component: () => import('@/views/trade/RedeemVerifyView.vue'),
        meta: { title: '核销台' }
      },
      {
        path: 'system',
        name: 'system',
        component: () => import('@/views/system/SystemView.vue'),
        meta: { title: '系统管理' }
      },
      {
        path: 'system/logs',
        name: 'system-logs',
        component: () => import('@/views/system/LogsView.vue'),
        meta: { title: '审计日志' }
      }
    ]
  },
  { path: '/:pathMatch(.*)*', redirect: '/dashboard' }
]

const router = createRouter({
  history: createWebHistory(),
  routes
})

router.beforeEach((to) => {
  const loggedIn = !!getToken()
  if (to.meta.public) {
    if (loggedIn && to.path === '/login') return '/dashboard'
    return true
  }
  if (!loggedIn) return { path: '/login', query: { redirect: to.fullPath } }
  return true
})

router.afterEach((to) => {
  document.title = `${to.meta.title || '商家后台'} · 食刻云`
})

export default router
