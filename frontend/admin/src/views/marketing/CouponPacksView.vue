<template>
  <div class="page">
    <div class="page-card">
      <div class="toolbar">
        <el-input
          v-model="query.keyword"
          placeholder="券包名称"
          clearable
          style="width: 180px"
          @keyup.enter="load"
        />
        <el-select v-model="query.status" placeholder="状态" clearable style="width: 130px" @change="load">
          <el-option v-for="s in STATUSES" :key="s" :label="s" :value="s" />
        </el-select>
        <el-button type="primary" @click="load">查询</el-button>
        <div class="spacer"></div>
        <el-button @click="load">刷新</el-button>
        <el-button type="primary" @click="openCreate">新建券包</el-button>
      </div>

      <el-table :data="list" v-loading="loading" border stripe>
        <el-table-column prop="id" label="ID" width="70" />
        <el-table-column prop="name" label="券包名称" min-width="160" />
        <el-table-column label="包含券" min-width="280">
          <template #default="{ row }">
            <div v-if="couponItems(row).length" class="pack-items">
              <el-tag v-for="it in couponItems(row)" :key="it.itemId" size="small" effect="plain" class="pack-tag">
                {{ templateName(it.itemId) }} <span v-if="(it.qty || 1) > 1">× {{ it.qty }}</span>
              </el-tag>
            </div>
            <span v-else class="muted">未配置券</span>
          </template>
        </el-table-column>
        <el-table-column label="每人限领" width="90">
          <template #default="{ row }">
            <span v-if="ruleOf(row).perMemberLimit">{{ ruleOf(row).perMemberLimit }} 次</span>
            <span v-else class="muted">不限</span>
          </template>
        </el-table-column>
        <el-table-column label="范围" width="110">
          <template #default="{ row }">{{ row.scopeType }} {{ row.scopeId ?? '' }}</template>
        </el-table-column>
        <el-table-column label="有效期" width="220">
          <template #default="{ row }">
            <div class="muted">{{ fmtTime(row.startTime) }}</div>
            <div class="muted">{{ fmtTime(row.endTime) }}</div>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag size="small" :type="statusType(row.status)">{{ row.status }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="210" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" :disabled="row.status === 'ENABLED'" @click="openEdit(row)">
              编辑
            </el-button>
            <el-button
              v-if="row.status !== 'ENABLED'"
              link
              type="success"
              @click="changeStatus(row, 'ENABLED')"
            >
              启用
            </el-button>
            <el-button v-else link type="warning" @click="changeStatus(row, 'DISABLED')">停用</el-button>
            <el-button link type="primary" :disabled="row.status !== 'ENABLED'" @click="openGrant(row)">
              发放
            </el-button>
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
      <div class="form-tip" style="margin-top: 10px">
        券包落库统一活动表（type=COUPON_PACK），包内成员为 type=COUPON 的券模板明细；启用后可按会员发放整包券，发放结果幂等（bizNo 相同不会重复发）。
      </div>
    </div>

    <!-- 新建 / 编辑券包 -->
    <el-dialog
      v-model="dialogVisible"
      :title="editingId ? '编辑券包' : '新建券包'"
      width="760px"
      destroy-on-close
    >
      <el-form label-width="100px">
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="券包名称">
              <el-input v-model="form.name" maxlength="60" placeholder="如：新客见面礼包" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="范围">
              <el-select v-model="form.scopeType" style="width: 46%" :disabled="scopeOptions.length <= 1">
                <el-option v-for="s in scopeOptions" :key="s.value" :label="s.label" :value="s.value" />
              </el-select>
              <el-select
                v-if="form.scopeType === 'STORE' && storeIds.length"
                v-model="form.scopeId"
                style="width: 50%; margin-left: 4%"
                :disabled="storeIds.length <= 1"
              >
                <el-option v-for="id in storeIds" :key="id" :label="`门店 ${id}`" :value="id" />
              </el-select>
              <el-input-number
                v-else-if="form.scopeType !== 'TENANT'"
                v-model="form.scopeId"
                :min="1"
                :disabled="form.scopeType === 'BRAND' && brandLocked"
                style="width: 50%; margin-left: 4%"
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
                style="width: 100%"
              />
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="每人限领">
              <el-input-number v-model="form.perMemberLimit" :min="0" style="width: 100%" />
              <div class="form-tip">同一会员可领取该券包的次数，0 表示不限</div>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="说明">
              <el-input v-model="form.description" maxlength="200" />
            </el-form-item>
          </el-col>
        </el-row>

        <el-form-item label="包内券">
          <div class="item-rows">
            <div v-for="(row, idx) in form.items" :key="idx" class="item-row">
              <el-select
                v-model="row.templateId"
                placeholder="选择券模板"
                filterable
                style="flex: 1"
              >
                <el-option
                  v-for="t in couponTemplates"
                  :key="t.id"
                  :label="`${t.name}（ID ${t.id} · ${couponFace(t)} · 每人限领 ${perLimitOf(t) || '不限'} · ${t.status}）`"
                  :value="t.id"
                />
              </el-select>
              <el-input-number
                v-model="row.qty"
                :min="1"
                :max="maxQty(row.templateId)"
                style="width: 110px"
                @change="row.qty = Math.min(Math.max(Number(row.qty) || 1, 1), maxQty(row.templateId))"
              />
              <el-button link type="danger" :disabled="form.items.length <= 1" @click="removeItem(idx)">
                移除
              </el-button>
            </div>
            <el-button size="small" @click="addItem">+ 添加一张券</el-button>
            <div class="form-tip">
              仅可选择本租户 type=COUPON 的券模板；请先在「优惠券」页创建并启用券模板，再创建券包。单张券数量不能超过该券模板的「每人限领」，否则发放时会被限领拦截。
            </div>
          </div>
        </el-form-item>

        <el-form-item label="生成 ruleJson">
          <pre class="json-box" style="width: 100%">{{ previewRule }}</pre>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submit">保存</el-button>
      </template>
    </el-dialog>

    <!-- 按会员发放券包 -->
    <el-dialog v-model="grantVisible" title="发放券包" width="560px" destroy-on-close>
      <el-form label-width="96px">
        <el-form-item label="券包">
          {{ grantTarget?.name }}（ID {{ grantTarget?.id }}）
        </el-form-item>
        <el-form-item label="会员 ID">
          <el-input
            v-model="grantForm.memberIdsText"
            placeholder="多个用逗号分隔，如 1,2,3"
          />
          <div class="form-tip">后端按单个会员发放，前端逐个调用并对结果汇总；重复发放受每人限领与券模板限领约束</div>
        </el-form-item>
        <el-form-item label="业务单号">
          <el-input v-model="grantForm.bizNo" placeholder="留空自动生成，用于发券幂等" />
        </el-form-item>
      </el-form>
      <el-alert v-if="grantResult" :type="grantResult.failed ? 'warning' : 'success'" :closable="false">
        <template #title>
          发放完成：会员 {{ grantResult.members }} 位，成功 {{ grantResult.success }} 张，跳过
          {{ grantResult.skipped }} 张，失败 {{ grantResult.failed }} 张
        </template>
        <div v-if="grantResult.details.length" class="muted grant-detail">
          {{ grantResult.details.join('；') }}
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
  createCouponPack,
  grantCouponPack,
  pageCouponPacks,
  pageCouponTemplates,
  updateActivityStatus,
  updateCouponPack
} from '@/api/marketing'
import { errMsg } from '@/api/request'
import { useAuthStore } from '@/stores/auth'
import { allowedScopes, defaultScope, isBrandScopeLocked, ownStoreIds } from '@/utils/scope'
import type { ActivityItemVO, ActivityVO } from '@/types'

const auth = useAuthStore()
const scopeOptions = computed(() => allowedScopes(auth.profile))
const storeIds = computed(() => ownStoreIds(auth.profile))
const brandLocked = computed(() => isBrandScopeLocked(auth.profile))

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
function fmtTime(s?: string) {
  return s ? s.replace('T', ' ').slice(0, 19) : '-'
}

// ===== 列表 =====
const list = ref<ActivityVO[]>([])
const total = ref(0)
const loading = ref(false)
const query = reactive<{ pageNum: number; pageSize: number; keyword: string; status: string }>({
  pageNum: 1,
  pageSize: 10,
  keyword: '',
  status: ''
})

async function load() {
  loading.value = true
  try {
    const params: Record<string, unknown> = { pageNum: query.pageNum, pageSize: query.pageSize }
    if (query.keyword) params.keyword = query.keyword
    if (query.status) params.status = query.status
    const r = await pageCouponPacks(params)
    list.value = r.list
    total.value = r.total
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    loading.value = false
  }
}

// ===== 券模板映射（用于展示包内券名称 & 新建时选择） =====
const couponTemplates = ref<ActivityVO[]>([])
const tplMap = computed<Record<number, ActivityVO>>(() => {
  const m: Record<number, ActivityVO> = {}
  for (const t of couponTemplates.value) m[t.id] = t
  return m
})
function templateName(id?: number) {
  if (!id) return '未知券模板'
  return tplMap.value[id]?.name || `券模板 #${id}`
}
function couponFace(t: ActivityVO) {
  const r = ruleOf(t)
  if (r.couponType === 'PERCENT') return `${(Number(r.discountRate ?? 1) * 10).toFixed(1)} 折`
  if (r.couponType === 'NO_THRESHOLD') return `无门槛减 ¥${r.discountAmount ?? 0}`
  return `减 ¥${r.discountAmount ?? 0}`
}
async function loadTemplates() {
  try {
    const r = await pageCouponTemplates({ pageNum: 1, pageSize: 100 })
    couponTemplates.value = r.list
  } catch {
    // 模板加载失败不阻断券包列表展示
  }
}
function perLimitOf(t: ActivityVO) {
  const v = Number(ruleOf(t).perMemberLimit || 0)
  return Number.isFinite(v) && v > 0 ? v : 0
}
function maxQty(templateId?: number) {
  const t = templateId ? tplMap.value[templateId] : undefined
  const limit = t ? perLimitOf(t) : 0
  return limit > 0 ? Math.min(limit, 20) : 20
}
function couponItems(row: ActivityVO): ActivityItemVO[] {
  return (row.items || []).filter((it) => it.itemType === 'COUPON')
}

// ===== 新建 / 编辑 =====
const dialogVisible = ref(false)
const submitting = ref(false)
const editingId = ref<number | null>(null)
const form = reactive({
  name: '',
  scopeType: 'TENANT',
  scopeId: undefined as number | undefined,
  startTime: '',
  endTime: '',
  perMemberLimit: 0,
  description: '',
  items: [{ templateId: undefined as number | undefined, qty: 1 }]
})

const previewRule = computed(() => {
  const rule: Record<string, unknown> = {}
  if (form.perMemberLimit && form.perMemberLimit > 0) rule.perMemberLimit = form.perMemberLimit
  return JSON.stringify(rule, null, 2)
})

function pad(n: number) {
  return String(n).padStart(2, '0')
}
function fmt(d: Date) {
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(
    d.getMinutes()
  )}:${pad(d.getSeconds())}`
}

function openCreate() {
  const now = new Date()
  const end = new Date(now.getTime() + 90 * 24 * 3600 * 1000)
  editingId.value = null
  form.name = ''
  const def = defaultScope(auth.profile)
  form.scopeType = def.scopeType
  form.scopeId = def.scopeId
  form.startTime = fmt(now)
  form.endTime = fmt(end)
  form.perMemberLimit = 0
  form.description = ''
  form.items = [{ templateId: undefined, qty: 1 }]
  loadTemplates()
  dialogVisible.value = true
}

function openEdit(row: ActivityVO) {
  editingId.value = row.id
  form.name = row.name
  form.scopeType = row.scopeType || 'TENANT'
  form.scopeId = row.scopeId
  form.startTime = fmtTime(row.startTime) === '-' ? '' : fmtTime(row.startTime)
  form.endTime = fmtTime(row.endTime) === '-' ? '' : fmtTime(row.endTime)
  form.perMemberLimit = Number(ruleOf(row).perMemberLimit || 0)
  form.description = row.description || ''
  const items = couponItems(row)
  form.items = items.length
    ? items.map((it) => ({ templateId: it.itemId, qty: it.qty || 1 }))
    : [{ templateId: undefined, qty: 1 }]
  loadTemplates()
  dialogVisible.value = true
}

function addItem() {
  form.items.push({ templateId: undefined, qty: 1 })
}
function removeItem(idx: number) {
  form.items.splice(idx, 1)
}

async function submit() {
  if (!form.name.trim()) {
    ElMessage.warning('请填写券包名称')
    return
  }
  if (form.scopeType !== 'TENANT' && !form.scopeId) {
    ElMessage.warning('请填写范围对象 ID')
    return
  }
  if (!form.startTime || !form.endTime) {
    ElMessage.warning('请选择生效 / 失效时间')
    return
  }
  const items = form.items
    .filter((r) => r.templateId)
    .map((r, i) => ({ itemType: 'COUPON', itemId: r.templateId, qty: r.qty || 1, sort: i + 1 }))
  if (!items.length) {
    ElMessage.warning('请至少选择一张券')
    return
  }
  for (const it of items) {
    if ((it.qty || 1) > maxQty(it.itemId)) {
      const limit = perLimitOf(tplMap.value[it.itemId!])
      ElMessage.warning(`「${templateName(it.itemId)}」每人限领 ${limit} 张，包内数量不能超过该值`)
      return
    }
  }
  submitting.value = true
  try {
    const payload = {
      name: form.name.trim(),
      scopeType: form.scopeType,
      scopeId: form.scopeType === 'TENANT' ? undefined : form.scopeId,
      ruleJson: JSON.parse(previewRule.value),
      startTime: form.startTime,
      endTime: form.endTime,
      description: form.description,
      items
    }
    if (editingId.value) {
      await updateCouponPack(editingId.value, payload)
      ElMessage.success('券包已更新')
    } else {
      await createCouponPack(payload)
      ElMessage.success('券包已创建（草稿状态），记得启用')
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
    await ElMessageBox.confirm(`确认${status === 'ENABLED' ? '启用' : '停用'}券包「${row.name}」？`, '提示', {
      type: 'warning'
    })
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

// ===== 发放 =====
const grantVisible = ref(false)
const granting = ref(false)
const grantTarget = ref<ActivityVO | null>(null)
const grantForm = reactive({ memberIdsText: '', bizNo: '' })
const grantResult = ref<{
  members: number
  success: number
  skipped: number
  failed: number
  details: string[]
} | null>(null)

function openGrant(row: ActivityVO) {
  grantTarget.value = row
  grantForm.memberIdsText = ''
  grantForm.bizNo = ''
  grantResult.value = null
  grantVisible.value = true
}

async function submitGrant() {
  if (!grantTarget.value) return
  const ids = grantForm.memberIdsText
    .split(/[,，\s]+/)
    .map((s) => Number(s.trim()))
    .filter((n) => Number.isFinite(n) && n > 0)
  if (!ids.length) {
    ElMessage.warning('请填写有效的会员 ID')
    return
  }
  granting.value = true
  const summary = { members: ids.length, success: 0, skipped: 0, failed: 0, details: [] as string[] }
  try {
    for (const memberId of ids) {
      try {
        const base = grantForm.bizNo.trim()
        const bizNo = base ? `${base}-${memberId}` : undefined
        const rs = await grantCouponPack(grantTarget.value.id, { memberId, bizNo })
        let ok = 0
        let skip = 0
        let fail = 0
        for (const r of rs) {
          if (r.skipped) skip++
          else if (r.instanceId) ok++
          else {
            fail++
            if (r.reason) summary.details.push(`会员 ${memberId}: ${r.reason}`)
          }
        }
        summary.success += ok
        summary.skipped += skip
        summary.failed += fail
        if (ok === 0 && skip === 0 && fail === 0) {
          summary.details.push(`会员 ${memberId}: 未发放任何券`)
        }
      } catch (e) {
        summary.failed++
        summary.details.push(`会员 ${memberId}: ${errMsg(e)}`)
      }
    }
    grantResult.value = summary
    if (summary.failed > 0) {
      ElMessage.warning('部分券包发放失败，请查看结果明细')
    } else {
      ElMessage.success('券包发放完成')
    }
  } finally {
    granting.value = false
  }
}

onMounted(() => {
  loadTemplates()
  load()
})
</script>

<style scoped>
.pack-items {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.pack-tag {
  margin: 0;
}
.item-rows {
  width: 100%;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.item-row {
  display: flex;
  gap: 8px;
  align-items: center;
}
.grant-detail {
  margin-top: 6px;
  line-height: 1.7;
  word-break: break-all;
}
</style>
