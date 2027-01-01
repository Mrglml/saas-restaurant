<template>
  <section ref="panel" class="panel prep" tabindex="-1">
    <header><h2><el-icon><Bowl/></el-icon>下一天备料</h2>
      <span v-if="supply">配方覆盖 {{ plan.covered }} / {{ plan.dishes.length }}</span>
    </header>
    <p v-if="!total">本期无有效订单，无法估算销量。可调整统计周期。</p>
    <template v-else>
      <div class="target">
        <label for="orders">预计订单</label>
        <el-input-number id="orders" :model-value="orders" :min="1" :max="99999" :precision="0"
          :value-on-clear="orders" @change="(v:number|undefined)=>v && emit('update',v)"/>
        <el-button text @click="emit('update',base)">恢复日均 {{ base }} 单</el-button>
      </div>
      <p v-if="plan.warning" class="caution">{{ plan.warning }}</p>
      <p>按 {{ days }} 个自然日（含今天）共 {{ total }} 单估算。仅取明细金额前十，份数按销量 ÷ 有效单量 × 预计单量向上取整。</p>
      <div v-if="!plan.dishes.length">缺少商品成交明细。</div>
      <table v-else>
        <thead><tr><th>菜品</th><th>本期销量</th><th>建议备餐</th></tr></thead>
        <tbody><tr v-for="(p,i) in plan.dishes" :key="i">
          <td>{{ p.name }}<small v-if="supply && !p.covered">未计原料</small></td>
          <td>{{ p.qty }} 份</td>
          <td><b>{{ p.portions }} 份</b></td>
        </tr></tbody>
      </table>
    </template>
    <template v-if="supply">
      <header class="sub"><h2>原料缺口</h2><span v-if="plan.gaps.length">
        {{ plan.cost===null ? '均价不全，暂不估价' : '按库存均价约 '+money(plan.cost) }}
      </span></header>
      <p>建议补量 = 用料 + 安全库存 − 可用库存，最低为零。仅计已匹配配方，需复核套餐子品、损耗和在途采购。</p>
      <table v-if="plan.materials.length">
        <thead><tr><th>原料</th><th>用料</th><th>可用 / 安全</th><th>建议补</th></tr></thead>
        <tbody><tr v-for="m in plan.materials" :key="m.id">
          <td>{{ m.name }} / {{ m.unit }}</td><td>{{ m.need }}</td><td>{{ Number(m.qty) }} / {{ Number(m.minimum) }}</td>
          <td :class="{gap:m.gap>0}">{{ m.gap }}</td>
        </tr></tbody>
      </table>
      <p v-if="!plan.covered">没有匹配的配方。仅检查安全库存缺口，无法判断备料是否充足。</p>
    </template>
  </section>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { Bowl } from '@element-plus/icons-vue'
import type { prepare } from './shift'
import { money } from './operations'
defineProps<{plan:ReturnType<typeof prepare>; orders:number; base:number; total:number; days:number; supply:boolean}>()
const emit = defineEmits<{ update: [value:number] }>()
const panel = ref<HTMLElement>()
defineExpose({focus() { panel.value?.focus({preventScroll:true}); panel.value?.scrollIntoView({block:'start'}) }})
</script>

<style scoped>
.prep{scroll-margin-top:80px;outline-color:var(--app-primary)}
header,h2{display:flex;align-items:center;gap:8px;flex-wrap:wrap}
header{justify-content:space-between;color:var(--app-text-muted);font-size:12px}
h2{font-size:17px;margin:0}
h2 .el-icon{color:var(--app-primary)}
p{font-size:13px;line-height:1.7;color:var(--app-text-secondary)}
.caution{padding:10px 12px;background:var(--app-surface-warm);color:#834308;border-radius:8px}
.target{display:flex;gap:10px;align-items:center;flex-wrap:wrap;margin:18px 0 10px}
.target .el-button{color:var(--app-primary);padding:0}
.target .el-input-number{width:150px}
table{width:100%;text-align:right;border-collapse:collapse;overflow-wrap:anywhere;font-variant-numeric:tabular-nums}
th,td{padding:11px 4px;border-bottom:1px solid var(--app-border)}
th{font-weight:500;font-size:12px;color:var(--app-text-muted);background:var(--app-surface-alt)}
:is(th,td):first-child{text-align:left;max-width:155px}
td small{display:block;color:var(--app-text-muted)}
td b,.gap{color:var(--app-primary-strong);font-weight:700}
.sub{margin-top:26px}
@media(max-width:520px){table{font-size:12px;table-layout:fixed}th,td{padding:10px 2px}th:first-child{width:32%}}
</style>
