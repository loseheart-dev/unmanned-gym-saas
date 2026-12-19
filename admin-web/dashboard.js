import {call,desk,route} from './api.js'

export const pad=n=>String(n).padStart(2,'0')
export const slot=h=>pad(h)+':00 – '+pad(h+1)+':00'
export const beijing=(time=Date.now())=>new Date(+new Date(time)+28800000).toISOString()
export const day=date=>date.slice(5,10).replace('-','/')
export const weekday=date=>'周'+'日一二三四五六'[new Date(date+'T00:00Z').getUTCDay()]
export const money=n=>(n<0?'−':'')+'¥'+(Math.abs(n)/100).toLocaleString('zh-CN',{minimumFractionDigits:2,maximumFractionDigits:2})
export const rate=(n,d)=>d?(100*n/d).toFixed(1)+'%':'—'
export const dates=(today,n,offset=0)=>Array.from({length:n},(_,i)=>
 new Date(Date.parse(today+'T00:00Z')-(offset+n-1-i)*86400000).toISOString().slice(0,10))
export const sum=(rows,key)=>rows.reduce((n,r)=>n+r[key],0)
export const peak=hours=>Math.max(...hours)>0?hours.indexOf(Math.max(...hours)):-1
export const shortName=name=>name.replace(/^MONO\s*·\s*/i,'')
const get=async(path,params)=>(await call(route(path),params)).data
const incomplete=()=>Error('数据已更新或不完整，请重试')

// 单店日报、分时和多页列表共用限流队列。切换条件后停止派发上一轮的排队请求。
export function limit(active=()=>true,max=5){
 const queue=[]
 let running=0
 function next(){
  while(queue.length&&running<max){
   const {read,resolve,reject}=queue.shift()
   if(!active()){reject(Error('查询条件已变更'));continue}
   running++
   Promise.resolve().then(read).then(resolve,reject).finally(()=>{running--;next()})
  }
 }
 return read=>new Promise((resolve,reject)=>{queue.push({read,resolve,reject});next()})
}

export async function readPages(path,params={},schedule=limit(),expected){
 const pageSize=100
 const read=page=>schedule(()=>get(path,{...params,page,pageSize}))
 if(expected===0)return []
 const first=await read(1)
 const count=expected??first.total
 if(!Number.isSafeInteger(count)||count<0||count>first.total)throw incomplete()
 const rest=await Promise.all(Array.from({length:Math.max(0,Math.ceil(count/pageSize)-1)},(_,i)=>read(i+2)))
 const rows=[first,...rest].flatMap((r,i)=>{
  if(r.total!==first.total||r.page!==i+1||r.items.length!==Math.max(0,Math.min(pageSize,r.total-i*pageSize)))throw incomplete()
  return r.items
 }).slice(0,count)
 if(rows.length!==count||new Set(rows.map(r=>String(r.id))).size!==count)throw incomplete()
 return rows
}

export function breakdown(data){
 const rows=data.comparison.map(s=>({...s,id:String(s.id),hours:Array(24).fill(0)}))
 const stores=new Map(rows.map(s=>[s.id,s]))
 const hours=Array(24).fill(0)
 for(const bucket of data.hours){
  const store=stores.get(String(bucket.storeId))
  if(!store)throw incomplete()
  store.hours[bucket.hourOfDay]+=bucket.visits
  hours[bucket.hourOfDay]+=bucket.visits
 }
 return {...data,rows,hours,visits:sum(rows,'visits'),peak:peak(hours)}
}

export const byRange=(path,days,id)=>desk(path+'?'+new URLSearchParams({
 from:days[0],to:days.at(-1),...(id?{storeId:id}:{})
}))
const insights=async(days,id)=>breakdown(await byRange('reports/insights',days,id))

// visits 按入场时间与编号倒序。只取从今天往前的窗口，按报表统计的入场总数算足页数，
// 再按小时核对。数据发生变化时不可用部分明细代替完整报表。
export async function hourly(days,id,report,canVisit,schedule,now){
 const byDay=new Map(days.map(date=>[date,{date,hours:Array(24).fill(0),entries:canVisit?[]:null}]))
 if(canVisit){
  const visits=await readPages('visits',{storeId:id},schedule,report.visits)
  for(const v of visits){
   const stamp=beijing(v.entryAt),row=byDay.get(stamp.slice(0,10))
   if(!row||(id&&String(v.storeId)!==id))throw incomplete()
   const hour=Number(stamp.slice(11,13))
   row.hours[hour]++
   row.entries.push({id:v.id,user:v.userId,time:stamp.slice(11,16),hour,source:v.entrySource})
  }
 }else{
  await Promise.all(days.map(date=>schedule(async()=>{
   const row=byDay.get(date)
   if(!id)row.hours=(await insights([date])).hours
   else {
    const result=await get('reports/traffic',{date,storeId:id})
    if(result.date!==date||result.buckets.length!==24)throw incomplete()
    row.hours=result.buckets.map(b=>b.enteredCount)
   }
  })))
 }
 const rows=[...byDay.values()]
 if(report.hours.some((n,h)=>rows.reduce((v,r)=>v+r.hours[h],0)!==n))throw incomplete()
 for(const r of rows){
  r.visits=r.hours.reduce((a,b)=>a+b,0)
  if(r.date===now.slice(0,10))r.hours.fill(null,Number(now.slice(11,13))+1)
  r.entries?.reverse()
 }
 return rows
}

async function series(days,storeId,schedule,correctVisits){
 // 日报 visitCount 包括跨日停留。仅当上一天存在跨日记录时补查当天实际入场人次。
 const startDate=correctVisits?dates(days[0],1,1)[0]:days[0]
 const {items}=await schedule(()=>get('reports/trends',{storeId,startDate,endDate:days.at(-1)}))
 const rows=items.slice(correctVisits?1:0)
 if(rows.length!==days.length||rows.some((r,i)=>r.date!==days[i]))throw incomplete()
 if(correctVisits)await Promise.all(rows.map((r,i)=>items[i].openVisitCount?
  schedule(async()=>{r.visitCount=(await insights([r.date],storeId)).visits}):null))
 return rows
}

export async function loadReport({page,id,days,prior,canVisit,schedule}){
 const today=days.at(-1)
 if(page==='dashboard'){
  const [summary,current,previous,trend]=await Promise.all([
   schedule(()=>get('dashboard',{storeId:id})),
   schedule(()=>insights([today],id)),schedule(()=>insights([days.at(-2)],id)),
   series(days,id,schedule,false)
  ])
  const rows=await Promise.all(current.rows.map(async s=>{
   const [status,daily]=await Promise.all([
    id?summary:schedule(()=>get('dashboard',{storeId:s.id})),
    id?trend.at(-1):schedule(()=>get('reports/daily',{date:today,storeId:s.id}))
   ])
   return {...s,...status,...daily}
  }))
  return {summary,current,previous,trend,rows,shops:current.stores}
 }
 if(page==='reports/trends'){
  const [trend,past,options]=await Promise.all([
   series(days,id,schedule,true),series(prior,id,schedule,false),schedule(()=>insights([today],id))
  ])
  return {trend,past,shops:options.stores}
 }
 const pick=page==='reports/traffic'&&!id
 const [current,previous]=await Promise.all([schedule(()=>insights(days,id)),pick?null:schedule(()=>insights(prior,id))])
 const times=page==='reports/traffic'&&id?await hourly(days,id,current,canVisit,schedule,beijing()):null
 return {current,previous,times,rows:current.rows,shops:current.stores}
}

export async function pendingIssues(id,schedule){
 const pages=await Promise.all(['OPEN','PROCESSING'].map(status=>readPages('review-tasks',{status},schedule)))
 const rows=pages.flat().filter(r=>!id||String(r.storeId)===id)
 if(new Set(rows.map(r=>r.id)).size!==rows.length)throw incomplete()
 return rows.sort((a,b)=>Number(b.category==='SOS')-Number(a.category==='SOS')||
  Number(b.status==='OPEN')-Number(a.status==='OPEN')||Date.parse(b.createdAt)-Date.parse(a.createdAt))
}
export function ledgerTotals(items){
 const receipts=items.filter(x=>x.kind==='RECEIPT'),refunds=items.filter(x=>x.kind==='REFUND')
 if(receipts.length+refunds.length!==items.length)throw incomplete()
 const gross=sum(receipts,'amountCent'),refund=sum(refunds,'amountCent')
 return {gross,refund,net:gross-refund}
}

// 对账按北京时间筛日，但 JDBC 返回的交易时间在部分部署上会再次偏移。
// 用同一流水号的支付记录核对成功交易及完成时间，不对服务器时区做硬编码补偿。
export async function loadLedger(date,id,active){
 const [result,payments]=await Promise.all([
  byRange('reconciliation',[date],id),
  readPages('payments',{storeId:id,from:date+'T00:00:00+08:00',to:dates(date,1,-1)[0]+'T00:00:00+08:00'},limit(active))
 ])
 const index=new Map(payments.filter(p=>p.status==='SUCCEEDED').map(p=>[p.paymentNo,p]))
 const items=result.items.map(item=>{
  const match=index.get(item.paymentNo)
  if(!match||item.kind!==match.kind||item.amountCent!==match.amountCent)throw incomplete()
  index.delete(item.paymentNo)
  return {...item,completedAt:match.completedAt}
 })
 if(index.size)throw incomplete()
 return {items,date,id,...ledgerTotals(items)}
}
