<template>
  <main class="login">
    <section class="scene">
      <div class="identity"><img src="/mark.svg" alt="" width="46" />食刻云<span>商家工作台</span></div>
      <div class="poster">
        <h1>好好开店，<br />用心做<span>每一餐</span>。</h1>
      </div>
      <img class="kitchen" src="@/assets/kitchen.webp" alt="" />
    </section>
    <section class="panel">
      <div class="access">
        <h2>欢迎回来</h2>
        <p>使用商家账号登录食刻云</p>
        <el-form ref="formRef" :model="form" :rules="rules" hide-required-asterisk label-position="top" size="large" @submit.prevent="submit">
          <el-form-item label="租户编码" prop="tenantCode">
            <el-input v-model.trim="form.tenantCode" :prefix-icon="OfficeBuilding" placeholder="请输入租户编码" autocomplete="organization" />
          </el-form-item>
          <el-form-item label="账号" prop="username">
            <el-input v-model.trim="form.username" :prefix-icon="User" placeholder="请输入用户名" autocomplete="username" />
          </el-form-item>
          <el-form-item label="密码" prop="password">
            <el-input v-model="form.password" :prefix-icon="Lock" type="password" show-password autocomplete="current-password" placeholder="请输入密码" />
          </el-form-item>
          <el-button native-type="submit" type="primary" :loading="loading">登录工作台<el-icon><Right /></el-icon></el-button>
        </el-form>
        <el-divider>选择演示账号</el-divider>
        <div class="demo">
          <button v-for="item in demoAccounts" :key="item.username" :class="{ chosen: form.username === item.username && form.tenantCode === 'weiduoduo' && form.password }" type="button" @click="fill(item.username)">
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
import { Lock, OfficeBuilding, User, Right } from '@element-plus/icons-vue'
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
.login {
  display:grid;
  grid-template-columns: 54% 46%;
  min-height:100dvh;
  background:white;
  padding:16px;
}
.scene {
  position:relative;
  display:flex;
  flex-direction:column;
  background:linear-gradient(145deg,#fff6e3,#ffebc9 64%);
  border-radius:24px;
  overflow:hidden;
}
.identity {
  position:absolute;
  top:clamp(28px,5vh,64px);
  left:7.5%;
  display:flex;
  align-items:center;
  gap:12px;
  font-size:25px;
  font-weight:800;
  letter-spacing:.08em;
}
.identity span { font-size:14px; font-weight:500; border-left:1px solid #6045244d; padding-left:14px; }
.poster { flex:1; display:flex; align-items:center; padding:100px 7.5% 24px; }
h1 { margin:0; font-size:clamp(38px,4.2vw,78px); line-height:1.32; letter-spacing:.035em; font-weight:850; }
h1 span { color:var(--app-primary); }
.kitchen { width:100%; display:block; margin-top:-1px; mask-image:linear-gradient(transparent,black 6%); }
.panel { display:grid; grid-template-columns:minmax(0,1fr); place-items:center; padding:34px 8%; }
.access { width:min(100%,390px); }
h2 { font-size:32px; margin:0; letter-spacing:.025em; }
p { font-size:14px; color:var(--app-text-muted); margin:10px 0 30px; }
.access :deep(.el-input__wrapper) { border-radius:11px; min-height:47px; }
.access :deep(.el-input__prefix) { font-size:17px; }
.access :deep(.el-form-item__label) { font-weight:600; color:var(--app-text); line-height:20px; }
.access .el-button { margin-top:4px; width:100%; height:48px; font-size:16px; border-radius:11px; box-shadow:0 5px 14px #e74e191f; }
.el-button .el-icon { margin-left:10px; }
.el-divider { margin:32px 0 22px; }
.access :deep(.el-divider__text) { font-size:12px; white-space:nowrap; color:var(--app-text-muted); }
.demo { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:10px; }
.demo button { display:flex; align-items:center; gap:10px; padding:9px 12px; background:white; color:var(--app-text-secondary); font-size:13px; border:1px solid var(--app-border); border-radius:10px; transition:.18s; }
.demo button:is(:hover,:focus-visible,.chosen) { border-color:var(--el-color-primary-light-5); background:#fff9f4; color:var(--app-primary-strong); }
b { width:26px; line-height:26px; color:#ac401a; background:#ffebdf; border-radius:8px; }
button:nth-child(n+3) b { background:#e2f3eb; color:#24735c; }
@media(max-width:850px) {
 .login { display:block; padding:0; }
 .scene { height:clamp(104px,30vw,168px); border-radius:0; justify-content:center; }
 .identity { position:static; padding-left:6%; font-size:20px; gap:8px; }
 .identity img { width:34px; }
 .kitchen { position:absolute; width:min(68%,390px); right:-4%; bottom:0; mask-image:linear-gradient(90deg,transparent,black 21%); }
 .poster,.identity span { display:none; }
 .panel { padding:28px 6%; }
 h2 { font-size:25px; }
 p { margin:6px 0 22px; }
 .demo button { padding:8px; gap:6px; font-size:12px; }
 .el-divider { margin:28px 0 20px; }
}
</style>
