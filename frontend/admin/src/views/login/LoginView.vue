<template>
  <main class="login">
    <section class="scene">
      <div class="identity"><img src="/mark.svg" alt="" width="44" />食刻云</div>
      <div class="poster">
        <h1>好好开店，<br />用心做每一餐。</h1>
        <img src="@/assets/storefront.svg" alt="" />
      </div>
      <small>食刻云 · 餐饮管理系统</small>
    </section>
    <section class="panel">
      <div class="access">
        <h2>欢迎回来</h2>
        <p>登录食刻云商家工作台</p>
        <el-form ref="formRef" :model="form" :rules="rules" label-position="top" size="large" @submit.prevent="submit">
          <el-form-item label="租户编码" prop="tenantCode">
            <el-input v-model.trim="form.tenantCode" :prefix-icon="OfficeBuilding" placeholder="请输入租户编码" autocomplete="organization" />
          </el-form-item>
          <el-form-item label="账号" prop="username">
            <el-input v-model.trim="form.username" :prefix-icon="User" placeholder="请输入用户名" autocomplete="username" />
          </el-form-item>
          <el-form-item label="密码" prop="password">
            <el-input v-model="form.password" :prefix-icon="Lock" type="password" show-password autocomplete="current-password" placeholder="请输入密码" />
          </el-form-item>
          <el-button native-type="submit" type="primary" :loading="loading">登录工作台</el-button>
        </el-form>
        <el-divider>选择演示账号自动填入</el-divider>
        <div class="demo">
          <button v-for="item in demoAccounts" :key="item.username" type="button" @click="fill(item.username)">
            <b>{{ item.glyph }}</b>{{ item.role }}
          </button>
        </div>
      </div>
    </section>
  </main>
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
.login { display:grid; grid-template-columns: 54% 46%; min-height:100dvh; background:white; }
.scene { background:linear-gradient(145deg,#fff6d9,#f7f4da 48%,#cde9cf); display:flex; flex-direction:column; justify-content:space-between; padding:5vh 4vw; color:#104d3e; }
.identity { display:flex; align-items:center; gap:12px; font-size:24px; font-weight:800; letter-spacing:2px; }
.poster { margin: 4vh 0; }
.poster img { width:100%; display:block; margin-top:-3%; }
h1 { margin:0 0 0 6%; font: bold clamp(34px,3.75vw,68px)/1.35 var(--app-font-display); letter-spacing:.04em; color:inherit; }
small { font-size:12px; letter-spacing:.12em; }
.panel { display:grid; place-items:center; padding:40px 7%; }
.access { width:min(100%,384px); min-width:0; }
h2 { font-size:32px; margin:0; letter-spacing:.04em; }
p { font-size:15px; color:var(--app-text-muted); margin:10px 0 32px; }
.access :deep(.el-input__wrapper) { border-radius:11px; min-height:48px; }
.access :deep(.el-form-item__label) { font-weight:600; line-height:20px; }
.access .el-button { margin-top:6px; width:100%; height:48px; font-size:16px; border-radius:11px; }
.el-divider { margin:36px 0 24px; }
.access :deep(.el-divider__text) { font-size:12px; white-space:nowrap; color:var(--app-text-muted); }
.demo { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:10px; }
.demo button { display:flex; align-items:center; gap:10px; padding:10px; background:white; color:var(--app-text-secondary); font-size:13px; border:1px solid var(--app-border); border-radius:10px; }
.demo button:hover, .demo button:focus-visible { border-color:var(--app-primary); background:var(--app-surface-alt); }
b { width:26px; line-height:26px; color:var(--app-primary); background:#e4f2e9; border-radius:8px; }
button:nth-child(n+3) b { background:#fff1d7; color:#894616; }
@media(max-width:800px) {
 .login { display:block; }
 .scene { height:clamp(128px,38vw,190px); padding:24px 6%; position:relative; justify-content:center; }
 .identity { font-size:20px; gap:8px; }
 .identity img { width:36px; }
 .poster { position:absolute; width:min(58%,330px); right:2%; bottom:4%; margin:0; }
 h1,small { display:none; }
 .panel { padding:26px 6%; }
 h2 { font-size:25px; }
 p { margin:6px 0 20px; font-size:14px; }
 .demo button { padding:8px; gap:6px; font-size:12px; }
 .el-divider { margin:28px 0 20px; }
}
</style>
