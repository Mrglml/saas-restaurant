import artwork from './menu.webp'

// 无商家图时，仅按完整菜名匹配插画，避免不同门店共用商品 ID 时配错图。
const dishes = [
  '香辣牛肉拌面', '老坛酸菜鱼面', '番茄鸡蛋面', '招牌牛肉面',
  '古法酸梅汤', '本店限定酸梅汤', '冰糖雪梨', '鲜榨橙汁',
  '红烧牛肉饭', '照烧鸡腿饭', '番茄肥牛饭', '炒饭',
  '鲜肉小笼包', '凉拌黄瓜', '香酥鸡米花', '春卷'
]

export function menuArt(name: string) {
  const index = dishes.indexOf(name)
  if (index < 0) return undefined
  // 原图 1254 × 1254，行列稍有偏移。取每格内侧的 300 像素，避免露出邻图。
  const left = [6, 319, 629, 944][index % 4]
  const top = [12, 320, 622, 933][Math.floor(index / 4)]
  const offset = (px: number) => px / (1254 - 300) * 100 + '%'
  return {
    backgroundImage: 'url(' + artwork + ')',
    backgroundPosition: offset(left) + ' ' + offset(top),
    backgroundSize: '418% 418%'
  }
}
