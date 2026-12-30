import {dateKey,hm,money} from './time.mjs'

export function dayText(value,weekday=false){
  if(!value)return '—'
  const date=dateKey(value)
  const [year,m,d]=date.split('-')
  const week='日一二三四五六'[new Date(date+'T00:00:00Z').getUTCDay()]
  return (year===dateKey().slice(0,4)?'':year+' 年 ')+Number(m)+' 月 '+Number(d)+' 日'+(weekday?'　周'+week:'')
}
export function relativeTime(start,end){
  if(!start||!end)return hm(end)
  const days=(Date.parse(dateKey(end))-Date.parse(dateKey(start)))/86400000
  return (days===0?'':days===1?'次日 ':days===-1?'前日 ':dateKey(end).slice(5)+' ')+hm(end)
}
export function duration(visit){
  const seconds=Math.floor((Date.parse(visit.exitAt)-Date.parse(visit.entryAt))/1000)
  if(!(seconds>=0))return '—'
  const h=Math.floor(seconds/3600)
  return (h?h+' 小时 ':'')+Math.floor(seconds/60)%60+' 分 '+seconds%60+' 秒'
}

// 连续训练的 lastOrderId 可能指向尚未使用的续时。旧版 H5 预览只有 orderId。
export function usedIds(visit){
  return [...new Set(visit.usedOrderIds??[visit.orderId].filter(Boolean))]
}
export function linkedVisit(visits,order){
  return visits.find(v=>v.storeId===order.storeId&&usedIds(v).includes(order.id))
}

export function matchesCurrentVisit(visit,order){
  return !!visit?.id&&visit.status==='IN_STORE'&&!visit.exitAt&&!!linkedVisit([visit],order)
}

// 详情由会员接口校验归属。导航传入的记录只用于核对，不能单独作为离场凭据。
export function validVisit(current,expected){
  if(!expected?.id||current?.id!==expected.id||!current.storeId||
    (expected.storeId&&current.storeId!==expected.storeId)||
    (expected.userId&&current.userId!==expected.userId)||!Number.isFinite(Date.parse(current.entryAt)))return false
  return current.status==='IN_STORE'?current.exitAt==null:
    current.status==='LEFT'&&Date.parse(current.exitAt)>=Date.parse(current.entryAt)
}
// Only refresh an active timer or a pending bill. Old responses cannot re-open an ended visit.
export function visitChange(previous,current){
  if(!validVisit(current,previous))return ''
  if(previous.status==='IN_STORE'&&current.status==='LEFT')return 'ended'
  if(previous.status!==current.status)return ''
  if(previous.status==='LEFT')return previous.reviewRequired&&!current.reviewRequired?'reviewed':''
  return current.authorizedEndAt!==previous.authorizedEndAt||current.exitGraceMinutes!==previous.exitGraceMinutes?'extended':''
}
export function validSettlement(bill,visit){
  return !!visit?.id&&bill?.visitId===visit.id&&bill.isEstimate===(visit.status==='IN_STORE')&&
    Number.isSafeInteger(bill.remainingCent)&&bill.remainingCent>=0
}
export function canPaySettlement(bill,visit){
  return visit?.status==='LEFT'&&validSettlement(bill,visit)&&bill.status==='PAYMENT_DUE'&&
    bill.remainingCent>0&&!bill.reviewRequired&&!visit.reviewRequired
}

export function settlementSummary(bill,orders){
  const counts=orders.filter(x=>x.benefitType==='COUNT_CARD').length
  const month=orders.some(x=>x.benefitType==='MONTH_CARD')
  const card=[counts?'次卡 '+counts+' 次':'',month?'月卡覆盖':''].filter(Boolean).join(' · ')
  // basePaidCent 已扣除退回的预付，paidCent 是额外缴费净额。应收金额不能当作实付。
  const paid=bill.basePaidCent!=null&&bill.paidCent!=null?bill.basePaidCent+bill.paidCent:null
  const returned=bill.baseRefundedCent||0
  const pending=Math.max(0,(bill.refundCent||0)-returned)+(bill.refundDueCent||0)
  const due=bill.remainingCent
  const prefix=bill.isEstimate?'预计':''
  const review=bill.reviewRequired
  const summary=review?'待复核':due>0?prefix+'待补缴 '+money(due):pending?prefix+'待退 '+money(pending):
    returned?'已退 '+money(returned):due===0?prefix+'无需补缴':'待结算'
  let title=card||money(paid),subtitle=card?(paid?'实付 '+money(paid):'无需额外支付'):'实付'
  if(review){title='待复核';subtitle='费用以复核结果为准'}
  else if(due>0){title=money(due);subtitle=prefix+'待补缴'}
  else if(pending){title=money(pending);subtitle=prefix+'待退款'}
  else if(returned){title=money(paid);subtitle='实付 · 已退款 '+money(returned)}
  else if(bill.isEstimate||bill.status!=='SETTLED'){title='待结算';subtitle=card}
  return {card,paid,pending,summary,title,subtitle}
}
