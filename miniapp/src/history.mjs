import { dateKey } from './time.mjs'

export const paymentLabel=channel=>({MOCK:'模拟支付 · 免扣款',WALLET:'模拟余额'})[channel]||'渠道未知'

export const kinds = {
  VISIT:'到店训练', CARD_USE:'卡权益变动', CARD_PURCHASE:'购卡',
  CARD_REFUND:'退卡', BOOKING_MOVEMENT:'预约收退款'
}

export function summarize(items) {
  return items.reduce((s,x)=>{
    s.net+=Number(x.netCent||0)
    s.count+=Number(x.countDelta||0)
    if(x.kind==='VISIT') s.visits++
    return s
  },{net:0,count:0,visits:0})
}

export async function collect(request,path) {
  const items=[]
  const prefix=path+(path.includes('?')?'&':'?')
  for(let page=1;;page++){
    const r=await request(prefix+'page='+page+'&pageSize=50')
    if(!Array.isArray(r?.items)) throw Error('列表数据格式异常')
    items.push(...r.items)
    if(!r.items.length || !r.total || items.length>=r.total) return items
  }
}

export function demoHistory(db,month) {
  const items=[]
  const seen=new Set()
  for(const v of db.visits){
    if(!v.exitAt) continue
    const o=db.orders.find(x=>x.id===v.orderId)
    seen.add(v.orderId)
    items.push({id:v.id,kind:'VISIT',storeName:v.storeName,occurredAt:v.exitAt,netCent:o?.baseAmountCent||0})
  }
  for(const p of db.payments){
    if(seen.has(p.orderId)||(!p.orderId&&!p.memberCardId)) continue
    const refund=p.kind==='REFUND'
    items.push({id:p.memberCardId&&!refund?p.memberCardId:p.id,kind:p.memberCardId?(refund?'CARD_REFUND':'CARD_PURCHASE'):'BOOKING_MOVEMENT',
      occurredAt:p.completedAt,netCent:refund?-p.amountCent:p.amountCent})
  }
  for(const l of db.ledger) items.push({id:l.id,kind:'CARD_USE',occurredAt:l.createdAt,countDelta:l.countDelta,netCent:0})
  return items.filter(x=>dateKey(x.occurredAt).slice(0,7)===month)
    .sort((a,b)=>Date.parse(b.occurredAt)-Date.parse(a.occurredAt))
}
