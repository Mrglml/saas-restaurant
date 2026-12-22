/**
 * 移动端表格卡片化：
 * Element Plus 表格在窄屏下把列挤压或横向滚动体验很差；
 * 这里在运行时记录表头文案到每个单元格 data-label，配合 main.css 的媒体查询
 * 将表格行渲染为「标签：值」的卡片列表（桌面端无影响）。
 */
const clean = (s: string) => s.replace(/\s+/g, ' ').trim()

function annotateTable(table: Element) {
  const headers = Array.from(
    table.querySelectorAll('.el-table__header-wrapper thead tr th.el-table__cell')
  ).map((th) => clean((th as HTMLElement).innerText || ''))
  if (!headers.length) return

  table.classList.add('el-table--cards')

  const wrap = table.querySelector('.el-table__body-wrapper .el-scrollbar__wrap') as HTMLElement | null
  if (wrap) {
    table.classList.toggle('table-scroll-x', wrap.scrollWidth > wrap.clientWidth + 1)
  }

  table.querySelectorAll('.el-table__body-wrapper tbody tr.el-table__row').forEach((tr) => {
    const cells = Array.from(tr.children).filter(
      (el) => el.tagName === 'TD' && el.classList.contains('el-table__cell')
    ) as HTMLElement[]
    cells.forEach((td, i) => {
      const label = headers[i] ?? ''
      if (td.dataset.label !== label) td.dataset.label = label
    })
  })
}

function annotateAll() {
  document.querySelectorAll('.el-table').forEach((t) => {
    try {
      annotateTable(t)
    } catch {
      /* 忽略单表异常，避免阻断页面 */
    }
  })
}

let scheduled = 0
function schedule() {
  if (scheduled) return
  scheduled = window.requestAnimationFrame(() => {
    scheduled = 0
    annotateAll()
  })
}

export function installTableCardMode() {
  if (typeof window === 'undefined' || typeof MutationObserver === 'undefined') return
  annotateAll()
  const observer = new MutationObserver(schedule)
  observer.observe(document.body, { childList: true, subtree: true })
  window.addEventListener('resize', schedule, { passive: true })
  window.addEventListener('hashchange', schedule, { passive: true })
}
