<template>
  <div class="page">
    <div class="page-card">
      <div class="toolbar">
        <el-select v-model="query.activityType" placeholder="活动类型" clearable filterable style="width: 220px" @change="search">
          <el-option v-for="t in types" :key="t.code" :label="`${t.code} · ${t.desc}`" :value="t.code" />
        </el-select>
        <el-select v-model="query.status" placeholder="状态" clearable style="width: 130px" @change="search">
          <el-option v-for="s in STATUSES" :key="s" :label="s" :value="s" />
        </el-select>
        <el-select v-model="query.scopeType" placeholder="范围" clearable style="width: 120px" @change="search">
          <el-option label="TENANT" value="TENANT" />
          <el-option label="BRAND" value="BRAND" />
          <el-option label="STORE" value="STORE" />
        </el-select>
        <el-input v-model="query.keyword" placeholder="活动名称" clearable style="width: 180px" @keyup.enter="search" />
        <el-button type="primary" @click="search">查询</el-button>
        <div class="spacer"></div>
        <el-button type="primary" @click="openCreate">新建活动</el-button>
      </div>

      <el-table :data="list" v-loading="loading" border stripe>
        <el-table-column type="expand">
          <template #default="{ row }">
            <div class="expand-box">
              <div><b>ruleJson：</b></div>
              <pre class="json-box">{{ prettyRule(row.ruleJson) }}</pre>
              <div v-if="row.description" class="muted" style="margin-top: 6px">描述：{{ row.description }}</div>
              <div class="muted" style="margin-top: 4px">
                scope：{{ row.scopeType }} {{ row.scopeId ?? '' }} · 优先级 {{ row.priority ?? 0 }} ·
                创建时间 {{ row.createdAt || '-' }}
              </div>
            </div>
          </template>
        </el-table-column>
        <el-table-column prop="id" label="ID" width="70" />
        <el-table-column prop="name" label="活动名称" min-width="150" />
        <el-table-column label="类型" width="210">
          <template #default="{ row }">
            <span class="mono">{{ row.activityType }}</span>
            <div class="muted">{{ typeDesc(row.activityType) }}</div>
          </template>
        </el-table-column>
        <el-table-column label="范围" width="120">
          <template #default="{ row }">{{ row.scopeType }} {{ row.scopeId ?? '' }}</template>
        </el-table-column>
        <el-table-column label="时间窗" width="200">
          <template #default="{ row }">
            <div class="muted">{{ row.startTime || '-' }}</div>
            <div class="muted">{{ row.endTime || '-' }}</div>
          </template>
        </el-table-column>
        <el-table-column label="配额" width="100">
          <template #default="{ row }">
            <span v-if="row.quotaTotal">{{ row.quotaUsed ?? 0 }} / {{ row.quotaTotal }}</span>
            <span v-else class="muted">不限</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag size="small" :type="statusType(row.status)">{{ row.status }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="180" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
            <el-button v-if="row.status !== 'ENABLED'" link type="success" @click="changeStatus(row, 'ENABLED')">启用</el-button>
            <el-button v-else link type="warning" @click="changeStatus(row, 'DISABLED')">停用</el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="pager">
        <el-pagination
          v-model:current-page="query.pageNum"
          v-model:page-size="query.pageSize"
          :total="total"
          :page-sizes="[10, 20, 50]"
          layout="total, sizes, prev, pager, next"
          @current-change="load"
          @size-change="search"
        />
      </div>
    </div>

    <el-dialog v-model="dialogVisible" :title="editingId ? '编辑活动' : '新建活动'" width="760px" destroy-on-close>
      <el-form label-width="96px">
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="活动名称">
              <el-input v-model="form.name" maxlength="80" placeholder="如：门店满 60 减 10" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="类型">
              <el-select v-model="form.activityType" filterable style="width: 100%" :disabled="!!editingId" @change="onTypeChange">
                <el-option
                  v-for="t in types"
                  :key="t.code"
                  :label="`${t.code} · ${t.desc}`"
                  :value="t.code"
                  :disabled="!t.implemented"
                />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="作用范围">
              <el-select v-model="form.scopeType" style="width: 100%" :disabled="scopeOptions.length <= 1">
                <el-option v-for="s in scopeOptions" :key="s.value" :label="s.label" :value="s.value" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="范围对象 ID" v-if="form.scopeType !== 'TENANT'">
              <el-select
                v-if="form.scopeType === 'STORE' && storeIds.length"
                v-model="form.scopeId"
                style="width: 100%"
                :disabled="storeIds.length <= 1"
              >
                <el-option v-for="id in storeIds" :key="id" :label="`门店 ${id}`" :value="id" />
              </el-select>
              <el-input-number
                v-else
                v-model="form.scopeId"
                :min="1"
                :disabled="form.scopeType === 'BRAND' && brandLocked"
                style="width: 100%"
              />
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="生效时间">
              <el-date-picker
                v-model="form.startTime"
                type="datetime"
                value-format="YYYY-MM-DD HH:mm:ss"
                placeholder="开始时间"
                style="width: 100%"
              />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="失效时间">
              <el-date-picker
                v-model="form.endTime"
                type="datetime"
                value-format="YYYY-MM-DD HH:mm:ss"
                placeholder="结束时间"
                style="width: 100%"
              />
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="12">
          <el-col :span="8">
            <el-form-item label="优先级">
              <el-input-number v-model="form.priority" :min="0" :max="999" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="总配额">
              <el-input-number v-model="form.quotaTotal" :min="0" style="width: 100%" />
              <div class="form-tip">0 表示不限</div>
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="说明">
              <el-input v-model="form.description" maxlength="200" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="规则 ruleJson">
          <el-input v-model="form.ruleJson" type="textarea" :rows="9" class="mono" />
          <div class="form-tip">
            所有玩法参数统一存于 mkt_activity.rule_json。切换类型时会自动填入该类型模板；仅已实现的类型可创建。
            当前已实现类型见下拉框（未开放类型已禁用）。
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submit">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  activityTypes,
  createActivity,
  pageActivities,
  updateActivity,
  updateActivityStatus
} from '@/api/marketing'
import { errMsg } from '@/api/request'
import { useAuthStore } from '@/stores/auth'
import { allowedScopes, defaultScope, isBrandScopeLocked, ownStoreIds } from '@/utils/scope'
import type { ActivityTypeVO, ActivityVO } from '@/types'

const auth = useAuthStore()
const scopeOptions = computed(() => allowedScopes(auth.profile))
const storeIds = computed(() => ownStoreIds(auth.profile))
const brandLocked = computed(() => isBrandScopeLocked(auth.profile))

const STATUSES = ['DRAFT', 'ENABLED', 'DISABLED', 'EXPIRED']
const types = ref<ActivityTypeVO[]>([])
const list = ref<ActivityVO[]>([])
const total = ref(0)
const loading = ref(false)
const query = reactive({
  pageNum: 1,
  pageSize: 10,
  activityType: '',
  status: '',
  scopeType: '',
  keyword: ''
})

function statusType(s: string): 'info' | 'success' | 'warning' | 'danger' {
  if (s === 'ENABLED') return 'success'
  if (s === 'DISABLED') return 'warning'
  if (s === 'EXPIRED') return 'danger'
  return 'info'
}
function typeDesc(code: string) {
  return types.value.find((t) => t.code === code)?.desc || ''
}
function prettyRule(rule: unknown) {
  if (rule === null || rule === undefined) return '{}'
  if (typeof rule === 'string') {
    try {
      return JSON.stringify(JSON.parse(rule), null, 2)
    } catch {
      return rule
    }
  }
  return JSON.stringify(rule, null, 2)
}

async function load() {
  loading.value = true
  try {
    const params: Record<string, unknown> = { pageNum: query.pageNum, pageSize: query.pageSize }
    if (query.activityType) params.activityType = query.activityType
    if (query.status) params.status = query.status
    if (query.scopeType) params.scopeType = query.scopeType
    if (query.keyword) params.keyword = query.keyword
    const r = await pageActivities(params)
    list.value = r.list
    total.value = r.total
  } finally {
    loading.value = false
  }
}

function search() {
  query.pageNum = 1
  load()
}

const dialogVisible = ref(false)
const submitting = ref(false)
const editingId = ref<number | null>(null)
const form = reactive<{
  name: string
  activityType: string
  scopeType: string
  scopeId?: number
  startTime: string
  endTime: string
  priority: number
  quotaTotal: number
  description: string
  ruleJson: string
}>({
  name: '',
  activityType: '',
  scopeType: 'TENANT',
  scopeId: undefined,
  startTime: '',
  endTime: '',
  priority: 0,
  quotaTotal: 0,
  description: '',
  ruleJson: '{}'
})

function pad(n: number) {
  return String(n).padStart(2, '0')
}
function fmt(d: Date) {
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}

function onTypeChange(code: string) {
  const t = types.value.find((x) => x.code === code)
  if (t?.ruleTemplate) {
    try {
      form.ruleJson = JSON.stringify(JSON.parse(t.ruleTemplate), null, 2)
    } catch {
      form.ruleJson = t.ruleTemplate
    }
  }
}

function openCreate() {
  editingId.value = null
  const now = new Date()
  const end = new Date(now.getTime() + 30 * 24 * 3600 * 1000)
  const first = types.value.find((t) => t.implemented) || types.value[0]
  form.name = ''
  form.activityType = first?.code || ''
  const def = defaultScope(auth.profile)
  form.scopeType = def.scopeType
  form.scopeId = def.scopeId
  form.startTime = fmt(now)
  form.endTime = fmt(end)
  form.priority = 0
  form.quotaTotal = 0
  form.description = ''
  form.ruleJson = '{}'
  if (form.activityType) onTypeChange(form.activityType)
  dialogVisible.value = true
}

function openEdit(row: ActivityVO) {
  editingId.value = row.id
  form.name = row.name
  form.activityType = row.activityType
  form.scopeType = row.scopeType || 'TENANT'
  form.scopeId = row.scopeId
  form.startTime = row.startTime || ''
  form.endTime = row.endTime || ''
  form.priority = row.priority ?? 0
  form.quotaTotal = row.quotaTotal ?? 0
  form.description = row.description || ''
  form.ruleJson = prettyRule(row.ruleJson)
  dialogVisible.value = true
}

async function submit() {
  if (!form.name.trim()) {
    ElMessage.warning('请填写活动名称')
    return
  }
  if (!form.activityType) {
    ElMessage.warning('请选择活动类型')
    return
  }
  if (form.scopeType !== 'TENANT' && !form.scopeId) {
    ElMessage.warning('请填写范围对象 ID')
    return
  }
  let rule: unknown
  try {
    rule = JSON.parse(form.ruleJson || '{}')
  } catch {
    ElMessage.error('ruleJson 不是合法 JSON')
    return
  }
  submitting.value = true
  try {
    const payload: Record<string, unknown> = {
      name: form.name.trim(),
      activityType: form.activityType,
      scopeType: form.scopeType,
      scopeId: form.scopeType === 'TENANT' ? undefined : form.scopeId,
      ruleJson: rule,
      startTime: form.startTime || undefined,
      endTime: form.endTime || undefined,
      priority: form.priority,
      quotaTotal: form.quotaTotal,
      description: form.description
    }
    if (editingId.value) {
      await updateActivity(editingId.value, payload)
      ElMessage.success('活动已更新')
    } else {
      await createActivity(payload)
      ElMessage.success('活动已创建')
    }
    dialogVisible.value = false
    load()
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    submitting.value = false
  }
}

async function changeStatus(row: ActivityVO, status: string) {
  try {
    await ElMessageBox.confirm(
      `确认将活动「${row.name}」${status === 'ENABLED' ? '启用' : '停用'}？`,
      '提示',
      { type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await updateActivityStatus(row.id, status)
    ElMessage.success('状态已更新')
    load()
  } catch (e) {
    ElMessage.error(errMsg(e))
  }
}

onMounted(async () => {
  try {
    types.value = await activityTypes()
  } catch {
    types.value = []
  }
  load()
})
</script>

<style scoped>
.expand-box {
  padding: 6px 24px 10px;
}
</style>
