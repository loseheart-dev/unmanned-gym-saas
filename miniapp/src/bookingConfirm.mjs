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

// 余位和价格刷新时必须整段匹配，不能把失效的连续预约缩成其中几段。
export function refreshSelection(items,slot,now){
  const ids=slot.slotIds||[slot.id]
  const selected=items.filter(s=>ids.includes(s.id))
  if(!selected.length||selected.length!==ids.length||selected.some((s,i)=>
    s.id!==ids[i]||!available(s,now)||(i&&Date.parse(s.startAt)!==Date.parse(selected[i-1].endAt))))return null
  const fresh=bundle(selected,ids)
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

export function paymentOptions(cards,merchantId,slot,order,balance,now){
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
  const amount=order.id?order.baseAmountCent:slot.priceCent
  if(!Number.isSafeInteger(amount)||amount<0)return options
  const total=money(amount)
  const disabled=balance==null||balance<amount
  options.push({id:'WALLET',icon:'Wallet',title:'模拟余额',label:'扣除模拟余额',total,disabled,
    detail:balance==null?'暂不可用':(disabled?'余额不足 · ':'可用 ')+money(balance),summary:'扣除模拟余额 '+total},
    {id:'MOCK',title:'模拟支付',label:'模拟支付 · 免扣款',total,
      detail:'不扣款',summary:'模拟支付 '+total+'，不扣款'})
  return options
}

export function overtimeRule(rule){
  const {overtimePriceCent:price,overtimeCapCent:cap}=rule
  if(price===0||cap===0)return '超时不收费。'
  const rate=price==null?'':'，每分钟 '+money(price)
  const limit=cap==null?'':'，连续使用最高 '+money(cap)
  return '超时不足 1 分钟按 1 分钟计费'+rate+limit+'。会员卡不抵扣超时费。'
}
