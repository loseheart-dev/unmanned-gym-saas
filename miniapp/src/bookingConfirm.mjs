import {dateKey,hm,money} from './time.mjs'
import {available,bundle} from './experience.mjs'
import {covers} from './member.mjs'

export function bookingTime(slot,now){
  const date=dateKey(slot.startAt)
  const relative=date===dateKey(now)?'今天':date===dateKey(now+86400000)?'明天':''
  return {
    relative,date:Number(date.slice(5,7))+' 月 '+Number(date.slice(8))+' 日',
    weekday:'周'+'日一二三四五六'[new Date(date+'T00:00:00Z').getUTCDay()],
    start:hm(slot.startAt),end:hm(slot.endAt),overnight:date!==dateKey(slot.endAt),
    minutes:Math.round((Date.parse(slot.endAt)-Date.parse(slot.startAt))/60000),
    count:slot.slotIds?.length||1
  }
}

// 时段按开始日归档。结束恰好在零点时无需再请求第二天。
export function bookingDates(slot){
  const first=dateKey(slot.startAt),last=dateKey(Date.parse(slot.endAt)-1)
  return first===last?[first]:[first,last]
}

export function switchSchedule(items,ids,day,incoming,now){
  const previous=bundle(items,ids)
  const reset={items:incoming,ids:[]}
  if(!previous)return reset
  const carried=items.filter(s=>ids.includes(s.id)&&dateKey(s.startAt)!==day)
  const merged=[...carried,...incoming].sort((a,b)=>Date.parse(a.startAt)-Date.parse(b.startAt))
  const fresh=refreshSelection(merged,previous,now)
  if(!fresh)return reset
  // 只带入与当前日相连的选择，避免在无关日期误订隐藏时段。
  if(!incoming.some(s=>ids.includes(s.id)||(available(s,now)&&s.storeId===fresh.storeId&&
    (Date.parse(s.startAt)===Date.parse(fresh.endAt)||Date.parse(s.endAt)===Date.parse(fresh.startAt)))))return reset
  return {items:merged,ids:fresh.slotIds}
}

// 余位和价格刷新时必须整段匹配，不能把失效的连续预约缩成其中几段。
export function refreshSelection(items,slot,now){
  const ids=slot.slotIds||[slot.id]
  const selected=items.filter(s=>ids.includes(s.id))
  if(!selected.length||selected.length!==ids.length||selected.some((s,i)=>
    s.id!==ids[i]||s.storeId!==slot.storeId||!available(s,now)||(i&&Date.parse(s.startAt)!==Date.parse(selected[i-1].endAt))))return null
  const fresh=bundle(selected,ids)
  if(fresh.studioQuickParent!==slot.studioQuickParent)return null
  return Date.parse(fresh.startAt)===Date.parse(slot.startAt)&&Date.parse(fresh.endAt)===Date.parse(slot.endAt)?fresh:null
}

export function canPay(slot,order,now){
  if(!order.id)return available(slot,now)
  return order.status==='PENDING_PAYMENT'&&Date.parse(order.startAt)>now&&
    (!order.payDeadline||Date.parse(order.payDeadline)>now)
}

function cardOption(card,count){
  const monthly=card.cardType==='MONTH_CARD'
  const total=monthly?'月卡覆盖':'扣 '+count+' 次'
  const title=card.productSnapshot?.name||card.productName||(monthly?'月卡':'次卡')
  const remaining=card.remainingCount
  const after=!monthly&&Number.isInteger(remaining)?'，使用后剩 '+(remaining-count)+' 次':''
  const disabled=!monthly&&remaining!=null&&remaining<count
  return {id:card.id,cardType:card.cardType,title,icon:'CreditCard',label:'本次用卡',total,disabled,
    detail:disabled?'剩余次数不足':monthly?total:'本次'+total+after,
    summary:monthly?title+' · 月卡覆盖':title+' '+total+after}
}

export function privateRenewal(slot,order){
  return slot.studioQuickParent!=null||order.ruleSnapshot?.studioQuickParent!=null
}

function mockOption(total){
  return {id:'MOCK',title:'模拟支付',label:'模拟支付 · 免扣款',total,
    detail:'不扣款',summary:'模拟支付 '+total+'，不扣款'}
}

export function paymentOptions(cards,merchantId,slot,order,balance,now){
  const amount=order.id?order.baseAmountCent:slot.priceCent
  if(privateRenewal(slot,order)){
    if(order.memberCardId||(order.id&&order.benefitType!=='TIME_FEE'))return []
    return Number.isSafeInteger(amount)&&amount>=0?[mockOption(money(amount))]:[]
  }
  // 已下单只允许确认原权益。即使卡包暂时查不到这张卡，也不能切换为现金支付。
  if(order.memberCardId){
    const card=cards.find(c=>c.id===order.memberCardId)
    return [cardOption({...card,id:order.memberCardId,cardType:order.benefitType},1)]
  }
  if(order.id&&order.benefitType!=='TIME_FEE')return []
  const count=slot.slotIds?.length||1
  const options=order.id?[]:cards.filter(c=>covers(c,merchantId,slot,now)&&
    (c.cardType==='MONTH_CARD'||(c.cardType==='COUNT_CARD'&&c.remainingCount>=count)))
    .map(c=>cardOption(c,count))
  if(!Number.isSafeInteger(amount)||amount<0)return options
  const total=money(amount)
  const disabled=balance==null||balance<amount
  options.push({id:'WALLET',icon:'Wallet',title:'模拟余额',label:'扣除模拟余额',total,disabled,
    detail:balance==null?'暂不可用':(disabled?'余额不足 · ':'可用 ')+money(balance),summary:'扣除模拟余额 '+total},
    mockOption(total))
  return options
}

export function departureRule(rule={},cardType){
  if(cardType==='COUNT_CARD')return '提前离场不退还已使用的次数。'
  if(cardType==='MONTH_CARD')return '提前离场不延长月卡有效期。'
  if(rule.basePricingMode==='FIXED_SLOT')return '按时段计费，提前离场不退费。'
  return '提前离场按时段内实际使用时间计费，不足 1 分钟按 1 分钟计，差额原路退回。'
}

export function accessRule(rule={}){
  const entry=rule.version==='v1.0'?5:(rule.entryGraceMinutes??5)
  const grace=rule.exitGraceMinutes??0
  return (entry?'可提前 '+entry+' 分钟入场':'预约开始后可入场')+'，迟到不顺延。'+
    (grace?'结束后 '+grace+' 分钟内离场不计超时。':'')
}

export function overtimeRule(rule){
  const {overtimePriceCent:price,overtimeCapCent:cap}=rule
  if(price===0||cap===0)return '超时不收费。'
  const rate=price==null?'':'，每分钟 '+money(price)
  const limit=cap==null?'':'，连续使用最高 '+money(cap)
  return '超时不足 1 分钟按 1 分钟计费'+rate+limit+'。会员卡不抵扣超时费。'
}
