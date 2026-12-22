<template>
  <div class="page">
    <div class="page-card">
      <el-tabs v-model="tab" @tab-change="onTabChange">
        <!-- 用户 -->
        <el-tab-pane label="用户" name="users">
          <div class="toolbar">
            <el-input
              v-model="userKeyword"
              placeholder="用户名 / 姓名"
              clearable
              style="width: 200px"
              @keyup.enter="loadUsers(1)"
            />
            <el-button type="primary" @click="loadUsers(1)">查询</el-button>
            <div class="spacer"></div>
            <span class="muted">当前租户用户账号（BCrypt 密码哈希不下发）</span>
          </div>
          <el-table :data="users" v-loading="loading" border stripe>
            <el-table-column prop="id" label="ID" width="70" />
            <el-table-column prop="username" label="用户名" width="140" />
            <el-table-column prop="displayName" label="姓名" min-width="140" />
            <el-table-column prop="phone" label="手机号" width="130">
              <template #default="{ row }">{{ row.phone || '-' }}</template>
            </el-table-column>
            <el-table-column label="状态" width="90">
              <template #default="{ row }">
                <el-tag size="small" :type="row.status === 1 ? 'success' : 'info'">
                  {{ row.status === 1 ? '启用' : '停用' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="lastLoginAt" label="最近登录" width="180">
              <template #default="{ row }">{{ row.lastLoginAt || '-' }}</template>
            </el-table-column>
            <el-table-column prop="createdAt" label="创建时间" width="180">
              <template #default="{ row }">{{ row.createdAt || '-' }}</template>
            </el-table-column>
          </el-table>
          <div class="pager">
            <el-pagination
              v-model:current-page="userPageNum"
              v-model:page-size="userPageSize"
              :total="userTotal"
              layout="total, prev, pager, next"
              @current-change="loadUsers()"
            />
          </div>
        </el-tab-pane>

        <!-- 角色 -->
        <el-tab-pane label="角色" name="roles">
          <el-table :data="roles" v-loading="loading" border stripe>
            <el-table-column prop="id" label="ID" width="70" />
            <el-table-column prop="code" label="角色编码" width="150" />
            <el-table-column prop="name" label="角色名称" min-width="140" />
            <el-table-column label="数据范围" width="120">
              <template #default="{ row }">
                <el-tag size="small" :type="scopeType(row.dataScope)">{{ row.dataScope }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="品牌 ID" width="100">
              <template #default="{ row }">{{ row.brandId ?? '-' }}</template>
            </el-table-column>
            <el-table-column label="状态" width="90">
              <template #default="{ row }">
                <el-tag size="small" :type="row.status === 1 ? 'success' : 'info'">
                  {{ row.status === 1 ? '启用' : '停用' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="remark" label="备注" min-width="140">
              <template #default="{ row }">{{ row.remark || '-' }}</template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <!-- 菜单 -->
        <el-tab-pane label="菜单与权限" name="menus">
          <el-table :data="menus" v-loading="loading" border stripe row-key="id">
            <el-table-column prop="id" label="ID" width="70" />
            <el-table-column prop="parentId" label="父级" width="80" />
            <el-table-column prop="name" label="菜单名称" min-width="140" />
            <el-table-column label="类型" width="100">
              <template #default="{ row }">
                <el-tag size="small" :type="row.type === 'DIR' ? 'info' : row.type === 'MENU' ? 'success' : 'warning'">
                  {{ row.type }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="path" label="路由" width="150">
              <template #default="{ row }">{{ row.path || '-' }}</template>
            </el-table-column>
            <el-table-column prop="permission" label="权限标识" min-width="160">
              <template #default="{ row }">{{ row.permission || '-' }}</template>
            </el-table-column>
            <el-table-column prop="icon" label="图标" width="120">
              <template #default="{ row }">{{ row.icon || '-' }}</template>
            </el-table-column>
            <el-table-column prop="sort" label="排序" width="80" />
          </el-table>
        </el-tab-pane>

        <!-- 参数 -->
        <el-tab-pane label="参数配置" name="configs">
          <div class="toolbar">
            <el-input
              v-model="configKey"
              placeholder="配置键，如 order.close.minutes"
              clearable
              style="width: 300px"
              @keyup.enter="loadConfig"
            />
            <el-button type="primary" @click="loadConfig">读取</el-button>
          </div>
          <div class="quick-keys">
            <el-tag
              v-for="k in presetKeys"
              :key="k"
              class="key-tag"
              effect="plain"
              @click="pickKey(k)"
            >
              {{ k }}
            </el-tag>
          </div>
          <div v-if="configQueried" class="config-result">
            <div class="muted">GET /api/system/configs/{{ configKey }} → 租户配置优先，其次平台默认</div>
            <div v-if="configValue !== null" class="config-value">
              <span class="mono">{{ configValue }}</span>
            </div>
            <div v-else class="muted">{{ configError || '配置不存在' }}</div>
          </div>
        </el-tab-pane>
      </el-tabs>
    </div>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { getConfig, listMenus, listRoles, pageUsers } from '@/api/system'
import { errMsg } from '@/api/request'
import type { SysMenuVO, SysRoleVO, SysUserVO } from '@/types'

const tab = ref('users')
const loading = ref(false)
const loaded = ref<Record<string, boolean>>({})

// 用户
const users = ref<SysUserVO[]>([])
const userKeyword = ref('')
const userPageNum = ref(1)
const userPageSize = ref(10)
const userTotal = ref(0)

async function loadUsers(page?: number) {
  if (page) userPageNum.value = page
  loading.value = true
  try {
    const params: Record<string, unknown> = { pageNum: userPageNum.value, pageSize: userPageSize.value }
    if (userKeyword.value) params.keyword = userKeyword.value
    const r = await pageUsers(params as { pageNum?: number; pageSize?: number; keyword?: string })
    users.value = r.list
    userTotal.value = r.total
    loaded.value.users = true
  } finally {
    loading.value = false
  }
}

// 角色 / 菜单
const roles = ref<SysRoleVO[]>([])
const menus = ref<SysMenuVO[]>([])

async function loadRoles() {
  loading.value = true
  try {
    roles.value = await listRoles()
    loaded.value.roles = true
  } finally {
    loading.value = false
  }
}
async function loadMenus() {
  loading.value = true
  try {
    menus.value = await listMenus()
    loaded.value.menus = true
  } finally {
    loading.value = false
  }
}

function scopeType(s: string): 'success' | 'warning' | 'info' {
  if (s === 'ALL') return 'success'
  if (s === 'BRAND') return 'warning'
  return 'info'
}

// 参数
const presetKeys = [
  'order.close.minutes',
  'calc.member.discount.switch',
  'member.allow.downgrade',
  'campaign.batch.size'
]
const configKey = ref('order.close.minutes')
const configValue = ref<string | null>(null)
const configError = ref('')
const configQueried = ref(false)

async function loadConfig() {
  if (!configKey.value.trim()) return
  configQueried.value = true
  configValue.value = null
  configError.value = ''
  try {
    const v = await getConfig(configKey.value.trim())
    configValue.value = typeof v === 'string' ? v : JSON.stringify(v)
  } catch (e) {
    configError.value = errMsg(e)
  }
}
function pickKey(k: string) {
  configKey.value = k
  loadConfig()
}

function onTabChange(name: string | number) {
  if (name === 'users' && !loaded.value.users) loadUsers()
  if (name === 'roles' && !loaded.value.roles) loadRoles()
  if (name === 'menus' && !loaded.value.menus) loadMenus()
}

onMounted(() => loadUsers())
</script>

<style scoped>
.quick-keys {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 12px;
}
.key-tag {
  cursor: pointer;
  font-family: Consolas, Menlo, Monaco, monospace;
}
.config-result {
  border: 1px dashed var(--app-border);
  border-radius: 10px;
  padding: 12px 14px;
  background: var(--app-info-bg);
  max-width: 520px;
}
@media (max-width: 760px) {
  .config-result {
    max-width: none;
  }
}
.config-value {
  margin-top: 8px;
  font-size: 16px;
  font-weight: 600;
}
</style>
