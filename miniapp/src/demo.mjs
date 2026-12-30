import { demoHistory } from './history.mjs'
import { dateKey } from './time.mjs'
import { venues } from './venues.mjs'
let phoneChallenge
const stores = venues.map(({name,address},i)=>({
  id:String(i+1),name,address,
  merchantId:'1',merchantName:'MONO',slotPriceCent:1500+i*300,estimatedOccupancy:6-i,capacity:20,availableCapacity:14+i
}))
const product = {status:'ON_SALE',id:'1',name:'十次训练卡',merchantId:'1',priceCent:12000,cardType:'COUNT_CARD',validDays:180,totalCount:10}
const storeKey='mono-fixture-v1'
const fail = msg => { throw new Error(msg) }
const iso = t=>new Date(t).toISOString()
const list=items=>({items,total:items.length})
export function simulate(path,body={},method='GET') {
  const db=uni.getStorageSync(storeKey)||{
    createdAt:iso(Date.now()),me:{nickname:'小林',phoneVerified:true},orders:[],visits:[],cards:[],balanceCent:6000,
    ledger:[],payments:[],changes:[]
  }
  const now=Date.now(), id=String(now)+'_'+Math.random().toString(36).slice(2,8), time=iso(now)
  db.faces ||= []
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
    db.payments.unshift({id,paymentNo:'P'+id,orderId:area==='orders'?num:null,memberCardId:area==='member-cards'?num:null,amountCent,channel,kind:refund?'REFUND':'RECEIPT',completedAt:time,status:'SUCCEEDED'})
    if(channel==='WALLET'){
      const deltaCent=refund?amountCent:-amountCent
      db.balanceCent+=deltaCent
      db.changes.unshift({id,deltaCent,balanceAfterCent:db.balanceCent,createdAt:time})
    }
  }
  db.tickets||=[{id:'1',category:'FAULT',storeName:stores[0].name,description:'入口扫码后未开门',status:'PROCESSING',createdAt:iso(now-1800000),history:[
    {action:'已提交',content:'门店已收到请求',createdAt:iso(now-1800000)},
    {action:'门店回复',content:'值班人员正在检查入口设备。',createdAt:iso(now-300000)}]}]
  db.messages||=[{mid:'a',title:'门店回复',content:'值班人员正在检查入口设备。',taskId:'1',stamp:iso(now-300000),unread:true},
    {mid:'b',title:'预约成功',content:'大学城店 · 18:00 – 20:00',stamp:iso(now-3600000)}]
  const param=k=>(query||'').split('&').find(s=>s.startsWith(k+'='))?.split('=')[1]
  if(area==='support'){
    if(num==='payments'){
      const first=(Number(param('page')||1)-1)*50
      const v=db.visits.find(x=>x.id===param('visitId'))
      return db.payments.filter(p=>p.status==='SUCCEEDED'&&p.amountCent>0
        &&(!param('paymentId')||param('paymentId')===p.id)
        &&(!param('memberCardId')||param('memberCardId')===p.memberCardId)
        &&(!param('visitId')||v&&(v.id===p.visitId||v.orderId===p.orderId)))
        .slice(first,first+50).map(p=>{
          const o=db.orders.find(x=>x.id===p.orderId)
          return {...p,merchantId:'1',merchantName:'MONO',storeId:o?.storeId,storeName:o?.storeName}
        })
    }
    if(num==='stores')return stores
    if(num)return db.tickets.find(t=>t.id===num)
    if(method==='GET')return db.tickets
    db.tickets.unshift({...body,id,status:'OPEN',storeName:stores.find(s=>s.id==body.storeId)?.name,createdAt:time,history:[{action:'已提交',content:'门店已收到请求',createdAt:time}]})
    return commit({id})
  }
  if(area==='messages'){
    if(method==='GET')return db.messages
    db.messages.forEach(m=>{if(num==='all'||num===m.mid)m.unread=false})
    return commit({})
  }
  if(area==='auth') return {accessToken:'demo',customer:db.me}
  const relation={merchantId:'1',merchantName:'MONO',creditScore:100,outstandingCent:0,blocked:false}
  if(area==='merchant-relations') return list([relation])
  if(area==='me'&&num==='billing-history') return list(demoHistory(db,param('month')))
  if(area==='me'&&num==='phone-binding'){
    if(act==='challenge'){
      const code=String(Math.floor(Math.random()*1000000)).padStart(6,'0')
      const challengeId=crypto.randomUUID()
      phoneChallenge={challengeId,code,phone:body.phone,until:Date.now()+300000}
      return commit({challengeId,code,expiresIn:300})
    }
    const sent=phoneChallenge
    if(method==='POST'&&(!sent||sent.until<=Date.now()||body.phoneCode!==sent.code||
      body.phone!==sent.phone||body.challengeId!==sent.challengeId))fail('验证码错误或已失效')
    phoneChallenge=undefined
    db.me.phoneVerified=method==='POST'
    db.me.phoneMasked=db.me.phoneVerified?body.phone.slice(0,3)+'****'+body.phone.slice(-4):null
    return commit(db.me)
  }
  if(area==='merchants'&&act==='relationship') return relation
  if(area==='merchants'&&act==='credit-events') return list([
    {id:'1',scoreDelta:100,reason:'初始信用分',occurredAt:db.createdAt||time}
  ])
  if(area==='face-profiles'){
    if(method==='POST') fail('不支持新增授权')
    if(!num) return list(db.faces.filter(x=>!param('merchantId')||x.merchantId===param('merchantId')))
    const profile=db.faces.find(x=>x.id===num)
    if(!profile) fail('授权不存在')
    if(method==='DELETE'){
      profile.status='DELETED'
      profile.deletedAt=time
      return commit(profile)
    }
    return profile
  }
  if(area==='me'){
    if(method!=='GET'){
      if(body.nickname) db.me.nickname=body.nickname
      if(body.avatarData) db.me.avatarData=body.avatarData
    }
    return commit({...db.me,needsProfile:false})
  }
  if(area==='wallet') return num?list(db.changes):{balanceCent:db.balanceCent}
  if(area==='payments') return num?db.payments.find(p=>p.id===num):list(db.payments)
  if(area==='merchants') return route.split('/')[4]?product:list([product])
  if(area==='stores'){
    if(!num) return list(stores)
    if(!act){
      const {images,latitude,longitude,description}=venues[Number(num)-1]
      return {store,is24h:true,overtimePriceCent:100,overtimeCapCent:3000,latitude,longitude,description,images:images.map(f=>'/static/'+f)}
    }
    const date=query.split('date=')[1].slice(0,10)
    const active=db.visits.find(v=>v.storeId===num&&v.status==='IN_STORE')
    const end=Date.parse(active?.authorizedEndAt)
    const items=Array.from({length:24},(_,i)=>{
      const t=Date.parse(date+'T00:00:00+08:00')+3600000*i
      return {id:num+'_'+t,storeId:num,startAt:iso(t),endAt:iso(t+3600000),status:'OPEN',
        priceCent:store.slotPriceCent,remaining:i%5===1 && (t>now||t+3600000<=now)?0:4+i%4,capacity:12}
    })
    if(end>now&&dateKey(end)===date&&!items.some(s=>Date.parse(s.startAt)===end)){
      items.push({id:num+'_'+end,storeId:num,startAt:iso(end),endAt:iso(end+3600000),status:'OPEN',priceCent:store.slotPriceCent,remaining:5,capacity:12})
    }
    return {lastBookableDate:dateKey(now+6*86400000),items}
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
  if(area==='orders'&&num==='batch'){
    try{
      const items=body.slotIds.map(slotId=>{
        const o=simulate('/orders',{slotId,benefitType:body.benefitType,memberCardId:body.memberCardId},'POST')
        return simulate('/orders/'+o.id+(body.memberCardId?'/benefit-confirmation':'/mock-payment'),{channel:body.channel},'POST')
      })
      return {items}
    }catch(e){uni.setStorageSync(storeKey,db);throw e}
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
    if(act==='access') return {orderId:order.id,accessStartsAt:iso(Date.parse(order.startAt)-300000),canRequestOpen:order.status==='RESERVED'&&now>=Date.parse(order.startAt)-300000&&now<Date.parse(order.endAt),authorizedEndAt:order.endAt,credentials:order.status==='RESERVED'?[{
      id:order.id,credentialType:'TEMP_PASSWORD',observedStatus:'ACTIVE',generation:1,observedGeneration:1,
      windows:[{validFrom:iso(Date.parse(order.startAt)-300000),validTo:order.endAt}]
    }]:[]}
    if(act==='open-requests') return {id,orderId:order.id,action:'OPEN',canConfirmEntry:true,status:'SUCCEEDED',executedAt:time,receivedAt:time}
    function refreshWindow(){
      const v=db.visits.find(x=>x.storeId===order.storeId&&x.status==='IN_STORE')
      if(!v)return
      let last=db.orders.find(o=>o.id===v.orderId)
      for(const o of db.orders.filter(o=>o.storeId===v.storeId&&o.status==='RESERVED').sort((a,b)=>Date.parse(a.startAt)-Date.parse(b.startAt))){
        if(o.startAt===last.endAt)last=o
      }
      v.authorizedEndAt=last.endAt
      v.lastOrderId=last.id
    }
    const c=db.cards.find(x=>x.id===order.memberCardId)
    const change=n=>{
      c.remainingCount+=n
      db.ledger.unshift({id,cardId:c.id,kind:n<0?'DEBIT':'RETURN',countDelta:n,createdAt:time})
    }
    if(act==='cancellation'){
      if(!['RESERVED','PENDING_PAYMENT'].includes(order.status)) fail('该订单无法取消')
      if(order.status==='RESERVED'){
        if(c) change(1)
        else record(order.baseAmountCent,order.channel,true)
      }
      order.status='CANCELLED'
      refreshWindow()
      return commit(order)
    }
    if(order.status!=='PENDING_PAYMENT') fail('订单已处理')
    if(c){
      if(!c.remainingCount||c.status!=='ACTIVE') fail('卡不可用')
      change(-1)
    }else{
      if(body.channel==='WALLET' && db.balanceCent<order.baseAmountCent) fail('余额不足')
      order.paymentChannel=order.channel=body.channel
      record(order.baseAmountCent,order.channel)
    }
    order.status='RESERVED'
    refreshWindow()
    return commit({order})
  }
  if(area==='access-credentials'){
    if(order?.status!=='RESERVED'||now>=Date.parse(order.endAt)) fail('该凭证不可用')
    return {password:'000000',validTo:order.endAt}
  }
  if(area==='access-points') return {storeId:'1'}
  if(area==='visits'){
    if(num==='current') return {visit:db.visits.find(v=>v.status==='IN_STORE'&&(!param('storeId')||v.storeId===param('storeId')))}
    if(!num && method==='GET') return list(db.visits)
    if(!num){
      if(order.status!=='RESERVED'||db.visits.some(v=>v.status==='IN_STORE')) fail('请核对当前入场状态')
      order.status='IN_USE'
      const v={id,storeId:order.storeId,orderId:order.id,storeName:order.storeName,status:'IN_STORE',entryAt:time,authorizedEndAt:order.endAt}
      db.visits.unshift(v)
      return commit(v)
    }
    if(route.endsWith('/settlement/revisions')) return list(visit.exitAt?[{id:visit.id,version:1,reason:'离场初次结算',totalDueCent:0,createdAt:visit.exitAt}]:[])
    if(!act) return visit
    if(act==='finish'){
      visit.exitAt=time
      visit.status='LEFT'
      db.orders.find(o=>o.id===visit.orderId).status='FINISHED'
      return commit({visit})
    }
    const base=db.orders.find(o=>o.id===visit.orderId)?.baseAmountCent
    return {visitId:visit.id,basePricingMode:'FIXED_SLOT',paidCent:0,basePaidCent:base,baseUsageCent:base,overtimePriceCent:100,overtimeCapCent:3000,isEstimate:!visit.exitAt,status:visit.exitAt?'SETTLED':'NOT_READY',overtimeMinutes:0,totalDueCent:0,remainingCent:0,overtimeAmountCent:0}
  }
  fail('当前功能不可用')
}
