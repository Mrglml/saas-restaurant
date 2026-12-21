<template>
  <div class="page">
    <div class="hero">
      <div>
        <h2>你好，{{ auth.profile?.displayName || auth.profile?.username }}</h2>
        <p class="muted">
          当前身份：{{ (auth.profile?.roleCodes || []).join(' / ') || '-' }} · 数据范围
          {{ scopeLabel(auth.profile?.dataScope) }} · 租户 {{ auth.profile?.tenantId }}
        </p>
      </div>
      <div class="hero-tags">
        <el-tag v-if="auth.profile?.brandId" effect="plain">品牌 {{ auth.profile?.brandId }}</el-tag>
        <el-tag v-for="s in auth.profile?.storeIds || []" :key="s" effect="plain">门店 {{ s }}</el-tag>
      </div>
    </div>

    <el-row :gutter="14" class="stat-row">
      <el-col v-for="c in cards" :key="c.key" :xs="12" :sm="8" :md="8" :lg="4">
        <div class="stat-card" @click="router.push(c.to)">
          <div class="stat-label">{{ c.label }}</div>
          <div class="stat-value">{{ c.value }}</div>
          <div class="stat-foot">{{ c.foot }}</div>
        </div>
      </el-col>
    </el-row>

    <el-row :gutter="14">
      <el-col :md="14">
        <div class="page-card">
          <h3 class="card-title">核心能力地图</h3>
          <div class="ability-grid">
            <div v-for="a in abilities" :key="a.title" class="ability" @click="router.push(a.to)">
              <div class="ability-title">{{ a.title }}</div>
              <div class="ability-desc">{{ a.desc }}</div>
            </div>
          </div>
        </div>
      </el-col>
      <el-col :md="10">
        <div class="page-card">
          <h3 class="card-title">演示路径建议</h3>
          <ol class="steps">
            <li>在「会员规则」查看门店 101 生效规则（0.90 折扣来自门店层覆盖），尝试覆盖 / 强制下发。</li>
            <li>「门店商品」对门店 101 改价、切换上下架、调整库存。</li>
            <li>「营销活动 / 优惠券 / 精准营销」创建或启用活动，给分群成员发券。</li>
            <li>「订单管理」查看订单，模拟支付回调 → 退款 / 取消，观察券、积分、库存与奖励联动。</li>
            <li>「核销台」输入积分商城兑换生成的核销码完成核销。</li>
          </ol>
          <p class="muted" style="margin-top: 10px">
            说明：当前为 M2 本地演示环境，各服务使用 H2 内存库；重启服务后演示数据会回到种子状态。
          </p>
        </div>
      </el-col>
    </el-row>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive } from 'vue'
import { useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { pageMembers } from '@/api/member'
import { listStores } from '@/api/org'
import { pageActivities, pageCouponInstances } from '@/api/marketing'
import { pageOrders } from '@/api/trade'

const auth = useAuthStore()
const router = useRouter()

const cards = reactive([
  { key: 'members', label: '会员总数', value: '-', foot: '会员分页 total', to: '/member/members' },
  { key: 'orders', label: '订单总数', value: '-', foot: '按数据范围统计', to: '/trade/orders' },
  { key: 'activities', label: '营销活动', value: '-', foot: '统一活动表 mkt_activity', to: '/marketing/activities' },
  { key: 'coupons', label: '券实例', value: '-', foot: '已发放优惠券', to: '/marketing/coupons' },
  { key: 'stores', label: '可见门店', value: '-', foot: '数据权限范围内', to: '/product/store-products' }
])

const abilities = [
  { title: '会员规则继承', desc: 'DEFAULT < TENANT < BRAND < STORE 稀疏覆盖，强制下发写审计', to: '/member/rules' },
  { title: '会员与分群', desc: '会员检索、积分调整、分群 DSL 预览 / 刷新', to: '/member/members' },
  { title: '门店商品运营', desc: '生效价、来源标签、门店改价、上下架、库存调整', to: '/product/store-products' },
  { title: '统一活动配置', desc: '61 类活动类型、JSON 规则模板、上下架', to: '/marketing/activities' },
  { title: '券与精准营销', desc: '券模板 / 实例、定向发券、分群预览与执行', to: '/marketing/campaigns' },
  { title: '订单与支付闭环', desc: '订单详情、取消、模拟支付、退款、核销', to: '/trade/orders' }
]

function scopeLabel(s?: string) {
  const map: Record<string, string> = { ALL: '全部', BRAND: '品牌', STORE: '门店', CUSTOM: '自定义' }
  return s ? map[s] || s : '-'
}

onMounted(async () => {
  const [m, o, a, c, s] = await Promise.allSettled([
    pageMembers({ pageNum: 1, pageSize: 1 }),
    pageOrders({ pageNum: 1, pageSize: 1 }),
    pageActivities({ pageNum: 1, pageSize: 1 }),
    pageCouponInstances({ pageNum: 1, pageSize: 1 }),
    listStores()
  ])
  if (m.status === 'fulfilled') cards[0].value = String(m.value.total)
  if (o.status === 'fulfilled') cards[1].value = String(o.value.total)
  if (a.status === 'fulfilled') cards[2].value = String(a.value.total)
  if (c.status === 'fulfilled') cards[3].value = String(c.value.total)
  if (s.status === 'fulfilled') cards[4].value = String(s.value.length)
})
</script>

<style scoped>
.hero {
  background: linear-gradient(120deg, #fff 0%, #fdf3ef 100%);
  border: 1px solid #f3ddd4;
  border-radius: 12px;
  padding: 18px 20px;
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 14px;
}
.hero > div:first-child {
  min-width: 0;
}
.hero h2 {
  margin: 0 0 4px;
  font-size: 20px;
}
.hero-tags {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}
.stat-row {
  margin-bottom: 14px;
}
.stat-card {
  background: #fff;
  border-radius: 10px;
  padding: 16px;
  box-shadow: 0 1px 2px rgba(20, 24, 31, 0.04);
  cursor: pointer;
  transition: transform 0.15s, box-shadow 0.15s;
  border: 1px solid transparent;
}
.stat-card:hover {
  transform: translateY(-2px);
  box-shadow: 0 8px 20px rgba(20, 24, 31, 0.08);
  border-color: #f0d5cb;
}
.stat-label {
  font-size: 13px;
  color: var(--app-text-secondary);
}
.stat-value {
  font-size: 28px;
  font-weight: 700;
  margin: 6px 0 2px;
  color: var(--app-text);
}
.stat-foot {
  font-size: 11px;
  color: #9aa0aa;
}
.card-title {
  margin: 0 0 12px;
  font-size: 15px;
}
.ability-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(min(200px, 100%), 1fr));
  gap: 10px;
}
.ability {
  border: 1px solid var(--app-border);
  border-radius: 9px;
  padding: 12px;
  cursor: pointer;
  transition: border-color 0.15s, background 0.15s;
}
.ability:hover {
  border-color: var(--el-color-primary-light-5);
  background: var(--el-color-primary-light-9);
}
.ability-title {
  font-size: 13px;
  font-weight: 600;
  margin-bottom: 4px;
}
.ability-desc {
  font-size: 12px;
  color: var(--app-text-secondary);
  line-height: 1.6;
}
.steps {
  margin: 0;
  padding-left: 18px;
  font-size: 13px;
  line-height: 1.9;
  color: var(--app-text);
}

@media (max-width: 760px) {
  .hero {
    flex-direction: column;
    align-items: flex-start;
    padding: 14px 16px;
  }
  .hero h2 {
    font-size: 18px;
  }
  .stat-card {
    padding: 12px;
  }
  .stat-value {
    font-size: 24px;
  }
}
</style>
