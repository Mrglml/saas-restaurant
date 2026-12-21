<template>
  <div class="page">
    <div class="page-card">
      <el-tabs v-model="tab" @tab-change="onTabChange">
        <!-- ===== 充值优惠规则 ===== -->
        <el-tab-pane label="充值优惠规则" name="topup">
          <div class="toolbar">
            <el-select v-model="topupQuery.status" placeholder="状态" clearable style="width: 130px" @change="searchTopup">
              <el-option v-for="s in STATUSES" :key="s" :label="s" :value="s" />
            </el-select>
            <el-button type="primary" @click="searchTopup">查询</el-button>
            <div class="spacer"></div>
            <span class="muted">TOPUP_FIXED_GIFT 固定档 / TOPUP_FULL_GIFT 满赠；充值支付回调后由 marketing 结算入余额</span>
            <el-button type="primary" @click="openTopupCreate">新建充值规则</el-button>
          </div>
          <el-table :data="topupList" v-loading="topupLoading" border stripe>
            <el-table-column prop="id" label="ID" width="70" />
            <el-table-column prop="name" label="规则名称" min-width="150" />
            <el-table-column label="类型" width="190">
              <template #default="{ row }">
                <span class="mono">{{ row.activityType }}</span>
              </template>
            </el-table-column>
            <el-table-column label="范围" width="100">
              <template #default="{ row }">{{ row.scopeType }} {{ row.scopeId ?? '' }}</template>
            </el-table-column>
            <el-table-column label="时间窗" width="190">
              <template #default="{ row }">
                <div class="muted">{{ row.startTime || '-' }}</div>
                <div class="muted">{{ row.endTime || '-' }}</div>
              </template>
            </el-table-column>
            <el-table-column label="规则内容" min-width="220">
              <template #default="{ row }">
                <span class="mono">{{ ruleSummary(row.ruleJson) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="100">
              <template #default="{ row }">
                <el-tag size="small" :type="statusType(row.status)">{{ row.status }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="160" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" @click="openTopupEdit(row)">编辑</el-button>
                <el-button v-if="row.status !== 'ENABLED'" link type="success" @click="changeTopupStatus(row, 'ENABLED')">启用</el-button>
                <el-button v-else link type="warning" @click="changeTopupStatus(row, 'DISABLED')">停用</el-button>
              </template>
            </el-table-column>
          </el-table>
          <div class="pager">
            <el-pagination
              v-model:current-page="topupQuery.pageNum"
              v-model:page-size="topupQuery.pageSize"
              :total="topupTotal"
              layout="total, prev, pager, next"
              @current-change="loadTopup"
            />
          </div>
        </el-tab-pane>

        <!-- ===== 发奖记录 ===== -->
        <el-tab-pane label="发奖记录" name="records">
          <div class="toolbar">
            <el-input-number
              v-model="recordQuery.memberId"
              :min="1"
              placeholder="会员 ID"
              controls-position="right"
              style="width: 130px"
            />
            <el-input-number
              v-model="recordQuery.activityId"
              :min="1"
              placeholder="活动 ID"
              controls-position="right"
              style="width: 130px"
            />
            <el-select v-model="recordQuery.status" placeholder="状态" clearable style="width: 120px" @change="searchRecords">
              <el-option label="SUCCESS" value="SUCCESS" />
              <el-option label="FAILED" value="FAILED" />
              <el-option label="PENDING" value="PENDING" />
            </el-select>
            <el-button type="primary" @click="searchRecords">查询</el-button>
            <div class="spacer"></div>
            <span class="muted">mkt_reward_record 幂等键 (tenant, member, activity, biz_key)；支付成功/充值/兑换等触发发奖</span>
          </div>
          <el-table :data="recordList" v-loading="recordLoading" border stripe>
            <el-table-column type="expand">
              <template #default="{ row }">
                <div class="expand-box">
                  <b>rewardsJson：</b>
                  <pre class="json-box">{{ pretty(row.rewardsJson) }}</pre>
                </div>
              </template>
            </el-table-column>
            <el-table-column prop="id" label="ID" width="70" />
            <el-table-column prop="memberId" label="会员" width="80" />
            <el-table-column prop="activityId" label="活动" width="80" />
            <el-table-column prop="bizKey" label="业务键 bizKey" min-width="170">
              <template #default="{ row }"><span class="mono">{{ row.bizKey || '-' }}</span></template>
            </el-table-column>
            <el-table-column prop="bizType" label="业务类型" width="110">
              <template #default="{ row }">{{ row.bizType || '-' }}</template>
            </el-table-column>
            <el-table-column label="状态" width="100">
              <template #default="{ row }">
                <el-tag size="small" :type="recordStatusType(row.status)">{{ row.status }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="failReason" label="失败原因" min-width="150">
              <template #default="{ row }">{{ row.failReason || '-' }}</template>
            </el-table-column>
            <el-table-column prop="createdAt" label="创建时间" width="180">
              <template #default="{ row }">{{ row.createdAt || '-' }}</template>
            </el-table-column>
            <el-table-column label="操作" width="90" fixed="right">
              <template #default="{ row }">
                <el-button v-if="row.status !== 'SUCCESS'" link type="primary" @click="retry(row)">重试</el-button>
              </template>
            </el-table-column>
          </el-table>
          <div class="pager">
            <el-pagination
              v-model:current-page="recordQuery.pageNum"
              v-model:page-size="recordQuery.pageSize"
              :total="recordTotal"
              layout="total, prev, pager, next"
              @current-change="loadRecords"
            />
          </div>
        </el-tab-pane>
      </el-tabs>
    </div>

    <!-- 充值规则新建/编辑 -->
    <el-dialog v-model="topupDialog" :title="topupEditingId ? '编辑充值规则' : '新建充值规则'" width="600px">
      <el-form label-width="96px">
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="规则名称" required>
              <el-input v-model="topupForm.name" maxlength="80" placeholder="如：充 100 送 20" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="类型" required>
              <el-select v-model="topupForm.activityType" style="width: 100%" :disabled="!!topupEditingId" @change="onTypeChange">
                <el-option label="TOPUP_FIXED_GIFT 固定档" value="TOPUP_FIXED_GIFT" />
                <el-option label="TOPUP_FULL_GIFT 满赠" value="TOPUP_FULL_GIFT" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="作用范围">
          <el-select v-model="topupForm.scopeType" style="width: 150px" :disabled="topupEditingEnabled || scopeOptions.length <= 1">
            <el-option v-for="s in scopeOptions" :key="s.value" :label="s.label" :value="s.value" />
          </el-select>
          <el-select
            v-if="topupForm.scopeType === 'STORE'"
            v-model="topupForm.scopeId"
            placeholder="选择门店"
            style="width: 200px; margin-left: 8px"
            :disabled="topupEditingEnabled"
          >
            <el-option v-for="s in stores" :key="s.id" :label="`${s.name}（${s.id}）`" :value="s.id" />
          </el-select>
        </el-form-item>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="开始时间" required>
              <el-date-picker
                v-model="topupForm.startTime"
                type="datetime"
                value-format="YYYY-MM-DD HH:mm:ss"
                style="width: 100%"
                :disabled="topupEditingEnabled"
              />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="结束时间" required>
              <el-date-picker
                v-model="topupForm.endTime"
                type="datetime"
                value-format="YYYY-MM-DD HH:mm:ss"
                style="width: 100%"
              />
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="说明">
          <el-input v-model="topupForm.description" maxlength="200" />
        </el-form-item>
        <el-form-item label="规则 JSON" v-if="!topupEditingEnabled">
          <el-input v-model="topupForm.ruleJson" type="textarea" :rows="8" class="mono" />
          <div class="form-tip">
            固定档：tiers[{payAmount,giftAmount,giftPoints,giftCoupons}]；满赠：{thresholdAmount,giftAmount,giftPoints,giftCoupons}。
            giftCoupons 引用券模板活动 ID（如 {"activityId":2,"qty":1}）。
          </div>
        </el-form-item>
        <el-alert
          v-if="topupEditingEnabled"
          type="info"
          :closable="false"
          show-icon
          title="规则启用中仅可修改名称 / 说明 / 结束时间；规则 JSON 需先停用再编辑。"
        />
      </el-form>
      <template #footer>
        <el-button @click="topupDialog = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submitTopup">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  createTopupRule,
  pageRewardRecords,
  pageTopupRules,
  retryRewardRecord,
  updateActivityStatus,
  updateTopupRule
} from '@/api/marketing'
import { listStores } from '@/api/org'
import { errMsg } from '@/api/request'
import { useAuthStore } from '@/stores/auth'
import { allowedScopes, defaultScope } from '@/utils/scope'
import type { ActivityVO, RewardRecordVO, StoreVO } from '@/types'

const auth = useAuthStore()
const scopeOptions = computed(() => allowedScopes(auth.profile))

const STATUSES = ['DRAFT', 'ENABLED', 'DISABLED', 'EXPIRED']
const TPL_FIXED = JSON.stringify(
  {
    tiers: [
      { payAmount: 100, giftAmount: 20, giftPoints: 0, giftCoupons: [] },
      { payAmount: 500, giftAmount: 120, giftPoints: 0, giftCoupons: [] }
    ]
  },
  null,
  2
)
const TPL_FULL = JSON.stringify(
  { thresholdAmount: 500, giftAmount: 60, giftPoints: 0, giftCoupons: [] },
  null,
  2
)

const tab = ref<'topup' | 'records'>('topup')
const saving = ref(false)
const stores = ref<StoreVO[]>([])

function statusType(s: string): 'info' | 'success' | 'warning' | 'danger' {
  if (s === 'ENABLED') return 'success'
  if (s === 'DISABLED') return 'warning'
  if (s === 'EXPIRED') return 'danger'
  return 'info'
}
function recordStatusType(s: string): 'success' | 'danger' | 'warning' | 'info' {
  if (s === 'SUCCESS') return 'success'
  if (s === 'FAILED') return 'danger'
  if (s === 'PENDING') return 'warning'
  return 'info'
}
function pretty(v: unknown) {
  if (v === null || v === undefined) return '{}'
  if (typeof v === 'string') {
    try {
      return JSON.stringify(JSON.parse(v), null, 2)
    } catch {
      return v
    }
  }
  return JSON.stringify(v, null, 2)
}
function ruleSummary(rule: unknown) {
  if (!rule) return '{}'
  const text = typeof rule === 'string' ? rule : JSON.stringify(rule)
  return text.length > 90 ? text.slice(0, 90) + '…' : text
}
function pad(n: number) {
  return String(n).padStart(2, '0')
}
function fmt(d: Date) {
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}

// ===== 充值规则 =====
const topupQuery = reactive({ pageNum: 1, pageSize: 10, status: '' })
const topupList = ref<ActivityVO[]>([])
const topupTotal = ref(0)
const topupLoading = ref(false)
const recordsLoaded = ref(false)

async function loadTopup() {
  topupLoading.value = true
  try {
    const params: Record<string, unknown> = { pageNum: topupQuery.pageNum, pageSize: topupQuery.pageSize }
    if (topupQuery.status) params.status = topupQuery.status
    const r = await pageTopupRules(params as { pageNum?: number; pageSize?: number; status?: string })
    topupList.value = r.list
    topupTotal.value = r.total
  } finally {
    topupLoading.value = false
  }
}
function searchTopup() {
  topupQuery.pageNum = 1
  loadTopup()
}

const topupDialog = ref(false)
const topupEditingId = ref<number | null>(null)
const topupEditingEnabled = ref(false)
const topupForm = reactive({
  name: '',
  activityType: 'TOPUP_FIXED_GIFT',
  scopeType: 'TENANT',
  scopeId: undefined as number | undefined,
  startTime: '',
  endTime: '',
  description: '',
  ruleJson: TPL_FIXED
})

function onTypeChange(t: string) {
  if (!topupEditingId.value) topupForm.ruleJson = t === 'TOPUP_FULL_GIFT' ? TPL_FULL : TPL_FIXED
}
function openTopupCreate() {
  topupEditingId.value = null
  topupEditingEnabled.value = false
  const def = defaultScope(auth.profile)
  Object.assign(topupForm, {
    name: '',
    activityType: 'TOPUP_FIXED_GIFT',
    scopeType: def.scopeType,
    scopeId: def.scopeId,
    startTime: fmt(new Date()),
    endTime: fmt(new Date(Date.now() + 30 * 24 * 3600 * 1000)),
    description: '',
    ruleJson: TPL_FIXED
  })
  topupDialog.value = true
}
function openTopupEdit(row: ActivityVO) {
  topupEditingId.value = row.id
  topupEditingEnabled.value = row.status === 'ENABLED'
  Object.assign(topupForm, {
    name: row.name,
    activityType: row.activityType,
    scopeType: row.scopeType || 'TENANT',
    scopeId: row.scopeId,
    startTime: row.startTime || '',
    endTime: row.endTime || '',
    description: row.description || '',
    ruleJson: pretty(row.ruleJson)
  })
  topupDialog.value = true
}

async function submitTopup() {
  if (!topupForm.name.trim()) {
    ElMessage.warning('请填写规则名称')
    return
  }
  if (!topupForm.startTime || !topupForm.endTime) {
    ElMessage.warning('请选择开始/结束时间')
    return
  }
  const payload: Record<string, unknown> = {
    name: topupForm.name.trim(),
    endTime: topupForm.endTime,
    description: topupForm.description
  }
  if (!topupEditingEnabled.value) {
    let rule: unknown
    try {
      rule = JSON.parse(topupForm.ruleJson || '{}')
    } catch {
      ElMessage.error('规则 JSON 不是合法 JSON')
      return
    }
    payload.activityType = topupForm.activityType
    payload.scopeType = topupForm.scopeType
    payload.scopeId = topupForm.scopeType === 'TENANT' ? undefined : topupForm.scopeId
    payload.startTime = topupForm.startTime
    payload.ruleJson = rule
    payload.priority = 0
    payload.quotaTotal = 0
  }
  saving.value = true
  try {
    if (topupEditingId.value) {
      await updateTopupRule(topupEditingId.value, payload)
      ElMessage.success('充值规则已更新')
    } else {
      await createTopupRule(payload)
      ElMessage.success('充值规则已创建（草稿），启用后充值生效')
    }
    topupDialog.value = false
    loadTopup()
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    saving.value = false
  }
}

async function changeTopupStatus(row: ActivityVO, status: string) {
  try {
    await ElMessageBox.confirm(`确认将充值规则「${row.name}」${status === 'ENABLED' ? '启用' : '停用'}？`, '提示', {
      type: 'warning'
    })
  } catch {
    return
  }
  try {
    await updateActivityStatus(row.id, status)
    ElMessage.success('状态已更新')
    loadTopup()
  } catch (e) {
    ElMessage.error(errMsg(e))
  }
}

// ===== 发奖记录 =====
const recordQuery = reactive({
  pageNum: 1,
  pageSize: 10,
  memberId: undefined as number | undefined,
  activityId: undefined as number | undefined,
  status: ''
})
const recordList = ref<RewardRecordVO[]>([])
const recordTotal = ref(0)
const recordLoading = ref(false)

async function loadRecords() {
  recordLoading.value = true
  try {
    const params: Record<string, unknown> = { pageNum: recordQuery.pageNum, pageSize: recordQuery.pageSize }
    if (recordQuery.memberId) params.memberId = recordQuery.memberId
    if (recordQuery.activityId) params.activityId = recordQuery.activityId
    if (recordQuery.status) params.status = recordQuery.status
    const r = await pageRewardRecords(
      params as { pageNum?: number; pageSize?: number; memberId?: number; activityId?: number; status?: string }
    )
    recordList.value = r.list
    recordTotal.value = r.total
    recordsLoaded.value = true
  } finally {
    recordLoading.value = false
  }
}
function searchRecords() {
  recordQuery.pageNum = 1
  loadRecords()
}

async function retry(row: RewardRecordVO) {
  try {
    await retryRewardRecord(row.id)
    ElMessage.success('已重试')
    loadRecords()
  } catch (e) {
    ElMessage.error(errMsg(e))
  }
}

function onTabChange(name: string | number) {
  if (name === 'records' && !recordsLoaded.value) loadRecords()
}

onMounted(async () => {
  loadTopup()
  try {
    stores.value = await listStores()
  } catch {
    stores.value = []
  }
})
</script>

<style scoped>
.expand-box {
  padding: 6px 24px 10px;
}
</style>
