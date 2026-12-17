import {dateKey} from './time.mjs'

export function cardState(c,now){
  if(c.status!=='ACTIVE')return c.status
  if(c.isExpired||Date.parse(c.validTo)<=now)return 'EXPIRED'
  if(c.cardType!=='MONTH_CARD'&&c.remainingCount===0)return 'EMPTY'
  if(Date.parse(c.validFrom)>now)return 'UPCOMING'
  return 'ACTIVE'
}

export function covers(c,merchantId,slot,now){
  return c.merchantId===merchantId && cardState(c,now)==='ACTIVE'
    && (!c.validFrom||Date.parse(c.validFrom)<=Date.parse(slot.startAt))
    && Date.parse(c.validTo)>Date.parse(slot.endAt)
}

export function trainingSummary(visits,month){
  const days=new Set()
  let latest=null,count=0,ms=0
  for(const v of visits){
    const start=Date.parse(v.entryAt),end=Date.parse(v.exitAt)
    if(!(end>=start))continue
    if(!latest||end>Date.parse(latest.exitAt))latest=v
    const day=dateKey(start)
    if(day.slice(0,7)!==month)continue
    days.add(day)
    count++
    ms+=end-start
  }
  return {count,minutes:Math.round(ms/60000),days:days.size,latest}
}
