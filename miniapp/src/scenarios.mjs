// Only the local H5 design build uses these snapshots. Each scenario starts a new mock session.
export function scenario(name,now){
  const data={orders:[],visits:[],cards:[],ledger:[],payments:[],changes:[],balanceCent:6000,
    me:{nickname:'小林',phoneVerified:true},createdAt:new Date(now).toISOString()}
  const at=minutes=>new Date(now+minutes*60000).toISOString()
  const offset=({session:13,warning:8,overtime:-3,bill:-13})[name]??95
  const training=['session','warning','overtime','bill'].includes(name)
  const order={id:'301',orderNo:'M-1216-301',storeId:'1',merchantId:'1',storeName:'大学城店',
    startAt:at(offset-60),endAt:at(offset),baseAmountCent:1500,benefitType:'TIME_FEE',
    status:training?(name==='bill'?'FINISHED':'IN_USE'):'RESERVED'}
  if(name==='pending')Object.assign(order,{status:'CANCEL_PENDING',cancelStage:'REVOKE_PENDING'})
  if(training||['today','pending','cancel','door','paid'].includes(name))data.orders.push(order)
  if(training)data.visits.push({id:'401',visitNo:'V-401',orderId:order.id,storeId:'1',storeName:order.storeName,
    entryAt:order.startAt,authorizedEndAt:order.endAt,status:name==='bill'?'LEFT':'IN_STORE',exitAt:name==='bill'?at(-20):null})
  if(name==='me'){
    data.orders.push(order)
    for(const [i,minutes] of [58,72,45,60,48].entries()){
      const end=-120-i*2880
      const id=String(801+i)
      data.orders.push({...order,id,orderNo:'M-'+id,status:'FINISHED',startAt:at(end-minutes),endAt:at(end)})
      data.visits.push({id:'v'+id,visitNo:'V-'+id,orderId:id,storeId:'1',storeName:order.storeName,
        entryAt:at(end-minutes),authorizedEndAt:at(end),exitAt:at(end),status:'LEFT'})
    }
  }
  if(name==='cards'||name==='confirm')data.cards.push({id:'501',merchantId:'1',cardType:'COUNT_CARD',
    productSnapshot:{name:'十次训练卡',totalCount:10},remainingCount:7,status:'ACTIVE',validTo:at(35*1440),purchaseAmountCent:12000})
  const target=({warning:'session',overtime:'session',empty:'today',pending:'orders'})[name]||name
  return {target,data,order}
}
