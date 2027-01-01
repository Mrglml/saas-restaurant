<template>
  <el-dialog :model-value="true" :title="storeName+' · 新建采购申请'" width="min(790px,95vw)"
    :close-on-click-modal="false" :show-close="!saving" :close-on-press-escape="!saving" @close="emit('cancel')">
    <div class="form">
      <div class="pair">
        <label>供应商
          <el-select v-model="supplier" filterable placeholder="选择本单供应商" @change="reprice">
            <el-option v-for="x in suppliers" :key="x.id" :value="x.id" :label="x.name"/>
          </el-select>
        </label>
        <label>预计到货日
          <el-date-picker v-model="due" type="date" value-format="YYYY-MM-DD" :clearable="false"/>
        </label>
      </div>
      <p>一张单对应一家供应商。预填该供应商近 90 天最近进价，提交前请核实。更换供应商会重置单价。</p>
      <div v-for="(line,i) in rows" :key="i" class="line">
        <label>原料
          <el-select v-model="line.material" filterable placeholder="选择原料" @change="pick(line)">
            <el-option v-for="m in plan" :key="m.id" :value="m.id" :label="m.name+' / '+m.unit"
              :disabled="rows.some(a=>a!==line && a.material===m.id)"/>
          </el-select>
        </label>
        <label>采购量 {{ byId(line)?.unit }}
          <el-input-number v-model="line.qty" :min="0" :precision="3" :controls="false" placeholder="数量"/>
        </label>
        <label>单价（元）
          <el-input-number v-model="line.price" :min="0" :precision="6" :controls="false" placeholder="核对后填写"/>
        </label>
        <b>{{ amount(line) }}</b>
        <el-button link type="danger" :disabled="rows.length===1" @click="rows.splice(i,1)">移除</el-button>
        <div class="hint" v-if="byId(line)">
          <span>建议 {{ byId(line)?.gap }} {{ byId(line)?.unit }}</span>
          <span v-if="risk(line)" class="risk">{{ risk(line) }}</span>
          <span v-if="lastPrice(line)">上次进价 ¥{{ lastPrice(line) }}</span>
          <span v-if="increase(line)" class="risk">较上次高 {{ increase(line) }}%</span>
        </div>
      </div>
      <el-button plain :disabled="rows.length>=Math.min(plan.length,80)" @click="rows.push({})">＋ 添加原料</el-button>
      <el-input v-model="note" maxlength="160" show-word-limit placeholder="备注，如送货时间、验收要求"/>
      <small>提交后等待总部审批，不会通知供应商，也不会增加库存。</small>
    </div>
    <template #footer>
      <div class="actions">
        <b>{{ rows.length }} 种 · {{ priced ? '¥'+total.toFixed(2) : '待补齐数量和单价' }}</b>
        <el-button :disabled="saving" @click="emit('cancel')">取消</el-button>
        <el-button type="primary" :loading="saving" :disabled="!valid" @click="submit">提交审批</el-button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import {computed,ref} from 'vue'
import {ElMessage} from 'element-plus'
import {draftFor,dueDate,priceFor,refNo,type DraftLine,type Plan,type Supplier} from './purchase'

const props=defineProps<{storeName:string;plan:Plan[];suppliers:Supplier[];seed:Plan[];days:number;saving:boolean}>()
const emit=defineEmits<{cancel:[];submit:[value:unknown]}>()
const supplier=ref<number|undefined>(props.suppliers.length===1 ? props.suppliers[0].id : undefined)
const due=ref(dueDate(props.days)), note=ref(''), refKey=refNo()
const rows=ref<DraftLine[]>(props.seed.length ? draftFor(props.seed,supplier.value) : [{}])
const byId=(line:DraftLine)=>props.plan.find(r=>r.id===line.material)
const lastPrice=(line:DraftLine)=>priceFor(byId(line),supplier.value)
function increase(line:DraftLine) {
  const old=lastPrice(line)
  return old && line.price && line.price>old ? ((line.price/old-1)*100).toFixed(1) : ''
}
function risk(line:DraftLine) {
  const r=byId(line)
  if(!r)return ''
  return [r.pending && '待批 '+r.pending,r.overdue && '逾期 '+r.overdue,r.later && '稍后到货 '+r.later].filter(Boolean).join(' · ')
}
function reprice() {
  for(const line of rows.value) line.price=lastPrice(line)
}
function pick(line:DraftLine) {
  line.price=lastPrice(line)
  line.qty=byId(line)?.gap || undefined
}
function amount(line:DraftLine) {
  return line.qty && line.price ? '¥'+(line.qty*line.price).toFixed(2) : '—'
}
const priced=computed(()=>rows.value.every(r=>r.material && r.qty && r.price))
const valid=computed(()=>priced.value && supplier.value && due.value && rows.value.length>0)
const total=computed(()=>rows.value.reduce((n,r)=>n+(r.qty||0)*(r.price||0),0))
function submit() {
  if(!valid.value || props.saving)return
  if(due.value<dueDate(0))return ElMessage.warning('到货日不能早于今天')
  emit('submit',{supplier:supplier.value,ref:refKey,due:due.value,items:rows.value,note:note.value})
}
</script>

<style scoped>
.form{display:grid;gap:14px;max-height:56vh;overflow:auto;padding:1px 6px 4px 1px}
.pair,.line{display:grid;gap:12px;grid-template-columns:repeat(2,minmax(0,1fr))}
.line{grid-template-columns:2fr 1fr 1fr minmax(64px,auto) auto;align-items:end;border-top:1px solid var(--app-border);padding-top:10px}
.line b,.line button{line-height:32px;min-height:32px}
.hint{grid-column:1/-1;display:flex;gap:14px;flex-wrap:wrap;font-size:12px;color:var(--app-text-muted)}
.risk{color:var(--app-danger)}
label{display:grid;gap:5px;min-width:0;font-size:13px}
label :deep(.el-date-editor),label :deep(.el-input-number){width:100%;min-width:0}
p,small{color:var(--app-text-muted);line-height:1.65;margin:0;font-size:13px}
.actions{display:flex;align-items:center;flex-wrap:wrap;gap:8px}
.actions b{margin-right:auto}
@media(max-width:650px){.line{grid-template-columns:repeat(2,minmax(0,1fr))}.line label:first-child,.actions b{grid-column:1/-1;width:100%}.pair{grid-template-columns:1fr}.form{max-height:54vh}}
</style>
