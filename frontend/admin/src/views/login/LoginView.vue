<template>
  <div class="login-page">
    <div class="login-bg" aria-hidden="true">
      <span class="bg-beam"></span>
      <span class="bg-glow glow-a"></span>
      <span class="bg-glow glow-b"></span>
      <span class="bg-grid"></span>
      <span class="bg-glyph">食</span>
      <span class="bg-ring ring-a"></span>
      <span class="bg-ring ring-b"></span>
      <span class="bg-grain"></span>
    </div>

    <div class="login-stage">
      <header class="login-top">
        <div class="brand">
          <span class="brand-mark" aria-hidden="true"><span>食</span></span>
          <div class="brand-text">
            <strong>食刻云</strong>
            <small>RESTAURANT OS</small>
          </div>
        </div>
        <span class="env-chip"><i></i> 演示环境 · V2.0</span>
      </header>

      <main class="login-main">
        <section class="login-hero" aria-label="食刻云品牌介绍">
          <p class="hero-eyebrow"><span class="hero-dash"></span> 连锁餐饮 SaaS 平台</p>
          <h1>把总部的策略，<br /><em>落到每一家门店。</em></h1>
          <p class="hero-lede">会员规则、商品铺货、统一营销与交易履约，在一套系统里完成闭环。让连锁总部看得清，也让每家门店跑得动。</p>

          <ul class="pillars" aria-label="核心能力">
            <li>
              <span class="pillar-icon" aria-hidden="true">
                <svg viewBox="0 0 24 24" fill="none">
                  <path d="M12 3 4.5 6.2v5.3c0 4.4 3.1 8.2 7.5 9.5 4.4-1.3 7.5-5.1 7.5-9.5V6.2L12 3Z" stroke="currentColor" stroke-width="1.5" stroke-linejoin="round" />
                  <path d="m8.7 12 2.2 2.2 4.4-4.5" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" />
                </svg>
              </span>
              <div>
                <b>规则一脉相承</b>
                <small>7 项会员规则稀疏继承<br />强制下发全程可追溯</small>
              </div>
            </li>
            <li>
              <span class="pillar-icon" aria-hidden="true">
                <svg viewBox="0 0 24 24" fill="none">
                  <path d="M4 18V9m5.4 9V5m5.3 13v-7m5.3 7V8" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" />
                  <path d="M3 19.5h18" stroke="currentColor" stroke-width="1.4" stroke-linecap="round" opacity=".55" />
                </svg>
              </span>
              <div>
                <b>营销一体编排</b>
                <small>61 类活动统一承载<br />券 / 秒杀 / 拼团 / 精准营销</small>
              </div>
            </li>
            <li>
              <span class="pillar-icon" aria-hidden="true">
                <svg viewBox="0 0 24 24" fill="none">
                  <path d="M12 3.5 19 6.8v5c0 4.2-2.9 7.8-7 9.2-4.1-1.4-7-5-7-9.2v-5L12 3.5Z" stroke="currentColor" stroke-width="1.5" stroke-linejoin="round" />
                  <path d="m9.2 11.8 2 2 3.8-4" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" />
                </svg>
              </span>
              <div>
                <b>交易全程确定</b>
                <small>8 步计价与幂等下单<br />部分退款与奖励追回</small>
              </div>
            </li>
          </ul>
        </section>

        <section class="login-right" aria-label="登录">
          <div class="login-card">
            <div class="card-brand">
              <span class="card-emblem" aria-hidden="true"><span>食</span></span>
              <div class="card-brand-text">
                <strong>食刻云</strong>
                <small>RESTAURANT OS</small>
              </div>
            </div>

            <div class="card-heading">
              <h2>欢迎回来<span class="title-dot">.</span></h2>
              <p class="card-sub">登录食刻云商家后台，继续今天的运营。</p>
            </div>

            <el-form
              ref="formRef"
              :model="form"
              :rules="rules"
              label-position="top"
              hide-required-asterisk
              class="login-form"
              @keyup.enter="submit"
            >
              <el-form-item label="租户编码" prop="tenantCode">
                <el-input
                  v-model="form.tenantCode"
                  :prefix-icon="OfficeBuilding"
                  placeholder="例如 weiduoduo"
                  autocomplete="organization"
                />
              </el-form-item>
              <el-form-item label="用户名" prop="username">
                <el-input
                  v-model="form.username"
                  :prefix-icon="User"
                  placeholder="例如 chain_admin"
                  autocomplete="username"
                />
              </el-form-item>
              <el-form-item label="密码" prop="password">
                <el-input
                  v-model="form.password"
                  :prefix-icon="Lock"
                  type="password"
                  show-password
                  placeholder="演示口令 123456"
                  autocomplete="current-password"
                />
              </el-form-item>

              <button type="button" class="submit" :disabled="loading" @click="submit">
                <span v-if="loading" class="spinner" aria-hidden="true"></span>
                <span>{{ loading ? '正在进入后台' : '登录' }}</span>
                <svg v-if="!loading" viewBox="0 0 20 20" fill="none" aria-hidden="true">
                  <path d="M4 10h11M11 5.5 15.5 10 11 14.5" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" />
                </svg>
              </button>
            </el-form>

            <div class="demo-block">
              <div class="demo-head">
                <span class="demo-title">演示账号</span>
                <span class="demo-hint">点选一键填入</span>
              </div>
              <div class="demo-grid">
                <button
                  v-for="acc in demoAccounts"
                  :key="acc.username"
                  type="button"
                  class="demo-account"
                  :class="{ active: form.username === acc.username && !!form.password }"
                  @click="fill(acc.username)"
                >
                  <span class="demo-glyph" aria-hidden="true">{{ acc.glyph }}</span>
                  <span class="demo-meta">
                    <b>{{ acc.role }}</b>
                    <small>{{ acc.username }}</small>
                  </span>
                  <span class="demo-check" aria-hidden="true">
                    <svg viewBox="0 0 12 12" fill="none">
                      <path d="M2 6.2 4.8 9 10 3.2" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
                    </svg>
                  </span>
                </button>
              </div>
            </div>

            <div class="card-foot">
              <svg viewBox="0 0 16 16" fill="none" aria-hidden="true">
                <rect x="3.2" y="7" width="9.6" height="6.6" rx="1.8" stroke="currentColor" stroke-width="1.2" />
                <path d="M5.4 7V5.2a2.6 2.6 0 0 1 5.2 0V7" stroke="currentColor" stroke-width="1.2" stroke-linecap="round" />
              </svg>
              <span>会话仅保存在当前标签页 · 演示环境数据</span>
            </div>
          </div>
        </section>
      </main>
    </div>
  </div>
</template>

<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { Lock, OfficeBuilding, User } from '@element-plus/icons-vue'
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
  { role: '连锁管理员', username: 'chain_admin', glyph: '总' },
  { role: '品牌管理员', username: 'brand_admin', glyph: '品' },
  { role: '店长 · 101 店', username: 'store_mgr_101', glyph: '01' },
  { role: '店长 · 102 店', username: 'store_mgr_102', glyph: '02' }
]

function fill(username: string) {
  form.tenantCode = 'weiduoduo'
  form.username = username
  form.password = '123456'
  formRef.value?.clearValidate()
}

async function submit() {
  if (loading.value || !formRef.value) return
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
  --ember-700: #b44a26;
  --ember-600: #e65c30;
  --ember-500: #ff7a45;
  --ember-400: #ff9a5c;
  --amber-300: #ffb879;
  --cream: #f7eee4;
  --cream-dim: rgba(247, 235, 223, 0.64);
  --cream-muted: rgba(247, 235, 223, 0.42);
  --line: rgba(255, 205, 170, 0.13);
  --display-font: var(--app-font-display, 'Noto Serif SC', 'Songti SC', 'SimSun', serif);

  position: relative;
  height: 100vh;
  height: 100dvh;
  overflow: hidden;
  background: #080605;
  color: var(--cream);
  isolation: isolate;
}

/* ============ 背景氛围层 ============ */
.login-bg {
  position: absolute;
  inset: 0;
  z-index: -1;
  overflow: hidden;
  pointer-events: none;
  background:
    radial-gradient(980px 620px at 8% -12%, rgba(255, 132, 64, 0.34), transparent 62%),
    radial-gradient(820px 640px at 102% 112%, rgba(180, 58, 30, 0.24), transparent 64%),
    linear-gradient(128deg, #0b0806 0%, #120c09 42%, #1a100b 100%);
}

.bg-beam {
  position: absolute;
  top: -22%;
  left: -12%;
  width: 62%;
  height: 72%;
  background: linear-gradient(118deg, rgba(255, 156, 88, 0.36) 0%, rgba(255, 112, 55, 0.13) 36%, transparent 66%);
  transform: rotate(-4deg);
  filter: blur(22px);
}

.bg-glow {
  position: absolute;
  border-radius: 50%;
  filter: blur(90px);
}

.glow-a {
  width: 420px;
  height: 420px;
  top: -140px;
  left: -120px;
  background: rgba(255, 141, 78, 0.24);
}

.glow-b {
  width: 460px;
  height: 460px;
  right: -160px;
  bottom: -200px;
  background: rgba(196, 69, 38, 0.2);
}

.bg-grid {
  position: absolute;
  inset: 0;
  background-image:
    linear-gradient(rgba(255, 230, 208, 0.035) 1px, transparent 1px),
    linear-gradient(90deg, rgba(255, 230, 208, 0.035) 1px, transparent 1px);
  background-size: 84px 84px;
  mask-image: radial-gradient(ellipse at 24% 30%, #000 0%, transparent 68%);
  -webkit-mask-image: radial-gradient(ellipse at 24% 30%, #000 0%, transparent 68%);
}

.bg-glyph {
  position: absolute;
  left: -0.1em;
  bottom: -0.32em;
  font-family: var(--display-font);
  font-size: clamp(440px, 45vw, 760px);
  font-weight: 700;
  line-height: 1;
  color: rgba(255, 238, 222, 0.032);
  user-select: none;
}

.bg-ring {
  position: absolute;
  border-radius: 50%;
  border: 1px solid rgba(255, 196, 152, 0.09);
}

.ring-a {
  width: 720px;
  height: 720px;
  right: -280px;
  top: -300px;
}

.ring-b {
  width: 420px;
  height: 420px;
  right: -120px;
  top: -150px;
  border-color: rgba(255, 196, 152, 0.05);
}

.bg-grain {
  position: absolute;
  inset: 0;
  opacity: 0.55;
  mix-blend-mode: soft-light;
  background-image: url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='160' height='160'%3E%3Cfilter id='n'%3E%3CfeTurbulence type='fractalNoise' baseFrequency='.85' numOctaves='2' stitchTiles='stitch'/%3E%3C/filter%3E%3Crect width='100%25' height='100%25' filter='url(%23n)' opacity='.5'/%3E%3C/svg%3E");
}

/* ============ 舞台 ============ */
.login-stage {
  position: relative;
  display: flex;
  flex-direction: column;
  width: 100%;
  max-width: 1380px;
  height: 100%;
  min-height: 0;
  margin: 0 auto;
  padding: clamp(18px, 3vh, 32px) clamp(20px, 4.6vw, 64px) clamp(14px, 2.4vh, 26px);
}

.login-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding-bottom: clamp(12px, 2vh, 18px);
  border-bottom: 1px solid rgba(255, 208, 174, 0.09);
  flex: none;
}

.brand {
  display: flex;
  align-items: center;
  gap: 10px;
}

.brand-mark {
  position: relative;
  display: grid;
  place-items: center;
  width: 34px;
  height: 34px;
  flex: none;
  border-radius: 10px;
  background: linear-gradient(140deg, #ffa15f 0%, #f06432 50%, #c74426 100%);
  color: #fff9f3;
  font-family: var(--display-font);
  font-size: 18px;
  font-weight: 700;
  line-height: 1;
  box-shadow:
    0 12px 26px -12px rgba(255, 122, 69, 0.8),
    inset 0 1px 0 rgba(255, 255, 255, 0.4);
}

.brand-mark::after {
  content: '';
  position: absolute;
  inset: 2.5px;
  border-radius: 8px;
  border: 1px solid rgba(255, 255, 255, 0.18);
}

.brand-text {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.brand-text strong {
  font-family: var(--display-font);
  font-size: 17px;
  font-weight: 700;
  letter-spacing: 0.14em;
  line-height: 1.1;
  color: #fff7ef;
}

.brand-text small {
  font-size: 8px;
  font-weight: 600;
  letter-spacing: 0.28em;
  color: rgba(255, 232, 213, 0.46);
}

.env-chip {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  padding: 6px 12px;
  border-radius: 999px;
  border: 1px solid rgba(255, 205, 170, 0.16);
  background: rgba(255, 225, 200, 0.045);
  backdrop-filter: blur(8px);
  font-size: 10.5px;
  letter-spacing: 0.08em;
  color: rgba(255, 228, 208, 0.7);
  white-space: nowrap;
}

.env-chip i {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: #ff8a4c;
  box-shadow: 0 0 0 3px rgba(255, 122, 69, 0.16);
}

/* ============ 主区域 ============ */
.login-main {
  flex: 1;
  min-height: 0;
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(380px, 428px);
  align-items: center;
  gap: clamp(28px, 4.8vw, 76px);
  padding: clamp(12px, 2.4vh, 26px) 0;
}

.login-hero {
  min-width: 0;
  animation: rise-in 0.75s cubic-bezier(0.22, 0.61, 0.36, 1) both;
}

.hero-eyebrow {
  display: flex;
  align-items: center;
  gap: 12px;
  margin: 0 0 22px;
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.22em;
  color: var(--amber-300);
}

.hero-dash {
  width: 34px;
  height: 1px;
  background: linear-gradient(90deg, #ff9459, transparent);
}

.login-hero h1 {
  margin: 0;
  font-family: var(--display-font);
  font-size: clamp(38px, 4.2vw, 60px);
  font-weight: 600;
  line-height: 1.22;
  letter-spacing: 0.015em;
  color: var(--cream);
  text-wrap: balance;
}

.login-hero h1 em {
  font-style: normal;
  background: linear-gradient(100deg, #ffe0c2 0%, #ffaf73 42%, #ff7844 100%);
  -webkit-background-clip: text;
  background-clip: text;
  -webkit-text-fill-color: transparent;
  color: transparent;
}

.hero-lede {
  max-width: 470px;
  margin: 20px 0 0;
  font-size: 14px;
  line-height: 1.9;
  letter-spacing: 0.02em;
  color: var(--cream-dim);
}

.pillars {
  display: flex;
  flex-wrap: wrap;
  gap: 18px 30px;
  list-style: none;
  margin: 32px 0 0;
  padding: 24px 0 0;
  border-top: 1px solid rgba(255, 208, 174, 0.1);
}

.pillars li {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  min-width: 150px;
}

.pillar-icon {
  display: grid;
  place-items: center;
  width: 32px;
  height: 32px;
  flex: none;
  border-radius: 10px;
  border: 1px solid rgba(255, 180, 130, 0.2);
  background: rgba(255, 122, 69, 0.09);
  color: #ffad78;
}

.pillar-icon svg {
  width: 17px;
  height: 17px;
}

.pillars b {
  display: block;
  font-size: 12.5px;
  font-weight: 600;
  letter-spacing: 0.03em;
  color: #f7ecdf;
}

.pillars small {
  display: block;
  margin-top: 4px;
  font-size: 10.5px;
  line-height: 1.65;
  color: rgba(247, 235, 223, 0.42);
}

/* ============ 登录玻璃卡 ============ */
.login-right {
  display: flex;
  justify-content: flex-end;
  min-width: 0;
}

.login-card {
  position: relative;
  width: 100%;
  max-width: 428px;
  padding: clamp(20px, 3vh, 30px) clamp(22px, 2.4vw, 32px) clamp(16px, 2.2vh, 22px);
  border-radius: 24px;
  border: 1px solid rgba(255, 191, 148, 0.18);
  background:
    radial-gradient(360px 200px at 50% -8%, rgba(255, 138, 76, 0.14), transparent 70%),
    linear-gradient(160deg, rgba(33, 23, 18, 0.86) 0%, rgba(15, 11, 9, 0.93) 100%);
  backdrop-filter: blur(26px);
  -webkit-backdrop-filter: blur(26px);
  box-shadow:
    0 44px 90px -36px rgba(0, 0, 0, 0.9),
    0 0 0 1px rgba(0, 0, 0, 0.35),
    inset 0 1px 0 rgba(255, 224, 198, 0.11),
    inset 0 0 70px rgba(255, 122, 69, 0.045);
  animation: rise-in 0.75s 0.08s cubic-bezier(0.22, 0.61, 0.36, 1) both;
}

.card-brand {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  margin-bottom: clamp(10px, 1.8vh, 16px);
}

.card-emblem {
  position: relative;
  display: grid;
  place-items: center;
  width: 40px;
  height: 40px;
  border-radius: 50%;
  background: linear-gradient(145deg, #ffa864 0%, #f06432 55%, #c74426 100%);
  color: #fff9f3;
  font-family: var(--display-font);
  font-size: 20px;
  font-weight: 700;
  box-shadow:
    0 0 0 5px rgba(255, 122, 69, 0.1),
    0 14px 28px -12px rgba(255, 122, 69, 0.85),
    inset 0 1px 0 rgba(255, 255, 255, 0.4);
}

.card-brand-text {
  text-align: center;
}

.card-brand-text strong {
  display: block;
  font-family: var(--display-font);
  font-size: 19px;
  font-weight: 700;
  letter-spacing: 0.15em;
  color: #fff7ef;
  line-height: 1.25;
}

.card-brand-text small {
  display: block;
  margin-top: 2px;
  font-size: 8px;
  font-weight: 600;
  letter-spacing: 0.3em;
  color: rgba(255, 230, 210, 0.46);
}

.card-heading {
  text-align: center;
  margin-bottom: clamp(10px, 1.8vh, 16px);
}

.card-heading h2 {
  margin: 0;
  font-family: var(--display-font);
  font-size: clamp(24px, 3vh, 29px);
  font-weight: 600;
  line-height: 1.2;
  letter-spacing: 0.04em;
  color: var(--cream);
}

.title-dot {
  color: var(--ember-500);
}

.card-sub {
  margin: 6px 0 0;
  font-size: 11.5px;
  line-height: 1.6;
  color: rgba(247, 235, 223, 0.46);
}

/* 表单控件 */
.login-form :deep(.el-form-item) {
  margin-bottom: clamp(8px, 1.4vh, 12px);
}

.login-form :deep(.el-form-item__label) {
  height: auto;
  padding-bottom: 4px !important;
  line-height: 1.35;
  font-size: 11.5px;
  font-weight: 500;
  letter-spacing: 0.06em;
  color: rgba(243, 226, 210, 0.72);
}

.login-form :deep(.el-input) {
  --el-input-height: 46px;
  font-size: 13.5px;
}

.login-form :deep(.el-input__wrapper) {
  min-height: 46px;
  padding: 0 13px;
  border-radius: 12px;
  background: rgba(7, 5, 4, 0.62);
  box-shadow:
    0 0 0 1px rgba(255, 198, 157, 0.13) inset,
    inset 0 1px 2px rgba(0, 0, 0, 0.35);
  transition:
    box-shadow 0.18s ease,
    background 0.18s ease;
}

.login-form :deep(.el-input__wrapper:hover) {
  background: rgba(10, 7, 5, 0.72);
  box-shadow: 0 0 0 1px rgba(255, 198, 157, 0.26) inset;
}

.login-form :deep(.el-input__wrapper.is-focus) {
  background: rgba(12, 8, 6, 0.86);
  box-shadow:
    0 0 0 1px var(--ember-500) inset,
    0 0 0 4px rgba(255, 122, 69, 0.13);
}

.login-form :deep(.el-input__inner) {
  height: 44px;
  font-size: 13.5px;
  letter-spacing: 0.02em;
  color: #f8eee3;
}

.login-form :deep(.el-input__inner::placeholder) {
  font-size: 12.5px;
  color: #786455;
}

.login-form :deep(.el-input__prefix) {
  margin-right: 2px;
  color: #a08068;
}

.login-form :deep(.el-input__prefix-inner > :last-child) {
  margin-right: 8px;
}

.login-form :deep(.el-input__suffix) {
  color: #9b7c66;
}

.login-form :deep(.el-form-item.is-error .el-input__wrapper) {
  box-shadow: 0 0 0 1px #f26363 inset;
}

.login-form :deep(.el-form-item__error) {
  padding-top: 3px;
  font-size: 11px;
  color: #ff8e88;
}

.submit {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 9px;
  width: 100%;
  height: 48px;
  margin-top: 4px;
  padding: 0 20px;
  overflow: hidden;
  border: 0;
  border-radius: 12px;
  background: linear-gradient(135deg, #ffa25f 0%, #ff6a35 100%);
  color: #1a0c06;
  font-size: 14px;
  font-weight: 700;
  letter-spacing: 0.24em;
  text-indent: 0.24em;
  cursor: pointer;
  box-shadow:
    0 18px 34px -14px rgba(255, 122, 69, 0.8),
    inset 0 1px 0 rgba(255, 255, 255, 0.36);
  transition:
    transform 0.18s ease,
    box-shadow 0.2s ease,
    filter 0.2s ease;
}

.submit::before {
  content: '';
  position: absolute;
  inset: 0;
  background: linear-gradient(110deg, transparent 24%, rgba(255, 255, 255, 0.35) 44%, transparent 62%);
  transform: translateX(-120%);
  transition: transform 0.7s ease;
}

.submit:hover:not(:disabled) {
  filter: brightness(1.06);
  transform: translateY(-1px);
  box-shadow:
    0 22px 38px -14px rgba(255, 122, 69, 0.92),
    inset 0 1px 0 rgba(255, 255, 255, 0.42);
}

.submit:hover:not(:disabled)::before {
  transform: translateX(120%);
}

.submit:active:not(:disabled) {
  transform: translateY(0);
}

.submit:disabled {
  opacity: 0.72;
  cursor: not-allowed;
}

.submit svg {
  width: 16px;
  height: 16px;
  transition: transform 0.2s ease;
}

.submit:hover:not(:disabled) svg {
  transform: translateX(3px);
}

.submit:focus-visible {
  outline: 2px solid #ffb079;
  outline-offset: 3px;
}

.spinner {
  width: 14px;
  height: 14px;
  border-radius: 50%;
  border: 2px solid rgba(26, 12, 6, 0.28);
  border-top-color: #1a0c06;
  animation: spin 0.7s linear infinite;
}

/* 演示账号 */
.demo-block {
  margin-top: clamp(10px, 1.8vh, 16px);
  padding-top: clamp(9px, 1.6vh, 14px);
  border-top: 1px solid rgba(255, 205, 170, 0.09);
}

.demo-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  margin-bottom: 7px;
}

.demo-title {
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.12em;
  color: rgba(243, 228, 214, 0.68);
}

.demo-hint {
  font-size: 10px;
  letter-spacing: 0.04em;
  color: rgba(247, 235, 223, 0.34);
}

.demo-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 7px;
}

.demo-account {
  display: flex;
  align-items: center;
  gap: 8px;
  min-height: 42px;
  padding: 6px 8px;
  border: 1px solid rgba(255, 205, 165, 0.1);
  border-radius: 10px;
  background: rgba(255, 240, 225, 0.028);
  text-align: left;
  cursor: pointer;
  transition:
    border-color 0.16s ease,
    background 0.16s ease,
    transform 0.16s ease;
}

.demo-account:hover {
  border-color: rgba(255, 160, 105, 0.38);
  background: rgba(255, 122, 69, 0.07);
  transform: translateY(-1px);
}

.demo-account.active {
  border-color: rgba(255, 138, 76, 0.72);
  background: rgba(255, 122, 69, 0.11);
  box-shadow: 0 0 0 2px rgba(255, 122, 69, 0.08);
}

.demo-account:focus-visible {
  outline: 2px solid var(--ember-500);
  outline-offset: 2px;
}

.demo-glyph {
  display: grid;
  place-items: center;
  width: 24px;
  height: 24px;
  flex: none;
  border-radius: 7px;
  background: rgba(255, 122, 69, 0.12);
  border: 1px solid rgba(255, 160, 105, 0.14);
  font-family: var(--app-font-family);
  font-size: 10.5px;
  font-weight: 700;
  letter-spacing: -0.02em;
  color: #ffae78;
}

.demo-meta {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  flex: 1;
}

.demo-meta b {
  font-size: 11px;
  font-weight: 600;
  color: #f1e0cf;
  white-space: nowrap;
  letter-spacing: 0.01em;
}

.demo-meta small {
  font-family: var(--app-font-mono);
  font-size: 9.5px;
  color: rgba(247, 235, 223, 0.4);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.demo-check {
  display: grid;
  place-items: center;
  flex: none;
  width: 15px;
  height: 15px;
  border-radius: 50%;
  border: 1px solid rgba(255, 205, 165, 0.22);
  color: transparent;
  transition:
    background 0.16s ease,
    border-color 0.16s ease,
    color 0.16s ease;
}

.demo-check svg {
  width: 9px;
  height: 9px;
}

.demo-account.active .demo-check {
  background: linear-gradient(135deg, #ffa25f, #ff6a35);
  border-color: transparent;
  color: #1a0c06;
}

.card-foot {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  margin-top: clamp(9px, 1.5vh, 14px);
  padding-top: clamp(8px, 1.4vh, 12px);
  border-top: 1px solid rgba(255, 205, 170, 0.07);
  font-size: 10px;
  letter-spacing: 0.03em;
  color: rgba(247, 235, 223, 0.34);
  white-space: nowrap;
}

.card-foot svg {
  width: 12px;
  height: 12px;
  flex: none;
}

@keyframes rise-in {
  from {
    opacity: 0;
    transform: translateY(14px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}

/* ============ 高度压缩（短屏笔记本） ============ */
@media (max-height: 720px) and (min-width: 901px) {
  .login-stage {
    padding-top: 14px;
    padding-bottom: 12px;
  }

  .login-top {
    padding-bottom: 10px;
  }

  .login-main {
    padding: 10px 0;
  }

  .hero-eyebrow {
    margin-bottom: 13px;
  }

  .login-hero h1 {
    font-size: clamp(32px, 3.7vw, 48px);
  }

  .hero-lede {
    margin-top: 12px;
    font-size: 13px;
    line-height: 1.7;
  }

  .pillars {
    margin-top: 18px;
    padding-top: 14px;
    gap: 12px 22px;
  }

  .pillars small {
    display: none;
  }

  .login-card {
    padding: 16px 26px 14px;
  }

  .card-brand {
    flex-direction: row;
    justify-content: center;
    gap: 10px;
    margin-bottom: 8px;
  }

  .card-emblem {
    width: 32px;
    height: 32px;
    font-size: 17px;
  }

  .card-brand-text {
    text-align: left;
  }

  .card-brand-text strong {
    font-size: 16px;
  }

  .card-brand-text small {
    font-size: 7px;
  }

  .card-heading {
    margin-bottom: 8px;
  }

  .card-heading h2 {
    font-size: 23px;
  }

  .card-sub {
    display: none;
  }

  .login-form :deep(.el-form-item) {
    margin-bottom: 8px;
  }

  .login-form :deep(.el-input) {
    --el-input-height: 40px;
  }

  .login-form :deep(.el-input__wrapper) {
    min-height: 40px;
  }

  .login-form :deep(.el-input__inner) {
    height: 38px;
  }

  .login-form :deep(.el-form-item__label) {
    font-size: 11px;
    padding-bottom: 2px !important;
  }

  .submit {
    height: 42px;
    margin-top: 2px;
  }

  .demo-block {
    margin-top: 8px;
    padding-top: 8px;
  }

  .demo-account {
    min-height: 36px;
    padding: 4px 7px;
  }

  .demo-glyph {
    width: 21px;
    height: 21px;
  }

  .card-foot {
    margin-top: 7px;
    padding-top: 7px;
  }
}

@media (max-height: 600px) and (min-width: 901px) {
  .hero-lede,
  .pillars {
    display: none;
  }

  .login-hero h1 {
    font-size: clamp(30px, 3.3vw, 42px);
  }

  .card-foot {
    display: none;
  }

  .demo-head {
    margin-bottom: 5px;
  }
}

/* ============ 平板 / 移动端 ============ */
@media (max-width: 1100px) {
  .login-main {
    grid-template-columns: minmax(0, 1fr) minmax(356px, 400px);
    gap: 30px;
  }

  .pillars {
    gap: 14px 18px;
  }
}

@media (max-width: 900px) {
  .login-page {
    height: 100dvh;
    overflow-y: auto;
    overflow-x: hidden;
    scrollbar-width: none;
    -ms-overflow-style: none;
    -webkit-overflow-scrolling: touch;
  }

  .login-page::-webkit-scrollbar {
    width: 0;
    height: 0;
    display: none;
  }

  .login-bg {
    position: fixed;
  }

  .bg-glyph {
    font-size: 420px;
    bottom: -0.22em;
    left: -0.18em;
    color: rgba(255, 238, 222, 0.028);
  }

  .bg-grid {
    background-size: 60px 60px;
    mask-image: radial-gradient(ellipse at 40% 12%, #000, transparent 68%);
    -webkit-mask-image: radial-gradient(ellipse at 40% 12%, #000, transparent 68%);
  }

  .login-stage {
    height: auto;
    min-height: 100%;
    max-width: 560px;
    padding: 16px 16px 22px;
  }

  .login-top {
    padding-bottom: 12px;
    margin-bottom: 16px;
  }

  .brand-mark {
    width: 30px;
    height: 30px;
    border-radius: 9px;
    font-size: 16px;
  }

  .brand-text strong {
    font-size: 15px;
  }

  .env-chip {
    padding: 5px 10px;
    font-size: 9.5px;
  }

  .login-main {
    display: flex;
    flex-direction: column;
    align-items: stretch;
    gap: 18px;
    padding: 0;
  }

  .login-hero {
    text-align: left;
  }

  .hero-eyebrow {
    margin-bottom: 10px;
    font-size: 10px;
  }

  .login-hero h1 {
    font-size: clamp(28px, 7.6vw, 36px);
    line-height: 1.24;
  }

  .hero-lede,
  .pillars {
    display: none;
  }

  .login-right {
    justify-content: center;
  }

  .login-card {
    max-width: none;
    width: 100%;
    padding: 22px 18px 16px;
    border-radius: 22px;
  }

  .card-brand {
    flex-direction: row;
    justify-content: center;
    gap: 10px;
    margin-bottom: 12px;
  }

  .card-emblem {
    width: 34px;
    height: 34px;
    font-size: 18px;
  }

  .card-brand-text {
    text-align: left;
  }

  .card-brand-text strong {
    font-size: 17px;
  }

  .card-brand-text small {
    font-size: 7px;
  }

  .card-heading {
    margin-bottom: 12px;
  }

  .card-heading h2 {
    font-size: 25px;
  }

  .card-sub {
    font-size: 11px;
    margin-top: 4px;
  }

  .login-form :deep(.el-form-item) {
    margin-bottom: 10px;
  }

  .login-form :deep(.el-form-item__label) {
    padding-bottom: 4px !important;
  }

  .login-form :deep(.el-input) {
    --el-input-height: 46px;
  }

  .login-form :deep(.el-input__wrapper) {
    min-height: 46px;
  }

  .login-form :deep(.el-input__inner) {
    height: 44px;
    font-size: 15px;
  }

  .submit {
    height: 48px;
    margin-top: 4px;
    font-size: 14px;
  }

  .demo-block {
    margin-top: 13px;
    padding-top: 11px;
  }

  .demo-account {
    min-height: 44px;
    padding: 6px 8px;
  }

  .demo-meta b {
    font-size: 11.5px;
  }

  .demo-meta small {
    font-size: 9.5px;
  }

  .card-foot {
    margin-top: 11px;
    padding-top: 10px;
    font-size: 9.5px;
  }
}

@media (max-width: 360px) {
  .login-stage {
    padding: 12px 12px 18px;
  }

  .login-card {
    padding: 18px 14px 14px;
  }

  .demo-account {
    gap: 6px;
    padding: 5px 6px;
  }

  .demo-glyph {
    width: 21px;
    height: 21px;
    font-size: 9px;
  }

  .demo-meta b {
    font-size: 10.5px;
  }

  .demo-meta small {
    font-size: 9px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .login-hero,
  .login-card {
    animation: none;
  }

  .submit,
  .submit::before,
  .submit svg,
  .demo-account {
    transition: none;
  }
}
</style>
