<template>
  <div class="owner">
    <section v-if="!turns.length && !pending" class="welcome">
      <img src="./cloche.svg" alt=""/>
      <div class="eyebrow"><i/> {{ scope }} · {{ days }}</div>
      <h1>店里的事，直接问我</h1>
      <p>留住老客、安排促销、教店员怎么说，我帮你想个今天能试的办法。</p>
    </section>
    <div v-else class="thread">
      <header>
        <span>{{ scope }} · {{ days }}</span>
        <button :disabled="!!pending" @click="reset"><el-icon><Plus/></el-icon> 新对话</button>
      </header>
      <details v-if="turns.length > (pending ? 0 : 1)" :key="turns.length+String(pending)" class="past">
        <summary>之前聊过的 {{ pending ? turns.length : turns.length-1 }} 个问题</summary>
        <article v-for="(t,i) in pending ? turns : turns.slice(0,-1)" :key="i">
          <b>{{ t.question }}</b><p>{{ handoverText(t.reply) }}</p>
        </article>
      </details>
      <div class="question" ref="questionBox">{{ pending || latest?.question }}</div>
      <div v-if="pending" class="loading" role="status"><el-icon class="is-loading"><Loading/></el-icon> 正在看你的问题…</div>
      <article v-else-if="answer" aria-live="polite" class="reply">
        <div class="byline"><el-icon><MagicStick/></el-icon> 值班店长
          <small v-if="answer.source==='INSIGHT_LLM'">线上模型 · {{ answer.model }}</small>
          <small v-else-if="answer.source==='LOCAL'" class="offline">暂未获得模型回答，以下为本地备用建议</small>
        </div>
        <h2>{{ answer.answer }}</h2>
        <ol v-if="answer.steps.length"><li v-for="(step,i) in answer.steps" :key="i"><span>{{ i+1 }}</span>{{ step }}</li></ol>
        <div v-if="answer.script" class="say">
          <header><b>可以这样说</b><button @click="copy(answer.script)"><el-icon><CopyDocument/></el-icon> 复制话术</button></header>
          <p>{{ answer.script }}</p>
        </div>
        <div v-if="answer.cost" class="point"><b>花多少钱</b>{{ answer.cost }}</div>
        <div v-if="answer.review" class="point"><b>怎么看效果</b>{{ answer.review }}</div>
        <details v-if="answer.evidence.length" :key="turns.length" class="facts">
          <summary>查看这次参考的门店数据</summary>
          <p v-for="(line,i) in answer.evidence" :key="i">{{ line }}</p>
        </details>
        <footer v-if="answer.source!=='CHAT'">
          <router-link v-if="canSupply && isStock" :to="{path:'/supply',query:{store:storeId}}">核对补货与采购 →</router-link>
          <button @click="copy(handoverText(answer))"><el-icon><CopyDocument/></el-icon> 复制回答</button>
          <button v-if="canSave && task" @click="saved(task) ? emit('note') : emit('add',task)">
            <el-icon><Document/></el-icon>{{ saved(task) ? '查看交班单' : '加入交班单' }}
          </button>
          <button v-if="answer.source!=='INSIGHT_LLM' && latest" @click="ask(latest.question)">重新问模型</button>
        </footer>
      </article>
      <div v-if="answer && !pending && answer.followups.length" class="next">
        <button v-for="(s,i) in answer.followups" :key="i" @click="ask(s)">{{ s }} <el-icon><Right/></el-icon></button>
      </div>
    </div>

    <div class="composer" :class="{first: !turns.length && !pending}">
      <form @submit.prevent="ask(text)">
        <textarea ref="box" v-model="text" :disabled="!!pending" maxlength="300" rows="2" aria-label="问值班店长"
          :placeholder="turns.length ? '接着问，比如「不想打折，换个办法」' : '比如，老顾客很久没来了，我该怎么办？'"
          @keydown.enter.exact="submitOnEnter"/>
        <div class="controls">
          <button type="button" :aria-expanded="calc" :disabled="!!pending" @click="calc=!calc"><el-icon><Coin/></el-icon> 算活动预算</button>
          <button class="send" :disabled="!!pending || !text.trim()">{{ pending ? '思考中' : turns.length ? '继续问' : '问店长' }}<el-icon><Right/></el-icon></button>
        </div>
      </form>
      <div v-if="calc && !pending" class="calc">
        <label>总预算（元）<input inputmode="decimal" v-model="budget" placeholder="如 100" maxlength="10"/></label>
        <label>每份额外成本（元）<input inputmode="decimal" v-model="cost" placeholder="如 3.5" maxlength="10"/></label>
        <span v-if="plan">最多 {{ plan.limit }} 份，共 {{ plan.spend }} 元，余 {{ plan.remaining }} 元。</span>
        <span v-else>填实际增加的成本或优惠金额，最多两位小数，每份成本要大于 0。</span>
        <button v-if="plan" @click="applyPlan">填入问题</button>
      </div>
      <p v-if="error" class="error" role="alert">{{ error }}，问题已保留，请重试。</p>
      <small>仅提供建议，不会自动发券或联系顾客。请勿输入顾客隐私。</small>
    </div>

    <section v-if="!turns.length && !pending" class="examples">
      <h2>从店里的一件事开始</h2>
      <button v-if="canSupply" class="stock-idea" @click="ask('明天要买什么原料，大概要花多少钱？哪些已经在路上？')">
        <el-icon><Box/></el-icon> 明天买什么原料，大概要花多少钱？ <el-icon><Right/></el-icon>
      </button>
      <div class="ideas">
        <button v-for="idea in ideas" :key="idea.title" @click="ask(idea.question)">
          <span class="tile"><el-icon><component :is="idea.icon"/></el-icon></span>
          <span><b>{{ idea.title }}</b>{{ idea.question }}</span>
          <el-icon><ArrowRight/></el-icon>
        </button>
      </div>
    </section>
  </div>
</template>

<script setup lang="ts">
import { routeQuestion } from './routeQuestion'
import { computed, nextTick, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {useAuthStore} from '@/stores/auth'
import { ArrowRight, Box, Coin, CopyDocument, Document, Loading, MagicStick, Plus, Right, User, Bowl, Timer, Present } from '@element-plus/icons-vue'
import { post, errMsg } from '@/api/request'
import { contextFor, giftPlan, handoverText, type OwnerAdvice, type OwnerTurn } from './owner'
import type { Task } from './shift'

const props = defineProps<{ storeId: number; period: string; scope: string; canSave: boolean; saved: (task: Task) => boolean }>()
const emit = defineEmits<{ pending: [active:boolean]; add: [task:Task]; note: [] }>()
const ideas = [
  { icon: User, title: '叫回老客', question: '老顾客很久没来了，不打折怎么让他们再来？' },
  { icon: Present, title: '周末促销', question: '周末只有 100 元预算，怎么做活动？' },
  { icon: Bowl, title: '留住新客', question: '第一次来的客人，结账时说什么能让他再来？' },
  { icon: Timer, title: '带动闲时生意', question: '下午两点到五点没什么人，今天能试什么？' }
]
const days = computed(() => '近 '+props.period.split('_')[1]+' 天')
const text = ref(''), pending = ref(''), error = ref(''), calc = ref(false)
const budget = ref(''), cost = ref(''), plan = computed(() => giftPlan(budget.value,cost.value))
const box = ref<HTMLTextAreaElement>(), questionBox = ref<HTMLElement>()
const turns = ref<OwnerTurn[]>([])
const latest = computed(() => turns.value[turns.value.length-1])
const answer = computed(() => latest.value?.reply)
const auth = useAuthStore()
const canSupply = computed(() => props.storeId > 0 && auth.can('product:store:list') && auth.can('product:store:write'))
const isStock = computed(() => /补货|买什么|采购|原料|备货|库存|食材/.test(latest.value?.question || ''))
const task = computed<Task | undefined>(() => latest.value && ({
  code: 'owner-'+latest.value.question, title: latest.value.question, detail: handoverText(latest.value.reply)
}))

function reset() {
  text.value = error.value = budget.value = cost.value = ''
  turns.value = []
  calc.value = false
  nextTick(() => box.value?.focus())
}
function applyPlan() {
  if (!plan.value) return
  const instruction = '总预算'+budget.value+'元，每份额外成本'+cost.value+'元，最多'+plan.value.limit+'份。'
  const value = instruction + (text.value.trim() || (turns.value.length ? '按这个限制调整刚才的方案。' : '怎么做一次留客活动？'))
  if (value.length > 300) { ElMessage.info('问题太长，请先缩短'); return }
  text.value = value
  calc.value = false
  box.value?.focus()
}
function submitOnEnter(event: KeyboardEvent) {
  if (event.isComposing || event.keyCode === 229) return
  event.preventDefault()
  ask(text.value)
}
async function ask(value: string) {
  const question = value.trim()
  if (pending.value || !question) return
  pending.value = question
  emit('pending',true)
  text.value = error.value = ''
  calc.value = false
  nextTick(() => questionBox.value?.scrollIntoView({ block: 'nearest' }))
  try {
    const history = contextFor(turns.value)
    const guide = await routeQuestion('OWNER', question, history[history.length - 1]?.question)
    const reply: OwnerAdvice = guide ? {
      source: 'CHAT', answer: guide.text, followups: guide.examples, evidence: [], steps: [],
      script: '', cost: '', review: ''
    } : await post<OwnerAdvice>('/insight/ai/owner/ask', {
      question, period: props.period, storeId: props.storeId || undefined, history
    }, { timeout: 120000, silent: true })
    turns.value = [...turns.value, { question, reply }].slice(-20)
  } catch (e) {
    error.value = errMsg(e)
    text.value = question
  } finally {
    pending.value = ''
    emit('pending',false)
    await nextTick()
    if (error.value) box.value?.focus()
    else questionBox.value?.scrollIntoView({ block: 'start' })
  }
}
async function copy(value: string) {
  try {
    if (navigator.clipboard?.writeText) await navigator.clipboard.writeText(value)
    else {
      const tmp = document.createElement('textarea')
      tmp.value = value
      tmp.style.position = 'fixed'
      tmp.style.opacity = '0'
      document.body.appendChild(tmp)
      try {
        tmp.select()
        if (!document.execCommand('copy')) throw Error()
      } finally { tmp.remove() }
    }
    ElMessage.success('已复制')
  } catch { ElMessage.info('请选中文字手动复制') }
}
</script>

<style scoped>
.owner{width:100%;max-width:1160px;margin:auto;color:var(--app-text);line-height:1.65}
.welcome{isolation:isolate;position:relative;overflow:hidden;border-radius:24px;padding:38px 5% 96px;color:#fff8f0;background:radial-gradient(ellipse 46% 125% at 85% 55%,#b64c21,#6b301d 46%,transparent 90%),linear-gradient(110deg,#251f1b 18%,#40251c 74%,#2c211e)}
.welcome img{position:absolute;right:3%;top:0;height:89%;width:32%;object-fit:contain;z-index:-1}
.eyebrow,.byline,button,header,footer,.controls,.next,.calc,.loading{display:flex;align-items:center;gap:8px}
.eyebrow{font-size:13px;color:#ffdbb8}
.eyebrow i{height:7px;width:7px;background:#ffae68;border-radius:50%;box-shadow:0 0 0 4px #ffbd821c}
h1{font-size:clamp(28px,3vw,40px);line-height:1.3;margin:12px 0;color:inherit;letter-spacing:.02em}
p,h2{margin:0;white-space:pre-line}
.welcome p{color:#f8dfce;max-width:62%;font-size:15px}
button{padding:0;border:0;background:none;font:inherit;font-weight:600;color:var(--app-primary-strong);cursor:pointer}
button:disabled{opacity:.55;cursor:default}
button:focus-visible,input:focus-visible,summary:focus-visible{outline:2px solid var(--app-primary);outline-offset:3px}
button:hover:not(:disabled){color:#a83411}
.composer,.thread,.examples{max-width:920px;margin:16px auto 0}
.composer.first{position:relative;margin:-66px auto 0;width:90%;max-width:none}
form,.ideas button,.reply{background:white;border:1px solid var(--app-border);border-radius:20px;box-shadow:var(--app-shadow-card)}
form{padding:18px 20px 14px;box-shadow:0 8px 28px #441c0610}
form:focus-within{border-color:#f6986e;box-shadow:0 0 0 3px #ef6c2c1c}
textarea{resize:vertical;border:0;outline:none;font:inherit;line-height:1.65;font-size:16px;color:inherit;width:100%;padding:0;background:transparent;min-height:54px}
textarea::placeholder{color:#928a84}
header,.controls{justify-content:space-between}
.controls button:first-child,footer button,.next button,.calc button{background:#faf6f1;padding:7px 12px;border-radius:12px;color:#724632;font-size:13px}
.controls button:first-child:hover,.next button:hover,footer button:hover{background:#fff0e5}
.send{padding:10px 18px;border-radius:12px;color:white;background:var(--app-primary)}
.send:hover:not(:disabled){background:var(--app-primary-strong);color:white}
small{font-size:12px;color:var(--app-text-muted)}
.composer small{display:block;text-align:center;margin-top:9px}
.calc{padding:14px;background:white;border-radius:14px;flex-wrap:wrap;margin-top:8px;font-size:13px}
.calc label{flex:1;min-width:124px}
.calc input{display:block;width:100%;border:1px solid var(--app-border);border-radius:8px;padding:9px;margin-top:4px}
.calc span{flex:2;min-width:180px}
.error,.offline{color:#a83411}
.examples{width:90%;max-width:none;margin-top:28px}
h2{font-size:18px;line-height:1.65}
.stock-idea{margin-top:12px;background:#fff2e6;padding:12px 16px;border-radius:13px;font-size:14px;text-align:left}
.stock-idea .el-icon:last-child{margin-left:auto}
.ideas{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:14px;margin-top:14px}
.ideas button{padding:20px;border-radius:16px;gap:14px;text-align:left;color:var(--app-text-secondary);font-weight:400;transition:box-shadow .2s,border-color .2s}
.ideas button:hover{box-shadow:0 8px 23px #56260e0e;border-color:#f4b28b}
.ideas b{display:block;color:var(--app-text);font-size:16px;margin-bottom:3px}
.tile{display:grid;place-items:center;font-size:22px;flex:none;width:46px;height:46px;background:#ffede4;color:#cb4718;border-radius:15px}
.ideas button:nth-child(2) .tile{background:#fff4d7;color:#99691b}
.ideas button:nth-child(3) .tile{background:#e3f4eb;color:#277054}
.ideas button:nth-child(4) .tile{background:#eeeafd;color:#7161ad}
.ideas button>.el-icon{margin-left:auto}
.thread{margin-top:0}
header,.facts,.past,.next{color:var(--app-text-secondary);font-size:13px}
summary{cursor:pointer}
.past,.facts{margin:14px 0}
.past article{background:#fff;padding:18px;border-radius:12px;margin-top:8px}
.question{max-width:86%;width:fit-content;background:#493126;color:white;border-radius:18px 18px 3px 18px;padding:11px 18px;margin:16px 0 14px auto;scroll-margin-top:20px;white-space:pre-line;font-size:15px}
.reply,.loading{padding:24px 28px}
.byline{font-weight:600;color:var(--app-primary);margin-bottom:10px;flex-wrap:wrap}
.byline small{font-weight:400}
ol{padding:0;list-style:none}
li,.point{display:flex;gap:10px;margin:10px 0;font-size:15px}
li span{flex:none;display:grid;place-items:center;color:var(--app-primary-strong);background:#fceee4;border-radius:50%;width:23px;height:23px;font-size:13px;font-weight:600}
.point b{flex:none;color:var(--app-text-secondary);font-size:14px;min-width:76px}
.say{background:#fff7ee;border-left:3px solid #e48a53;padding:12px 17px;border-radius:0 12px 12px 0;margin:16px 0}
.say p,.facts p{margin-top:5px}
.say p{font-size:16px}
footer,.next{flex-wrap:wrap}
footer{padding-top:14px;border-top:1px solid var(--app-border)}
.next{margin-top:12px}
.next button{background:white;border:1px solid var(--app-border);text-align:left}
@media(max-width:840px){
  .ideas{grid-template-columns:1fr;gap:10px}.ideas button{padding:14px;gap:10px;font-size:13px}.ideas b{font-size:15px}
  .welcome{padding:24px 18px 69px;border-radius:17px}.welcome img{width:31%;right:0;height:70%}
  .welcome h1{font-size:clamp(19px,5.3vw,27px);margin:10px 0}.eyebrow{font-size:12px;max-width:70%}
  .welcome p{font-size:13px;max-width:70%}
  .composer.first{width:94%;margin-top:-50px}.examples{width:100%;margin-top:20px}
  form,.reply{padding:14px;border-radius:15px}.composer small{font-size:11px}
  .point,li{font-size:14px}.point{display:block}.point b{display:block}
  .tile{width:36px;height:36px;border-radius:12px;font-size:19px}
  .say{padding:10px}.say p{font-size:15px}.send{padding:9px 14px}
  .controls button:first-child,footer button,.next button{font-size:12px;padding:7px 9px}
}
</style>
