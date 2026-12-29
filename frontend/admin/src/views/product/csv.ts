export function exportCsv(name:string, rows:(string | number)[][]) {
  const csv=rows.map(row=>row.map(value=>{
    const s=String(value)
    const safe=typeof value==='string' && /^\s*[=+@-]/.test(s) ? "'"+s : s
    return '"'+safe.replace(/"/g,'""')+'"'
  }).join(',')).join('\r\n')
  const a=document.createElement('a')
  a.href=URL.createObjectURL(new Blob(['\ufeff',csv],{type:'text/csv;charset=utf-8'}))
  a.download=name+'.csv'
  a.click()
  setTimeout(()=>URL.revokeObjectURL(a.href),1000)
}
