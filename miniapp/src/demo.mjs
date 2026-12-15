import { dateKey } from './time.mjs'
const stores = ['大学城店','江南店'].map((name,i)=>({
  id:String(i+1),name,address:['大学城 · 学府路 18 号','江南 · 滨江路 27 号'][i],
  merchantId:'1',merchantName:'MONO',slotPriceCent:1500+i*300,estimatedOccupancy:6-i
}))
const product = {id:'1',name:'十次训练卡',merchantId:'1',priceCent:12000,cardType:'COUNT_CARD',validDays:180,totalCount:10}
const storeKey='mono-fixture-v1'
const fail = msg => { throw new Error(msg) }
const iso = t=>new Date(t).toISOString()
const list=items=>({items,total:items.length})
export function simulate(path,body={},method='GET') {
  const db=uni.getStorageSync(storeKey)||{
    me:{nickname:'体验会员',phoneVerified:true},orders:[],visits:[],cards:[],balanceCent:6000,
    ledger:[],payments:[],changes:[]
  }
  const now=Date.now(), id=String(now)+'_'+Math.random().toString(36).slice(2,8), time=iso(now)
  const [route,query]=path.split('?')
  const [,area,num,act]=route.split('/')
  const store=stores.find(s=>s.id===num)
  const order=db.orders.find(o=>o.id===(body.orderId||num))
  const card=db.cards.find(c=>c.id===num)
  const visit=db.visits.find(v=>v.id===num)
  function commit(result) {
    uni.setStorageSync(storeKey,db)
    return result
  }
  function record(amountCent,channel='MOCK',refund=false) {
    db.payments.unshift({id,amountCent,channel,kind:refund?'REFUND':'RECEIPT',completedAt:time,status:'SUCCEEDED'})
    if(channel==='WALLET'){
      const deltaCent=refund?amountCent:-amountCent
      db.balanceCent+=deltaCent
      db.changes.unshift({id,deltaCent,balanceAfterCent:db.balanceCent,createdAt:time})
    }
  }
  if(area==='auth') return {accessToken:'demo',customer:db.me}
  if(area==='me') return commit(Object.assign(db.me,body))
  if(area==='wallet') return num?list(db.changes):{balanceCent:db.balanceCent}
  if(area==='payments') return list(db.payments)
  if(area==='merchants') return list([product])
  if(area==='stores'){
    if(!num) return list(stores)
    if(!act) return {store,description:'全天开放 · 自助入场 · 独立更衣区'}
    const date=query.split('date=')[1].slice(0,10)
    return {lastBookableDate:dateKey(now+6*86400000),items:Array.from({length:24},(_,i)=>{
      const t=Date.parse(date+'T00:00:00+08:00')+3600000*i
      return {id:num+'_'+t,storeId:num,startAt:iso(t),endAt:iso(t+3600000),status:'OPEN',
        priceCent:store.slotPriceCent,remaining:i%5===1 && (t>now||t+3600000<=now)?0:4+i%4,capacity:12}
    })}
  }
  if(area==='member-cards'){
    if(!num && method==='GET') return list(db.cards)
    if(!num){
      const c={id,productSnapshot:product,cardType:product.cardType,merchantId:'1',status:'PENDING_PAYMENT',remainingCount:10,purchaseAmountCent:product.priceCent}
      db.cards.unshift(c)
      return commit(c)
    }
    if(act==='ledger') return list(db.ledger.filter(l=>l.cardId===num))
    if(act==='mock-payment' && card.status==='PENDING_PAYMENT'){
      record(product.priceCent)
      Object.assign(card,{status:'ACTIVE',validTo:iso(now+180*86400000)})
    }
    if(act==='cancellation') card.status='CANCELLED'
    if(act==='refund-eligibility') return {selfServiceAllowed:card.remainingCount===10,maxRefundCent:card.purchaseAmountCent,blockingOrderIds:[]}
    if(act==='refund-request'){
      if(method==='POST' && card.status==='ACTIVE'){
        card.refundRequestedAt=time
        card.status=card.remainingCount===10?'REFUNDED':'REFUND_PENDING'
        if(card.status==='REFUNDED') record(card.purchaseAmountCent,'MOCK',true)
      }
      return commit({card,status:'PENDING'})
    }
    return commit(card)
  }
  if(area==='orders'){
    if(!num && method==='GET') return list(db.orders)
    if(!num){
      const [storeId,start]=body.slotId.split('_')
      const s=stores.find(x=>x.id===storeId)
      if(db.orders.some(o=>o.slotId===body.slotId && o.status!=='CANCELLED')) fail('该时段已有预约')
      const o={...body,id,storeId,storeName:s.name,orderNo:'M'+id,status:'PENDING_PAYMENT',startAt:iso(+start),endAt:iso(+start+3600000),baseAmountCent:body.memberCardId?0:s.slotPriceCent}
      db.orders.unshift(o)
      return commit(o)
    }
    if(!act) return order
    if(act==='access') return {authorizedEndAt:order.endAt}
    if(act==='open-requests') return {id,canConfirmEntry:true,status:'SUCCEEDED'}
    const c=db.cards.find(x=>x.id===order.memberCardId)
    const change=n=>{
      c.remainingCount+=n
      db.ledger.unshift({id,cardId:c.id,countDelta:n,createdAt:time})
    }
    if(act==='cancellation'){
      if(!['RESERVED','PENDING_PAYMENT'].includes(order.status)) fail('该订单无法取消')
      if(order.status==='RESERVED'){
        if(c) change(1)
        else record(order.baseAmountCent,order.channel,true)
      }
      order.status='CANCELLED'
      return commit(order)
    }
    if(order.status!=='PENDING_PAYMENT') fail('订单已处理')
    if(c){
      if(!c.remainingCount||c.status!=='ACTIVE') fail('卡不可用')
      change(-1)
    }else{
      if(body.channel==='WALLET' && db.balanceCent<order.baseAmountCent) fail('余额不足')
      order.channel=body.channel
      record(order.baseAmountCent,order.channel)
    }
    order.status='RESERVED'
    return commit({order})
  }
  if(area==='access-points') return {storeId:'1'}
  if(area==='visits'){
    if(num==='current') return {visit:db.visits.find(v=>v.status==='IN_STORE')}
    if(!num && method==='GET') return list(db.visits)
    if(!num){
      if(order.status!=='RESERVED'||db.visits.some(v=>v.status==='IN_STORE')) fail('请核对当前入场状态')
      order.status='IN_USE'
      const v={id,orderId:order.id,storeName:order.storeName,status:'IN_STORE',entryAt:time,authorizedEndAt:order.endAt}
      db.visits.unshift(v)
      return commit(v)
    }
    if(!act) return visit
    if(act==='finish'){
      visit.exitAt=time
      visit.status='LEFT'
      db.orders.find(o=>o.id===visit.orderId).status='FINISHED'
      return commit({visit})
    }
    return {status:visit.exitAt?'SETTLED':'NOT_READY',overtimeMinutes:0,totalDueCent:0,remainingCent:0,overtimeAmountCent:0}
  }
  fail('演示模式暂无此功能')
}
