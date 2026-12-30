import {relativeTime} from './visitSummary.mjs'
import {gateState} from './gate.mjs'
import {dateKey,hm,money,clock} from './time.mjs'
import {available,range,timerState} from './experience.mjs'

export function nextOrder(orders,now){
  return orders.filter(o=>Date.parse(o.endAt)>now && (o.status==='RESERVED' ||
    (o.status==='PENDING_PAYMENT' && (!o.payDeadline||Date.parse(o.payDeadline)>now))))
    .sort((a,b)=>Date.parse(a.startAt)-Date.parse(b.startAt))[0]
}

export function usualStore(places,history){
  const frequency=new Map()
  for(const v of history){
    if(!v.exitAt)continue
    const score=frequency.get(v.storeId)||{count:0,latest:0}
    score.count++
    score.latest=Math.max(score.latest,Date.parse(v.exitAt))
    frequency.set(v.storeId,score)
  }
  const score=s=>frequency.get(s.id)||{count:0,latest:0}
  return [...places].sort((a,b)=>score(b).count-score(a).count||score(b).latest-score(a).latest)[0]
}

// 到店记录没有账单状态。仅对确有欠费的商家分批核对离场账单，找到第一笔可补缴账单即停。
export async function outstanding(history,relations,get,valid){
  const owing=new Set(relations.filter(m=>m.outstandingCent>0).map(m=>m.merchantId))
  const candidates=history.filter(v=>v.status==='LEFT'&&!v.reviewRequired&&owing.has(v.merchantId))
  for(let i=0;i<candidates.length&&valid();i+=3){
    const group=candidates.slice(i,i+3)
    const bills=await Promise.all(group.map(v=>get('/visits/'+v.id+'/settlement')))
    const j=bills.findIndex(b=>b.status==='PAYMENT_DUE'&&!b.reviewRequired&&!b.isEstimate&&b.remainingCent>0)
    if(j>=0)return {visit:group[j],bill:bills[j]}
  }
}

export const firstSlot=(items,now)=>items?.find(s=>available(s,now))
export async function nearestSchedule(id,get,valid,now=Date.now()){
  let date=dateKey(now)
  while(valid()){
    const result=await get('/stores/'+id+'/slots?date='+date)
    if(firstSlot(result.items,now)||!result.lastBookableDate||date>=result.lastBookableDate)return result
    date=dateKey(Date.parse(date+'T00:00:00+08:00')+86400000)
  }
}

export function dayLabel(value,now){
  const d=dateKey(value)
  return d===dateKey(now)?'今天':d===dateKey(now+86400000)?'明天':d.slice(5).replace('-','/')
}
export function opening(detail,now){
  if(!detail)return ''
  if(detail.store?.status==='CLOSED')return '已停业'
  if(detail.admissionPaused)return '暂停入场'
  if(detail.is24h)return '24 小时营业'
  if(!detail.openTime||!detail.closeTime)return ''
  const time=hm(now),start=detail.openTime.slice(0,5),end=detail.closeTime.slice(0,5)
  const open=detail.endsNextDay?time>=start||time<end:time>=start&&time<end
  return open?'营业中':'休息中'
}
export function rate(store,detail,slot){
  const minutes=slot?(Date.parse(slot.endAt)-Date.parse(slot.startAt))/60000:detail?.slotMinutes
  return money(slot?.priceCent??store.slotPriceCent)+' / '+(minutes>0?minutes+' 分钟':'时段')
}

export function distance(origin,point){
  if(!origin||point?.latitude==null||point.longitude==null)return ''
  const rad=Math.PI/180
  const a=Math.sin((point.latitude-origin.latitude)*rad/2)**2+
    Math.cos(origin.latitude*rad)*Math.cos(point.latitude*rad)*Math.sin((point.longitude-origin.longitude)*rad/2)**2
  const meters=12742000*Math.asin(Math.min(1,Math.sqrt(a)))
  return !Number.isFinite(meters)?'':meters<1000?Math.round(meters)+' m':(meters/1000).toFixed(1)+' km'
}

export function presentation(home,now){
  const {visit,due,booking,access,detail,schedule,recentExit}=home
  if(recentExit)return {title:recentExit.reviewRequired?'离场待复核':'训练已结束',time:hm(recentExit.exitAt),
    note:dayLabel(recentExit.exitAt,now)+' 离场',action:'查看账单'}
  if(visit){
    const timer=timerState(visit.authorizedEndAt,now,visit.exitGraceMinutes)
    return {title:'训练中 · '+timer.title,time:timer.time,note:relativeTime(now,visit.authorizedEndAt)+' 结束',action:'查看训练',hint:timer.hint}
  }
  if(due)return {title:'待结算',time:money(due.bill.remainingCent),note:dayLabel(due.visit.exitAt,now)+' '+hm(due.visit.exitAt)+' 离场',action:'完成结算'}
  if(booking){
    const pending=booking.status==='PENDING_PAYMENT'
    const entry=pending?{action:'继续支付',allowed:false,
      note:booking.payDeadline?'支付剩余 '+clock(Date.parse(booking.payDeadline)-now):'待支付'}:gateState(booking,access,now)
    const day=dayLabel(booking.startAt,now)
    return {title:pending?day+' · 待支付':day==='今天'?'下一场预约':day+' · 已预约',time:range(booking.startAt,booking.endAt),...entry}
  }
  const slot=firstSlot(schedule?.items,now)
  if(slot)return {title:dayLabel(slot.startAt,now)+' · 最近可约',time:range(slot.startAt,slot.endAt),note:rate(home.store,detail,slot),action:'立即预约',slot}
  return {title:'最近可约',time:detail?.admissionPaused?'暂停入场':'暂无可约时段',action:'场馆一览'}
}

export function ledgerLabel(row){
  return ({DEBIT:'预约扣次',COVER:'月卡预约',RETURN:'取消返次',RELEASE:'取消月卡预约',ADJUST:'权益调整'})[row.kind]||row.reason||'权益变动'
}
