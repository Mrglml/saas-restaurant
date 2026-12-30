<template>
  <div class="page">
    <div class="page-card">
      <el-tabs v-model="tab" @tab-change="onTabChange">
        <!-- 用户 -->
        <el-tab-pane v-if="local || auth.can('system:user:list')" label="用户" name="users">
          <div class="toolbar">
            <el-select v-if="local" v-model="localStore" @change="loadUsers(1)">
              <el-option v-for="s in stores" :key="s.id" :label="s.name" :value="s.id"/>
            </el-select>
            <el-input
              v-model="userKeyword"
              placeholder="用户名 / 姓名"
              clearable
              style="width: 200px"
              @keyup.enter="loadUsers(1)"
            />
            <el-button type="primary" @click="loadUsers(1)">查询</el-button>
            <div class="spacer"></div>
            <el-button v-if="owner" @click="openRole">新建经营角色</el-button>
            <el-button v-if="owner || local" type="primary" @click="openStaff()">新增员工</el-button>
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
            <el-table-column v-if="owner || local" label="账号管理" fixed="right" width="168">
              <template #default="{row}">
                <template v-if="row.id!==auth.profile?.userId">
                  <el-button v-if="owner" link type="primary" @click="openStaff(row)">重新授权</el-button>
                  <el-button link :type="row.status?'danger':'primary'" @click="toggleStaff(row)">{{ row.status?'停用':'启用' }}</el-button>
                </template>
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
        <el-tab-pane v-if="auth.can('system:role:list')" label="角色" name="roles">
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
        <el-tab-pane v-if="auth.can('system:menu:list')" label="菜单与权限" name="menus">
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
        <el-tab-pane v-if="auth.can('system:config:list')" label="参数配置" name="configs">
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
      <el-dialog v-model="showEditor" width="min(530px,94vw)" :title="editingRole?'新建经营角色':target?'重新授权 · '+target.username:'新增员工'">
        <el-form label-position="top">
          <template v-if="editingRole">
            <el-form-item label="角色名称"><el-input v-model.trim="roleName" maxlength="64"/></el-form-item>
            <el-form-item v-if="brands.length" label="数据范围">
              <el-select clearable v-model="brand" placeholder="按员工指定门店">
                <el-option v-for="b in brands" :key="b.id" :label="'品牌 · '+b.name" :value="b.id"/>
              </el-select>
              <span class="muted">选择品牌后可查看其现有及新增门店，不含直属门店。</span>
            </el-form-item>
            <el-form-item label="操作权限">
              <el-select v-model="permissionIds" multiple filterable placeholder="选择员工可用的功能">
                <el-option v-for="m in options" :key="m.id" :label="m.name" :value="m.id"/>
              </el-select>
            </el-form-item>
          </template>
          <template v-else>
            <template v-if="!target">
              <el-form-item label="姓名"><el-input v-model.trim="employee.displayName" maxlength="64" /></el-form-item>
              <el-form-item label="登录账号"><el-input v-model.trim="employee.username" autocomplete="off" /></el-form-item>
              <el-form-item label="初始密码（至少 10 个字符）"><el-input type="password" autocomplete="new-password" v-model="employee.password" /></el-form-item>
            </template>
            <el-form-item v-if="owner" label="经营角色">
              <el-select v-model="employee.roleId">
                <el-option v-for="r in roles.filter(x=>(x.dataScope==='STORE'||(auth.profile?.tenantMode==='CHAIN'&&x.dataScope==='BRAND')) && x.status===1)" :key="r.id" :value="r.id" :label="r.name" />
              </el-select>
            </el-form-item>
            <p v-if="local">仅创建所选门店的店员账号</p>
            <p v-else-if="roles.find(r=>r.id===employee.roleId)?.dataScope==='BRAND'">范围由角色绑定的品牌决定。</p>
            <el-form-item v-else label="管理范围">
              <el-select multiple filterable v-model="employee.storeIds">
                <el-option v-for="s in stores" :key="s.id" :value="s.id" :label="s.name" />
              </el-select>
            </el-form-item>
            <p v-if="target">保存后会替换此账号原有的全部角色与门店授权，下次请求生效。</p>
          </template>
        </el-form>
        <template #footer><el-button type="primary" :loading="saving" @click="saveStaff">确认保存</el-button></template>
      </el-dialog>
    </div>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { getConfig, listMenus, listRoles, pageUsers } from '@/api/system'
import { get,post,put,errMsg } from '@/api/request'
import type { SysMenuVO, SysRoleVO, SysUserVO } from '@/types'

import { useAuthStore } from '@/stores/auth'
const auth = useAuthStore()
import { ElMessage, ElMessageBox } from 'element-plus'
import { listBrands,listStores } from '@/api/org'
import type { BrandVO,StoreVO } from '@/types'
const local = auth.profile?.dataScope==='STORE' && auth.can('system:staff:local')
const localStore = ref<number>()
const owner = auth.profile?.roleCodes?.includes('CHAIN_ADMIN') && auth.profile.dataScope === 'ALL'
const showEditor = ref(false), editingRole = ref(false), saving = ref(false)
const stores = ref<StoreVO[]>([]), options = ref<SysMenuVO[]>([])
const target = ref<SysUserVO>()
const roleName = ref(''), permissionIds = ref<number[]>([])
const blank = () => ({username:'',password:'',displayName:'',roleId:undefined as number|undefined,storeIds:[] as number[]})
const employee = ref(blank())
const brand = ref<number>()
const brands = ref<BrandVO[]>([])
async function openRole() {
  brand.value = undefined
  if (auth.profile?.tenantMode==='CHAIN') brands.value = await listBrands()
  options.value = (await listMenus()).filter(m=> /^(trade:|product:store:|org:store:list$|product:ai:use$|insight:ai:use$|member:member:list$|member:rule:(list|write)$|pay:payment:(list|write|refund)$)/.test(m.permission||''))
  editingRole.value = true
  roleName.value = ''
  permissionIds.value = []
  showEditor.value = true
}
async function openStaff(row?:SysUserVO) {
  stores.value = await listStores()
  if(!local) await loadRoles()
  employee.value = blank()
  if(local && localStore.value) employee.value.storeIds = [localStore.value]
  else if(stores.value.length===1) employee.value.storeIds = [stores.value[0].id]
  target.value = row
  editingRole.value = false
  showEditor.value = true
}
async function saveStaff() {
  saving.value = true
  try {
    if(editingRole.value) {
      await post('/system/staff/roles',{name:roleName.value,brandId:brand.value,menuIds:permissionIds.value})
      await loadRoles()
    } else {
      if(target.value) await put('/system/staff/'+target.value.id+'/assignment',{roleId:employee.value.roleId,storeIds:employee.value.storeIds})
      else await post('/system/staff',employee.value)
      employee.value = blank()
      await loadUsers()
    }
    showEditor.value = false
    ElMessage.success('已保存')
  } catch(e) { ElMessage.error(errMsg(e)) }
  finally { saving.value = false }
}
async function toggleStaff(row:SysUserVO) {
  if (!await ElMessageBox.confirm('确认'+(row.status?'停用':'启用')+'账号 '+row.username+'？').then(()=>true,()=>false)) return
  try {
    await put('/system/staff/'+row.id+'/status?status='+(row.status?0:1),{})
    await loadUsers()
  } catch(e) { ElMessage.error(errMsg(e)) }
}
const tab = ref(local ? 'users' : ['users','roles','menus','configs'].find(key => auth.can('system:' + key.slice(0,-1) + ':list')) || '')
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
    if(local) {
      if(!stores.value.length) stores.value = await listStores()
      if(!localStore.value) localStore.value = stores.value[0]?.id
      const staff = localStore.value ? await get<SysUserVO[]>('/system/staff/local',{storeId:localStore.value}) : []
      const matching = staff.filter(u=>(u.username+' '+(u.displayName||'')).includes(userKeyword.value))
      userTotal.value = matching.length
      users.value = matching.slice((userPageNum.value-1)*userPageSize.value,userPageNum.value*userPageSize.value)
      loaded.value.users = true
      return
    }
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

onMounted(() => onTabChange(tab.value))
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
