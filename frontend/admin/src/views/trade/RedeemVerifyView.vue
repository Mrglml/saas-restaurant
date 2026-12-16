<template>
  <div class="page">
    <div class="page-card redeem-card">
      <h3 class="title">核销码核销</h3>
      <p class="muted" style="margin-bottom: 16px">
        输入会员兑换 / 活动生成的核销码（RC 开头），选择核销门店后验证。核销码状态由 UNUSED 条件更新为 USED，重复核销或过期会返回错误。
      </p>
      <el-form label-width="100px" style="max-width: 560px">
        <el-form-item label="核销码">
          <el-input v-model="code" placeholder="如 RCV5XGMN4NNW" clearable @keyup.enter="verify" />
          <div class="form-tip">可在积分商城兑换接口或营销后台兑换记录中获取；演示环境可先在「优惠券」等模块观察券实例。</div>
        </el-form-item>
        <el-form-item label="核销门店">
          <el-select v-model="storeId" style="width: 100%" placeholder="选择门店">
            <el-option v-for="s in stores" :key="s.id" :label="`${s.name}（${s.id}）`" :value="s.id" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :loading="loading" @click="verify">确认核销</el-button>
          <el-button @click="reset">清空</el-button>
        </el-form-item>
      </el-form>

      <el-result v-if="result" :icon="result.ok ? 'success' : 'warning'" :title="result.title" :sub-title="result.subTitle">
        <template #extra>
          <pre v-if="result.detail" class="json-box" style="text-align: left">{{ result.detail }}</pre>
        </template>
      </el-result>
    </div>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { listStores } from '@/api/org'
import { verifyRedeemCode } from '@/api/trade'
import { errMsg } from '@/api/request'
import type { StoreVO } from '@/types'

const stores = ref<StoreVO[]>([])
const storeId = ref<number | undefined>(undefined)
const code = ref('')
const loading = ref(false)
const result = ref<{
  ok: boolean
  title: string
  subTitle?: string
  detail?: string
} | null>(null)

async function verify() {
  if (!code.value.trim()) {
    result.value = { ok: false, title: '请输入核销码' }
    return
  }
  loading.value = true
  result.value = null
  try {
    const r = await verifyRedeemCode(code.value.trim(), storeId.value)
    result.value = {
      ok: true,
      title: '核销成功',
      subTitle: `核销码状态：${(r as Record<string, unknown>).status || 'USED'}`,
      detail: JSON.stringify(r, null, 2)
    }
  } catch (e) {
    result.value = { ok: false, title: '核销失败', subTitle: errMsg(e), detail: undefined }
  } finally {
    loading.value = false
  }
}

function reset() {
  code.value = ''
  result.value = null
}

onMounted(async () => {
  try {
    stores.value = await listStores()
  } catch {
    stores.value = []
  }
  if (stores.value.length) {
    const preferred = stores.value.find((s) => s.id === 101) || stores.value[0]
    storeId.value = preferred.id
  }
})
</script>

<style scoped>
.redeem-card {
  min-height: 420px;
}
.title {
  margin: 0 0 6px;
  font-size: 16px;
}
</style>
