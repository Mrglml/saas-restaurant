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
        background-color="transparent"
        text-color="#c8b5a5"
        active-text-color="#1c0e07"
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
          <el-menu-item index="/ai/insight">
            <el-icon><Odometer /></el-icon>
            <span>经营参谋</span>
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
  height: 100vh;
  min-width: 0;
  background: var(--app-bg);
}
.sidebar-mask {
  display: none;
}
.sidebar {
  flex-shrink: 0;
  border-right: 1px solid #241b15;
  background:
    radial-gradient(340px 220px at 0% 0%, rgba(255, 122, 69, 0.14), transparent 64%),
    radial-gradient(300px 260px at 0% 100%, rgba(194, 69, 45, 0.08), transparent 70%),
    var(--app-sidebar-bg);
  display: flex;
  flex-direction: column;
  overflow-y: auto;
  z-index: 2001;
  transition: transform 0.24s cubic-bezier(0.22, 0.61, 0.36, 1);
}
.body {
  min-width: 0;
  background: var(--app-bg);
}
.brand {
  display: flex;
  align-items: center;
  gap: 11px;
  padding: 20px 18px 16px;
  margin-bottom: 4px;
}
.brand-logo {
  position: relative;
  width: 38px;
  height: 38px;
  flex: none;
  border-radius: 12px;
  background: linear-gradient(140deg, #ffa064 0%, #e85c30 52%, #c2452d 100%);
  color: #fffaf6;
  font-family: var(--app-font-display);
  font-weight: 700;
  font-size: 20px;
  display: flex;
  align-items: center;
  justify-content: center;
  box-shadow:
    0 12px 24px -10px rgba(255, 122, 69, 0.65),
    inset 0 1px 0 rgba(255, 255, 255, 0.4);
}
.brand-logo::after {
  content: '';
  position: absolute;
  inset: 3px;
  border-radius: 9px;
  border: 1px solid rgba(255, 255, 255, 0.18);
  pointer-events: none;
}
.brand-name {
  color: #fff7ef;
  font-family: var(--app-font-display);
  font-size: 17px;
  font-weight: 700;
  letter-spacing: 0.12em;
  line-height: 1.2;
}
.brand-sub {
  color: #967e6c;
  font-size: 10px;
  margin-top: 3px;
  letter-spacing: 0.16em;
}
.menu {
  border-right: none;
  flex: 1;
  background: transparent !important;
  padding-bottom: 14px;
}
.menu :deep(.el-menu-item-group__title) {
  color: var(--app-sidebar-group);
  font-size: 10px;
  font-weight: 600;
  letter-spacing: 0.18em;
  padding: 15px 18px 5px;
}
.menu :deep(.el-menu-item) {
  height: 40px;
  line-height: 40px;
  margin: 2px 9px;
  padding-left: 16px !important;
  border-radius: 10px;
  color: var(--app-sidebar-text);
  font-size: 13px;
  transition:
    background 0.16s ease,
    color 0.16s ease;
}
.menu :deep(.el-menu-item .el-icon) {
  color: inherit;
  opacity: 0.88;
}
.menu :deep(.el-menu-item:hover) {
  background: rgba(255, 255, 255, 0.055);
  color: #fff3e7;
}
.menu :deep(.el-menu-item.is-active) {
  background: linear-gradient(135deg, #ff9a5c 0%, #ff6a3a 100%);
  color: #1c0e07 !important;
  font-weight: 600;
  box-shadow:
    0 10px 22px -12px rgba(255, 122, 69, 0.85),
    inset 0 1px 0 rgba(255, 255, 255, 0.25);
}
.menu :deep(.el-menu-item.is-active .el-icon) {
  color: #1c0e07;
  opacity: 1;
}
.header {
  height: 56px;
  background: rgba(13, 10, 8, 0.82);
  backdrop-filter: blur(14px);
  -webkit-backdrop-filter: blur(14px);
  border-bottom: 1px solid #271d17;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 0 20px;
  min-width: 0;
  position: relative;
  z-index: 5;
}
.header-left {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  flex: 1;
}
.header-title {
  font-family: var(--app-font-display);
  font-size: 16px;
  font-weight: 600;
  letter-spacing: 0.03em;
  color: #f7ede2;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.menu-btn {
  display: none;
  align-items: center;
  justify-content: center;
  width: 34px;
  height: 34px;
  padding: 0;
  border: 1px solid #3a2b22;
  border-radius: 10px;
  background: #1a1310;
  color: #f0e1d3;
  cursor: pointer;
  flex-shrink: 0;
  transition:
    border-color 0.16s ease,
    background 0.16s ease;
}
.menu-btn:hover {
  border-color: #7a4e36;
  background: #231813;
}
.header-right {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}
.header :deep(.el-tag) {
  background: rgba(255, 238, 224, 0.045);
  border-color: #382a22;
  color: #c9b5a4;
}
.user-chip {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: #e9d9ca;
  cursor: pointer;
  margin-left: 6px;
  min-width: 0;
  padding: 4px 8px;
  border-radius: 999px;
  transition: background 0.16s ease;
}
.user-chip:hover {
  background: rgba(255, 122, 69, 0.1);
}
.avatar {
  background: linear-gradient(140deg, #ffa064, #e85c30);
  color: #1c0e07;
  font-size: 12px;
  font-weight: 700;
}
.main {
  padding: 0;
  overflow-y: auto;
  overflow-x: hidden;
  min-width: 0;
  background:
    radial-gradient(980px 440px at 88% -12%, rgba(255, 122, 69, 0.09), transparent 62%),
    radial-gradient(760px 440px at -8% 108%, rgba(194, 69, 45, 0.08), transparent 64%),
    var(--app-bg);
}

/* 窄屏（<760px）：侧栏折叠为抽屉，顶栏只保留菜单按钮与头像，避免横向溢出 */
@media (max-width: 760px) {
  .sidebar {
    position: fixed;
    top: 0;
    left: 0;
    bottom: 0;
    width: 232px !important;
    transform: translateX(-100%);
    box-shadow: 16px 0 48px rgba(0, 0, 0, 0.55);
  }
  .sidebar.open {
    transform: translateX(0);
  }
  .sidebar-mask {
    display: block;
    position: fixed;
    inset: 0;
    z-index: 2000;
    background: rgba(5, 3, 2, 0.66);
    backdrop-filter: blur(3px);
    -webkit-backdrop-filter: blur(3px);
  }
  .menu-btn {
    display: inline-flex;
  }
  .header {
    height: 54px;
    padding: 0 10px;
  }
  .header-title {
    font-size: 15px;
  }
  .header-right .header-tag {
    display: none;
  }
  .user-chip {
    margin-left: 0;
    padding: 3px 4px;
  }
  .user-name {
    display: none;
  }
}
</style>
