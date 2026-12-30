<template>
  <el-dialog :model-value="true" :title="editing ? '编辑商品' : storeId ? '新建本店商品' : auth.profile?.tenantMode==='SINGLE' ? '新建商品' : '新建连锁商品'" width="980px" top="5vh"
    :close-on-click-modal="false" @close="emit('close')">
    <div class="editor">
      <div class="controls">
        <el-tabs v-model="tab">
          <el-tab-pane label="商品资料" name="base">
            <div class="fields">
              <label>商品名称 *<el-input v-model="form.name" maxlength="64" placeholder="如 招牌牛肉面" /></label>
              <label>商品编码<el-input v-model="form.itemCode" maxlength="48" placeholder="便于检索的内部编码" /></label>
              <label>菜品分类<el-select v-model="form.categoryId" clearable filterable placeholder="未分类">
                <el-option v-for="c in categories" :key="c.id" :label="c.label" :value="c.id" />
              </el-select></label>
              <label>计量单位<el-input v-model="form.unit" maxlength="12" placeholder="份、碗、杯" /></label>
              <div class="wide">商品封面
                <input type="file" accept="image/png,image/jpeg,image/webp" @change="upload" />
                <el-input v-if="!form.image.startsWith('data:')" v-model.trim="form.image" clearable placeholder="或粘贴 HTTPS 图片地址" />
                <el-button v-else link type="danger" @click="form.image = ''">移除已选图片</el-button>
                <div v-if="auth.can('product:product:write')" class="toolbar">
                  <el-button link type="primary" @click="photos()">从素材库选择</el-button>
                  <el-button v-if="form.image.startsWith('data:')" link type="primary" @click="savePhoto">存入素材库</el-button>
                </div>
              </div>
              <label class="wide">菜品介绍<el-input v-model="menu.description" type="textarea" :rows="3" maxlength="300" show-word-limit /></label>
              <label class="wide">商品标签
                <el-select v-model="menu.tags" multiple filterable allow-create default-first-option :multiple-limit="6" placeholder="选择或输入标签后按回车">
                  <el-option v-for="tag in ['招牌','新品','热销','推荐','微辣','素食']" :key="tag" :label="tag" :value="tag" />
                </el-select>
              </label>
            </div>
          </el-tab-pane>
          <el-tab-pane label="价格与规格" name="price">
            <div class="fields">
              <label>建议售价（元）<el-input-number v-model="form.suggestPrice" :precision="2" :min="0" :max="99999" /></label>
              <label>参考成本（元）<el-input-number v-model="form.costPrice" :precision="2" :min="0" :max="99999" placeholder="未录入" /></label>
              <label>商品规格说明<el-input v-model="form.spec" placeholder="如 500ml" maxlength="64" /></label>
              <label>参与会员折扣<el-switch v-model="form.joinMemberDiscount" :active-value="1" :inactive-value="0" /></label>
            </div>
            <el-divider />
            <p v-if="editing">已有规格请在商品列表的「SKU」中修改，保留历史订单关联。</p>
            <template v-else>
              <h4>规格组合</h4>
              <p class="muted">每一行填写一个维度，多个值用逗号分隔。最多生成 60 种组合。</p>
              <el-input v-model="dimensions" type="textarea" :rows="2" :placeholder="'小杯,大杯\n红茶,绿茶'" />
              <div class="actions">
                <el-button @click="generate">生成组合</el-button>
                <el-button @click="skus.push({name:'',price:form.suggestPrice})" :disabled="skus.length >= 60">手动添加</el-button>
              </div>
              <div class="line" v-for="(sku,i) in skus" :key="i">
                <el-input v-model="sku.name" placeholder="规格名称" maxlength="64" />
                <el-input-number v-model="sku.price" :min="0" :max="99999" :precision="2" controls-position="right" />
                <el-button link type="danger" @click="skus.splice(i,1)">移除</el-button>
              </div>
            </template>
          </el-tab-pane>
          <el-tab-pane label="口味与套餐" name="options">
            <p class="muted">加价按每份商品计算。关联子商品后同步扣库存。固定套餐每组只留一项并设为必选，自选套餐可配置多项。</p>
            <div v-for="(g,i) in menu.groups" :key="i" class="group">
              <div class="line">
                <el-tag>{{ kinds[g.kind] }}</el-tag>
                <el-input v-model.trim="g.name" maxlength="16" placeholder="组名" />
                <el-checkbox v-model="g.required">必选</el-checkbox>
                <el-checkbox v-model="g.multiple">多选</el-checkbox>
                <el-button link type="danger" @click="menu.groups.splice(i,1)">删除组</el-button>
              </div>
              <div v-for="(o,j) in g.choices" :key="j" class="option">
                <div class="line">
                  <el-input v-model.trim="o.name" placeholder="选项名" maxlength="16" />
                  <span>加价 ¥</span><el-input-number v-model="o.extra" :min="0" :precision="2" :max="9999" controls-position="right" />
                  <el-button link type="danger" @click="g.choices.splice(j,1)">移除</el-button>
                </div>
                <div v-if="g.kind !== 'TASTE'" class="line">
                  <el-select v-if="auth.can('product:product:list')" v-model="o.productId" remote filterable clearable :remote-method="lookup" @visible-change="(v:boolean) => v && lookup('')"
                    :placeholder="g.kind === 'SET' ? '选择子商品（必填）' : '关联库存商品（可选）'">
                    <el-option v-for="p in parts" :key="p.id" :label="p.name + ' #' + p.id" :value="p.id" />
                  </el-select>
                  <span>份数</span><el-input-number v-model="o.qty" :min="1" :max="20" :precision="0" />
                </div>
              </div>
              <el-button link type="primary" :disabled="g.choices.length >= 12" @click="g.choices.push({name:'',extra:0,qty:1})">＋ 添加选项</el-button>
            </div>
            <div class="actions">
              <el-button v-for="(label,key) in kinds" :key="key" :disabled="menu.groups.length >= 8" @click="addGroup(key)">＋ {{ label }}</el-button>
            </div>
          </el-tab-pane>
          <el-tab-pane label="售卖时段" name="schedule">
            <p>留空表示全天供应。支持跨午夜，如夜宵 22:00 至次日 02:00。</p>
            <div class="fields">
              <label>开始时间<input type="time" v-model="menu.start"></label>
              <label>结束时间<input type="time" v-model="menu.end"></label>
            </div>
            <div class="actions">
              <el-button v-for="slot in slots" :key="slot[0]" @click="menu.start=slot[1];menu.end=slot[2]">{{ slot[0] }}</el-button>
            </div>
          </el-tab-pane>
        </el-tabs>
      </div>
      <aside>
        <div class="muted">顾客端预览 · 未计门店改价</div>
        <div class="preview">
          <img v-if="form.image" :src="form.image" alt="商品封面" />
          <div v-else class="blank">{{ form.name.slice(0,1) || '食' }}</div>
          <h3>{{ form.name || '商品名称' }}</h3>
          <el-tag v-for="tag in menu.tags" :key="tag" size="small">{{ tag }}</el-tag>
          <p>{{ menu.description || form.spec }}</p>
          <strong>¥{{ previewPrice.toFixed(2) }}{{ skus.length ? ' 起' : '' }}</strong> / {{ form.unit }}
          <p v-if="menu.start">{{ menu.start }} – {{ menu.end }}</p>
          <p v-for="g in menu.groups" :key="g.name">{{ g.name }} · {{ g.choices.map(c => c.name).join(' / ') }}</p>
        </div>
        <p v-if="form.costPrice != null && form.suggestPrice > 0">建议价毛利率 {{ ((1-form.costPrice/form.suggestPrice)*100).toFixed(1) }}%</p>
      </aside>
    </div>
    <template #footer>
      <el-button @click="emit('close')">取消</el-button>
      <el-button type="primary" :disabled="converting" :loading="saving" @click="save">保存商品</el-button>
    </template>
    <el-dialog v-model="library" title="图片素材库" width="min(640px,95vw)" append-to-body>
      <div class="photos">
        <div v-for="photo in images" :key="photo.id">
          <button type="button" @click="form.image=photo.photo;library=false">
            <img :src="photo.photo" :alt="photo.title"/>{{ photo.title }}
          </button>
          <el-popconfirm title="删除素材？已使用的封面不受影响。" @confirm="removePhoto(photo.id)">
            <template #reference><el-button link type="danger">删除</el-button></template>
          </el-popconfirm>
        </div>
      </div>
      <el-empty v-if="!images.length" description="先上传商品封面，再点击存入素材库"/>
      <el-button v-if="more" @click="photos(images[images.length-1]?.id)">加载更多</el-button>
    </el-dialog>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { ElMessage,ElMessageBox } from 'element-plus'
import { useAuthStore } from '@/stores/auth'
import { createStoreProduct,createProduct, pageProducts, updateProduct } from '@/api/product'
import { get,post,del,errMsg } from '@/api/request'
import type { ChoiceGroup, MenuRules, ProdProduct, ProdSku } from '@/types'

const auth = useAuthStore()
const props = defineProps<{ storeId?: number; product?: ProdProduct; copy: boolean; initialSkus: ProdSku[]; categories: {id:number;label:string}[] }>()
const emit = defineEmits<{ close: []; saved: [] }>()
const tab = ref('base')
const p = props.product
const editing = !!p && !props.copy
const saving = ref(false)
const converting = ref(false)
const form = reactive({
  name: (p?.name || '') + (props.copy ? ' 副本' : ''), itemCode: props.copy ? '' : p?.itemCode || '',
  categoryId: p?.categoryId || undefined, unit:p?.unit || '份', spec:p?.spec || '', image:p?.image || '',
  suggestPrice:Number(p?.suggestPrice || 0), costPrice:p?.costPrice == null ? undefined : Number(p.costPrice),
  joinMemberDiscount:p?.joinMemberDiscount ?? 1
})
const menu = reactive<MenuRules>(p?.menuRules ? JSON.parse(JSON.stringify(p.menuRules)) : {description:'',tags:[],start:'',end:'',groups:[]})
const skus = ref(props.initialSkus.filter(s=>s.status!==0).map(s=>({name:s.name,price:Number(s.price)})))
const dimensions = ref('')
const previewPrice = computed(() => (skus.value.length ? Math.min(...skus.value.map(s=>Number(s.price || 0))) : Number(form.suggestPrice || 0))
  + menu.groups.filter(g=>g.required && g.choices.length).reduce((sum,g)=>sum+Math.min(...g.choices.map(c=>Number(c.extra || 0))),0))
const slots = [['全天','',''],['早餐','06:00','10:00'],['午市','10:00','14:00'],['晚市','17:00','22:00'],['夜宵','22:00','02:00']]
const kinds = {TASTE:'口味做法', ADDON:'加料', SET:'套餐搭配'}
const parts = ref<ProdProduct[]>([])
let lookupId = 0
async function lookup(keyword:string) {
  const id = ++lookupId
  const page = await pageProducts({keyword,source:'CHAIN',status:1,pageSize:100})
  if (id === lookupId) parts.value = page.list.filter(x => x.id!==p?.id && !x.menuRules?.groups?.length)
}
function addGroup(kind:ChoiceGroup['kind']) {
  const names = kind==='TASTE' ? ['不辣','微辣','中辣'] : ['']
  menu.groups.push({kind, name:kind==='TASTE'?'辣度':kinds[kind],required:kind!=='ADDON',multiple:kind==='ADDON',
    choices:names.map(name=>({name,extra:0,qty:1}))})
}
function generate() {
  let names = ['']
  if (!dimensions.value.trim()) return ElMessage.warning('请填写规格值')
  for (const line of dimensions.value.trim().split(/\n/)) {
    const values = [...new Set(line.split(/[,，、]/).map(s=>s.trim()).filter(Boolean))]
    if (!values.length || names.length*values.length > 60) return ElMessage.warning('请检查规格维度，每次最多生成 60 种组合')
    names = names.flatMap(a => values.map(b => a ? a+' / '+b : b))
  }
  const added = names.filter(n=>!skus.value.some(s=>s.name===n))
  if (skus.value.length+added.length>60 || added.some(n=>n.length>64)) return ElMessage.warning('规格过多或名称过长')
  skus.value.push(...added.map(name=>({name,price:form.suggestPrice})))
}
type Photo={id:number;title:string;photo:string}
const library=ref(false),images=ref<Photo[]>([]),more=ref(false)
const photoPath='/product/menus/photos'
async function photos(before?:number){
  const rows=await get<Photo[]>(photoPath,{before})
  more.value=rows.length===12
  images.value=before?[...images.value,...rows]:rows
  library.value=true
}
async function savePhoto(){
  const res=await ElMessageBox.prompt('素材名称','保存封面',{inputValue:form.name,inputPattern:/^.{1,64}$/}).catch(()=>null)
  if(!res)return
  await post(photoPath,{title:res.value,photo:form.image})
  ElMessage.success('已保存到素材库')
}
async function removePhoto(id:number){
  await del(photoPath+'/'+id)
  await photos()
}
async function upload(e:Event) {
  const file = (e.target as HTMLInputElement).files?.[0]
  if (!file) return
  if (file.size>8*1024*1024) return ElMessage.warning('图片最大 8 MB')
  converting.value=true
  try {
    const img = await createImageBitmap(file)
    const canvas = document.createElement('canvas')
    const ctx = canvas.getContext('2d')!
    for (const max of [640,480,320,240]) {
      const ratio = Math.min(1,max/Math.max(img.width,img.height))
      canvas.width=Math.max(1,Math.round(img.width*ratio))
      canvas.height=Math.max(1,Math.round(img.height*ratio))
      ctx.drawImage(img,0,0,canvas.width,canvas.height)
      const result=canvas.toDataURL('image/webp',.78)
      if (result.startsWith('data:image/webp;') && result.length<=68000) { form.image=result; return }
    }
    ElMessage.warning('请换一张较小图片或填写图片地址')
  } catch { ElMessage.error('图片无法读取') }
  finally { converting.value=false }
}
async function save() {
  if (saving.value) return
  if (!form.name.trim() || form.suggestPrice == null) return ElMessage.warning('请填写名称、售价')
  if (!editing && skus.value.some(s=>!s.name.trim() || s.price==null)) return ElMessage.warning('请补全规格名称和价格')
  const payload = { ...form,categoryId:form.categoryId || 0,menuRules:menu,
    skus:editing ? undefined : skus.value.map((s,i)=>({...s,status:1,sort:i+1})) }
  saving.value = true
  try {
    if (p && editing) await updateProduct(p.id,payload)
    else if (props.storeId) await createStoreProduct(props.storeId,payload)
    else await createProduct(payload)
    ElMessage.success('商品已保存')
    emit('saved')
  } catch(e) { ElMessage.error(errMsg(e)) }
  finally { saving.value=false }
}
</script>

<style scoped>
.photos{display:grid;grid-template-columns:repeat(auto-fill,minmax(120px,1fr));gap:16px}
.photos button{display:block;width:100%;border:none;background:transparent;overflow-wrap:anywhere;cursor:pointer}
.photos img{width:100%;height:100px;object-fit:cover;border-radius:10px}

.editor { display:grid; grid-template-columns:minmax(0,1fr) 270px; gap:24px; max-height:68vh; overflow:auto; }
.controls { min-width:0; }
.fields { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:18px; padding:8px 1px; }
label { display:grid; gap:8px; font-weight:600; min-width:0; }
.wide { grid-column:1/-1; }
input[type=time],input[type=file] { padding:10px; border:1px solid var(--app-border); border-radius:10px; width:100%; }
aside { padding:16px; background:#f1f6ef; border-radius:16px; align-self:start; position:sticky; top:0; }
.preview { margin-top:12px; padding:14px; background:white; border-radius:12px; overflow-wrap:anywhere; }
.preview img,.blank { width:100%; height:145px; object-fit:cover; border-radius:12px; }
.blank { display:grid; place-items:center; background:#fff2d6; color:#946027; font: bold 52px var(--app-font-display); }
strong { font-size:20px; color:#ab4b27; }
p { line-height:1.6; }
.el-tag { margin:0 4px 4px 0; }
.actions,.line { display:flex; gap:10px; align-items:center; margin:12px 0; flex-wrap:wrap; }
.line .el-input,.line .el-select { flex:1; min-width:120px; }
.group { padding:4px 14px 14px; background:var(--app-surface-alt); border:1px solid var(--app-border); border-radius:12px; margin:12px 0; }
.option { border-top:1px dashed var(--app-border-strong); }
.line .el-input-number { width:128px; }
@media(max-width:800px) { .editor { display:block; max-height:none; } aside { margin-top:16px; position:static; } .fields { grid-template-columns:1fr; } }
</style>
