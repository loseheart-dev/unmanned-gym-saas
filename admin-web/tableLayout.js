// Minimum useful widths include cell padding. Amounts and short status values
// should not take space away from member names, identifiers or dates.
const preferred={
 nickname:76,phoneMasked:102,creditScore:62,status:58,blocked:62,inStoreVisitId:72,
 evidenceSummary:190,reason:142,storeName:82,storeId:92,name:120,rowAction:50,paymentChannel:84,channel:88,
 orderNo:110,visitNo:112,purchaseNo:116,paymentNo:130,operationNo:126
}
const pairs=[
 ['nickname','phoneMasked'],['totalSpendCent','outstandingCent'],['blocked','bookingRestrictedUntil'],
 ['creditScore','inStoreVisitId'],['orderNo','storeName'],['startAt','endAt'],['entryAt','exitAt'],
 ['visitNo','storeId'],['visitNo','storeName'],['baseAmountCent','benefitType'],['status','paymentChannel'],
 ['receiptCent','refundCent'],['visits','people'],['payingOrderCount','visitCount'],['sales','refunds'],
 ['onlineRate','coverageRate'],['targetType','targetId'],['actorType','adminId'],['username','role'],
 ['purchaseNo','userId'],['name','cardType'],['cardType','remainingCount'],['kind','channel'],
 ['deviceId','provider'],['paymentNo','storeName'],['category','storeId'],['status','createdAt']
]

const memberColumns=[
 {keys:['nickname','phoneMasked','rowAction'],width:'37%'},
 {keys:['totalSpendCent','outstandingCent','creditScore'],width:'30%',numeric:true},
 {keys:['inStoreVisitId','blocked','bookingRestrictedUntil'],width:'33%'}
]
const memberKeys=memberColumns.flatMap(col=>col.keys)

export function tableLayout(columns,widths,available){
 const groups=Object.entries(columns).map(([key,label])=>{
  const numeric=/Cent$|Count$|Rate$|^creditScore$|^scoreDelta$/.test(key)
  const size=widths[key]??preferred[key]??(/At$|Until$|^validTo$|^date$/.test(key)?94:numeric?78:66)
  return {keys:[key],size:Math.max(size,label.length*13+14),numeric}
 })
 // Keep three stable lines on phones, with amounts in the same column.
 if(available&&available<400&&groups.length===memberKeys.length&&memberKeys.every(k=>Object.hasOwn(columns,k))){
  return memberColumns
 }
 const total=()=>groups.reduce((sum,col)=>sum+col.size,0)
 function merge(a,b){
  a.keys.push(...b.keys)
  a.size=Math.max(a.size,b.size)
  groups.splice(groups.indexOf(b),1)
 }
 // Share one header for the entire list. The order of lines in a cell always
 // matches the order in its header, including in drawers and on small screens.
 if(available&&total()>available*1.05){
  for(const [first,second] of pairs){
   const a=groups.find(g=>g.keys[0]===first),b=groups.find(g=>g.keys[0]===second)
   if(a&&b&&a.keys.length===1&&b.keys.length===1)merge(a,b)
   if(total()<=available)break
  }
  const limit=Math.max(3,Math.floor(available/100))
  while(groups.length>limit&&total()>available){
   const single=groups.findIndex((g,i)=>i>0&&g.keys.length===1&&groups[i-1].keys.length===1)
   if(single>0)merge(groups[single-1],groups[single])
   else{
    const last=groups.at(-1)
    const shortest=groups.slice(0,-1).reduce((a,b)=>a.keys.length<=b.keys.length?a:b)
    merge(shortest,last)
   }
  }
 }
 if(available&&available<400)for(const group of groups)group.size=Math.max(86,Math.min(122,group.size))
 const sum=total()
 return groups.map(g=>({...g,width:g.size/sum*100+'%'}))
}
