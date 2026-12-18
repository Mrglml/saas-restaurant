<template>
  <div class="page">
    <div class="page-card">
      <el-tabs v-model="tab">
        <!-- 登录日志 -->
        <el-tab-pane label="登录日志" name="login">
          <div class="toolbar">
            <el-input
              v-model="loginQuery.username"
              placeholder="用户名"
              clearable
              style="width: 180px"
              @keyup.enter="loadLoginLogs(1)"
            />
            <el-select v-model="loginQuery.success" placeholder="登录结果" clearable style="width: 130px">
              <el-option label="成功" :value="1" />
              <el-option label="失败" :value="0" />
            </el-select>
            <el-button type="primary" @click="loadLoginLogs(1)">查询</el-button>
            <el-button @click="resetLoginQuery">重置</el-button>
            <div class="spacer"></div>
            <span class="muted">登录成功 / 失败均记录（含失败原因、IP、UA），仅当前租户可见</span>
          </div>
          <el-table :data="loginLogs" v-loading="loadingLogin" border stripe>
            <el-table-column prop="id" label="ID" width="70" />
            <el-table-column prop="username" label="用户名" width="140" />
            <el-table-column label="结果" width="90">
              <template #default="{ row }">
                <el-tag size="small" :type="row.success === 1 ? 'success' : 'danger'">
                  {{ row.success === 1 ? '成功' : '失败' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="failReason" label="失败原因" width="150">
              <template #default="{ row }">{{ row.failReason || '-' }}</template>
            </el-table-column>
            <el-table-column prop="userId" label="用户 ID" width="90">
              <template #default="{ row }">{{ row.userId || '-' }}</template>
            </el-table-column>
            <el-table-column prop="ip" label="IP" width="130">
              <template #default="{ row }">{{ row.ip || '-' }}</template>
            </el-table-column>
            <el-table-column prop="ua" label="User-Agent" min-width="200" show-overflow-tooltip>
              <template #default="{ row }">{{ row.ua || '-' }}</template>
            </el-table-column>
            <el-table-column prop="createdAt" label="时间" width="180">
              <template #default="{ row }">{{ row.createdAt || '-' }}</template>
            </el-table-column>
          </el-table>
          <div class="pager">
            <el-pagination
              v-model:current-page="loginQuery.pageNum"
              v-model:page-size="loginQuery.pageSize"
              :total="loginTotal"
              layout="total, prev, pager, next"
              @current-change="loadLoginLogs()"
            />
          </div>
        </el-tab-pane>

        <!-- 操作日志 -->
        <el-tab-pane label="操作日志" name="oper">
          <div class="toolbar">
            <el-select v-model="operQuery.module" placeholder="模块" clearable style="width: 140px">
              <el-option v-for="m in modules" :key="m" :label="m" :value="m" />
            </el-select>
            <el-select v-model="operQuery.method" placeholder="方法" clearable style="width: 120px">
              <el-option v-for="m in methods" :key="m" :label="m" :value="m" />
            </el-select>
            <el-input
              v-model="operQuery.uri"
              placeholder="URI 关键字，如 /trade/orders"
              clearable
              style="width: 220px"
              @keyup.enter="loadOperLogs(1)"
            />
            <el-button type="primary" @click="loadOperLogs(1)">查询</el-button>
            <el-button @click="resetOperQuery">重置</el-button>
            <div class="spacer"></div>
            <span class="muted">经网关的写操作（POST / PUT / DELETE / PATCH）自动记录；请求体做脱敏摘要（口令/令牌/签名 → ***，手机号保留前 3 后 4）</span>
          </div>
          <el-table :data="operLogs" v-loading="loadingOper" border stripe>
            <el-table-column type="expand" width="40">
              <template #default="{ row }">
                <div class="oper-summary">
                  <div class="muted">请求摘要（已脱敏，展开查看完整内容）</div>
                  <pre>{{ row.requestSummary || '-' }}</pre>
                </div>
              </template>
            </el-table-column>
            <el-table-column prop="id" label="ID" width="70" />
            <el-table-column prop="module" label="模块" width="100" />
            <el-table-column prop="action" label="动作" min-width="200" show-overflow-tooltip />
            <el-table-column label="方法" width="90">
              <template #default="{ row }">
                <el-tag size="small" :type="methodTag(row.method)">{{ row.method }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="uri" label="URI" min-width="220" show-overflow-tooltip />
            <el-table-column prop="requestSummary" label="请求摘要（脱敏）" min-width="240" show-overflow-tooltip>
              <template #default="{ row }">{{ row.requestSummary || '-' }}</template>
            </el-table-column>
            <el-table-column label="响应码" width="90">
              <template #default="{ row }">
                <el-tag size="small" :type="row.responseCode < 400 ? 'success' : 'danger'">
                  {{ row.responseCode }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="耗时" width="90">
              <template #default="{ row }">{{ row.costMs }} ms</template>
            </el-table-column>
            <el-table-column prop="userId" label="操作人" width="90">
              <template #default="{ row }">{{ row.userId || '-' }}</template>
            </el-table-column>
            <el-table-column prop="ip" label="IP" width="130">
              <template #default="{ row }">{{ row.ip || '-' }}</template>
            </el-table-column>
            <el-table-column prop="traceId" label="TraceId" width="160" show-overflow-tooltip>
              <template #default="{ row }">{{ row.traceId || '-' }}</template>
            </el-table-column>
            <el-table-column prop="createdAt" label="时间" width="180">
              <template #default="{ row }">{{ row.createdAt || '-' }}</template>
            </el-table-column>
          </el-table>
          <div class="pager">
            <el-pagination
              v-model:current-page="operQuery.pageNum"
              v-model:page-size="operQuery.pageSize"
              :total="operTotal"
              layout="total, prev, pager, next"
              @current-change="loadOperLogs()"
            />
          </div>
        </el-tab-pane>
      </el-tabs>
    </div>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { pageLoginLogs, pageOperLogs } from '@/api/infra'
import type { LoginLogVO, OperLogVO } from '@/types'

const tab = ref<'login' | 'oper'>('login')
const modules = ['trade', 'marketing', 'member', 'product', 'org', 'system', 'infra', 'pay', 'auth']
const methods = ['POST', 'PUT', 'DELETE', 'PATCH']

const loadingLogin = ref(false)
const loginLogs = ref<LoginLogVO[]>([])
const loginTotal = ref(0)
const loginQuery = reactive<{ pageNum: number; pageSize: number; username?: string; success?: number }>({
  pageNum: 1,
  pageSize: 10,
  username: '',
  success: undefined
})

const loadingOper = ref(false)
const operLogs = ref<OperLogVO[]>([])
const operTotal = ref(0)
const operQuery = reactive<{ pageNum: number; pageSize: number; module?: string; method?: string; uri?: string }>({
  pageNum: 1,
  pageSize: 10,
  module: '',
  method: '',
  uri: ''
})

async function loadLoginLogs(page?: number) {
  if (page) loginQuery.pageNum = page
  loadingLogin.value = true
  try {
    const res = await pageLoginLogs({
      pageNum: loginQuery.pageNum,
      pageSize: loginQuery.pageSize,
      username: loginQuery.username || undefined,
      success: loginQuery.success
    })
    loginLogs.value = res.list || []
    loginTotal.value = res.total || 0
  } finally {
    loadingLogin.value = false
  }
}

async function loadOperLogs(page?: number) {
  if (page) operQuery.pageNum = page
  loadingOper.value = true
  try {
    const res = await pageOperLogs({
      pageNum: operQuery.pageNum,
      pageSize: operQuery.pageSize,
      module: operQuery.module || undefined,
      method: operQuery.method || undefined,
      uri: operQuery.uri || undefined
    })
    operLogs.value = res.list || []
    operTotal.value = res.total || 0
  } finally {
    loadingOper.value = false
  }
}

function resetLoginQuery() {
  loginQuery.username = ''
  loginQuery.success = undefined
  loadLoginLogs(1)
}

function resetOperQuery() {
  operQuery.module = ''
  operQuery.method = ''
  operQuery.uri = ''
  loadOperLogs(1)
}

function methodTag(m: string) {
  if (m === 'POST') return 'success'
  if (m === 'PUT') return 'warning'
  if (m === 'DELETE') return 'danger'
  return 'info'
}

onMounted(() => {
  loadLoginLogs()
  loadOperLogs()
})
</script>

<style scoped>
.oper-summary {
  padding: 8px 16px;
  font-size: 12px;
}
.oper-summary pre {
  margin: 6px 0 0;
  white-space: pre-wrap;
  word-break: break-all;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  line-height: 1.6;
}
</style>
