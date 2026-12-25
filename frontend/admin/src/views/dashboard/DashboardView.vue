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

    <div class="stat-grid">
      <div v-for="c in cards" :key="c.key" class="stat-card" @click="router.push(c.to)">
        <div class="stat-label">{{ c.label }}</div>
        <div class="stat-value">{{ c.value }}</div>
        <div class="stat-foot">{{ c.foot }}</div>
      </div>
    </div>

    <el-row :gutter="14">
      <el-col :xs="24" :sm="24" :md="14">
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
      <el-col :xs="24" :sm="24" :md="10">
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
            说明：当前为演示环境，数据由 MySQL 8 持久化（表结构由 Flyway 迁移、演示种子由 Flyway 写入）；演示数据可在演示前重置。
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
  // 只调用当前角色有权限的接口：无权限的卡片保持 0，避免角色（如门店店员）登录即弹一串 40301
  const fetchCount = (perm: string, call: () => Promise<{ total?: number }>) =>
    auth.can(perm) ? call().then((r) => r.total ?? 0).catch(() => 0) : Promise.resolve(0)
  const [m, o, a, c, s] = await Promise.all([
    fetchCount('member:member:list', () => pageMembers({ pageNum: 1, pageSize: 1 })),
    fetchCount('trade:order:list', () => pageOrders({ pageNum: 1, pageSize: 1 })),
    fetchCount('marketing:activity:list', () => pageActivities({ pageNum: 1, pageSize: 1 })),
    fetchCount('marketing:coupon:list', () => pageCouponInstances({ pageNum: 1, pageSize: 1 })),
    auth.can('org:store:list') ? listStores().then((r) => r.length).catch(() => 0) : Promise.resolve(0)
  ])
  cards[0].value = String(m)
  cards[1].value = String(o)
  cards[2].value = String(a)
  cards[3].value = String(c)
  cards[4].value = String(s)
})
</script>

<style scoped>
.hero {
  position: relative;
  overflow: hidden;
  background:
    radial-gradient(520px 220px at 92% -40%, rgba(255, 122, 69, 0.22), transparent 68%),
    linear-gradient(125deg, #1c1411 0%, #14100d 58%, #1a100c 100%);
  border: 1px solid var(--app-border-warm);
  border-radius: 16px;
  padding: 18px 22px;
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 14px;
  box-shadow: var(--app-shadow-card);
}
.hero::after {
  content: '食';
  position: absolute;
  right: 10px;
  bottom: -0.34em;
  font-family: var(--app-font-display);
  font-size: 132px;
  line-height: 1;
  color: rgba(255, 235, 220, 0.035);
  pointer-events: none;
  user-select: none;
}
.hero > div:first-child {
  min-width: 0;
  position: relative;
  z-index: 1;
}
.hero h2 {
  margin: 0 0 5px;
  font-family: var(--app-font-display);
  font-size: 22px;
  font-weight: 600;
  letter-spacing: 0.03em;
  color: #faf0e4;
}
.hero .muted {
  color: rgba(226, 208, 193, 0.62);
  line-height: 1.65;
}
.hero-tags {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
  position: relative;
  z-index: 1;
}
.hero-tags :deep(.el-tag) {
  background: rgba(255, 238, 224, 0.04);
  border-color: #3c2c23;
  color: #cdb9a7;
}
.stat-grid {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 12px;
  margin-bottom: 14px;
}
.stat-card {
  position: relative;
  overflow: hidden;
  background:
    radial-gradient(260px 130px at 100% 0%, rgba(255, 122, 69, 0.09), transparent 65%),
    linear-gradient(160deg, #1b1411 0%, #120e0c 100%);
  border-radius: 14px;
  padding: 15px 16px;
  cursor: pointer;
  transition:
    transform 0.18s ease,
    box-shadow 0.18s ease,
    border-color 0.18s ease;
  border: 1px solid var(--app-border);
  box-shadow: var(--app-shadow-card);
}
.stat-card::before {
  content: '';
  position: absolute;
  left: 16px;
  top: 0;
  width: 28px;
  height: 2px;
  border-radius: 0 0 2px 2px;
  background: linear-gradient(90deg, #ff9a5c, #ff6a3a);
  opacity: 0.8;
}
.stat-card:hover {
  transform: translateY(-2px);
  border-color: #6a4430;
  box-shadow: 0 18px 34px -20px rgba(0, 0, 0, 0.85), 0 0 0 1px rgba(255, 122, 69, 0.14);
}
.stat-label {
  font-size: 12px;
  letter-spacing: 0.04em;
  color: var(--app-text-secondary);
}
.stat-value {
  font-size: 30px;
  font-weight: 700;
  letter-spacing: -0.01em;
  margin: 6px 0 4px;
  color: #fbf1e6;
  font-variant-numeric: tabular-nums;
  line-height: 1.1;
}
.stat-foot {
  font-size: 10.5px;
  color: var(--app-text-muted);
  line-height: 1.5;
}
.card-title {
  margin: 0 0 12px;
  font-size: 14.5px;
  font-weight: 600;
  letter-spacing: 0.03em;
  color: #f5e8db;
  display: flex;
  align-items: center;
  gap: 8px;
}
.card-title::before {
  content: '';
  width: 3px;
  height: 14px;
  border-radius: 2px;
  background: linear-gradient(180deg, #ff9a5c, #ff6a3a);
}
.ability-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(min(200px, 100%), 1fr));
  gap: 10px;
}
.ability {
  border: 1px solid var(--app-border);
  border-radius: 12px;
  padding: 13px;
  cursor: pointer;
  background: rgba(255, 255, 255, 0.018);
  transition:
    border-color 0.16s ease,
    background 0.16s ease,
    transform 0.16s ease;
}
.ability:hover {
  border-color: #7a4d34;
  background: rgba(255, 122, 69, 0.07);
  transform: translateY(-1px);
}
.ability-title {
  font-size: 13px;
  font-weight: 600;
  margin-bottom: 5px;
  color: #f4e6d8;
}
.ability-desc {
  font-size: 12px;
  color: var(--app-text-secondary);
  line-height: 1.65;
}
.steps {
  margin: 0;
  padding-left: 18px;
  font-size: 13px;
  line-height: 1.95;
  color: var(--app-text);
}
.steps li::marker {
  color: #ff8a4c;
  font-weight: 700;
}
@media (max-width: 1180px) {
  .stat-grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}
@media (max-width: 760px) {
  .hero {
    flex-direction: column;
    align-items: flex-start;
    padding: 15px 16px;
    border-radius: 14px;
  }
  .hero h2 {
    font-size: 19px;
  }
  .hero::after {
    font-size: 96px;
  }
  .stat-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 9px;
    margin-bottom: 10px;
  }
  .stat-card {
    padding: 12px 13px;
  }
  .stat-card:last-child:nth-child(odd) {
    grid-column: 1 / -1;
  }
  .stat-value {
    font-size: 24px;
  }
  .ability-grid {
    gap: 8px;
  }
  .steps {
    font-size: 12.5px;
    line-height: 1.85;
    padding-left: 16px;
  }
}
</style>
