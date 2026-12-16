<template>
  <div class="login-page">
    <div class="login-card">
      <div class="login-left">
        <div class="logo-row">
          <div class="logo">食</div>
          <div>
            <div class="name">食刻云</div>
            <div class="en">restaurant-saas</div>
          </div>
        </div>
        <h1>餐饮连锁<br />一体化运营后台</h1>
        <p>总部规则下发 · 门店本地覆盖 · 60 玩法营销中台 · 试算下单支付闭环</p>
        <ul class="feature-list">
          <li>会员规则 7 项 KEY 稀疏继承，强制下发可审计</li>
          <li>商品铺货 / 改价 / 上下架 / 库存一体化</li>
          <li>统一活动表支撑券、满减、秒杀、拼团、精准营销</li>
          <li>8 步计价与幂等下单，模拟支付回调全链路演示</li>
        </ul>
      </div>
      <div class="login-right">
        <h2>登录商家后台</h2>
        <p class="sub">使用后台账号登录；演示环境列表在下方，口令为演示口令 123456</p>
        <el-form ref="formRef" :model="form" :rules="rules" label-position="top" @keyup.enter="submit">
          <el-form-item label="租户编码" prop="tenantCode">
            <el-input v-model="form.tenantCode" placeholder="如 weiduoduo" />
          </el-form-item>
          <el-form-item label="用户名" prop="username">
            <el-input v-model="form.username" placeholder="如 chain_admin" />
          </el-form-item>
          <el-form-item label="密码" prop="password">
            <el-input v-model="form.password" type="password" show-password placeholder="演示口令 123456" />
          </el-form-item>
          <el-button type="primary" size="large" class="submit" :loading="loading" @click="submit">
            登 录
          </el-button>
        </el-form>
        <div class="quick">
          <span class="muted">演示账号：</span>
          <el-tag
            v-for="acc in demoAccounts"
            :key="acc.username"
            class="quick-tag"
            size="small"
            effect="plain"
            @click="fill(acc.username)"
          >
            {{ acc.label }}
          </el-tag>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { useAuthStore } from '@/stores/auth'
import { errMsg } from '@/api/request'

const auth = useAuthStore()
const router = useRouter()
const route = useRoute()

const formRef = ref<FormInstance>()
const loading = ref(false)
const form = reactive({
  tenantCode: 'weiduoduo',
  username: 'chain_admin',
  password: ''
})
const rules: FormRules = {
  tenantCode: [{ required: true, message: '请输入租户编码', trigger: 'blur' }],
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }]
}

const demoAccounts = [
  { label: '连锁管理员 chain_admin', username: 'chain_admin' },
  { label: '品牌管理员 brand_admin', username: 'brand_admin' },
  { label: '店长 store_mgr_101', username: 'store_mgr_101' },
  { label: '店长 store_mgr_102', username: 'store_mgr_102' }
]

function fill(username: string) {
  form.username = username
}

async function submit() {
  if (!formRef.value) return
  const ok = await formRef.value.validate().catch(() => false)
  if (!ok) return
  loading.value = true
  try {
    await auth.login({ ...form })
    ElMessage.success('登录成功')
    const redirect = (route.query.redirect as string) || '/dashboard'
    router.push(redirect)
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.login-page {
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  background: radial-gradient(circle at 15% 20%, #fbe9e2 0, transparent 45%),
    radial-gradient(circle at 85% 80%, #f3ebe1 0, transparent 40%), #f5f6f8;
  padding: 24px;
}
.login-card {
  width: 960px;
  max-width: 100%;
  background: #fff;
  border-radius: 16px;
  box-shadow: 0 18px 50px rgba(20, 24, 31, 0.12);
  display: flex;
  overflow: hidden;
}
.login-left {
  width: 46%;
  background: linear-gradient(150deg, #2a1f1c 0%, #4a2a21 55%, #7c3a27 100%);
  color: #fff;
  padding: 38px 36px;
  display: flex;
  flex-direction: column;
}
.logo-row {
  display: flex;
  align-items: center;
  gap: 12px;
}
.logo {
  width: 44px;
  height: 44px;
  border-radius: 11px;
  background: linear-gradient(135deg, #e0714f, #c2452d);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 22px;
  font-weight: 700;
}
.name {
  font-size: 20px;
  font-weight: 700;
  letter-spacing: 2px;
}
.en {
  font-size: 11px;
  color: #d7b9ad;
  letter-spacing: 1px;
}
.login-left h1 {
  font-size: 28px;
  line-height: 1.35;
  margin: 36px 0 12px;
}
.login-left p {
  color: #e2cfc7;
  font-size: 13px;
  line-height: 1.7;
  margin: 0 0 22px;
}
.feature-list {
  margin: 0;
  padding: 0;
  list-style: none;
  font-size: 12px;
  color: #e6d8d2;
  line-height: 2;
}
.feature-list li::before {
  content: '· ';
  color: #f0a58d;
}
.login-right {
  flex: 1;
  padding: 42px 44px 34px;
}
.login-right h2 {
  margin: 0 0 6px;
  font-size: 22px;
}
.sub {
  margin: 0 0 22px;
  font-size: 12px;
  color: var(--app-text-secondary);
}
.submit {
  width: 100%;
  margin-top: 4px;
  letter-spacing: 4px;
}
.quick {
  margin-top: 18px;
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  align-items: center;
}
.quick-tag {
  cursor: pointer;
}
@media (max-width: 800px) {
  .login-left {
    display: none;
  }
}
</style>
