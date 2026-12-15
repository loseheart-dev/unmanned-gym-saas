const store={id:'101',name:'西溪运动中心',address:'杭州市西湖区',capacity:32,status:'OPEN',openTime:'06:00:00',closeTime:'23:00:00'}
const rows={
 stores:[store,{...store,id:'102',name:'滨江运动中心',address:'杭州市滨江区'}],
 orders:[{id:'201',orderNo:'MONO-201',storeName:store.name,userId:'301',status:'RESERVED',amountCent:3900}],
 customers:[{userId:'301',nickname:'体验会员',phoneMasked:'138****0000',blocked:false}],
 visits:[{id:'401',visitNo:'V401',storeId:'101',userId:'301',status:'IN_USE'}],
 payments:[{id:'501',paymentNo:'P501',amountCent:3900,status:'PAID',channel:'MOCK'}],
 'card-products':[{id:'601',name:'十次训练卡',priceCent:29900,totalCount:10,status:'ON_SALE'}],
 'member-cards':[{id:'602',userId:'301',productId:'601',remainingCount:8,status:'ACTIVE'}],
 devices:[{id:'701',name:'入口门禁',storeId:'101',provider:'MOCK',deviceType:'ACCESS'}],
 'review-tasks':[{id:'801',category:'离场待确认',status:'OPEN',storeId:'101'}],
 staff:[{id:'901',username:'演示管理员',role:'ADMIN',status:'ACTIVE'}],
 'reports/trends':[32800,47100,28600,60400,54800,72300,59200].map((netReceiptCent,i)=>({date:new Date(Date.now()+28800000-(6-i)*86400000).toISOString().slice(0,10),netReceiptCent}))
}
export function sample(op,v){
 if(op.m!=='get')throw Error('演示模式仅支持查看')
 const p=op.p
 if(p==='dashboard')return {todayNetReceiptCent:59200,confirmedInStoreCount:12,storeCount:2,openReviewCount:1,unknownOccupancyStoreCount:0,asOf:new Date().toISOString()}
 if(p==='me')return rows.staff[0]
 if(p==='merchant')return {name:'MONO 演示商家',status:'ACTIVE'}
 if(p==='reports/daily')return {date:v.date,netReceiptCent:59200,provider:'MOCK'}
 const group=p.split('/')[0]
 if(p.endsWith('}')&&rows[group]){
 const id=v[op.params.find(f=>f.in==='path').name]
 return rows[group].find(x=>(x.id||x.userId)===id)||{}
 }
 const items=(rows[p]||[]).filter(x=>!v.status||x.status===v.status)
 return {items,total:items.length}
}
