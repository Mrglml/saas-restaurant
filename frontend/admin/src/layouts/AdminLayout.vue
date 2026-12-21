<template>
  <el-container class="layout">
    <div v-if="drawerOpen" class="sidebar-mask" @click="drawerOpen = false"></div>
    <el-aside width="216px" class="sidebar" :class="{ open: drawerOpen }">
      <div class="brand">
        <div class="brand-logo">食</div>
        <div>
          <div class="brand-name">食刻云</div>
          <div class="brand-sub">商家运营后台</div>
        </div>
      </div>
      <el-menu
        :default-active="activePath"
        router
        class="menu"
        background-color="#1d2129"
        text-color="#c9cdd4"
        active-text-color="#ffffff"
        @select="drawerOpen = false"
      >
        <el-menu-item index="/dashboard">
          <el-icon><DataBoard /></el-icon>
          <span>概览看板</span>
        </el-menu-item>
        <el-menu-item index="/report">
          <el-icon><TrendCharts /></el-icon>
          <span>数据报表</span>
        </el-menu-item>

        <el-menu-item-group title="AI 助手">
          <el-menu-item index="/ai/order">
            <el-icon><ChatDotRound /></el-icon>
            <span>AI 智能客服</span>
          </el-menu-item>
          <el-menu-item index="/ai/campaign">
            <el-icon><MagicStick /></el-icon>
            <span>AI 营销助手</span>
          </el-menu-item>
        </el-menu-item-group>

        <el-menu-item-group title="会员运营">
          <el-menu-item index="/member/rules">
            <el-icon><Setting /></el-icon>
            <span>会员规则</span>
          </el-menu-item>
          <el-menu-item index="/member/members">
            <el-icon><User /></el-icon>
            <span>会员管理</span>
          </el-menu-item>
          <el-menu-item index="/member/tags">
            <el-icon><PriceTag /></el-icon>
            <span>会员标签</span>
          </el-menu-item>
          <el-menu-item index="/member/segments">
            <el-icon><UserFilled /></el-icon>
            <span>会员分群</span>
          </el-menu-item>
        </el-menu-item-group>

        <el-menu-item-group title="商品中心">
          <el-menu-item index="/product/products">
            <el-icon><Goods /></el-icon>
            <span>连锁商品</span>
          </el-menu-item>
          <el-menu-item index="/product/categories">
            <el-icon><FolderOpened /></el-icon>
            <span>商品分类</span>
          </el-menu-item>
          <el-menu-item index="/product/store-products">
            <el-icon><Shop /></el-icon>
            <span>门店商品</span>
          </el-menu-item>
        </el-menu-item-group>

        <el-menu-item-group title="营销中心">
          <el-menu-item index="/marketing/activities">
            <el-icon><Promotion /></el-icon>
            <span>营销活动</span>
          </el-menu-item>
          <el-menu-item index="/marketing/coupons">
            <el-icon><Ticket /></el-icon>
            <span>优惠券</span>
          </el-menu-item>
          <el-menu-item index="/marketing/coupon-packs">
            <el-icon><Box /></el-icon>
            <span>券包管理</span>
          </el-menu-item>
          <el-menu-item index="/marketing/campaigns">
            <el-icon><Aim /></el-icon>
            <span>精准营销</span>
          </el-menu-item>
          <el-menu-item index="/marketing/seckill-group">
            <el-icon><Timer /></el-icon>
            <span>秒杀与拼团</span>
          </el-menu-item>
          <el-menu-item index="/marketing/points-mall">
            <el-icon><Present /></el-icon>
            <span>积分商城</span>
          </el-menu-item>
          <el-menu-item index="/marketing/rewards">
            <el-icon><Coin /></el-icon>
            <span>奖励与充值</span>
          </el-menu-item>
        </el-menu-item-group>

        <el-menu-item-group title="交易中心">
          <el-menu-item index="/trade/cart">
            <el-icon><ShoppingCart /></el-icon>
            <span>购物车</span>
          </el-menu-item>
          <el-menu-item index="/trade/orders">
            <el-icon><List /></el-icon>
            <span>订单管理</span>
          </el-menu-item>
          <el-menu-item index="/trade/topup">
            <el-icon><Wallet /></el-icon>
            <span>充值与模拟支付</span>
          </el-menu-item>
          <el-menu-item index="/trade/redeem">
            <el-icon><CircleCheck /></el-icon>
            <span>核销台</span>
          </el-menu-item>
        </el-menu-item-group>

        <el-menu-item-group title="组织与系统">
          <el-menu-item index="/org/stores">
            <el-icon><OfficeBuilding /></el-icon>
            <span>门店与品牌</span>
          </el-menu-item>
          <el-menu-item index="/system">
            <el-icon><Tools /></el-icon>
            <span>系统管理</span>
          </el-menu-item>
          <el-menu-item index="/system/logs">
            <el-icon><Document /></el-icon>
            <span>审计日志</span>
          </el-menu-item>
        </el-menu-item-group>
      </el-menu>
    </el-aside>

    <el-container class="body">
      <el-header class="header">
        <div class="header-left">
          <button class="menu-btn" type="button" aria-label="展开或收起导航" @click="drawerOpen = !drawerOpen">
            <el-icon :size="18"><Menu /></el-icon>
          </button>
          <div class="header-title">{{ route.meta.title || '商家后台' }}</div>
        </div>
        <div class="header-right">
          <el-tag class="header-tag" size="small" effect="plain" type="info" v-if="profile?.dataScope">
            数据范围 {{ scopeLabel(profile.dataScope) }}
          </el-tag>
          <el-tag class="header-tag" size="small" effect="plain" v-for="r in profile?.roleCodes || []" :key="r">
            {{ r }}
          </el-tag>
          <el-dropdown @command="onCommand">
            <span class="user-chip">
              <el-avatar :size="26" class="avatar">{{ avatarText }}</el-avatar>
              <span class="user-name">{{ profile?.displayName || profile?.username || '未登录' }}</span>
            </span>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item disabled>
                  租户 {{ profile?.tenantId }} · 用户 {{ profile?.userId }}
                </el-dropdown-item>
                <el-dropdown-item divided command="logout">退出登录</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </el-header>
      <el-main class="main">
        <router-view />
      </el-main>
    </el-container>
  </el-container>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessageBox } from 'element-plus'
import {
  Aim,
  Box,
  ChatDotRound,
  CircleCheck,
  Coin,
  DataBoard,
  Document,
  FolderOpened,
  Goods,
  List,
  MagicStick,
  Menu,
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
const activePath = computed(() => route.path)
const drawerOpen = ref(false)

watch(
  () => route.fullPath,
  () => {
    drawerOpen.value = false
  }
)
const avatarText = computed(() => {
  const n = profile.value?.displayName || profile.value?.username || '客'
  return n.slice(0, 1).toUpperCase()
})

function scopeLabel(s: string) {
  const map: Record<string, string> = { ALL: '全部', BRAND: '品牌', STORE: '门店', CUSTOM: '自定义' }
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
.layout {
  height: 100%;
  min-width: 0;
}
.sidebar-mask {
  display: none;
}
.sidebar {
  flex-shrink: 0;
  background: var(--app-sidebar-bg);
  display: flex;
  flex-direction: column;
  overflow-y: auto;
  z-index: 2001;
}
.body {
  min-width: 0;
}
.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 18px 18px 14px;
}
.brand-logo {
  width: 36px;
  height: 36px;
  border-radius: 9px;
  background: linear-gradient(135deg, #d65a3c, #a8321c);
  color: #fff;
  font-weight: 700;
  font-size: 18px;
  display: flex;
  align-items: center;
  justify-content: center;
}
.brand-name {
  color: #fff;
  font-size: 16px;
  font-weight: 700;
  letter-spacing: 1px;
}
.brand-sub {
  color: #8a919f;
  font-size: 11px;
  margin-top: 2px;
}
.menu {
  border-right: none;
  flex: 1;
}
.menu :deep(.el-menu-item-group__title) {
  color: #6b7280;
  font-size: 11px;
  padding-top: 14px;
  padding-bottom: 4px;
}
.menu :deep(.el-menu-item) {
  height: 42px;
  line-height: 42px;
  margin: 2px 8px;
  border-radius: 8px;
}
.menu :deep(.el-menu-item.is-active) {
  background: var(--el-color-primary);
}
.menu :deep(.el-menu-item:hover) {
  background: var(--app-sidebar-active);
}
.header {
  height: 56px;
  background: #fff;
  border-bottom: 1px solid var(--app-border);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 0 20px;
  min-width: 0;
}
.header-left {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  flex: 1;
}
.header-title {
  font-size: 15px;
  font-weight: 600;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.menu-btn {
  display: none;
  align-items: center;
  justify-content: center;
  width: 32px;
  height: 32px;
  padding: 0;
  border: 1px solid var(--app-border);
  border-radius: 8px;
  background: #fff;
  color: var(--app-text);
  cursor: pointer;
  flex-shrink: 0;
}
.header-right {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}
.user-chip {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  cursor: pointer;
  margin-left: 6px;
  min-width: 0;
}
.avatar {
  background: var(--el-color-primary);
  color: #fff;
  font-size: 12px;
}
.main {
  padding: 0;
  overflow-y: auto;
  min-width: 0;
}

/* 窄屏（<760px）：侧栏折叠为抽屉，顶栏只保留菜单按钮与头像，避免横向溢出 */
@media (max-width: 760px) {
  .sidebar {
    position: fixed;
    top: 0;
    left: 0;
    bottom: 0;
    transform: translateX(-100%);
    transition: transform 0.2s ease;
    box-shadow: 4px 0 18px rgba(20, 24, 31, 0.18);
  }
  .sidebar.open {
    transform: translateX(0);
  }
  .sidebar-mask {
    display: block;
    position: fixed;
    inset: 0;
    z-index: 2000;
    background: rgba(20, 24, 31, 0.45);
  }
  .menu-btn {
    display: inline-flex;
  }
  .header {
    padding: 0 12px;
  }
  .header-right .header-tag {
    display: none;
  }
  .user-chip {
    margin-left: 0;
  }
  .user-name {
    display: none;
  }
}
</style>
