<template>
  <div class="page">
    <div class="page-card">
      <div class="toolbar">
        <span class="label">门店</span>
        <el-select v-model="storeId" style="width: 220px" placeholder="选择门店" @change="loadEffective">
          <el-option v-for="s in stores" :key="s.id" :label="`${s.name}（${s.id}）`" :value="s.id" />
        </el-select>
        <el-button @click="loadEffective">刷新</el-button>
        <div class="spacer"></div>
        <el-button v-if="auth.can('member:rule:write')" type="primary" @click="openDialog('set')">设置规则</el-button>
        <el-button v-if="auth.can('member:rule:push') && !single && ['ALL','BRAND'].includes(auth.profile?.dataScope || '')" type="warning" @click="openDialog('push')">强制下发</el-button>
        <el-button @click="openAudit">审计记录</el-button>
      </div>

      <p class="muted" style="margin: 0 0 12px">
        {{ single ? '本店可逐项设置会员规则，未设置的项目沿用默认值。' : '门店自定义优先，其次为所属品牌和总部默认。直属门店跳过品牌层。修改默认值会保留门店已覆盖的项目。' }}
      </p>

      <el-table :data="rows" v-loading="loading" border stripe>
        <el-table-column prop="ruleKey" label="规则 KEY" width="230">
          <template #default="{ row }">
            <span class="mono">{{ row.ruleKey }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="label" label="说明" min-width="190" />
        <el-table-column prop="value" label="生效值" width="140">
          <template #default="{ row }">
            <span class="money">{{ row.value ?? '-' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="来源" width="120">
          <template #default="{ row }">
            <el-tag v-if="row.source" :type="sourceType(row.source)" size="small">{{ row.source }}</el-tag>
            <span v-else>-</span>
          </template>
        </el-table-column>
        <el-table-column v-if="auth.can('member:rule:write')" label="门店设置" width="126">
          <template #default="{row}">
            <el-button v-if="row.source==='STORE'" link type="primary" @click="restore(row.ruleKey)">恢复默认</el-button>
          </template>
        </el-table-column>
        <el-table-column prop="version" label="版本" width="90" />
      </el-table>
    </div>

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="680px" destroy-on-close>
      <el-alert
        v-if="mode === 'push'"
        type="warning"
        :closable="false"
        show-icon
        title="强制下发会删除下层（品牌/门店）对应 KEY 的覆盖并写入当前层默认值，同时记录审计。"
        style="margin-bottom: 12px"
      />
      <el-form :model="form" label-width="90px">
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="作用层">
              <el-select v-model="form.scopeType" style="width: 100%" @change="onScopeChange">
                <el-option v-if="mode==='set'" label="本店设置" value="STORE" />
                <el-option v-if="!single && currentStore?.brandId && ['ALL','BRAND'].includes(auth.profile?.dataScope || '')" label="当前品牌默认" value="BRAND" />
                <el-option v-if="!single && auth.profile?.dataScope==='ALL'" label="总部默认" value="TENANT" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="作用对象" v-if="form.scopeType !== 'TENANT'">
              {{ form.scopeType==='STORE' ? currentStore?.name : '品牌编号 '+form.scopeId }}
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="规则项">
          <div class="rule-list">
            <div v-for="(it, idx) in form.items" :key="idx" class="rule-row">
              <el-select v-model="it.ruleKey" style="width: 240px" placeholder="规则 KEY">
                <el-option v-for="k in RULE_KEYS" :key="k.key" :label="`${k.key} · ${k.label}`" :value="k.key" />
              </el-select>
              <el-input v-model="it.ruleValue" placeholder="规则值，如 0.90" style="flex: 1" />
              <el-button link type="danger" @click="form.items.splice(idx, 1)">移除</el-button>
            </div>
            <el-button size="small" @click="form.items.push({ ruleKey: '', ruleValue: '' })">+ 添加规则项</el-button>
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitDialog">确定</el-button>
      </template>
    </el-dialog>

    <el-drawer v-model="auditVisible" title="会员规则审计" size="70%">
      <el-table :data="auditList" v-loading="auditLoading" border stripe size="small">
        <el-table-column prop="id" label="ID" width="70" />
        <el-table-column label="作用层" width="150">
          <template #default="{ row }">{{ row.scopeType }} {{ row.scopeId ?? '' }}</template>
        </el-table-column>
        <el-table-column prop="ruleKey" label="KEY" width="200" />
        <el-table-column prop="action" label="动作" width="120" />
        <el-table-column label="变更" min-width="200">
          <template #default="{ row }">
            <span class="muted">{{ row.oldValue ?? '-' }}</span> → <b>{{ row.newValue ?? '-' }}</b>
            <span v-if="row.removedStoreOverrides" class="muted">（清除下层覆盖 {{ row.removedStoreOverrides }} 条）</span>
          </template>
        </el-table-column>
        <el-table-column prop="operatorId" label="操作人" width="90" />
        <el-table-column prop="createdAt" label="时间" width="165" />
      </el-table>
      <div class="pager">
        <el-pagination
          v-model:current-page="auditQuery.pageNum"
          v-model:page-size="auditQuery.pageSize"
          :total="auditTotal"
          layout="total, prev, pager, next"
          @current-change="loadAudit"
        />
      </div>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { deleteRule } from '@/api/member'
import { ElMessage,ElMessageBox } from 'element-plus'
import { listStores } from '@/api/org'
import {
  effectiveRules,
  forcePushRules,
  pageRuleAudit,
  setRules
} from '@/api/member'
import { errMsg } from '@/api/request'
import { useAuthStore } from '@/stores/auth'
import type { StoreVO } from '@/types'

const RULE_KEYS = [
  { key: 'MEMBER.DISCOUNT', label: '会员折扣率' },
  { key: 'POINT.EARN_PER_YUAN', label: '每元得积分' },
  { key: 'POINT.MAX_DEDUCT_RATE', label: '积分最高抵扣比例' },
  { key: 'POINT.DEDUCT_PER_POINT', label: '每积分抵扣金额' },
  { key: 'POINT.EXPIRE_DAYS', label: '积分有效期(天)' },
  { key: 'GROWTH.PER_YUAN', label: '每元得成长值' },
  { key: 'SIGN_IN.POINTS', label: '签到积分' }
]
const LABEL_MAP: Record<string, string> = Object.fromEntries(RULE_KEYS.map((k) => [k.key, k.label]))

const auth = useAuthStore()
const stores = ref<StoreVO[]>([])
const storeId = ref<number | undefined>(undefined)
const loading = ref(false)

interface RuleRow {
  ruleKey: string
  label: string
  value?: string
  source?: string
  version?: number
}
const rows = ref<RuleRow[]>([])

function sourceType(s: string): 'info' | 'success' | 'warning' | 'danger' | 'primary' {
  if (s === 'STORE') return 'warning'
  if (s === 'BRAND') return 'success'
  if (s === 'TENANT') return 'primary'
  return 'info'
}

async function loadEffective() {
  loading.value = true
  try {
    const res = await effectiveRules(storeId.value)
    const map = res.rules || {}
    rows.value = RULE_KEYS.map((k) => ({
      ruleKey: k.key,
      label: k.label,
      value: map[k.key]?.value,
      source: map[k.key]?.source,
      version: map[k.key]?.version
    }))
  } finally {
    loading.value = false
  }
}

const currentStore = computed(() => stores.value.find((s) => s.id === storeId.value))

const dialogVisible = ref(false)
const submitting = ref(false)
const mode = ref<'set' | 'push'>('set')
const form = reactive<{
  scopeType: string
  scopeId?: number
  items: Array<{ ruleKey: string; ruleValue: string }>
}>({ scopeType: 'STORE', scopeId: undefined, items: [] })
const dialogTitle = computed(() => (mode.value === 'push' ? '强制下发会员规则' : '设置会员规则（覆盖）'))

const single = computed(()=>auth.profile?.tenantMode==='SINGLE')
async function restore(key:string) {
  const id = storeId.value
  if (!id || !await ElMessageBox.confirm('确认清除本店 '+key+' 的覆盖值？').then(()=>true,()=>false)) return
  try {
    await deleteRule('STORE',key,id)
    await loadEffective()
  } catch(e) { ElMessage.error(errMsg(e)) }
}
function openDialog(m: 'set' | 'push') {
  mode.value = m
  form.scopeType = m==='set' ? 'STORE' : auth.profile?.dataScope==='ALL' ? 'TENANT' : 'BRAND'
  onScopeChange()
  form.items = [{ruleKey:'',ruleValue:''}]
  dialogVisible.value = true
}

function onScopeChange() {
  if (form.scopeType === 'STORE') form.scopeId = storeId.value
  else if (form.scopeType === 'BRAND') form.scopeId = currentStore.value?.brandId || auth.profile?.brandId
  else form.scopeId = undefined
}

async function submitDialog() {
  const items = form.items.filter((i) => i.ruleKey && String(i.ruleValue).trim() !== '')
  if (!items.length) {
    ElMessage.warning('请至少填写一条有效规则项')
    return
  }
  if (form.scopeType !== 'TENANT' && !form.scopeId) {
    ElMessage.warning('请填写作用对象 ID')
    return
  }
  submitting.value = true
  try {
    const payload = { scopeType: form.scopeType, scopeId: form.scopeId, items }
    if (mode.value === 'push') {
      if (!await ElMessageBox.confirm('这会清除下级同名规则的自定义值，确认强制下发？').then(()=>true,()=>false)) return
      const r = await forcePushRules(payload)
      ElMessage.success(`强制下发成功，清除下层覆盖 ${r.removedOverrides} 条，版本 ${r.version}`)
    } else {
      const r = await setRules(payload)
      ElMessage.success(`已写入 ${r.items?.length ?? items.length} 条规则`)
    }
    dialogVisible.value = false
    await loadEffective()
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    submitting.value = false
  }
}

const auditVisible = ref(false)
const auditLoading = ref(false)
const auditList = ref<Array<Record<string, unknown>>>([])
const auditTotal = ref(0)
const auditQuery = reactive({ pageNum: 1, pageSize: 10 })

async function loadAudit() {
  auditLoading.value = true
  try {
    const r = await pageRuleAudit({ ...auditQuery })
    auditList.value = r.list
    auditTotal.value = r.total
  } finally {
    auditLoading.value = false
  }
}

function openAudit() {
  auditVisible.value = true
  auditQuery.pageNum = 1
  loadAudit()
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
    await loadEffective()
  } else {
    rows.value = RULE_KEYS.map((k) => ({ ruleKey: k.key, label: k.label }))
  }
})

</script>

<style scoped>
.label {
  font-size: 13px;
  color: var(--app-text-secondary);
}
.rule-list {
  width: 100%;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.rule-row {
  display: flex;
  gap: 8px;
  align-items: center;
}
</style>
