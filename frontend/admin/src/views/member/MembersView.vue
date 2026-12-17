<template>
  <div class="page">
    <div class="page-card">
      <div class="toolbar">
        <el-input v-model="query.keyword" placeholder="手机号 / 姓名 / 昵称" clearable style="width: 220px" @keyup.enter="search" />
        <el-select v-model="query.tierNo" placeholder="等级" clearable style="width: 140px">
          <el-option v-for="t in TIERS" :key="t.value" :label="t.label" :value="t.value" />
        </el-select>
        <el-select v-model="query.status" placeholder="状态" clearable style="width: 120px">
          <el-option label="正常" :value="1" />
          <el-option label="停用" :value="0" />
        </el-select>
        <el-button type="primary" @click="search">查询</el-button>
        <el-button @click="reset">重置</el-button>
        <el-button type="success" @click="openEntry('OPEN_CARD')">开卡</el-button>
        <el-button type="warning" plain @click="openEntry('JOIN_MEMBER')">入会</el-button>
        <div class="spacer"></div>
        <span class="muted">共 {{ total }} 位会员</span>
      </div>

      <el-table :data="list" v-loading="loading" border stripe>
        <el-table-column prop="id" label="ID" width="80" />
        <el-table-column prop="phoneMask" label="手机号" width="140" />
        <el-table-column prop="name" label="姓名" width="110">
          <template #default="{ row }">{{ row.name || '-' }}</template>
        </el-table-column>
        <el-table-column prop="nickname" label="昵称" width="110">
          <template #default="{ row }">{{ row.nickname || '-' }}</template>
        </el-table-column>
        <el-table-column label="等级" width="110">
          <template #default="{ row }">
            <el-tag size="small" effect="plain">{{ tierLabel(row.tierNo) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="growth" label="成长值" width="90" />
        <el-table-column prop="points" label="积分" width="90" />
        <el-table-column label="余额" width="100">
          <template #default="{ row }">
            <span class="money">¥{{ row.balance }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <el-tag :type="row.status === 1 ? 'success' : 'info'" size="small">
              {{ row.status === 1 ? '正常' : '停用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="createdAt" label="开卡时间" width="165" />
        <el-table-column label="操作" width="180" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDetail(row.id)">详情</el-button>
            <el-button link type="warning" @click="openAdjust(row)">调积分</el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="pager">
        <el-pagination
          v-model:current-page="query.pageNum"
          v-model:page-size="query.pageSize"
          :total="total"
          :page-sizes="[10, 20, 50]"
          layout="total, sizes, prev, pager, next"
          @current-change="load"
          @size-change="search"
        />
      </div>
    </div>

    <el-drawer v-model="detailVisible" title="会员详情" size="620px">
      <div v-loading="detailLoading">
        <template v-if="detail">
          <el-descriptions :column="2" border size="small">
            <el-descriptions-item label="会员 ID">{{ detail.id }}</el-descriptions-item>
            <el-descriptions-item label="手机号">{{ detail.phoneMask }}</el-descriptions-item>
            <el-descriptions-item label="姓名">{{ detail.name || '-' }}</el-descriptions-item>
            <el-descriptions-item label="昵称">{{ detail.nickname || '-' }}</el-descriptions-item>
            <el-descriptions-item label="等级">{{ tierLabel(detail.tierNo) }}</el-descriptions-item>
            <el-descriptions-item label="成长值">{{ detail.growth }}</el-descriptions-item>
            <el-descriptions-item label="积分">{{ detail.points }}</el-descriptions-item>
            <el-descriptions-item label="余额">¥{{ detail.balance }}</el-descriptions-item>
            <el-descriptions-item label="注册门店">{{ detail.registerStoreId ?? '-' }}</el-descriptions-item>
            <el-descriptions-item label="邀请码">{{ detail.inviteCode || '-' }}</el-descriptions-item>
            <el-descriptions-item label="邀请人 ID">{{ detail.inviterId || '-' }}</el-descriptions-item>
            <el-descriptions-item label="标签" :span="2">
              <el-tag v-for="t in detail.tags || []" :key="t.id" size="small" style="margin-right: 6px">
                {{ t.name }}
              </el-tag>
              <span v-if="!(detail.tags || []).length" class="muted">暂无标签</span>
            </el-descriptions-item>
          </el-descriptions>

          <h4 class="sec-title">消费统计</h4>
          <el-descriptions :column="3" border size="small">
            <el-descriptions-item label="消费次数">{{ detail.stats?.orderCount ?? 0 }}</el-descriptions-item>
            <el-descriptions-item label="累计金额">¥{{ detail.stats?.totalAmount ?? '0.00' }}</el-descriptions-item>
            <el-descriptions-item label="客单价">¥{{ detail.stats?.avgAmount ?? '0.00' }}</el-descriptions-item>
          </el-descriptions>

          <h4 class="sec-title">积分流水</h4>
          <el-table :data="logs" border stripe size="small">
            <el-table-column prop="bizType" label="业务" width="130" />
            <el-table-column prop="pointsDelta" label="变动" width="80" />
            <el-table-column prop="pointsAfter" label="变动后" width="80" />
            <el-table-column prop="remark" label="备注" min-width="140" />
            <el-table-column prop="createdAt" label="时间" width="160" />
          </el-table>
          <div class="pager">
            <el-pagination
              v-model:current-page="logQuery.pageNum"
              :page-size="logQuery.pageSize"
              :total="logTotal"
              layout="total, prev, pager, next"
              small
              @current-change="loadLogs"
            />
          </div>
        </template>
      </div>
    </el-drawer>

    <el-dialog v-model="adjustVisible" title="手工调整积分" width="420px">
      <el-form label-width="80px">
        <el-form-item label="会员">
          {{ adjustTarget?.id }} · {{ adjustTarget?.name || adjustTarget?.phoneMask }}
          <span class="muted">（当前 {{ adjustTarget?.points }} 积分）</span>
        </el-form-item>
        <el-form-item label="变动值">
          <el-input-number v-model="adjustForm.delta" :min="-100000" :max="100000" :step="10" />
          <div class="form-tip">正数加分，负数扣分；扣分后不能小于 0。</div>
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="adjustForm.remark" placeholder="如：活动补偿" maxlength="100" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="adjustVisible = false">取消</el-button>
        <el-button type="primary" :loading="adjusting" @click="submitAdjust">确定</el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="entryVisible"
      :title="entryMode === 'OPEN_CARD' ? '会员开卡（开卡礼）' : '扫码入会（入会礼）'"
      width="460px"
    >
      <el-form label-width="90px">
        <el-form-item label="业务场景">
          <el-tag :type="entryMode === 'OPEN_CARD' ? 'success' : 'warning'" size="small">
            {{ entryMode === 'OPEN_CARD' ? 'OPEN_CARD · 开卡' : 'JOIN_MEMBER · 入会' }}
          </el-tag>
          <span class="muted" style="margin-left: 8px">
            {{ entryMode === 'OPEN_CARD' ? '触发开卡礼活动' : '触发入会礼，可填邀请码绑定邀请人' }}
          </span>
        </el-form-item>
        <el-form-item label="手机号" required>
          <el-input v-model="entryForm.phone" maxlength="11" placeholder="11 位手机号" />
        </el-form-item>
        <el-form-item label="姓名">
          <el-input v-model="entryForm.name" maxlength="30" placeholder="可选" />
        </el-form-item>
        <el-form-item label="昵称">
          <el-input v-model="entryForm.nickname" maxlength="30" placeholder="可选" />
        </el-form-item>
        <el-form-item label="性别">
          <el-select v-model="entryForm.gender" style="width: 120px">
            <el-option label="未知" :value="0" />
            <el-option label="男" :value="1" />
            <el-option label="女" :value="2" />
          </el-select>
        </el-form-item>
        <el-form-item label="门店 ID">
          <el-input-number v-model="entryForm.registerStoreId" :min="0" :step="1" controls-position="right" />
          <span class="muted" style="margin-left: 8px">可选，用于活动范围匹配</span>
        </el-form-item>
        <el-form-item v-if="entryMode === 'JOIN_MEMBER'" label="邀请码">
          <el-input v-model="entryForm.inviterCode" maxlength="16" placeholder="可选，如 WD1001" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="entryVisible = false">取消</el-button>
        <el-button type="primary" :loading="entering" @click="submitEntry">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { adjustPoints, getMember, joinMember, openCard, pageMembers, pagePointLogs } from '@/api/member'
import { errMsg } from '@/api/request'
import type { MemberVO } from '@/types'

const TIERS = [
  { value: 1, label: '普通会员' },
  { value: 2, label: '银卡会员' },
  { value: 3, label: '金卡会员' },
  { value: 4, label: '钻石会员' }
]
function tierLabel(t: number) {
  return TIERS.find((x) => x.value === t)?.label || `等级 ${t}`
}

const query = reactive<{ pageNum: number; pageSize: number; keyword: string; tierNo?: number; status?: number }>({
  pageNum: 1,
  pageSize: 10,
  keyword: ''
})
const list = ref<MemberVO[]>([])
const total = ref(0)
const loading = ref(false)

async function load() {
  loading.value = true
  try {
    const params: Record<string, unknown> = { pageNum: query.pageNum, pageSize: query.pageSize }
    if (query.keyword) params.keyword = query.keyword
    if (query.tierNo !== undefined && query.tierNo !== ('' as unknown)) params.tierNo = query.tierNo
    if (query.status !== undefined && query.status !== ('' as unknown)) params.status = query.status
    const r = await pageMembers(params)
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

function reset() {
  query.keyword = ''
  query.tierNo = undefined
  query.status = undefined
  search()
}

const detailVisible = ref(false)
const detailLoading = ref(false)
const detail = ref<MemberVO | null>(null)
const logs = ref<Array<Record<string, unknown>>>([])
const logTotal = ref(0)
const logQuery = reactive({ pageNum: 1, pageSize: 10 })
const currentId = ref<number>(0)

async function loadLogs() {
  if (!currentId.value) return
  const r = await pagePointLogs(currentId.value, { ...logQuery })
  logs.value = r.list
  logTotal.value = r.total
}

async function openDetail(id: number) {
  currentId.value = id
  detailVisible.value = true
  detailLoading.value = true
  logQuery.pageNum = 1
  try {
    detail.value = await getMember(id)
    await loadLogs()
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    detailLoading.value = false
  }
}

const adjustVisible = ref(false)
const adjusting = ref(false)
const adjustTarget = ref<MemberVO | null>(null)
const adjustForm = reactive({ delta: 0, remark: '' })

function openAdjust(row: MemberVO) {
  adjustTarget.value = row
  adjustForm.delta = 0
  adjustForm.remark = ''
  adjustVisible.value = true
}

async function submitAdjust() {
  if (!adjustTarget.value) return
  if (!adjustForm.delta) {
    ElMessage.warning('变动值不能为 0')
    return
  }
  adjusting.value = true
  try {
    const r = await adjustPoints(adjustTarget.value.id, { ...adjustForm })
    ElMessage.success(`调整成功，当前积分 ${r.points}`)
    adjustVisible.value = false
    load()
    if (detailVisible.value && detail.value?.id === r.memberId) {
      detail.value = await getMember(r.memberId)
      await loadLogs()
    }
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    adjusting.value = false
  }
}

const entryVisible = ref(false)
const entering = ref(false)
const entryMode = ref<'OPEN_CARD' | 'JOIN_MEMBER'>('OPEN_CARD')
const entryForm = reactive<{
  phone: string
  name: string
  nickname: string
  gender: number
  registerStoreId?: number
  inviterCode: string
}>({
  phone: '',
  name: '',
  nickname: '',
  gender: 0,
  registerStoreId: undefined,
  inviterCode: ''
})

function openEntry(mode: 'OPEN_CARD' | 'JOIN_MEMBER') {
  entryMode.value = mode
  entryForm.phone = ''
  entryForm.name = ''
  entryForm.nickname = ''
  entryForm.gender = 0
  entryForm.registerStoreId = undefined
  entryForm.inviterCode = ''
  entryVisible.value = true
}

async function submitEntry() {
  const phone = entryForm.phone.trim()
  if (!/^1[3-9]\d{9}$/.test(phone)) {
    ElMessage.warning('请输入 11 位手机号')
    return
  }
  const payload = {
    phone,
    name: entryForm.name.trim() || undefined,
    nickname: entryForm.nickname.trim() || undefined,
    gender: entryForm.gender,
    registerStoreId: entryForm.registerStoreId || undefined,
    inviterCode: entryMode.value === 'JOIN_MEMBER' ? entryForm.inviterCode.trim() || undefined : undefined
  }
  entering.value = true
  try {
    const member = entryMode.value === 'OPEN_CARD' ? await openCard(payload) : await joinMember(payload)
    ElMessage.success(
      `${entryMode.value === 'OPEN_CARD' ? '开卡' : '入会'}成功：会员 #${member.id}${member.inviterId ? `，邀请人 #${member.inviterId}` : ''}`
    )
    entryVisible.value = false
    load()
  } catch (e) {
    ElMessage.error(errMsg(e))
  } finally {
    entering.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.sec-title {
  margin: 18px 0 10px;
  font-size: 14px;
}
</style>
