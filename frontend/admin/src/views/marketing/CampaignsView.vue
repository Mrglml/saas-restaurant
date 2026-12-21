<template>
  <div class="page">
    <div class="page-card">
      <div class="toolbar">
        <el-select v-model="query.status" placeholder="状态" clearable style="width: 130px" @change="search">
          <el-option v-for="s in STATUSES" :key="s" :label="s" :value="s" />
        </el-select>
        <el-button type="primary" @click="search">查询</el-button>
        <div class="spacer"></div>
        <span class="muted" style="margin-right: 8px">快速预览分群：</span>
        <el-select v-model="quickSegmentId" placeholder="选择分群" clearable style="width: 180px">
          <el-option v-for="s in segments" :key="s.id" :label="`${s.name}（${s.id}）`" :value="s.id" />
        </el-select>
        <el-button :disabled="!quickSegmentId" @click="quickPreview">预览人数</el-button>
        <el-tag v-if="quickPreviewResult" size="large" :type="quickPreviewResult.exists ? 'success' : 'warning'">
          {{ quickPreviewResult.exists ? `命中 ${quickPreviewResult.count} 人` : '分群不存在' }}
        </el-tag>
        <el-button type="primary" @click="openCreate">新建精准营销</el-button>
      </div>

      <p class="muted" style="margin: 0 0 12px">
        精准营销活动（activity_type = COUPON_DIRECTED）参数：segmentId（目标分群）、couponActivityId（券模板活动 ID）、qty（每人张数）、
        channel、skipGranted（已持有同模板券则跳过）。执行时按分群成员表逐个发券并记录明细。
      </p>

      <el-table :data="list" v-loading="loading" border stripe>
        <el-table-column prop="id" label="ID" width="70" />
        <el-table-column prop="name" label="活动名称" min-width="150" />
        <el-table-column label="规则参数" min-width="260">
          <template #default="{ row }">
            <span class="mono">
              分群 {{ ruleOf(row).segmentId ?? '-' }} → 券模板 {{ ruleOf(row).couponActivityId ?? '-' }} ×
              {{ ruleOf(row).qty ?? 1 }} · {{ ruleOf(row).channel || '-' }} ·
              {{ ruleOf(row).skipGranted === false ? '不跳过已持有' : '跳过已持有' }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="时间窗" width="190">
          <template #default="{ row }">
            <div class="muted">{{ row.startTime || '-' }}</div>
            <div class="muted">{{ row.endTime || '-' }}</div>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag size="small" :type="statusType(row.status)">{{ row.status }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="300" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openPreview(row)">预览</el-button>
            <el-button link type="success" @click="doExecute(row)">执行</el-button>
            <el-button link type="primary" @click="openMembers(row)">明细</el-button>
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
          layout="total, prev, pager, next"
          @current-change="load"
        />
      </div>
    </div>

    <el-dialog v-model="dialogVisible" :title="editingId ? '编辑精准营销' : '新建精准营销'" width="640px" destroy-on-close>
      <el-form label-width="100px">
        <el-form-item label="活动名称">
          <el-input v-model="form.name" maxlength="60" placeholder="如：高价值会员定向发券" />
        </el-form-item>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="目标分群">
              <el-select v-model="form.segmentId" style="width: 100%" placeholder="选择分群">
                <el-option v-for="s in segments" :key="s.id" :label="`${s.name}（${s.id}）`" :value="s.id" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="券模板">
              <el-select v-model="form.couponActivityId" style="width: 100%" placeholder="选择券模板">
                <el-option v-for="t in templates" :key="t.id" :label="`${t.name}（${t.id}）`" :value="t.id" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="12">
          <el-col :span="8">
            <el-form-item label="每人张数">
              <el-input-number v-model="form.qty" :min="1" :max="10" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="渠道">
              <el-select v-model="form.channel" style="width: 100%">
                <el-option label="SITE 站内" value="SITE" />
                <el-option label="SMS 短信" value="SMS" />
                <el-option label="WECHAT 微信" value="WECHAT" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="跳过已持有">
              <el-switch v-model="form.skipGranted" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="开始时间">
              <el-date-picker v-model="form.startTime" type="datetime" value-format="YYYY-MM-DD HH:mm:ss" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="结束时间">
              <el-date-picker v-model="form.endTime" type="datetime" value-format="YYYY-MM-DD HH:mm:ss" style="width: 100%" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="说明">
          <el-input v-model="form.description" maxlength="200" />
        </el-form-item>
        <el-form-item label="生成 ruleJson">
          <pre class="json-box" style="width: 100%">{{ buildRule() }}</pre>
        </el-form-item>
        <el-alert
          v-if="!form.segmentId || !form.couponActivityId"
          type="info"
          :closable="false"
          title="请先选择分群与券模板；分群需先刷新固化成员，执行时才会命中。"
        />
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submit">保存</el-button>
      </template>
    </el-dialog>

    <el-drawer v-model="membersVisible" :title="`执行明细 · ${membersTitle}`" size="70%">
      <el-table :data="members" v-loading="membersLoading" border stripe size="small">
        <el-table-column prop="id" label="ID" width="70" />
        <el-table-column prop="memberId" label="会员 ID" width="90" />
        <el-table-column prop="status" label="状态" width="100">
          <template #default="{ row }">
            <el-tag size="small" :type="row.status === 'SENT' ? 'success' : 'info'">{{ row.status }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="couponInstanceId" label="券实例" width="100">
          <template #default="{ row }">{{ row.couponInstanceId || '-' }}</template>
        </el-table-column>
        <el-table-column prop="reason" label="跳过/失败原因" min-width="180">
          <template #default="{ row }">{{ row.reason || '-' }}</template>
        </el-table-column>
        <el-table-column prop="bizNo" label="批次号" width="180" />
        <el-table-column prop="createdAt" label="时间" width="165" />
      </el-table>
      <div class="pager">
        <el-pagination
          v-model:current-page="memberQuery.pageNum"
          :page-size="memberQuery.pageSize"
          :total="memberTotal"
          layout="total, prev, pager, next"
          @current-change="loadMembers"
        />
      </div>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  createCampaign,
  executeCampaign,
  pageCampaignMembers,
  pageCampaigns,
  pageCouponTemplates,
  previewCampaign,
  updateActivityStatus,
  updateCampaign
} from '@/api/marketing'
import { listSegments } from '@/api/member'
import { errMsg } from '@/api/request'
import { useAuthStore } from '@/stores/auth'
import { defaultScope } from '@/utils/scope'
import type {
  ActivityJoinVO,
  ActivityVO,
  CampaignPreviewVO,
  SegmentVO
} from '@/types'

const auth = useAuthStore()
const editScope = ref<{ scopeType: string; scopeId?: number } | null>(null)

const STATUSES = ['DRAFT', 'ENABLED', 'DISABLED', 'EXPIRED']

function statusType(s: string): 'info' | 'success' | 'warning' | 'danger' {
  if (s === 'ENABLED') return 'success'
  if (s === 'DISABLED') return 'warning'
  if (s === 'EXPIRED') return 'danger'
  return 'info'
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

const segments = ref<SegmentVO[]>([])
const templates = ref<ActivityVO[]>([])
const list = ref<ActivityVO[]>([])
const total = ref(0)
const loading = ref(false)
const query = reactive({ pageNum: 1, pageSize: 10, status: '' })

async function load() {
  loading.value = true
  try {
    const params: Record<string, unknown> = { pageNum: query.pageNum, pageSize: query.pageSize }
    if (query.status) params.status = query.status
    const r = await pageCampaigns(params)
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

const quickSegmentId = ref<number | undefined>(undefined)
const quickPreviewResult = ref<CampaignPreviewVO | null>(null)

async function quickPreview() {
  if (!quickSegmentId.value) return
  try {
    quickPreviewResult.value = await previewCampaign({ segmentId: quickSegmentId.value })
  } catch (e) {
    ElMessage.error(errMsg(e))
  }
}

const dialogVisible = ref(false)
const submitting = ref(false)
const editingId = ref<number | null>(null)
const form = reactive({
  name: '',
  segmentId: undefined as number | undefined,
  couponActivityId: undefined as number | undefined,
  qty: 1,
  channel: 'SITE',
  skipGranted: true,
  startTime: '',
  endTime: '',
  description: ''
})

function buildRule(): string {
  const rule: Record<string, unknown> = {
    segmentId: form.segmentId || 0,
    couponActivityId: form.couponActivityId || 0,
    qty: form.qty,
    channel: form.channel,
    skipGranted: form.skipGranted
  }
  return JSON.stringify(rule, null, 2)
}

function pad(n: number) {
  return String(n).padStart(2, '0')
}
function fmt(d: Date) {
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}

function openCreate() {
  editingId.value = null
  editScope.value = null
  const now = new Date()
  const end = new Date(now.getTime() + 30 * 24 * 3600 * 1000)
  form.name = ''
  form.segmentId = segments.value[0]?.id
  form.couponActivityId = templates.value[0]?.id
  form.qty = 1
  form.channel = 'SITE'
  form.skipGranted = true
  form.startTime = fmt(now)
  form.endTime = fmt(end)
  form.description = ''
  dialogVisible.value = true
}

function openEdit(row: ActivityVO) {
  const r = ruleOf(row)
  editingId.value = row.id
  editScope.value = { scopeType: row.scopeType || 'TENANT', scopeId: row.scopeId }
  form.name = row.name
  form.segmentId = Number(r.segmentId) || undefined
  form.couponActivityId = Number(r.couponActivityId) || undefined
  form.qty = Number(r.qty) || 1
  form.channel = r.channel || 'SITE'
  form.skipGranted = r.skipGranted !== false
  form.startTime = row.startTime || ''
  form.endTime = row.endTime || ''
  form.description = row.description || ''
  dialogVisible.value = true
}

async function submit() {
  if (!form.name.trim()) {
    ElMessage.warning('请填写活动名称')
    return
  }
  if (!form.segmentId || !form.couponActivityId) {
    ElMessage.warning('请选择目标分群与券模板')
    return
  }
  submitting.value = true
  try {
    const scope = editingId.value && editScope.value ? editScope.value : defaultScope(auth.profile)
    const payload = {
      name: form.name.trim(),
      activityType: 'COUPON_DIRECTED',
      scopeType: scope.scopeType,
      scopeId: scope.scopeType === 'TENANT' ? undefined : scope.scopeId,
      ruleJson: JSON.parse(buildRule()),
      startTime: form.startTime || undefined,
      endTime: form.endTime || undefined,
      description: form.description
    }
    if (editingId.value) {
      await updateCampaign(editingId.value, payload)
      ElMessage.success('已更新精准营销活动')
    } else {
      await createCampaign(payload)
      ElMessage.success('已创建精准营销活动（草稿），请启用后执行')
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
    await ElMessageBox.confirm(`确认${status === 'ENABLED' ? '启用' : '停用'}「${row.name}」？`, '提示', { type: 'warning' })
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

async function openPreview(row: ActivityVO) {
  const r = ruleOf(row)
  try {
    const res = await previewCampaign(r.segmentId ? { segmentId: Number(r.segmentId) } : { ruleJson: r })
    ElMessage.success(res.exists ? `预计命中 ${res.count} 人` : '分群不存在或已删除')
    load()
  } catch (e) {
    ElMessage.error(errMsg(e))
  }
}

async function doExecute(row: ActivityVO) {
  try {
    await ElMessageBox.confirm(`确认执行「${row.name}」并给分群成员发券？`, '执行确认', { type: 'warning' })
  } catch {
    return
  }
  try {
    const r = await executeCampaign(row.id)
    ElMessage.success(`执行完成：命中 ${r.total} 人，发券 ${r.sent}，跳过 ${r.skipped}，失败 ${r.failed}`)
    openMembers(row)
  } catch (e) {
    ElMessage.error(errMsg(e))
  }
}

const membersVisible = ref(false)
const membersLoading = ref(false)
const membersTitle = ref('')
const members = ref<ActivityJoinVO[]>([])
const memberTotal = ref(0)
const memberQuery = reactive({ pageNum: 1, pageSize: 10, status: '' })
const currentCampaignId = ref<number>(0)

async function loadMembers() {
  if (!currentCampaignId.value) return
  membersLoading.value = true
  try {
    const params: Record<string, unknown> = { pageNum: memberQuery.pageNum, pageSize: memberQuery.pageSize }
    if (memberQuery.status) params.status = memberQuery.status
    const r = await pageCampaignMembers(currentCampaignId.value, params)
    members.value = r.list
    memberTotal.value = r.total
  } finally {
    membersLoading.value = false
  }
}

function openMembers(row: ActivityVO) {
  currentCampaignId.value = row.id
  membersTitle.value = row.name
  memberQuery.pageNum = 1
  membersVisible.value = true
  loadMembers()
}

onMounted(async () => {
  try {
    const [seg, tpl] = await Promise.all([
      listSegments(),
      pageCouponTemplates({ pageNum: 1, pageSize: 100 })
    ])
    segments.value = seg
    templates.value = tpl.list
  } catch {
    // 忽略：页面仍可查看列表
  }
  load()
})
</script>
