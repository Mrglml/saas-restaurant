<template>
  <div class="page">
    <div class="page-card">
      <div class="toolbar">
        <el-button type="primary" @click="openCreate">新建标签</el-button>
        <el-button type="success" :loading="refreshing" @click="doAutoRefresh">执行自动打标</el-button>
        <el-button @click="load">刷新</el-button>
        <div class="spacer"></div>
        <span class="muted">共 {{ list.length }} 个标签；MANUAL 为运营手动打标，AUTO 为规则驱动标签（保存即打标，定时任务每 5 分钟刷新）</span>
      </div>
      <el-table :data="list" v-loading="loading" border stripe>
        <el-table-column prop="id" label="ID" width="70" />
        <el-table-column prop="name" label="标签名称" min-width="160" />
        <el-table-column label="类型" width="120">
          <template #default="{ row }">
            <el-tag size="small" :type="row.ruleType === 'AUTO' ? 'warning' : 'primary'" effect="plain">
              {{ row.ruleType === 'AUTO' ? 'AUTO 自动' : 'MANUAL 手动' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="规则 JSON" min-width="240">
          <template #default="{ row }">
            <pre v-if="row.ruleJson" class="json-box">{{ row.ruleJson }}</pre>
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <el-tag :type="row.status === 1 ? 'success' : 'info'" size="small">
              {{ row.status === 1 ? '启用' : '停用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="创建时间" width="170">
          <template #default="{ row }">
            <span class="muted">{{ fmtTime(row.createdAt) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="220" fixed="right">
          <template #default="{ row }">
            <el-button link type="success" @click="openBind(row)">给会员打标</el-button>
            <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
            <el-button link type="danger" @click="doDelete(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <!-- 新建 / 编辑标签 -->
    <el-dialog v-model="dialogVisible" :title="editingId ? '编辑标签' : '新建标签'" width="600px" destroy-on-close>
      <el-form label-width="96px">
        <el-form-item label="标签名称">
          <el-input v-model="form.name" maxlength="40" placeholder="如：高活跃 / 辣味偏好" />
        </el-form-item>
        <el-form-item label="标签类型">
          <el-radio-group v-model="form.ruleType">
            <el-radio-button label="MANUAL">手动打标</el-radio-button>
            <el-radio-button label="AUTO">自动规则</el-radio-button>
          </el-radio-group>
          <div class="form-tip">
            MANUAL：由运营在「给会员打标」中绑定；AUTO：保存后立即按规则 JSON 给命中会员打标（source=AUTO），定时任务每 5 分钟刷新；规则变更/停用只清理自动绑定，手工绑定保留。
          </div>
        </el-form-item>
        <el-form-item v-if="form.ruleType === 'AUTO'" label="规则 JSON">
          <el-input
            v-model="form.ruleJson"
            type="textarea"
            :rows="5"
            class="mono"
            placeholder='{"field":"points","op":">=","value":300}'
          />
          <div class="form-tip">
            与分群同一套条件 DSL：叶子 {field, op, value} 或 {"and":[...]} / {"or":[...]} / {"not":{...}}；字段 level、growth、points、balance、total_amount、order_count、avg_amount、last_order_days、register_days、tag、store；操作符 = != &gt;= &lt;= &gt; &lt; in not_in。
          </div>
        </el-form-item>
        <el-form-item label="状态">
          <el-switch v-model="form.enabled" active-text="启用" inactive-text="停用" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submit">保存</el-button>
      </template>
    </el-dialog>

    <!-- 给会员打标 -->
    <el-dialog v-model="bindVisible" title="给会员打标" width="480px" destroy-on-close>
      <el-form label-width="90px">
        <el-form-item label="标签">
          {{ bindTarget?.name }}（ID {{ bindTarget?.id }}）
        </el-form-item>
        <el-form-item label="会员 ID">
          <el-input v-model="bindMemberId" placeholder="输入会员 ID，如 1" />
          <div class="form-tip">重复绑定同一标签幂等忽略；绑定结果可在「会员管理」详情中查看。</div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="bindVisible = false">取消</el-button>
        <el-button type="primary" :loading="binding" @click="submitBind">确认打标</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { bindMemberTags, createTag, deleteTag, listTags, refreshAutoTags, updateTag } from '@/api/member'
import { errMsg } from '@/api/request'
import type { MemTagVO } from '@/types'

const list = ref<MemTagVO[]>([])
const loading = ref(false)
const refreshing = ref(false)

async function doAutoRefresh() {
  refreshing.value = true
  try {
    const r = await refreshAutoTags()
    const failed = r.failed ? `，失败 ${r.failed} 个（标签 ${r.failedTagIds.join(', ')}）` : ''
    ElMessage.success(`自动打标完成：处理 ${r.tags} 个标签，命中 ${r.matched} 人，新增 ${r.added}，移除 ${r.removed}${failed}`)
    await load()
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    refreshing.value = false
  }
}

function fmtTime(s?: string) {
  return s ? s.replace('T', ' ').slice(0, 19) : '-'
}

async function load() {
  loading.value = true
  try {
    list.value = await listTags()
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    loading.value = false
  }
}

// ===== 新建 / 编辑 =====
const dialogVisible = ref(false)
const submitting = ref(false)
const editingId = ref<number | null>(null)
const form = reactive({ name: '', ruleType: 'MANUAL', ruleJson: '', enabled: true })

function openCreate() {
  editingId.value = null
  form.name = ''
  form.ruleType = 'MANUAL'
  form.ruleJson = ''
  form.enabled = true
  dialogVisible.value = true
}

function openEdit(row: MemTagVO) {
  editingId.value = row.id
  form.name = row.name
  form.ruleType = row.ruleType || 'MANUAL'
  form.ruleJson = row.ruleJson || ''
  form.enabled = row.status !== 0
  dialogVisible.value = true
}

async function submit() {
  if (!form.name.trim()) {
    ElMessage.warning('请填写标签名称')
    return
  }
  if (form.ruleType === 'AUTO' && form.ruleJson.trim()) {
    try {
      JSON.parse(form.ruleJson)
    } catch {
      ElMessage.error('规则 JSON 不是合法 JSON')
      return
    }
  }
  submitting.value = true
  try {
    const payload = {
      name: form.name.trim(),
      ruleType: form.ruleType,
      ruleJson: form.ruleType === 'AUTO' ? form.ruleJson.trim() : '',
      status: form.enabled ? 1 : 0
    }
    if (editingId.value) {
      await updateTag(editingId.value, payload)
      ElMessage.success(form.ruleType === 'AUTO' ? '标签已更新并自动打标' : '标签已更新')
    } else {
      await createTag(payload)
      ElMessage.success(form.ruleType === 'AUTO' ? '标签已创建并自动打标' : '标签已创建')
    }
    dialogVisible.value = false
    load()
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    submitting.value = false
  }
}

async function doDelete(row: MemTagVO) {
  try {
    await ElMessageBox.confirm(`确认删除标签「${row.name}」？将同时解除该标签与所有会员的绑定。`, '提示', {
      type: 'warning'
    })
  } catch {
    return
  }
  try {
    await deleteTag(row.id)
    ElMessage.success('已删除')
    load()
  } catch (e) {
    ElMessage.error(errMsg(e))
  }
}

// ===== 给会员打标 =====
const bindVisible = ref(false)
const binding = ref(false)
const bindTarget = ref<MemTagVO | null>(null)
const bindMemberId = ref('')

function openBind(row: MemTagVO) {
  bindTarget.value = row
  bindMemberId.value = ''
  bindVisible.value = true
}

async function submitBind() {
  const memberId = Number(bindMemberId.value.trim())
  if (!Number.isFinite(memberId) || memberId <= 0) {
    ElMessage.warning('请输入有效的会员 ID')
    return
  }
  if (!bindTarget.value) return
  binding.value = true
  try {
    const tagIds = await bindMemberTags(memberId, [bindTarget.value.id])
    ElMessage.success(`已为会员 ${memberId} 打标（当前标签：${tagIds.join(', ')}）`)
    bindVisible.value = false
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    binding.value = false
  }
}

onMounted(load)
</script>
