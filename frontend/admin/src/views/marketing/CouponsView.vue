<template>
  <div class="page">
    <div class="page-card">
      <el-tabs v-model="tab">
        <el-tab-pane label="券模板" name="templates">
          <div class="toolbar">
            <el-input v-model="tplQuery.keyword" placeholder="模板名称" clearable style="width: 180px" @keyup.enter="loadTemplates" />
            <el-select v-model="tplQuery.status" placeholder="状态" clearable style="width: 130px" @change="loadTemplates">
              <el-option v-for="s in STATUSES" :key="s" :label="s" :value="s" />
            </el-select>
            <el-button type="primary" @click="loadTemplates">查询</el-button>
            <div class="spacer"></div>
            <el-button type="primary" @click="openCreate">新建券模板</el-button>
          </div>

          <el-table :data="templates" v-loading="loadingTpl" border stripe>
            <el-table-column prop="id" label="ID" width="70" />
            <el-table-column prop="name" label="模板名称" min-width="150" />
            <el-table-column label="范围" width="110">
              <template #default="{ row }">{{ row.scopeType }} {{ row.scopeId ?? '' }}</template>
            </el-table-column>
            <el-table-column label="券面规则" min-width="230">
              <template #default="{ row }">
                <el-tag size="small" :type="ruleOf(row).couponType === 'PERCENT' ? 'warning' : 'primary'">
                  {{ ruleOf(row).couponType === 'PERCENT' ? `${discountRateText(ruleOf(row))} 折` : `减 ¥${ruleOf(row).discountAmount}` }}
                </el-tag>
                <span class="muted" style="margin-left: 6px">满 ¥{{ ruleOf(row).thresholdAmount ?? 0 }} 可用</span>
                <div class="muted" style="margin-top: 4px">
                  发放后 {{ ruleOf(row).validDays ?? 30 }} 天有效
                  <span v-if="ruleOf(row).perMemberLimit"> · 每人限 {{ ruleOf(row).perMemberLimit }} 张</span>
                </div>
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
            <el-table-column label="操作" width="190" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" @click="openGrant(row)">发券</el-button>
                <el-button v-if="row.status !== 'ENABLED'" link type="success" @click="changeTplStatus(row, 'ENABLED')">启用</el-button>
                <el-button v-else link type="warning" @click="changeTplStatus(row, 'DISABLED')">停用</el-button>
              </template>
            </el-table-column>
          </el-table>
          <div class="pager">
            <el-pagination
              v-model:current-page="tplQuery.pageNum"
              v-model:page-size="tplQuery.pageSize"
              :total="tplTotal"
              layout="total, prev, pager, next"
              @current-change="loadTemplates"
            />
          </div>
        </el-tab-pane>

        <el-tab-pane label="券实例" name="instances">
          <div class="toolbar">
            <el-input v-model="instQuery.memberId" placeholder="会员 ID" clearable style="width: 140px" @keyup.enter="loadInstances" />
            <el-select v-model="instQuery.status" placeholder="状态" clearable style="width: 140px" @change="loadInstances">
              <el-option v-for="s in INST_STATUSES" :key="s" :label="s" :value="s" />
            </el-select>
            <el-button type="primary" @click="loadInstances">查询</el-button>
            <div class="spacer"></div>
            <span class="muted">共 {{ instTotal }} 张券</span>
          </div>
          <el-table :data="instances" v-loading="loadingInst" border stripe>
            <el-table-column prop="id" label="ID" width="70" />
            <el-table-column prop="name" label="券名称" min-width="150" />
            <el-table-column prop="memberId" label="会员 ID" width="90" />
            <el-table-column label="券面" width="180">
              <template #default="{ row }">
                <span v-if="row.couponType === 'PERCENT'">{{ (Number(row.discountRate) * 10).toFixed(1) }} 折</span>
                <span v-else>减 ¥{{ row.discountAmount }}</span>
                <span class="muted">（满 ¥{{ row.thresholdAmount ?? 0 }}）</span>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="110">
              <template #default="{ row }">
                <el-tag size="small" :type="instStatusType(row.status)">{{ row.status }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="有效期" width="210">
              <template #default="{ row }">
                <div class="muted">{{ row.validFrom }}</div>
                <div class="muted">{{ row.validTo }}</div>
              </template>
            </el-table-column>
            <el-table-column label="关联订单" width="160">
              <template #default="{ row }">
                <span class="mono">{{ row.usedOrderNo || row.lockedOrderNo || '-' }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="activityId" label="模板 ID" width="90" />
          </el-table>
          <div class="pager">
            <el-pagination
              v-model:current-page="instQuery.pageNum"
              v-model:page-size="instQuery.pageSize"
              :total="instTotal"
              layout="total, prev, pager, next"
              @current-change="loadInstances"
            />
          </div>
        </el-tab-pane>
      </el-tabs>
    </div>

    <el-dialog v-model="createVisible" title="新建券模板" width="700px" destroy-on-close>
      <el-form label-width="100px">
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="模板名称">
              <el-input v-model="tplForm.name" maxlength="60" placeholder="如：满 50 减 10" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="范围">
              <el-select v-model="tplForm.scopeType" style="width: 46%" :disabled="scopeOptions.length <= 1">
                <el-option v-for="s in scopeOptions" :key="s.value" :label="s.value" :value="s.value" />
              </el-select>
              <el-select
                v-if="tplForm.scopeType === 'STORE' && storeIds.length"
                v-model="tplForm.scopeId"
                style="width: 50%; margin-left: 4%"
                :disabled="storeIds.length <= 1"
              >
                <el-option v-for="id in storeIds" :key="id" :label="`门店 ${id}`" :value="id" />
              </el-select>
              <el-input-number
                v-else-if="tplForm.scopeType !== 'TENANT'"
                v-model="tplForm.scopeId"
                :min="1"
                :disabled="tplForm.scopeType === 'BRAND' && brandLocked"
                style="width: 50%; margin-left: 4%"
              />
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="券类型">
              <el-radio-group v-model="tplForm.couponType">
                <el-radio-button label="FIXED">满减券</el-radio-button>
                <el-radio-button label="PERCENT">折扣券</el-radio-button>
              </el-radio-group>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="使用门槛">
              <el-input-number v-model="tplForm.thresholdAmount" :min="0" :precision="2" style="width: 100%" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="12">
          <el-col :span="12" v-if="tplForm.couponType === 'FIXED'">
            <el-form-item label="减免金额">
              <el-input-number v-model="tplForm.discountAmount" :min="0.01" :precision="2" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12" v-else>
            <el-form-item label="折扣率">
              <el-input-number v-model="tplForm.discountRate" :min="0.01" :max="0.99" :precision="2" :step="0.05" style="width: 100%" />
              <div class="form-tip">如 0.90 表示 9 折</div>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="每人限领">
              <el-input-number v-model="tplForm.perMemberLimit" :min="0" style="width: 100%" />
              <div class="form-tip">0 表示不限</div>
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="生效时间">
              <el-date-picker v-model="tplForm.startTime" type="datetime" value-format="YYYY-MM-DD HH:mm:ss" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="失效时间">
              <el-date-picker v-model="tplForm.endTime" type="datetime" value-format="YYYY-MM-DD HH:mm:ss" style="width: 100%" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="总配额">
              <el-input-number v-model="tplForm.quotaTotal" :min="0" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="领取后有效天数">
              <el-input-number v-model="tplForm.validDays" :min="1" :max="365" style="width: 100%" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="说明">
          <el-input v-model="tplForm.description" maxlength="200" />
        </el-form-item>
        <el-form-item label="生成 ruleJson">
          <pre class="json-box" style="width: 100%">{{ previewRule }}</pre>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitCreate">创建</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="grantVisible" title="定向发券" width="520px" destroy-on-close>
      <el-form label-width="96px">
        <el-form-item label="券模板">
          {{ grantTarget?.name }}（ID {{ grantTarget?.id }}）
        </el-form-item>
        <el-form-item label="发放方式">
          <el-radio-group v-model="grantForm.all">
            <el-radio :label="false">指定会员</el-radio>
            <el-radio :label="true">全部会员</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="会员 ID" v-if="!grantForm.all">
          <el-input v-model="grantForm.memberIdsText" placeholder="多个用逗号分隔，如 1001,1002" />
        </el-form-item>
        <el-form-item label="业务单号">
          <el-input v-model="grantForm.bizNo" placeholder="留空自动生成，用于发券幂等" />
        </el-form-item>
      </el-form>
      <el-alert v-if="grantResult" :type="grantResult.failed?.length ? 'warning' : 'success'" :closable="false">
        <template #title>
          发放完成：成功 {{ grantResult.successIds?.length || 0 }}，跳过 {{ grantResult.skippedIds?.length || 0 }}，失败
          {{ grantResult.failed?.length || 0 }}
        </template>
        <div v-if="grantResult.failed?.length" class="muted">
          {{ grantResult.failed.map((f) => `${f.id}: ${f.reason}`).join('；') }}
        </div>
      </el-alert>
      <template #footer>
        <el-button @click="grantVisible = false">关闭</el-button>
        <el-button type="primary" :loading="granting" @click="submitGrant">确认发放</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  createCouponTemplate,
  grantCoupons,
  pageCouponInstances,
  pageCouponTemplates,
  updateCouponTemplateStatus
} from '@/api/marketing'
import { errMsg } from '@/api/request'
import { useAuthStore } from '@/stores/auth'
import { allowedScopes, defaultScope, isBrandScopeLocked, ownStoreIds } from '@/utils/scope'
import type { ActivityVO, CouponInstanceVO, GrantBatchVO } from '@/types'

const auth = useAuthStore()
const scopeOptions = computed(() => allowedScopes(auth.profile))
const storeIds = computed(() => ownStoreIds(auth.profile))
const brandLocked = computed(() => isBrandScopeLocked(auth.profile))

const STATUSES = ['DRAFT', 'ENABLED', 'DISABLED', 'EXPIRED']
const INST_STATUSES = ['UNUSED', 'LOCKED', 'USED', 'EXPIRED']
const tab = ref('templates')

function statusType(s: string): 'info' | 'success' | 'warning' | 'danger' {
  if (s === 'ENABLED') return 'success'
  if (s === 'DISABLED') return 'warning'
  if (s === 'EXPIRED') return 'danger'
  return 'info'
}
function instStatusType(s: string): 'success' | 'warning' | 'info' | 'danger' {
  if (s === 'UNUSED') return 'success'
  if (s === 'LOCKED') return 'warning'
  if (s === 'USED') return 'info'
  return 'danger'
}
function ruleOf(row: ActivityVO): Record<string, any> {
  if (!row.ruleJson) return {}
  if (typeof row.ruleJson === 'string') {
    try {
      return JSON.parse(row.ruleJson)
    } catch {
      return {}
    }
  }
  return row.ruleJson as Record<string, any>
}
function discountRateText(r: Record<string, any>) {
  const v = Number(r.discountRate ?? 1)
  return (v * 10).toFixed(1)
}

// ===== 券模板 =====
const templates = ref<ActivityVO[]>([])
const tplTotal = ref(0)
const loadingTpl = ref(false)
const tplQuery = reactive({ pageNum: 1, pageSize: 10, keyword: '', status: '' })

async function loadTemplates() {
  loadingTpl.value = true
  try {
    const params: Record<string, unknown> = { pageNum: tplQuery.pageNum, pageSize: tplQuery.pageSize }
    if (tplQuery.keyword) params.keyword = tplQuery.keyword
    if (tplQuery.status) params.status = tplQuery.status
    const r = await pageCouponTemplates(params)
    templates.value = r.list
    tplTotal.value = r.total
  } finally {
    loadingTpl.value = false
  }
}

// ===== 券实例 =====
const instances = ref<CouponInstanceVO[]>([])
const instTotal = ref(0)
const loadingInst = ref(false)
const instQuery = reactive<{ pageNum: number; pageSize: number; memberId: string; status: string }>({
  pageNum: 1,
  pageSize: 10,
  memberId: '',
  status: ''
})

async function loadInstances() {
  loadingInst.value = true
  try {
    const params: Record<string, unknown> = { pageNum: instQuery.pageNum, pageSize: instQuery.pageSize }
    if (instQuery.memberId) params.memberId = Number(instQuery.memberId)
    if (instQuery.status) params.status = instQuery.status
    const r = await pageCouponInstances(params)
    instances.value = r.list
    instTotal.value = r.total
  } finally {
    loadingInst.value = false
  }
}

// ===== 新建模板 =====
const createVisible = ref(false)
const submitting = ref(false)
const tplForm = reactive({
  name: '',
  scopeType: 'TENANT',
  scopeId: undefined as number | undefined,
  startTime: '',
  endTime: '',
  quotaTotal: 0,
  description: '',
  couponType: 'FIXED',
  thresholdAmount: 50,
  discountAmount: 10,
  discountRate: 0.9,
  validDays: 30,
  perMemberLimit: 0
})

const previewRule = computed(() => {
  const rule: Record<string, unknown> = {
    couponType: tplForm.couponType,
    thresholdAmount: tplForm.thresholdAmount,
    discountAmount: tplForm.couponType === 'FIXED' ? tplForm.discountAmount : 0,
    discountRate: tplForm.couponType === 'PERCENT' ? tplForm.discountRate : 1,
    validType: 'DAYS_AFTER_GRANT',
    validDays: tplForm.validDays,
    perMemberLimit: tplForm.perMemberLimit
  }
  return JSON.stringify(rule, null, 2)
})

function pad(n: number) {
  return String(n).padStart(2, '0')
}
function fmt(d: Date) {
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}

function openCreate() {
  const now = new Date()
  const end = new Date(now.getTime() + 90 * 24 * 3600 * 1000)
  tplForm.name = ''
  const def = defaultScope(auth.profile)
  tplForm.scopeType = def.scopeType
  tplForm.scopeId = def.scopeId
  tplForm.startTime = fmt(now)
  tplForm.endTime = fmt(end)
  tplForm.quotaTotal = 100
  tplForm.description = ''
  tplForm.couponType = 'FIXED'
  tplForm.thresholdAmount = 50
  tplForm.discountAmount = 10
  tplForm.discountRate = 0.9
  tplForm.validDays = 30
  tplForm.perMemberLimit = 0
  createVisible.value = true
}

async function submitCreate() {
  if (!tplForm.name.trim()) {
    ElMessage.warning('请填写模板名称')
    return
  }
  if (tplForm.scopeType !== 'TENANT' && !tplForm.scopeId) {
    ElMessage.warning('请填写范围对象 ID')
    return
  }
  submitting.value = true
  try {
    await createCouponTemplate({
      name: tplForm.name.trim(),
      scopeType: tplForm.scopeType,
      scopeId: tplForm.scopeType === 'TENANT' ? undefined : tplForm.scopeId,
      ruleJson: JSON.parse(previewRule.value),
      startTime: tplForm.startTime,
      endTime: tplForm.endTime,
      quotaTotal: tplForm.quotaTotal,
      description: tplForm.description
    })
    ElMessage.success('券模板已创建（草稿状态），记得启用')
    createVisible.value = false
    loadTemplates()
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    submitting.value = false
  }
}

async function changeTplStatus(row: ActivityVO, status: string) {
  try {
    await ElMessageBox.confirm(`确认${status === 'ENABLED' ? '启用' : '停用'}券模板「${row.name}」？`, '提示', {
      type: 'warning'
    })
  } catch {
    return
  }
  try {
    await updateCouponTemplateStatus(row.id, status)
    ElMessage.success('状态已更新')
    loadTemplates()
  } catch (e) {
    ElMessage.error(errMsg(e))
  }
}

// ===== 发券 =====
const grantVisible = ref(false)
const granting = ref(false)
const grantTarget = ref<ActivityVO | null>(null)
const grantResult = ref<GrantBatchVO | null>(null)
const grantForm = reactive({ all: false, memberIdsText: '', bizNo: '' })

function openGrant(row: ActivityVO) {
  grantTarget.value = row
  grantResult.value = null
  grantForm.all = false
  grantForm.memberIdsText = ''
  grantForm.bizNo = ''
  grantVisible.value = true
}

async function submitGrant() {
  if (!grantTarget.value) return
  let memberIds: number[] | undefined
  if (!grantForm.all) {
    const ids = grantForm.memberIdsText
      .split(/[,，\s]+/)
      .map((s) => Number(s.trim()))
      .filter((n) => Number.isFinite(n) && n > 0)
    if (!ids.length) {
      ElMessage.warning('请填写有效的会员 ID')
      return
    }
    memberIds = ids
  }
  granting.value = true
  try {
    const r = await grantCoupons({
      templateId: grantTarget.value.id,
      memberIds,
      all: grantForm.all,
      bizNo: grantForm.bizNo || undefined,
      channel: 'SITE'
    })
    grantResult.value = r
    ElMessage.success('发券完成')
    loadTemplates()
    if (tab.value === 'instances') loadInstances()
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    granting.value = false
  }
}

onMounted(() => {
  loadTemplates()
  loadInstances()
})
</script>
