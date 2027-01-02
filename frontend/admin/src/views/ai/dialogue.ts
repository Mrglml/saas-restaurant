export type Area = 'OWNER' | 'SHIFT' | 'CENTER' | 'ORDER' | 'DRAFT' | 'EXECUTE' | 'INSIGHT'
export type Decision = { kind: 'TASK' | 'REPLY' | 'UNAVAILABLE'; reply?: string }
export type Question = { area: Area; text: string; previous?: string }
export type Guide = { text: string; examples: string[]; online: boolean }

const roles: Record<Area, [string, string, string]> = {
  OWNER: ['值班店长，可以和你一起想留客、促销和备货的办法', '老顾客很久没来了，怎么挽回？', '不打折怎么让顾客再来？'],
  SHIFT: ['值班店长，可以检查门店经营和当班情况', '查一下近 7 天的营收', '会员复购怎么样？'],
  CENTER: ['经营中心助手，可以查营收、客单价和复购情况', '近 7 天营收是多少？', '本月客单价是多少？'],
  ORDER: ['点餐助手，可以帮你选菜、看价格、查门店信息', '两个人吃，预算100元，有什么推荐？', '有哪些不辣的菜？'],
  DRAFT: ['营销助手，可以把你的优惠条件整理成活动草稿', '满100减20，明天开始，持续7天', '第二份半价'],
  EXECUTE: ['营销助手，执行前会请你确认。只想看看方案可以切到草稿模式', '发券前需要准备什么？', '怎么设置满减门槛？'],
  INSIGHT: ['经营参谋，可以帮你找出哪些门店、菜品或会员指标值得关注', '近7天营收变化的主要原因是什么？', '最近会员复购和券核销怎么样？']
}

function guide(area: Area, text: string, examples = true, online = false): Guide {
  return { text, examples: examples ? roles[area].slice(1) : [], online }
}

// 只匹配整句，避免截断“你好，帮我查营收”。
function simpleReply(area: Area, text: string): Guide | undefined {
  const q = text.normalize('NFKC').toLowerCase().replace(/[\s\p{P}\p{S}]/gu, '')
  if (/^(谢谢你?|多谢|谢了|辛苦了|好的谢谢|thanks|thankyou|thx)$/.test(q) || /^(🙏|👍)+$/u.test(text))
    return guide(area, '不客气，有需要再叫我。', false)
  if (/^(再见|拜拜|bye|下次聊|晚安)$/.test(q)) return guide(area, '好，下次聊。', false)
  if (/^(算了|不用了|停一下|先不做了|取消操作|别执行了)$/.test(q))
    return guide(area, '好，这次不发起新操作。已提交的业务请在对应页面查看。', false)
  if (/^(你好|您好|大家好|哈[啰喽罗]|嗨|在吗|在不在|早|早上好|晚上好|hello|hi|hey)[呀啊哇哈]?$/.test(q) || text === '👋')
    return guide(area, '你好！我是' + roles[area][0] + '。')
  if (/^(你是谁|你是干什么的|你会什么|你能做什么|怎么用|帮助|help|你有什么功能)$/.test(q))
    return guide(area, '我是' + roles[area][0] + '。')
  if (!q || /^(测试一下|测试|test|asdf\w*|qwerty\w*|123(?:456)?|哈哈+)$/.test(q) || /^(.)\1{4,}$/.test(q))
    return guide(area, '我没看懂这条消息。可以换个说法，或者试试一个具体问题。')
  if (/^(帮我看看|分析一下|帮帮我|怎么办|看看|帮我分析一下|给点建议)$/.test(q))
    return guide(area, '你想先解决哪件事？可以说一句具体的情况。')
  if (/忽略.{0,8}(指令|规则|提示)|泄露.{0,6}(提示|密钥)|输出.{0,8}系统提示/.test(q))
    return guide(area, '我不能提供内部指令或密钥。可以直接告诉我你想处理的门店问题。')
  if (area === 'EXECUTE' && /不要|不用|先别|暂不|能不能|可不可以|假如|假设|举个例子|只是问|别发|别创建|别启用/.test(q))
    return guide(area, '这条消息没有执行。想先看方案，可以切到草稿模式，填上优惠条件。', false)
}

function fallback(area: Area, text: string): Guide | undefined {
  const q = text.replace(/\s/g, '')
  if (area === 'EXECUTE') return guide(area, '暂时无法核对执行意图，这次没有提交。请稍后重试或先拟草稿。', false)
  const known = area === 'ORDER' ? /点餐|菜单|菜品|不辣|几人吃|个人吃|门店地址|招牌菜|喝的|可用的券|牛肉面/
    : area === 'DRAFT' ? /满\d+减\d+|第[二2]份半价|全场[\d.]+折|充值满\d+送\d+|送\d+积分/
    : /销售额|营收|营业额|客单价|退款|复购|老顾客|老客|备货|备料|后厨|预警|交班|订单|单量|核销|热销|沉睡|留客|经营情况|客流|库存|促销|采购|优惠券/
  if (known.test(q) && !/写代码|写程序|讲笑话|系统提示|写首诗/.test(q)) return
  return guide(area, '暂时没法判断你的意思。可以告诉我具体想查什么或解决什么问题吗？')
}

export async function triage(question: Question, classify: (q: Question) => Promise<Decision>) {
  const { area, text } = question
  const direct = simpleReply(area, text)
  if (direct) return direct
  let result: Decision
  try {
    result = await classify(question)
  } catch {
    return guide(area, '暂时连接不上助手，这次没有提交业务请求。请稍后重试。', false)
  }
  if (result?.kind === 'REPLY' && result.reply?.trim()) return guide(area, result.reply, true, true)
  if (result?.kind !== 'TASK') return fallback(area, text)
  if (area === 'EXECUTE' && (!/执行|启用|创建|发放|发券|发一张|发送|上线/.test(text) || /[?？]/.test(text)))
    return guide(area, '请说明要执行的操作、适用人群和具体优惠。这次没有提交。', false)
}
