<template>
  <div class="page">
    <div class="page-card">
      <div class="page-head">
        <div>
          <h3 class="title">桌台与点餐码</h3>
          <p class="muted desc">
            为门店每张桌台生成专属二维码，顾客扫码即进入 C 端 H5 自助点餐（堂食下单、模拟支付、会员入会）。
            停用或重置二维码后旧桌贴立即失效。
          </p>
        </div>
        <el-button v-if="canWrite" type="primary" @click="openCreate">新增桌台</el-button>
      </div>

      <div class="toolbar">
        <el-select v-model="query.storeId" placeholder="全部门店" clearable filterable style="width: 190px" @change="search">
          <el-option v-for="s in stores" :key="s.id" :label="s.name" :value="s.id" />
        </el-select>
        <el-input
          v-model="query.keyword"
          placeholder="桌号 / 名称"
          clearable
          style="width: 180px"
          @keyup.enter="search"
          @clear="search"
        />
        <el-select v-model="query.status" placeholder="全部状态" clearable style="width: 130px" @change="search">
          <el-option label="启用" :value="1" />
          <el-option label="停用" :value="0" />
        </el-select>
        <el-button type="primary" @click="search">查询</el-button>
        <el-button @click="reset">重置</el-button>
        <div class="spacer" />
        <span class="muted">共 {{ list.length }} 张桌台（按数据范围收敛）</span>
      </div>

      <el-table :data="list" v-loading="loading" border stripe>
        <el-table-column label="桌号" width="130">
          <template #default="{ row }">
            <span class="table-badge">{{ row.tableNo }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="name" label="桌台名称" min-width="150" />
        <el-table-column label="所属门店" min-width="170">
          <template #default="{ row }">{{ storeName(row.storeId) }}</template>
        </el-table-column>
        <el-table-column label="座位数" width="90" align="center">
          <template #default="{ row }">{{ row.capacity ?? '-' }} 座</template>
        </el-table-column>
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <el-tag size="small" :type="row.status === 1 ? 'success' : 'info'">
              {{ row.status === 1 ? '启用' : '停用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="点餐码" width="130">
          <template #default="{ row }">
            <el-button link type="primary" @click="showQr(row)">查看二维码</el-button>
          </template>
        </el-table-column>
        <el-table-column prop="updatedAt" label="更新时间" width="170" />
        <el-table-column v-if="canWrite" label="操作" width="270" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
            <el-button link :type="row.status === 1 ? 'warning' : 'success'" @click="toggleStatus(row)">
              {{ row.status === 1 ? '停用' : '启用' }}
            </el-button>
            <el-button link type="primary" @click="resetQr(row)">重置二维码</el-button>
            <el-button link type="danger" @click="removeTable(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <!-- 新增 / 编辑桌台 -->
    <el-dialog v-model="formVisible" :title="editingId ? '编辑桌台' : '新增桌台'" width="460px">
      <el-form label-width="86px">
        <el-form-item label="所属门店" required>
          <el-select v-model="form.storeId" placeholder="选择门店" style="width: 100%" :disabled="!!editingId">
            <el-option v-for="s in stores" :key="s.id" :label="`${s.name}（${s.id}）`" :value="s.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="桌号" required>
          <el-input v-model="form.tableNo" placeholder="如 A01、大厅 3 号桌" maxlength="32" show-word-limit />
        </el-form-item>
        <el-form-item label="桌台名称">
          <el-input v-model="form.name" placeholder="选填，默认同桌号" maxlength="64" />
        </el-form-item>
        <el-form-item label="座位数">
          <el-input-number v-model="form.capacity" :min="1" :max="99" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="formVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submitForm">保存</el-button>
      </template>
    </el-dialog>

    <!-- 点餐二维码 -->
    <el-dialog v-model="qrVisible" title="桌台点餐二维码" width="420px" @opened="renderQr">
      <div v-if="qrTable" class="qr-box">
        <div class="qr-head">
          <div class="qr-table">{{ qrTable.tableNo }}</div>
          <div class="muted">{{ qrTable.name || qrTable.tableNo }} · {{ storeName(qrTable.storeId) }}</div>
        </div>
        <div class="qr-img-wrap">
          <img v-if="qrDataUrl" :src="qrDataUrl" alt="桌台点餐二维码" class="qr-img" />
          <div v-else class="qr-loading muted">二维码生成中…</div>
        </div>
        <div class="qr-tip">微信 / 手机相机扫码，直接进入本桌点餐页</div>
        <el-input :model-value="qrUrl" readonly size="small" class="qr-url" />
        <div class="qr-actions">
          <el-button size="small" type="primary" @click="copyQrUrl">复制链接</el-button>
          <a v-if="qrDataUrl" :href="qrDataUrl" :download="`table_${qrTable.tableNo}_qr.png`">
            <el-button size="small">下载二维码</el-button>
          </a>
          <el-button v-if="canWrite" size="small" @click="resetQr(qrTable)">重置二维码</el-button>
        </div>
        <div class="muted qr-note">
          桌号或名称修改后二维码仍然有效；重置二维码后旧桌贴立即失效，需要重新打印。
        </div>
      </div>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import QRCode from 'qrcode'
import { listStores } from '@/api/org'
import {
  createTable,
  deleteTable,
  pageTables,
  resetTableQr,
  updateTable,
  updateTableStatus
} from '@/api/trade'
import { errMsg } from '@/api/request'
import { useAuthStore } from '@/stores/auth'
import type { DiningTableVO, StoreVO } from '@/types'

const auth = useAuthStore()
const canWrite = computed(() => auth.can('trade:table:write'))

const stores = ref<StoreVO[]>([])
const list = ref<DiningTableVO[]>([])
const loading = ref(false)
const query = reactive<{ storeId?: number; keyword: string; status?: number }>({
  storeId: undefined,
  keyword: '',
  status: undefined
})

function storeName(storeId: number) {
  const hit = stores.value.find((s) => s.id === storeId)
  return hit ? hit.name : `门店 #${storeId}`
}

async function load() {
  loading.value = true
  try {
    const params: { storeId?: number; keyword?: string; status?: number } = {}
    if (query.storeId) params.storeId = query.storeId
    if (query.keyword.trim()) params.keyword = query.keyword.trim()
    if (query.status === 0 || query.status === 1) params.status = query.status
    list.value = await pageTables(params)
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    loading.value = false
  }
}
function search() {
  load()
}
function reset() {
  query.storeId = undefined
  query.keyword = ''
  query.status = undefined
  load()
}

// ===== 新增 / 编辑 =====
const formVisible = ref(false)
const saving = ref(false)
const editingId = ref<number | null>(null)
const form = reactive<{ storeId?: number; tableNo: string; name: string; capacity: number }>({
  storeId: undefined,
  tableNo: '',
  name: '',
  capacity: 4
})

function openCreate() {
  editingId.value = null
  form.storeId = query.storeId || (stores.value.length ? stores.value[0].id : undefined)
  form.tableNo = ''
  form.name = ''
  form.capacity = 4
  formVisible.value = true
}
function openEdit(row: DiningTableVO) {
  editingId.value = row.id
  form.storeId = row.storeId
  form.tableNo = row.tableNo
  form.name = row.name || ''
  form.capacity = row.capacity || 4
  formVisible.value = true
}
async function submitForm() {
  if (!form.storeId) {
    ElMessage.warning('请选择所属门店')
    return
  }
  if (!form.tableNo.trim()) {
    ElMessage.warning('请输入桌号')
    return
  }
  saving.value = true
  try {
    if (editingId.value) {
      await updateTable(editingId.value, {
        tableNo: form.tableNo.trim(),
        name: form.name.trim(),
        capacity: form.capacity
      })
      ElMessage.success('桌台已更新')
    } else {
      await createTable({
        storeId: form.storeId,
        tableNo: form.tableNo.trim(),
        name: form.name.trim(),
        capacity: form.capacity
      })
      ElMessage.success('桌台已创建，可在列表中查看点餐二维码')
    }
    formVisible.value = false
    load()
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    saving.value = false
  }
}

async function toggleStatus(row: DiningTableVO) {
  const next = row.status === 1 ? 0 : 1
  try {
    await ElMessageBox.confirm(
      next === 0 ? `停用后「${row.tableNo}」的桌贴二维码将无法点餐，确认停用？` : `确认启用桌台「${row.tableNo}」？`,
      next === 0 ? '停用桌台' : '启用桌台',
      { type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await updateTableStatus(row.id, next)
    ElMessage.success(next === 1 ? '桌台已启用' : '桌台已停用')
    load()
  } catch (e) {
    ElMessage.error(errMsg(e))
  }
}

async function resetQr(row: DiningTableVO) {
  try {
    await ElMessageBox.confirm(
      `重置后「${row.tableNo}」已打印的旧桌贴二维码立即失效，确认重置？`,
      '重置点餐二维码',
      { type: 'warning' }
    )
  } catch {
    return
  }
  try {
    const r = await resetTableQr(row.id)
    ElMessage.success('二维码已重置，请重新打印桌贴')
    const idx = list.value.findIndex((x) => x.id === r.id)
    if (idx >= 0) list.value[idx] = r
    if (qrTable.value && qrTable.value.id === r.id) {
      qrTable.value = r
      qrUrl.value = `${h5Base.value}/#/order?t=${encodeURIComponent(r.qrToken)}`
      qrDataUrl.value = ''
      renderQr()
    }
  } catch (e) {
    ElMessage.error(errMsg(e))
  }
}

async function removeTable(row: DiningTableVO) {
  try {
    await ElMessageBox.confirm(
      `确认删除桌台「${row.tableNo}」？历史堂食订单仍保留桌号快照，该桌贴二维码将失效。`,
      '删除桌台',
      { type: 'warning', confirmButtonText: '删除', confirmButtonClass: 'el-button--danger' }
    )
  } catch {
    return
  }
  try {
    await deleteTable(row.id)
    ElMessage.success('桌台已删除')
    if (qrTable.value && qrTable.value.id === row.id) qrVisible.value = false
    load()
  } catch (e) {
    ElMessage.error(errMsg(e))
  }
}

// ===== 二维码 =====
const qrVisible = ref(false)
const qrTable = ref<DiningTableVO | null>(null)
const qrDataUrl = ref('')
const qrUrl = ref('')

const h5Base = computed(() => {
  const configured = import.meta.env.VITE_H5_BASE_URL as string | undefined
  if (configured && configured.trim()) return configured.trim().replace(/\/+$/, '')
  return `${window.location.origin}/h5`
})

function showQr(row: DiningTableVO) {
  qrTable.value = row
  qrDataUrl.value = ''
  qrUrl.value = `${h5Base.value}/#/order?t=${encodeURIComponent(row.qrToken)}`
  qrVisible.value = true
}

async function renderQr() {
  if (!qrTable.value) return
  if (!qrUrl.value) qrUrl.value = `${h5Base.value}/#/order?t=${encodeURIComponent(qrTable.value.qrToken)}`
  try {
    qrDataUrl.value = await QRCode.toDataURL(qrUrl.value, {
      width: 520,
      margin: 2,
      errorCorrectionLevel: 'M',
      color: { dark: '#1f2937', light: '#ffffff' }
    })
  } catch {
    qrDataUrl.value = ''
    ElMessage.error('二维码生成失败，请复制链接使用')
  }
}

async function copyQrUrl() {
  try {
    if (navigator.clipboard && navigator.clipboard.writeText) {
      await navigator.clipboard.writeText(qrUrl.value)
    } else {
      const el = document.createElement('textarea')
      el.value = qrUrl.value
      document.body.appendChild(el)
      el.select()
      document.execCommand('copy')
      document.body.removeChild(el)
    }
    ElMessage.success('点餐链接已复制')
  } catch {
    ElMessage.warning('复制失败，请手动选择链接复制')
  }
}

onMounted(async () => {
  try {
    stores.value = await listStores()
  } catch {
    stores.value = []
  }
  await load()
})
</script>

<style scoped>
.page-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 14px;
}
.title {
  margin: 0 0 6px;
  font-size: 16px;
}
.desc {
  margin: 0;
  line-height: 1.7;
  max-width: 760px;
}
.table-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 52px;
  padding: 2px 10px;
  border-radius: 6px;
  background: #fff3e8;
  color: #c2410c;
  font-weight: 700;
  letter-spacing: 0.4px;
}
.qr-box {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  padding: 4px 2px 2px;
}
.qr-head {
  text-align: center;
}
.qr-table {
  font-size: 22px;
  font-weight: 800;
  color: #1f2937;
  letter-spacing: 1px;
}
.qr-img-wrap {
  width: 240px;
  height: 240px;
  display: flex;
  align-items: center;
  justify-content: center;
  border: 1px solid #e5e7eb;
  border-radius: 12px;
  padding: 8px;
  background: #fff;
}
.qr-img {
  width: 100%;
  height: 100%;
  object-fit: contain;
}
.qr-loading {
  font-size: 13px;
}
.qr-tip {
  font-size: 13px;
  color: #374151;
}
.qr-url {
  margin-top: 2px;
}
.qr-actions {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  flex-wrap: wrap;
}
.qr-actions a {
  text-decoration: none;
}
.qr-note {
  font-size: 12px;
  line-height: 1.6;
  text-align: center;
  margin-top: 2px;
}
</style>
