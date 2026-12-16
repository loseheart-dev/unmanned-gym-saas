const pad = n => String(n).padStart(2,'0')
export function dateKey(value=Date.now()) {
  return new Date(+new Date(value)+28800000).toISOString().slice(0,10)
}
export function hm(value) {
  return value ? new Date(+new Date(value)+28800000).toISOString().slice(11,16) : '--:--'
}
export function stamp(value) {
  return value ? dateKey(value).slice(5)+' '+hm(value) : '—'
}
export const money = cents => cents == null ? '—' : '¥'+(cents/100).toFixed(2)
export function clock(ms) {
  const s = Math.max(0,Math.floor(ms/1000))
  return [Math.floor(s/3600),Math.floor(s/60)%60,s%60].map(pad).join(':')
}
