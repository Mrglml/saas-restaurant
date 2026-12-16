<template>
  <div class="page">
    <div class="page-card">
      <div class="toolbar">
        <el-button type="primary" @click="openCreate">新建分群</el-button>
        <el-button @click="load">刷新</el-button>
        <div class="spacer"></div>
        <span class="muted">分群规则为 JSON DSL：{"and":[...]} / {"or":[...]} / {"not":{...}}，叶子 {field,op,value}</span>
      </div>
      <el-table :data="list" v-loading="loading" border stripe>
        <el-table-column prop="id" label="ID" width="70" />
        <el-table-column prop="name" label="分群名称" width="150" />
        <el-table-column label="规则 DSL" min-width="260">
          <template #default="{ row }">
            <pre class="json-box">{{ row.ruleJson }}</pre>
          </template>
        </el-table-column>
        <el-table-column prop="memberCount" label="成员数" width="90" />
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <el-tag :type="row.status === 1 ? 'success' : 'info'" size="small">
              {{ row.status === 1 ? '启用' : '停用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="lastRefreshAt" label="最近刷新" width="165" />
        <el-table-column label="操作" width="230" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="doPreview(row)">预览</el-button>
            <el-button link type="success" @click="doRefresh(row)">刷新成员</el-button>
            <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
            <el-button link type="danger" @click="doDelete(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <el-card v-if="previewResult" class="preview-card" shadow="never">
      <template #header>
        <div class="preview-head">
          <span>分群预览结果：{{ previewTitle }}</span>
          <el-button link @click="previewResult = null">关闭</el-button>
        </div>
      </template>
      <div>命中 <b class="money">{{ previewResult.count }}</b> 位会员，样例 ID：
        <el-tag v-for="id in previewResult.sample" :key="id" size="small" style="margin-right: 6px">{{ id }}</el-tag>
        <span v-if="!previewResult.sample.length" class="muted">无</span>
      </div>
    </el-card>

    <el-dialog v-model="dialogVisible" :title="editingId ? '编辑分群' : '新建分群'" width="660px" destroy-on-close>
      <el-form label-width="90px">
        <el-form-item label="分群名称">
          <el-input v-model="form.name" placeholder="如：高价值会员" maxlength="40" />
        </el-form-item>
        <el-form-item label="状态">
          <el-switch v-model="form.enabled" active-text="启用" inactive-text="停用" />
        </el-form-item>
        <el-form-item label="规则 DSL">
          <el-input v-model="form.ruleJson" type="textarea" :rows="7" class="mono" placeholder='{"and":[{"field":"points","op":">=","value":300}]}' />
          <div class="form-tip">
            常用字段：level（等级序号）、growth（成长值）、points（积分）、balance（余额）、order_count（消费次数）、avg_amount（客单价）、total_amount（累计消费）；
            操作符：= != &gt; &gt;= &lt; &lt;=（或 eq ne gt gte lt lte）。
          </div>
          <div class="tpl-row">
            <span class="muted">快速模板：</span>
            <el-tag
              v-for="t in templates"
              :key="t.label"
              size="small"
              effect="plain"
              class="tpl-tag"
              @click="form.ruleJson = JSON.stringify(t.rule)"
            >{{ t.label }}</el-tag>
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button @click="previewDraft">预览当前规则</el-button>
        <el-button type="primary" :loading="submitting" @click="submit">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  createSegment,
  deleteSegment,
  listSegments,
  previewSegment,
  refreshSegment,
  updateSegment
} from '@/api/member'
import { errMsg } from '@/api/request'
import type { SegmentVO } from '@/types'

const list = ref<SegmentVO[]>([])
const loading = ref(false)

const templates = [
  { label: '积分 ≥ 300', rule: { and: [{ field: 'points', op: '>=', value: 300 }] } },
  { label: '成长值 ≥ 500', rule: { and: [{ field: 'growth', op: '>=', value: 500 }] } },
  { label: '等级 ≥ 2', rule: { and: [{ field: 'level', op: '>=', value: 2 }] } },
  { label: '消费次数 ≥ 1', rule: { and: [{ field: 'order_count', op: '>=', value: 1 }] } },
  {
    label: '积分≥100 且 等级≥2',
    rule: {
      and: [
        { field: 'points', op: '>=', value: 100 },
        { field: 'level', op: '>=', value: 2 }
      ]
    }
  }
]

async function load() {
  loading.value = true
  try {
    list.value = await listSegments()
  } finally {
    loading.value = false
  }
}

const previewResult = ref<{ count: number; sample: number[] } | null>(null)
const previewTitle = ref('')

async function doPreview(row: SegmentVO) {
  try {
    const r = await previewSegment({ segmentId: row.id })
    previewResult.value = r
    previewTitle.value = row.name
  } catch (e) {
    ElMessage.error(errMsg(e))
  }
}

async function doRefresh(row: SegmentVO) {
  try {
    const n = await refreshSegment(row.id)
    ElMessage.success(`已刷新，固化成员 ${n} 人`)
    load()
  } catch (e) {
    ElMessage.error(errMsg(e))
  }
}

async function doDelete(row: SegmentVO) {
  try {
    await ElMessageBox.confirm(`确认删除分群「${row.name}」？`, '提示', { type: 'warning' })
  } catch {
    return
  }
  try {
    await deleteSegment(row.id)
    ElMessage.success('已删除')
    load()
  } catch (e) {
    ElMessage.error(errMsg(e))
  }
}

const dialogVisible = ref(false)
const submitting = ref(false)
const editingId = ref<number | null>(null)
const form = reactive({ name: '', ruleJson: '', enabled: true })

function openCreate() {
  editingId.value = null
  form.name = ''
  form.ruleJson = JSON.stringify(templates[0].rule)
  form.enabled = true
  dialogVisible.value = true
}

function openEdit(row: SegmentVO) {
  editingId.value = row.id
  form.name = row.name
  form.ruleJson = row.ruleJson
  form.enabled = row.status !== 0
  dialogVisible.value = true
}

function parseRule(): unknown {
  try {
    return JSON.parse(form.ruleJson)
  } catch {
    ElMessage.error('规则 DSL 不是合法 JSON')
    throw new Error('invalid json')
  }
}

async function previewDraft() {
  let rule: unknown
  try {
    rule = parseRule()
  } catch {
    return
  }
  try {
    const r = await previewSegment({ ruleJson: rule })
    previewResult.value = r
    previewTitle.value = '当前草稿规则'
    ElMessage.success(`命中 ${r.count} 人`)
  } catch (e) {
    ElMessage.error(errMsg(e))
  }
}

async function submit() {
  if (!form.name.trim()) {
    ElMessage.warning('请填写分群名称')
    return
  }
  let rule: unknown
  try {
    rule = parseRule()
  } catch {
    return
  }
  submitting.value = true
  try {
    const payload = { name: form.name.trim(), ruleJson: rule, status: form.enabled ? 1 : 0 }
    if (editingId.value) {
      await updateSegment(editingId.value, payload)
      ElMessage.success('已更新分群')
    } else {
      await createSegment(payload)
      ElMessage.success('已创建分群')
    }
    dialogVisible.value = false
    load()
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    submitting.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.preview-card {
  margin-top: 14px;
}
.preview-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.tpl-row {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  align-items: center;
  margin-top: 8px;
}
.tpl-tag {
  cursor: pointer;
}
</style>
