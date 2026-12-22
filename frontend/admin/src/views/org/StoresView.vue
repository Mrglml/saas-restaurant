<template>
  <div class="page">
    <div class="page-card">
      <div class="brand-row">
        <div class="brand-card" v-for="b in brands" :key="b.id">
          <div class="brand-name">{{ b.name }}</div>
          <div class="muted">品牌 ID {{ b.id }} · 编码 {{ b.code || '-' }}</div>
          <el-tag size="small" :type="b.status === 1 ? 'success' : 'info'" style="margin-top: 6px">
            {{ b.status === 1 ? '启用' : '停用' }}
          </el-tag>
        </div>
        <div v-if="!brands.length" class="muted">暂无可见品牌</div>
      </div>

      <div class="toolbar">
        <span class="label">品牌</span>
        <el-select v-model="brandId" clearable placeholder="全部品牌" style="width: 180px" @change="load">
          <el-option v-for="b in brands" :key="b.id" :label="b.name" :value="b.id" />
        </el-select>
        <el-input
          v-model="keyword"
          placeholder="门店名称 / 编码"
          clearable
          style="width: 200px"
          @keyup.enter="load"
        />
        <el-button type="primary" @click="load">查询</el-button>
        <div class="spacer"></div>
        <span class="muted">共 {{ list.length }} 家门店 · 按当前登录账号数据范围收敛（ALL / BRAND / STORE）</span>
      </div>

      <el-table :data="list" v-loading="loading" border stripe>
        <el-table-column prop="id" label="ID" width="70" />
        <el-table-column prop="code" label="编码" width="120" />
        <el-table-column prop="name" label="门店名称" min-width="160" />
        <el-table-column label="所属品牌" width="150">
          <template #default="{ row }">{{ brandName(row.brandId) }}</template>
        </el-table-column>
        <el-table-column prop="address" label="地址" min-width="200">
          <template #default="{ row }">{{ row.address || '-' }}</template>
        </el-table-column>
        <el-table-column prop="contactPhone" label="联系电话" width="130">
          <template #default="{ row }">{{ row.contactPhone || '-' }}</template>
        </el-table-column>
        <el-table-column label="营业状态" width="100">
          <template #default="{ row }">
            <el-tag size="small" :type="row.businessStatus === 1 ? 'success' : 'info'">
              {{ row.businessStatus === 1 ? '营业中' : '已打烊' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="门店状态" width="100">
          <template #default="{ row }">
            <el-tag size="small" :type="row.status === 1 ? 'success' : 'danger'">
              {{ row.status === 1 ? '启用' : '停用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="100" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDetail(row.id)">详情</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <el-drawer v-model="detailVisible" title="门店详情" size="420px">
      <el-descriptions v-if="detail" :column="1" border>
        <el-descriptions-item label="门店 ID">{{ detail.id }}</el-descriptions-item>
        <el-descriptions-item label="门店名称">{{ detail.name }}</el-descriptions-item>
        <el-descriptions-item label="编码">{{ detail.code }}</el-descriptions-item>
        <el-descriptions-item label="所属品牌">{{ brandName(detail.brandId) }}（{{ detail.brandId }}）</el-descriptions-item>
        <el-descriptions-item label="地址">{{ detail.address || '-' }}</el-descriptions-item>
        <el-descriptions-item label="联系电话">{{ detail.contactPhone || '-' }}</el-descriptions-item>
        <el-descriptions-item label="营业状态">{{ detail.businessStatus === 1 ? '营业中' : '已打烊' }}</el-descriptions-item>
        <el-descriptions-item label="门店状态">{{ detail.status === 1 ? '启用' : '停用' }}</el-descriptions-item>
      </el-descriptions>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { listBrands, listStores, getStore } from '@/api/org'
import type { BrandVO, StoreVO } from '@/types'

const brands = ref<BrandVO[]>([])
const brandId = ref<number | undefined>(undefined)
const keyword = ref('')
const list = ref<StoreVO[]>([])
const loading = ref(false)

function brandName(id: number | undefined) {
  const b = brands.value.find((x) => x.id === id)
  return b ? b.name : id === 0 ? '-' : `品牌 ${id}`
}

async function load() {
  loading.value = true
  try {
    const params: { brandId?: number; keyword?: string } = {}
    if (brandId.value) params.brandId = brandId.value
    if (keyword.value) params.keyword = keyword.value
    list.value = await listStores(params)
  } finally {
    loading.value = false
  }
}

const detailVisible = ref(false)
const detail = ref<StoreVO | null>(null)

async function openDetail(id: number) {
  detail.value = await getStore(id)
  detailVisible.value = true
}

onMounted(async () => {
  try {
    brands.value = await listBrands()
  } catch {
    brands.value = []
  }
  load()
})
</script>

<style scoped>
.label {
  font-size: 13px;
  color: var(--app-text-secondary);
}
.brand-row {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  margin-bottom: 14px;
}
.brand-card {
  flex: 1 1 200px;
  min-width: 0;
  padding: 11px 14px;
  border: 1px solid var(--app-border);
  border-radius: 12px;
  background: var(--app-info-bg);
}
@media (max-width: 760px) {
  .brand-row {
    gap: 8px;
    margin-bottom: 12px;
  }
  .brand-card {
    flex: 1 1 100%;
  }
}
.brand-name {
  font-weight: 600;
  margin-bottom: 2px;
}
</style>
