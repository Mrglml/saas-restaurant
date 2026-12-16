<template>
  <div class="page">
    <div class="page-card">
      <div class="toolbar">
        <span class="muted">连锁商品分类树（多级）· 分类下存在商品或子分类时不可删除</span>
        <div class="spacer"></div>
        <el-button @click="load">刷新</el-button>
        <el-button type="primary" @click="openCreate(0)">新建顶级分类</el-button>
      </div>

      <el-table
        v-loading="loading"
        :data="tree"
        row-key="id"
        border
        default-expand-all
        :tree-props="{ children: 'children' }"
      >
        <el-table-column prop="id" label="ID" width="80" />
        <el-table-column prop="name" label="分类名称" min-width="200" />
        <el-table-column prop="sort" label="排序" width="90" />
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag size="small" :type="row.status === 1 ? 'success' : 'info'">
              {{ row.status === 1 ? '启用' : '停用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="240" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openCreate(row.id)">新增子分类</el-button>
            <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
            <el-button link type="danger" @click="remove(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <el-dialog v-model="visible" :title="editingId ? '编辑分类' : '新建分类'" width="460px">
      <el-form label-width="90px">
        <el-form-item label="上级分类">
          <el-select v-model="form.parentId" style="width: 100%">
            <el-option label="顶级分类" :value="0" />
            <el-option
              v-for="c in flatOptions"
              :key="c.id"
              :label="c.label"
              :value="c.id"
              :disabled="editingId === c.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="分类名称" required>
          <el-input v-model="form.name" maxlength="32" placeholder="如：主食 / 饮品" />
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="form.sort" :min="0" :max="9999" />
        </el-form-item>
        <el-form-item label="状态">
          <el-switch v-model="form.status" :active-value="1" :inactive-value="0" active-text="启用" inactive-text="停用" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="visible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submit">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { categoryTree, createCategory, deleteCategory, updateCategory } from '@/api/product'
import { errMsg } from '@/api/request'
import type { CategoryNode } from '@/types'

const tree = ref<CategoryNode[]>([])
const loading = ref(false)
const saving = ref(false)
const visible = ref(false)
const editingId = ref<number | null>(null)
const form = reactive({ parentId: 0, name: '', sort: 0, status: 1 })

const flatOptions = computed(() => {
  const out: Array<{ id: number; label: string }> = []
  const walk = (nodes: CategoryNode[], depth: number) => {
    for (const n of nodes) {
      out.push({ id: n.id, label: (depth ? '— '.repeat(depth) : '') + n.name })
      if (n.children?.length) walk(n.children, depth + 1)
    }
  }
  walk(tree.value, 0)
  return out
})

async function load() {
  loading.value = true
  try {
    tree.value = await categoryTree()
  } finally {
    loading.value = false
  }
}

function openCreate(parentId: number) {
  editingId.value = null
  Object.assign(form, { parentId, name: '', sort: 0, status: 1 })
  visible.value = true
}

function openEdit(row: CategoryNode) {
  editingId.value = row.id
  Object.assign(form, {
    parentId: row.parentId || 0,
    name: row.name,
    sort: row.sort ?? 0,
    status: row.status ?? 1
  })
  visible.value = true
}

async function submit() {
  if (!form.name.trim()) {
    ElMessage.warning('请输入分类名称')
    return
  }
  saving.value = true
  try {
    if (editingId.value) {
      await updateCategory(editingId.value, {
        parentId: form.parentId,
        name: form.name.trim(),
        sort: form.sort,
        status: form.status
      })
      ElMessage.success('分类已更新')
    } else {
      await createCategory({ parentId: form.parentId, name: form.name.trim(), sort: form.sort, status: form.status })
      ElMessage.success('分类已创建')
    }
    visible.value = false
    load()
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    saving.value = false
  }
}

async function remove(row: CategoryNode) {
  try {
    await ElMessageBox.confirm(`确认删除分类「${row.name}」？`, '提示', { type: 'warning' })
  } catch {
    return
  }
  try {
    await deleteCategory(row.id)
    ElMessage.success('已删除')
    load()
  } catch (e) {
    ElMessage.error(errMsg(e))
  }
}

onMounted(load)
</script>
