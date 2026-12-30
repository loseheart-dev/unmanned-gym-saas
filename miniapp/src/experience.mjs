import {dateKey,hm,money,clock} from './time.mjs'

export function range(start,end){
  if(!start||!end)return '—'
  return hm(start)+' – '+(dateKey(start)===dateKey(end)?'':'次日 ')+hm(end)
}
export function available(slot,now){
  return slot.bookable!==false && slot.status==='OPEN' && slot.remaining>0 && Date.parse(slot.startAt)>now
}
export function timerState(end,now,exitGraceMinutes=0){
  const delta=Date.parse(end)-now
  if(!Number.isFinite(delta))return {title:'结束时间待确认',time:'—'}
  const grace=exitGraceMinutes*60000
  if(delta<=0&&grace>0&&delta+grace>=0){
    return {title:'离场宽限剩余',time:clock(delta+grace),urgent:true,hint:'请在宽限结束前离场并结束锻炼。'}
  }
  if(delta<0)return {title:'已超时',time:clock(-delta-grace),urgent:true,hint:'请及时离场并核对结算。'}
  const hint=grace?'结束后有 '+exitGraceMinutes+' 分钟离场宽限。':'即将结束，请安排离场。超时将按分钟计费。'
  return {title:'剩余时间',time:clock(delta),urgent:delta<=600000,hint:delta<=600000?hint:''}
}

export function occupancyText(store,withCapacity=false){
  const n=store?.estimatedOccupancy
  if(!Number.isInteger(n)||n<0||store.occupancySource==='UNKNOWN')return ''
  const label='在场 '+n+' 人'
  const available=store.availableCapacity
  if(!withCapacity||!Number.isInteger(available))return label
  return label+(available>0?' · 空余 '+available+' 位':' · 已满员')
}
export function cancellation(o){
  if(o.status==='CANCEL_PENDING')return o.cancelStage==='REVOKE_PENDING'?'正在收回通行权限，退款或返卡尚未完成':'取消处理中，请稍后刷新查看结果'
  if(o.status==='CANCELLED')return o.memberCardId?'已取消 · 可在卡包核对权益':'已取消 · 可在交易记录核对资金'
  return o.reviewRequired?'商家复核中':''
}
export function benefit(o){
  if(o.benefitType==='COUNT_CARD')return '次卡 · 1 次'
  if(o.benefitType==='MONTH_CARD')return '月卡覆盖'
  return money(o.baseAmountCent)
}
export function chargeLabel(b){
  return ({FIXED_SLOT:'固定时段',CARD_ONLY:'会员卡',ACTUAL_MINUTE_V1:'按实际分钟',MIXED:'混合计费'})[b.basePricingMode]||'按订单规则'
}

// basePaidCent 是扣除已退金额后的净额。连续预约按订单明细合计原始预付。
export function prepayment(bill,order={}){
  const charges=bill.baseOrderCharges
  if(charges?.length&&charges.every(c=>Number.isSafeInteger(c.prepaidCent))){
    return charges.reduce((sum,c)=>sum+c.prepaidCent,0)
  }
  if(bill.basePaidCent!=null)return bill.basePaidCent+(bill.baseRefundedCent??0)
  return order.baseAmountCent
}

export function venueInfo(description){
  const info={intro:'',facilities:[],equipment:[],guide:''}
  for(const line of (description||'').split(/\r?\n/)){
    const part=line.match(/^\s*(设施|器械|入场指引)[：:]\s*(.*)$/)
    if(!part)info.intro+=(info.intro?'\n':'')+line
    else if(part[1]==='入场指引')info.guide+=part[2]
    else info[part[1]==='设施'?'facilities':'equipment'].push(...part[2].split(/[、,，]/).map(x=>x.trim()).filter(Boolean))
  }
  return info
}

export function extensionSlot(visit,slots,now,paused){
  const end=Date.parse(visit.authorizedEndAt)
  if(visit.status!=='IN_STORE'||!(end>now))return {reason:'已到离场时间，无法续时'}
  if(paused)return {reason:'场馆暂停入场，暂不能续时'}
  const adjacent=slots.filter(s=>s.storeId===visit.storeId&&Date.parse(s.startAt)===end)
  const slot=adjacent.find(s=>s.studioQuickParent!=null&&s.studioQuickParent===visit.lastOrderId)
    ||adjacent.find(s=>s.studioQuickParent==null)
  if(!slot)return {reason:'没有相连的下一时段'}
  if(!available(slot,now))return {reason:slot.remaining===0?'下一时段已约满':'下一时段暂不可约'}
  return {slot}
}

// 选择邻段可向前或向后延伸，取消中间一段时保留之前的连续区间。
export function selectRange(items,ids,slot,now){
 if(!available(slot,now))return ids
 const chosen=items.filter(x=>ids.includes(x.id))
 const at=chosen.findIndex(x=>x.id===slot.id)
 if(at>=0)return (at===0?chosen.slice(1):chosen.slice(0,at)).map(x=>x.id)
 if(!chosen.length)return [slot.id]
 if(chosen.length>=24)return ids
 if(Date.parse(chosen.at(-1).endAt)===Date.parse(slot.startAt))return [...ids,slot.id]
 if(Date.parse(chosen[0].startAt)===Date.parse(slot.endAt))return [slot.id,...ids]
 return [slot.id]
}
export function bundle(items,ids){
 const selected=items.filter(x=>ids.includes(x.id))
 if(!selected.length)return null
 return {...selected[0],endAt:selected.at(-1).endAt,slotIds:selected.map(x=>x.id),
   priceCent:selected.reduce((n,x)=>n+Number(x.priceCent),0),remaining:Math.min(...selected.map(x=>x.remaining))}
}
