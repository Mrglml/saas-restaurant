<template>
  <div class="login-page">
    <section class="login-hero" aria-label="食刻云品牌介绍">
      <div class="hero-top">
        <div class="brand">
          <div class="brand-mark" aria-hidden="true"><span>食</span></div>
          <div class="brand-text">
            <strong>食刻云</strong>
            <small>RESTAURANT CLOUD</small>
          </div>
        </div>
        <span class="hero-edition">连锁餐饮 · 运营中枢</span>
      </div>

      <div class="hero-copy">
        <p class="eyebrow"><span class="eyebrow-dash"></span> RESTAURANT OPERATING SYSTEM</p>
        <h1>把总部的策略，<br /><em>落到每一家门店。</em></h1>
        <p class="lede">会员规则、商品铺货、统一营销与交易履约，在一套系统里完成闭环。让连锁总部看得清，也让每家门店跑得动。</p>

        <ul class="hero-points" aria-label="核心能力">
          <li>
            <span class="idx">01</span>
            <b>规则一脉相承</b>
            <small>7 项会员规则稀疏继承，强制下发可追溯</small>
          </li>
          <li>
            <span class="idx">02</span>
            <b>营销一体编排</b>
            <small>61 类活动统一承载，券 / 秒杀 / 拼团 / 精准营销</small>
          </li>
          <li>
            <span class="idx">03</span>
            <b>交易全程确定</b>
            <small>8 步计价、幂等下单、部分退款与奖励追回</small>
          </li>
        </ul>
      </div>

      <footer class="hero-foot">
        <div class="proof-row">
          <div class="proof"><b>10</b><span>微服务</span></div>
          <div class="proof"><b>61</b><span>活动类型</span></div>
          <div class="proof"><b>8</b><span>步计价引擎</span></div>
          <div class="proof"><b>397</b><span>自动化测试</span></div>
        </div>
        <span class="hero-sign">EST. 2026 · HANGZHOU</span>
      </footer>

      <span class="hero-watermark" aria-hidden="true">食</span>
      <span class="hero-ring ring-a" aria-hidden="true"></span>
      <span class="hero-ring ring-b" aria-hidden="true"></span>
    </section>

    <section class="login-right">
      <div class="panel-top">
        <span class="panel-caption">MERCHANT CONSOLE</span>
        <span class="env-chip"><i></i> 演示环境 · V2.0</span>
      </div>

      <div class="form-wrap">
        <p class="form-eyebrow">WELCOME BACK</p>
        <h2>欢迎回来<span class="title-dot">.</span></h2>
        <p class="sub">登录食刻云商家后台，继续今天的运营。</p>

        <el-form
          ref="formRef"
          :model="form"
          :rules="rules"
          label-position="top"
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
            <span>{{ loading ? '正在进入后台' : '登录并进入后台' }}</span>
            <svg v-if="!loading" viewBox="0 0 20 20" fill="none" aria-hidden="true">
              <path d="M4 10h11M11 5.5 15.5 10 11 14.5" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" />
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
              <span class="demo-meta">
                <span class="demo-role">{{ acc.role }}</span>
                <span class="demo-user">{{ acc.username }}</span>
              </span>
              <span class="demo-check" aria-hidden="true">
                <svg viewBox="0 0 12 12" fill="none">
                  <path d="M2 6.2 4.8 9 10 3.2" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
                </svg>
              </span>
            </button>
          </div>
        </div>
      </div>

      <div class="panel-foot">
        <span>© 2026 食刻云 · 餐饮 SaaS 商家运营后台</span>
        <span class="foot-dot"></span>
        <span>会话仅保存在当前标签页</span>
      </div>
    </section>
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
  { role: '连锁管理员', username: 'chain_admin' },
  { role: '品牌管理员', username: 'brand_admin' },
  { role: '店长 · 101 店', username: 'store_mgr_101' },
  { role: '店长 · 102 店', username: 'store_mgr_102' }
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
  --ink-950: #120d0b;
  --ink-900: #1a1210;
  --ink-800: #241812;
  --ember-700: #a33a25;
  --ember-600: #c2452d;
  --ember-500: #d95a35;
  --ember-400: #f07a4b;
  --cream-50: #fbf7f1;
  --cream-100: #f5eee4;
  --cream-200: #ebe1d4;
  --paper-ink: #1f1712;
  --paper-muted: #7a6a5e;
  --display-font: 'Noto Serif SC', 'Source Han Serif SC', 'Songti SC', 'STSong', 'SimSun', serif;

  position: relative;
  display: grid;
  grid-template-columns: minmax(0, 1.12fr) minmax(430px, 0.88fr);
  min-height: 100vh;
  background: var(--cream-100);
  color: var(--paper-ink);
}

.login-page button,
.login-page input {
  font-family: inherit;
}

/* ============ 左侧品牌叙事区 ============ */
.login-hero {
  position: relative;
  isolation: isolate;
  overflow: hidden;
  display: flex;
  flex-direction: column;
  padding: clamp(28px, 4.2vw, 52px) clamp(28px, 5vw, 76px) clamp(26px, 3.6vw, 44px);
  color: #fff7f0;
  background:
    radial-gradient(920px 560px at 94% -8%, rgba(255, 130, 72, 0.3), transparent 62%),
    radial-gradient(760px 620px at -8% 104%, rgba(194, 69, 45, 0.4), transparent 64%),
    linear-gradient(152deg, #120d0b 0%, #1d1410 46%, #2c1811 100%);
}

.login-hero::before {
  content: '';
  position: absolute;
  inset: 0;
  z-index: -2;
  pointer-events: none;
  opacity: 0.55;
  mix-blend-mode: soft-light;
  background-image: url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='160' height='160'%3E%3Cfilter id='n'%3E%3CfeTurbulence type='fractalNoise' baseFrequency='.85' numOctaves='2' stitchTiles='stitch'/%3E%3C/filter%3E%3Crect width='100%25' height='100%25' filter='url(%23n)' opacity='.55'/%3E%3C/svg%3E");
}

.login-hero::after {
  content: '';
  position: absolute;
  inset: 0;
  z-index: -2;
  pointer-events: none;
  background-image:
    linear-gradient(rgba(255, 244, 234, 0.04) 1px, transparent 1px),
    linear-gradient(90deg, rgba(255, 244, 234, 0.04) 1px, transparent 1px);
  background-size: 72px 72px;
  mask-image: radial-gradient(ellipse at 28% 18%, #000 0%, transparent 72%);
  -webkit-mask-image: radial-gradient(ellipse at 28% 18%, #000 0%, transparent 72%);
}

.hero-top {
  position: relative;
  z-index: 2;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}

.brand {
  display: flex;
  align-items: center;
  gap: 12px;
}

.brand-mark {
  position: relative;
  display: grid;
  place-items: center;
  width: 42px;
  height: 42px;
  flex: none;
  border-radius: 13px;
  color: #fffaf6;
  font-family: var(--display-font);
  font-size: 22px;
  font-weight: 700;
  line-height: 1;
  background: linear-gradient(140deg, #ff9a63 0%, #e65c32 45%, #c2452d 100%);
  box-shadow:
    0 12px 28px rgba(194, 69, 45, 0.42),
    inset 0 1px 0 rgba(255, 255, 255, 0.45);
}

.brand-mark::after {
  content: '';
  position: absolute;
  inset: 3px;
  border-radius: 10px;
  border: 1px solid rgba(255, 255, 255, 0.18);
  pointer-events: none;
}

.brand-text {
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.brand-text strong {
  font-size: 17px;
  font-weight: 700;
  line-height: 1.1;
  letter-spacing: 0.16em;
  color: #fff8f2;
}

.brand-text small {
  font-size: 8.5px;
  font-weight: 600;
  line-height: 1;
  letter-spacing: 0.3em;
  color: rgba(255, 236, 225, 0.52);
}

.hero-edition {
  padding: 7px 13px;
  border-radius: 999px;
  border: 1px solid rgba(255, 236, 225, 0.16);
  background: rgba(255, 236, 225, 0.04);
  backdrop-filter: blur(8px);
  font-size: 10.5px;
  letter-spacing: 0.16em;
  color: rgba(255, 240, 230, 0.62);
  white-space: nowrap;
}

.hero-copy {
  position: relative;
  z-index: 2;
  max-width: 640px;
  margin-top: clamp(40px, 8.5vh, 96px);
  animation: rise-in 0.8s cubic-bezier(0.22, 0.61, 0.36, 1) both;
}

.eyebrow {
  display: flex;
  align-items: center;
  gap: 12px;
  margin: 0 0 24px;
  font-size: 10.5px;
  font-weight: 600;
  letter-spacing: 0.28em;
  color: #f3a57e;
}

.eyebrow-dash {
  width: 36px;
  height: 1px;
  background: linear-gradient(90deg, #ff8a5b, transparent);
}

.hero-copy h1 {
  margin: 0;
  font-family: var(--display-font);
  font-size: clamp(40px, 5.1vw, 72px);
  font-weight: 600;
  line-height: 1.16;
  letter-spacing: 0.01em;
  color: #fff8f2;
  text-wrap: balance;
}

.hero-copy h1 em {
  font-style: normal;
  background: linear-gradient(100deg, #ffe2c6 0%, #ffb384 38%, #ff7b4a 100%);
  -webkit-background-clip: text;
  background-clip: text;
  -webkit-text-fill-color: transparent;
  color: transparent;
}

.lede {
  max-width: 500px;
  margin: 26px 0 0;
  font-size: 14.5px;
  line-height: 1.95;
  letter-spacing: 0.02em;
  color: rgba(255, 240, 230, 0.64);
}

.hero-points {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 22px;
  margin: 36px 0 0;
  padding: 24px 0 0;
  border-top: 1px solid rgba(255, 236, 225, 0.12);
  list-style: none;
}

.hero-points li {
  display: flex;
  flex-direction: column;
  gap: 7px;
  min-width: 0;
}

.hero-points .idx {
  font-family: var(--app-font-mono);
  font-size: 10px;
  letter-spacing: 0.18em;
  color: #f08a5f;
}

.hero-points b {
  font-size: 13px;
  font-weight: 600;
  letter-spacing: 0.03em;
  color: #fff5ee;
}

.hero-points small {
  font-size: 11.5px;
  line-height: 1.7;
  color: rgba(255, 236, 225, 0.5);
}

.hero-foot {
  position: relative;
  z-index: 2;
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 24px;
  margin-top: auto;
  padding-top: 30px;
}

.proof-row {
  display: flex;
  gap: clamp(18px, 3vw, 44px);
}

.proof {
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.proof b {
  font-family: var(--display-font);
  font-size: 28px;
  font-weight: 600;
  line-height: 1;
  color: #fff4e9;
  font-variant-numeric: tabular-nums;
}

.proof span {
  font-size: 10px;
  letter-spacing: 0.14em;
  color: rgba(255, 236, 225, 0.46);
}

.hero-sign {
  font-size: 9px;
  letter-spacing: 0.22em;
  color: rgba(255, 236, 225, 0.32);
  white-space: nowrap;
}

.hero-watermark {
  position: absolute;
  right: -0.08em;
  bottom: -0.26em;
  z-index: -1;
  font-family: var(--display-font);
  font-size: clamp(300px, 36vw, 560px);
  font-weight: 700;
  line-height: 1;
  color: rgba(255, 239, 227, 0.04);
  pointer-events: none;
  user-select: none;
}

.hero-ring {
  position: absolute;
  z-index: -1;
  border-radius: 50%;
  border: 1px solid rgba(255, 224, 200, 0.12);
  pointer-events: none;
}

.ring-a {
  top: -190px;
  right: -170px;
  width: 520px;
  height: 520px;
}

.ring-b {
  top: 82px;
  right: 64px;
  width: 320px;
  height: 320px;
  border-color: rgba(255, 224, 200, 0.07);
}

/* ============ 右侧登录区 ============ */
.login-right {
  position: relative;
  display: flex;
  flex-direction: column;
  min-width: 0;
  padding: clamp(26px, 3vw, 40px) clamp(26px, 4.4vw, 64px) 24px;
  background:
    radial-gradient(640px 440px at 108% -10%, rgba(255, 255, 255, 0.92), transparent 62%),
    radial-gradient(520px 420px at -12% 112%, rgba(255, 239, 225, 0.8), transparent 60%),
    linear-gradient(180deg, #f8f3ec 0%, #f1e9de 100%);
}

.login-right::before {
  content: '';
  position: absolute;
  inset: 0;
  pointer-events: none;
  opacity: 0.35;
  mix-blend-mode: multiply;
  background-image: url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='140' height='140'%3E%3Cfilter id='n'%3E%3CfeTurbulence type='fractalNoise' baseFrequency='.9' numOctaves='2' stitchTiles='stitch'/%3E%3C/filter%3E%3Crect width='100%25' height='100%25' filter='url(%23n)' opacity='.3'/%3E%3C/svg%3E");
}

.panel-top {
  position: relative;
  z-index: 1;
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  min-height: 34px;
}

.panel-caption {
  font-size: 9.5px;
  font-weight: 600;
  letter-spacing: 0.24em;
  color: #a89484;
  white-space: nowrap;
}

.env-chip {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 7px 12px;
  border-radius: 999px;
  border: 1px solid rgba(60, 40, 25, 0.1);
  background: rgba(255, 255, 255, 0.55);
  font-size: 10.5px;
  letter-spacing: 0.1em;
  color: #856a58;
  white-space: nowrap;
}

.env-chip i {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #e0603a;
  box-shadow: 0 0 0 3px rgba(224, 96, 58, 0.14);
}

.form-wrap {
  position: relative;
  z-index: 1;
  width: 100%;
  max-width: 392px;
  margin: auto;
  padding: 22px 0 18px;
  animation: rise-in 0.75s 0.06s cubic-bezier(0.22, 0.61, 0.36, 1) both;
}

.form-eyebrow {
  margin: 0 0 12px;
  font-size: 10px;
  font-weight: 700;
  letter-spacing: 0.3em;
  color: #b07a61;
}

.form-wrap h2 {
  margin: 0;
  font-family: var(--display-font);
  font-size: clamp(34px, 3.1vw, 44px);
  font-weight: 600;
  line-height: 1.15;
  letter-spacing: 0.02em;
  color: var(--paper-ink);
}

.title-dot {
  color: var(--ember-600);
}

.sub {
  margin: 12px 0 26px;
  font-size: 13px;
  line-height: 1.7;
  color: var(--paper-muted);
}

/* 表单控件精修（Element Plus 变量覆盖 + scoped deep） */
.login-form :deep(.el-form-item) {
  margin-bottom: 17px;
}

.login-form :deep(.el-form-item__label) {
  height: auto;
  padding-bottom: 8px !important;
  line-height: 1.4;
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.06em;
  color: #4c3b30;
}

.login-form :deep(.el-input) {
  --el-input-height: 52px;
  font-size: 14px;
}

.login-form :deep(.el-input__wrapper) {
  min-height: 52px;
  padding: 0 15px;
  border-radius: 14px;
  background: rgba(255, 252, 247, 0.78);
  box-shadow:
    0 0 0 1px rgba(49, 32, 20, 0.12) inset,
    0 1px 0 rgba(255, 255, 255, 0.8);
  transition:
    box-shadow 0.2s ease,
    background 0.2s ease;
}

.login-form :deep(.el-input__wrapper:hover) {
  box-shadow:
    0 0 0 1px rgba(49, 32, 20, 0.24) inset,
    0 1px 0 rgba(255, 255, 255, 0.8);
}

.login-form :deep(.el-input__wrapper.is-focus) {
  background: #fffdf9;
  box-shadow:
    0 0 0 1.5px var(--ember-600) inset,
    0 0 0 5px rgba(194, 69, 45, 0.1);
}

.login-form :deep(.el-input__inner) {
  height: 50px;
  font-size: 14px;
  color: var(--paper-ink);
  letter-spacing: 0.01em;
}

.login-form :deep(.el-input__inner::placeholder) {
  font-size: 13px;
  color: #ad9c8c;
}

.login-form :deep(.el-input__inner:-webkit-autofill) {
  -webkit-box-shadow: 0 0 0 1000px #fffdf9 inset;
  -webkit-text-fill-color: var(--paper-ink);
}

.login-form :deep(.el-input__prefix) {
  margin-right: 2px;
  color: #b18b76;
}

.login-form :deep(.el-input__prefix-inner > :last-child) {
  margin-right: 8px;
}

.login-form :deep(.el-input__suffix) {
  color: #a08e7e;
}

.login-form :deep(.el-form-item.is-error .el-input__wrapper) {
  box-shadow: 0 0 0 1px #d1493b inset;
}

.login-form :deep(.el-form-item__error) {
  padding-top: 5px;
  font-size: 11px;
}

.submit {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
  width: 100%;
  height: 54px;
  margin-top: 8px;
  padding: 0 20px;
  overflow: hidden;
  border: 0;
  border-radius: 14px;
  background: var(--ink-900);
  color: #fff8f2;
  font-size: 14px;
  font-weight: 600;
  letter-spacing: 0.08em;
  cursor: pointer;
  box-shadow:
    0 14px 26px -14px rgba(27, 19, 16, 0.55),
    inset 0 1px 0 rgba(255, 255, 255, 0.12);
  transition:
    transform 0.2s ease,
    background 0.3s ease,
    box-shadow 0.25s ease;
}

.submit::before {
  content: '';
  position: absolute;
  inset: 0;
  background: linear-gradient(110deg, transparent 20%, rgba(255, 255, 255, 0.14) 40%, transparent 60%);
  transform: translateX(-120%);
  transition: transform 0.7s ease;
}

.submit:hover:not(:disabled) {
  background: linear-gradient(135deg, #c2452d, #a23a28);
  transform: translateY(-1px);
  box-shadow:
    0 18px 30px -14px rgba(162, 58, 40, 0.65),
    inset 0 1px 0 rgba(255, 255, 255, 0.18);
}

.submit:hover:not(:disabled)::before {
  transform: translateX(120%);
}

.submit:active:not(:disabled) {
  transform: translateY(0);
}

.submit:focus-visible {
  outline: 2px solid var(--ember-500);
  outline-offset: 3px;
}

.submit:disabled {
  opacity: 0.72;
  cursor: not-allowed;
}

.submit svg {
  width: 17px;
  height: 17px;
  transition: transform 0.2s ease;
}

.submit:hover:not(:disabled) svg {
  transform: translateX(3px);
}

.spinner {
  width: 15px;
  height: 15px;
  border-radius: 50%;
  border: 2px solid rgba(255, 248, 242, 0.35);
  border-top-color: #fff8f2;
  animation: spin 0.7s linear infinite;
}

/* 演示账号一键填入 */
.demo-block {
  margin-top: 24px;
  padding-top: 19px;
  border-top: 1px solid rgba(52, 35, 22, 0.1);
}

.demo-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  margin-bottom: 11px;
}

.demo-title {
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.08em;
  color: #4c3b30;
}

.demo-hint {
  font-size: 11px;
  letter-spacing: 0.03em;
  color: #a18f80;
}

.demo-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 9px;
}

.demo-account {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  min-height: 56px;
  padding: 9px 11px 9px 13px;
  border: 1px solid rgba(52, 35, 22, 0.11);
  border-radius: 12px;
  background: rgba(255, 252, 247, 0.55);
  text-align: left;
  cursor: pointer;
  transition:
    border-color 0.18s ease,
    background 0.18s ease,
    transform 0.18s ease,
    box-shadow 0.18s ease;
}

.demo-account:hover {
  background: #fffdf9;
  border-color: rgba(194, 69, 45, 0.42);
  transform: translateY(-1px);
  box-shadow: 0 8px 18px -12px rgba(60, 35, 20, 0.35);
}

.demo-account.active {
  background: #fffaf4;
  border-color: var(--ember-600);
  box-shadow: 0 0 0 3px rgba(194, 69, 45, 0.09);
}

.demo-account:focus-visible {
  outline: 2px solid var(--ember-600);
  outline-offset: 2px;
}

.demo-meta {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}

.demo-role {
  font-size: 11.5px;
  font-weight: 600;
  color: #3c2c22;
  white-space: nowrap;
}

.demo-user {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-family: var(--app-font-mono);
  font-size: 10.5px;
  color: #9a8676;
}

.demo-check {
  display: grid;
  place-items: center;
  flex: none;
  width: 20px;
  height: 20px;
  border-radius: 50%;
  border: 1px solid rgba(52, 35, 22, 0.16);
  background: rgba(255, 255, 255, 0.6);
  color: transparent;
  transition:
    background 0.18s ease,
    border-color 0.18s ease,
    color 0.18s ease;
}

.demo-account.active .demo-check {
  background: var(--ember-600);
  border-color: var(--ember-600);
  color: #fff;
}

.demo-check svg {
  width: 11px;
  height: 11px;
}

.panel-foot {
  position: relative;
  z-index: 1;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: auto;
  padding-top: 12px;
  font-size: 10.5px;
  letter-spacing: 0.03em;
  color: #a08d7d;
}

.foot-dot {
  width: 3px;
  height: 3px;
  border-radius: 50%;
  background: #c9b7a7;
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

@media (max-width: 1120px) {
  .login-page {
    grid-template-columns: minmax(0, 1fr) minmax(420px, 0.86fr);
  }

  .hero-points {
    gap: 16px;
  }

  .hero-sign {
    display: none;
  }
}

@media (max-width: 900px) {
  .login-page {
    grid-template-columns: 1fr;
    background: var(--cream-100);
  }

  .login-hero {
    padding: 22px 22px 46px;
    border-radius: 0;
  }

  .hero-top .brand-mark {
    width: 36px;
    height: 36px;
    border-radius: 11px;
    font-size: 19px;
  }

  .hero-top .brand-text strong {
    font-size: 15px;
  }

  .hero-edition {
    display: none;
  }

  .hero-copy {
    margin-top: 24px;
  }

  .eyebrow {
    gap: 9px;
    margin-bottom: 13px;
    font-size: 9.5px;
    letter-spacing: 0.2em;
  }

  .eyebrow-dash {
    width: 22px;
  }

  .hero-copy h1 {
    font-size: clamp(29px, 8.2vw, 38px);
    line-height: 1.24;
  }

  .lede,
  .hero-points,
  .hero-foot,
  .hero-watermark,
  .hero-ring {
    display: none;
  }

  .login-right {
    margin-top: -22px;
    padding: 20px 22px 22px;
    border-radius: 26px 26px 0 0;
    box-shadow: 0 -18px 40px rgba(10, 6, 4, 0.18);
  }

  .panel-top {
    min-height: 28px;
  }

  .panel-caption {
    font-size: 9px;
    letter-spacing: 0.2em;
  }

  .form-wrap {
    max-width: 460px;
    padding: 20px 0 12px;
  }

  .form-wrap h2 {
    font-size: 32px;
  }

  .sub {
    margin: 10px 0 22px;
  }

  .panel-foot {
    justify-content: center;
    padding-top: 16px;
  }
}

@media (max-width: 420px) {
  .login-hero {
    padding: 20px 20px 44px;
  }

  .login-right {
    padding: 18px 18px 20px;
  }

  .form-wrap {
    padding-top: 16px;
  }

  .login-form :deep(.el-input__inner) {
    font-size: 16px;
  }

  .demo-account {
    padding: 8px 8px 8px 11px;
  }

  .demo-role {
    font-size: 11px;
  }

  .demo-user {
    font-size: 10px;
  }
}

@media (max-height: 820px) and (min-width: 901px) {
  .hero-copy {
    margin-top: 34px;
  }

  .hero-copy h1 {
    font-size: clamp(38px, 4.4vw, 58px);
  }

  .lede {
    margin-top: 18px;
    font-size: 13.5px;
  }

  .hero-points {
    margin-top: 24px;
    padding-top: 18px;
  }

  .form-wrap {
    padding: 10px 0;
  }

  .sub {
    margin-bottom: 18px;
  }

  .login-form :deep(.el-form-item) {
    margin-bottom: 13px;
  }

  .demo-block {
    margin-top: 16px;
    padding-top: 14px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .hero-copy,
  .form-wrap {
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
