import { dateKey, hm, money } from './time.mjs'

export const paymentLabel=channel=>({MOCK:'模拟支付 · 免扣款',WALLET:'模拟余额'})[channel]||'渠道未知'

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

export function recordTime(value,includeYear=false){
  if(!value||!Number.isFinite(Date.parse(value)))return '—'
  const [year,m,d]=dateKey(value).split('-')
  const prefix=includeYear||year!==dateKey().slice(0,4)?year+' 年 ':''
  return prefix+Number(m)+' 月 '+Number(d)+' 日　'+hm(value)
}

export const signedCount=n=>(n<0?'−':n>0?'+':'')+Math.abs(n)+' 次'
export const signedMoney=n=>n==null?'—':(n<0?'−':n>0?'+':'')+money(Math.abs(n))
export const shopName=name=>name?.replace(/^MONO\s*·\s*/,'')
export function paymentTitle(p){
  if(p.kind==='REFUND')return p.memberCardId?'会员卡退款':p.visitId?'补缴退款':p.orderId?'预约退款':'退款'
  return p.memberCardId?'购买会员卡':p.visitId?'超时补缴':p.orderId?'预约支付':'支付'
}

// 混合账单按离场归集已使用预约、补缴和退款。支付流水仅供核对，不能再累加。
export function billRows(items){
  const seen=new Set(),rows=[]
  for(const x of items){
    const key=x.kind+'-'+x.id
    if(seen.has(key))continue
    seen.add(key)
    const visit=x.kind==='VISIT',usage=x.kind==='CARD_USE'
    const delta=Number(x.countDelta||0)
    const title=visit?(shopName(x.storeName)||'到店')+'训练'
      :usage?(delta<0?'次卡扣次':delta>0?'次卡返次':'卡权益变动')
      :x.kind==='CARD_PURCHASE'?'购买会员卡':x.kind==='CARD_REFUND'?'会员卡退款'
      :x.netCent>0?'预约净支出':x.netCent<0?'预约退款':'预约收支抵消'
    const state=visit&&({PAYMENT_DUE:'待补缴',NOT_READY:'待结算',REVIEW_REQUIRED:'待复核'})[x.status]
    const note=visit&&x.netCent===0?(state||'无额外扣款'):''
    rows.push({...x,key,title,visit,usage,note,
      subtitle:recordTime(x.occurredAt)+(state&&!note?' · '+state:''),
      amount:usage?signedCount(delta):signedMoney(x.netCent==null?null:-x.netCent)})
  }
  return rows
}

export function filterBills(rows,category){
  if(category==='收支')return rows.filter(r=>!r.usage&&(!r.visit||r.netCent!==0))
  if(category==='卡次')return rows.filter(r=>r.usage)
  if(category==='到店')return rows.filter(r=>r.visit)
  return rows
}

// CARD_USE.id 是卡流水号。点开时按所属商家和流水号查卡，不能用最近预约或同一时刻推断。
export async function findCardUse(list,id,merchantId){
  const cards=await list('/member-cards')
  for(const card of cards){
    if(merchantId&&String(card.merchantId)!==String(merchantId))continue
    const rows=await list('/member-cards/'+encodeURIComponent(card.id)+'/ledger')
    const row=rows.find(x=>String(x.id)===String(id))
    if(row)return {card,row}
  }
  throw Error('未找到这笔卡次记录')
}

export function duration(ms){
  if(ms==null)return '—'
  if(ms>0&&ms<60000)return Math.max(1,Math.floor(ms/1000))+' 秒'
  return Math.round(ms/60000)+' 分钟'
}

export function trainingRecords(visits,stores,month,storeId=''){
  const names=new Map(stores.map(s=>[String(s.id),shopName(s.name)]))
  const places=new Map(),rows=[],seen=new Set()
  const [year,m]=month.split('-').map(Number)
  const days=Array.from({length:new Date(Date.UTC(year,m,0)).getUTCDate()},(_,i)=>({day:i+1,ms:0,count:0}))
  let total=0,count=0
  for(const v of visits){
    const start=Date.parse(v.entryAt),end=Date.parse(v.exitAt)
    if(!Number.isFinite(start)||seen.has(v.id))continue
    seen.add(v.id)
    const key=String(v.storeId),name=shopName(v.storeName)||names.get(key)||'门店 '+key
    places.set(key,name)
    // 沿用会员统计的上海入场日口径，跨日整场只记一次，按原始毫秒累计后取整。
    const date=dateKey(start)
    if(date.slice(0,7)!==month||(storeId&&storeId!==key))continue
    const day=Number(date.slice(8)),complete=end>=start
    const active=!v.exitAt&&v.status==='IN_STORE'
    const ms=complete?end-start:null
    const gap=complete?(Date.parse(dateKey(end))-Date.parse(date))/86400000:0
    const prefix=gap===0?'':gap===1?'次日 ':dateKey(end).slice(5)+' '
    const period=hm(v.entryAt)+(complete?' – '+prefix+hm(v.exitAt):'')
    const state=active?'训练中':!complete?'时间待核实':v.reviewRequired?'待复核':v.status==='PAYMENT_DUE'?'待补缴':''
    if(complete){
      total+=ms
      count++
      days[day-1].ms+=ms
      days[day-1].count++
    }
    const [amount,unit='']=ms==null?[state]:duration(ms).split(' ')
    rows.push({visit:v,id:v.id,day,amount,unit,date:date.slice(8),week:'周'+'日一二三四五六'[new Date(date).getUTCDay()],
      name,period,active,ms,state,start})
  }
  const max=Math.max(...days.map(d=>d.ms),1)
  for(const d of days){
    d.height=d.ms?Math.max(6,Math.round(57*d.ms/max)):5
    d.label=d.day+' 日，'+(d.count?duration(d.ms):'无已完成训练')
  }
  rows.sort((a,b)=>b.start-a.start)
  const minutes=Math.round(total/60000)
  return {rows,places:Array.from(places,([id,name])=>({id,name})),days,count,activeDays:days.filter(d=>d.count).length,
    total,hours:Math.floor(minutes/60),minutes:minutes%60}
}

export function demoHistory(db,month){
  const items=[],used=new Set()
  const payments=db.payments.filter(p=>!p.status||p.status==='SUCCEEDED')
  const signed=p=>p.kind==='REFUND'?-p.amountCent:p.amountCent
  for(const v of db.visits){
    if(!v.exitAt)continue
    const ids=new Set(v.usedOrderIds?.length?v.usedOrderIds:[v.orderId].filter(Boolean))
    const order=db.orders.find(o=>ids.has(o.id))
    const related=payments.filter(p=>ids.has(p.orderId)||p.visitId===v.id)
    for(const p of related)used.add(p)
    const netCent=related.reduce((n,p)=>n+signed(p),0)
    items.push({id:v.id,kind:'VISIT',storeName:v.storeName,merchantId:v.merchantId||order?.merchantId,
      occurredAt:v.exitAt,netCent})
  }
  for(const p of payments){
    if(used.has(p)||(!p.orderId&&!p.memberCardId))continue
    const refund=p.kind==='REFUND'
    items.push({id:p.memberCardId&&!refund?p.memberCardId:p.id,kind:p.memberCardId?(refund?'CARD_REFUND':'CARD_PURCHASE'):'BOOKING_MOVEMENT',
      occurredAt:p.completedAt,netCent:signed(p)})
  }
  for(const l of db.ledger)if(l.countDelta)items.push({id:l.id,kind:'CARD_USE',occurredAt:l.createdAt,countDelta:l.countDelta,netCent:0})
  return items.filter(x=>dateKey(x.occurredAt).slice(0,7)===month)
    .sort((a,b)=>Date.parse(b.occurredAt)-Date.parse(a.occurredAt))
}
