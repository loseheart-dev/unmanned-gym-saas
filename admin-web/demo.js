const store={id:'101',name:'西溪运动中心',address:'杭州市西湖区',slotPriceCent:1500,capacity:32,status:'OPEN',openTime:'06:00:00',closeTime:'23:00:00'}
const rows={
 stores:[store,{...store,id:'102',name:'滨江运动中心',address:'杭州市滨江区'}],
 orders:[{id:'201',orderNo:'MONO-201',storeName:store.name,userId:'301',status:'RESERVED',baseAmountCent:3900,benefitType:'TIME_FEE'}],
 customers:[{userId:'301',nickname:'林嘉',phoneMasked:'138****0000',blocked:false,creditScore:100,outstandingCent:0,bookingRestrictedUntil:null,inStoreVisitId:'401'}],
 visits:[{id:'401',visitNo:'V401',storeId:'101',userId:'301',status:'IN_USE'}],
 payments:[{id:'501',paymentNo:'P501',amountCent:3900,status:'PAID',channel:'MOCK'}],
 'card-products':[{id:'601',name:'十次训练卡',priceCent:29900,totalCount:10,status:'ON_SALE'}],
 'member-cards':[{id:'602',userId:'301',productId:'601',remainingCount:8,status:'ACTIVE'}],
 devices:[{id:'701',name:'入口门禁',storeId:'101',provider:'MOCK',deviceType:'ACCESS',direction:'ENTRY',status:'ACTIVE',model:'M2',batteryPercent:16,onlineStatus:'ONLINE',observedAt:new Date().toISOString()},{id:'702',name:'东侧入口',storeId:'102',provider:'MOCK',deviceType:'ACCESS',onlineStatus:'OFFLINE',observedAt:new Date(Date.now()-240000).toISOString()}],
 'review-tasks':[{id:'801',category:'离场待确认',status:'OPEN',storeId:'101',visitId:'401',summary:'未收到完整离场记录',createdAt:new Date(Date.now()-300000).toISOString(),evidenceSummary:'已确认入场，需核对离场时间'}],
 staff:[{id:'901',username:'店长',role:'ADMIN',status:'ACTIVE',permissions:[]},
 {id:'902',username:'门店运营',role:'OPERATOR',status:'ACTIVE',permissions:['STORE_READ','STORE_CONTROL','DEVICE_READ','REVIEW_READ','REVIEW_HANDLE']}],
 'reports/trends':[32800,47100,28600,60400,54800,72300,59200].map((netReceiptCent,i)=>({date:new Date(Date.now()+28800000-(6-i)*86400000).toISOString().slice(0,10),netReceiptCent}))
}
function daily(date,storeId){
 const all=rows['reports/trends'].find(item=>item.date===date)?.netReceiptCent??59200
 const netReceiptCent=storeId?Math.round(all*(storeId==='101'?350:242)/592):all
 const refundCent=storeId==='102'?0:1500
 const receiptCent=netReceiptCent+refundCent
 const cardReceiptCent=storeId==='102'?0:12000
 const overtimeReceiptCent=storeId==='101'?0:600
 const payingOrderCount=Math.round(receiptCent/2600)
 const visitCount=payingOrderCount-2
 return {date,netReceiptCent,receiptCent,refundCent,cardReceiptCent,overtimeReceiptCent,
  bookingReceiptCent:receiptCent-cardReceiptCent-overtimeReceiptCent,
  payingOrderCount,averageOrderReceiptCent:Math.round(receiptCent/payingOrderCount),
  createdOrderCount:payingOrderCount+2,noShowOrderCount:0,visitCount,enteredCustomerCount:visitCount,
  newCustomerCount:2,returningCustomerCount:visitCount-2,usedMinutes:visitCount*48,
  openVisitCount:1,overdueVisitCount:overtimeReceiptCent?1:0,inferredDepartureCount:0,suspectedIntrusionCount:0,lowBatteryEventCount:null}
}
export function sample(op,v){
 if(op.m!=='get')throw Error('当前账号没有操作权限')
 const p=op.p.split('?')[0]
 const now=new Date().toISOString()
 const service={id:801,category:'FAULT',status:'PROCESSING',storeName:store.name,storeId:store.id,userId:301,orderNo:'M-301',orderId:201,orderStatus:'RESERVED',description:'扫码后门禁没有响应。',createdAt:now,updatedAt:now,assignee:'值班人员',history:[{createdAt:now,action:'门店回复',content:'值班人员正在检查入口设备。'}]}
 if(p==='support')return [service]
 if(p==='support/801')return service
 if(p==='support/stores')return rows.stores
 if(p==='messages')return [{id:101,storeName:store.name,title:'储物区维护完成',content:'更衣室储物柜已恢复使用。',createdAt:now,userId:301,author:'店长',seen:true}]
 if(p==='team')return {stores:rows.stores,staff:rows.staff,roles:[{id:1,name:'值班人员',permissions:['REVIEW_READ','REVIEW_HANDLE','ORDER_READ','STORE_READ']},{id:2,name:'财务',permissions:['FINANCE_READ','REPORT_READ']}]}
 if(p==='merchant/credit')return {score:98,grade:'GOOD'}
 if(p==='merchant/credit-events')return {items:[{id:1,orderNo:'M-302',reason:'商家原因取消已确认预约',scoreDelta:-2,occurredAt:now}],total:1}
 if(p==='reconciliation')return {stores:rows.stores,items:rows.payments.map(x=>({...x,completedAt:now,kind:'RECEIPT',storeName:store.name,referenceNo:'M-301',category:'预约'}))}
 if(p==='reports/insights')return {stores:rows.stores,comparison:rows.stores.map((r,i)=>({...r,reserved:325+i*40,capacity:630,people:129+i*20,visits:316+i*51,netCent:461000+i*81000})),cohort:{active:256,previous:245,retained:179,repeatVisits:148},repeat:{buyers:237,repeatBuyers:124},hours:[...rows.stores].flatMap((r,i)=>Array.from({length:24},(_,h)=>({storeId:r.id,hourOfDay:h,visits:h<6||h>22?0:Math.round(32/(1+Math.abs(h-18-i)))+6}))).sort((a,b)=>b.visits-a.visits),showCards:true,cards:[{id:1,name:'十次训练卡',sales:12,refunds:1,netCent:132000}]}

 const selected=rows.stores.filter(s=>!v.storeId||s.id===v.storeId)
 if(p==='reports/occupancy'){
   const now=Date.now()
   const start=v.startHour??0
   const items=selected.map(s=>({storeId:s.id,storeName:s.name,buckets:Array.from({length:(v.endHourExclusive??24)-start},(_,i)=>{
     const hour=start+i, t=Date.parse(v.date+'T00:00:00+08:00')+hour*3600000
     const samples=Math.max(0,Math.min(12,Math.floor((now-t)/300000)))
     const at=n=>new Date(t+n*3600000).toISOString()
     return {coverage:t>now?'FUTURE':samples===12?'COMPLETE':samples?'PARTIAL':'MISSING',startAt:at(0),endAt:at(1),observedSamples:samples,expectedSamples:12,peakOccupancy:samples?(hour*7+Number(s.id)*13)%24:null}
   })}))
   return {items,total:items.length,date:v.date}
 }
 if(p==='dashboard'&&v.storeId)return {todayNetReceiptCent:v.storeId==='101'?35000:24200,confirmedInStoreCount:v.storeId==='101'?7:5,storeCount:selected.length,openReviewCount:v.storeId==='101'?1:0,unknownOccupancyStoreCount:0,asOf:new Date().toISOString()}
 if(p==='dashboard')return {todayNetReceiptCent:59200,confirmedInStoreCount:12,storeCount:2,openReviewCount:1,unknownOccupancyStoreCount:0,asOf:new Date().toISOString()}
 if(p==='me')return rows.staff[0]
 if(p==='merchant')return {name:'MONO 运动空间',status:'ACTIVE'}
 if(p==='reports/daily')return daily(v.date,v.storeId)
 const group=p.split('/')[0]
 if(p.endsWith('}')&&rows[group]){
 const id=v[op.params.find(f=>f.in==='path').name]
 return rows[group].find(x=>(x.id||x.userId)===id)||{}
 }
 let items=(rows[p]||[]).filter(x=>(!v.status||x.status===v.status)&&(!v.storeId||!x.storeId||v.storeId===x.storeId))
 if(p==='reports/trends')items=items.filter(x=>(!v.startDate||x.date>=v.startDate)&&(!v.endDate||x.date<=v.endDate)).map(x=>daily(x.date,v.storeId))
 return {items,total:items.length}
}
