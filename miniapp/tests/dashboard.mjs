import test from 'node:test'
import assert from 'node:assert/strict'
import {presentation,nextOrder,usualStore,outstanding,nearestSchedule,opening,rate,distance,ledgerLabel} from '../src/dashboard.mjs'

const now=Date.parse('2026-12-17T23:00:00+08:00')
const at=minutes=>new Date(now+minutes*60000).toISOString()
const slot={startAt:at(60),endAt:at(90),status:'OPEN',remaining:3,priceCent:950}
const booking={...slot,id:'1',status:'RESERVED'}

test('预约开始时间不授予开门资格，须有本单的有效授权',()=>{
  assert.equal(presentation({booking},now).action,'查看预约')
  const access={orderId:'1',canRequestOpen:true}
  assert.equal(presentation({booking,access:{canRequestOpen:false}},now+3600000).action,'查看预约')
  assert.equal(presentation({booking,access:{...access,orderId:'2'}},now+3600000).action,'查看预约')
  assert.equal(presentation({booking,access},now+3600000).action,'扫码开门')
  assert.equal(presentation({booking,access},now+5400000).allowed,false)
  const pending={...booking,status:'PENDING_PAYMENT',payDeadline:at(3)}
  assert.equal(presentation({booking:pending,access},now).action,'继续支付')
  assert.equal(nextOrder([pending],now+180000),undefined)
  assert.equal(nextOrder([{...booking,status:'CANCEL_PENDING'},booking],now),booking)
})

test('常用店按到店次数和最近离场排序，无有效历史取首店',()=>{
  const places=[{id:1},{id:2},{id:3}]
  const history=[{storeId:3,exitAt:at(-1)},{storeId:2,exitAt:at(-5)},{storeId:4,exitAt:at(-9)}]
  assert.equal(usualStore(places,[]).id,1)
  assert.equal(usualStore(places,history).id,3)
  assert.equal(usualStore(places,[...history,{storeId:2,exitAt:at(-30)}]).id,2)
  assert.equal(usualStore([],history),undefined)
})

test('今日满额时查找下一营业日，使用具体时段的价格和时长',async()=>{
  const paths=[]
  const schedule=await nearestSchedule('7',async path=>{
    paths.push(path)
    return {items:paths.length===1?[{...slot,bookable:false}]:[slot],lastBookableDate:'2026-12-20'}
  },()=>true,now)
  assert.deepEqual(paths,['/stores/7/slots?date=2026-12-17','/stores/7/slots?date=2026-12-18'])
  const result=presentation({store:{slotPriceCent:1100},schedule},now)
  assert.equal(result.action,'立即预约')
  assert.equal(result.note,'¥9.50 / 30 分钟')
  assert.match(result.title,/明天/)
  assert.equal(rate({slotPriceCent:1100},{slotMinutes:45}),'¥11.00 / 45 分钟')
  assert.equal(await nearestSchedule('7',()=>assert.fail(),()=>false,now),undefined)
})

test('仅核对欠费商家的已离场记录，排除预估、争议和已结清账单',async()=>{
  const history=[1,2,3,4,5].map(id=>({id,merchantId:id===1?'x':'y',status:'LEFT',exitAt:at(-30)}))
  const requests=[]
  const get=async path=>{
    requests.push(path)
    const id=Number(path.split('/')[2])
    return {remainingCent:99,isEstimate:id===2,reviewRequired:id===3,status:id===4?'SETTLED':'PAYMENT_DUE'}
  }
  assert.equal(await outstanding(history,[],get,()=>true),undefined)
  assert.equal(requests.length,0)
  const due=await outstanding(history,[{merchantId:'y',outstandingCent:99}],get,()=>true)
  assert.equal(due.visit.id,5)
  assert.equal(requests.length,4)
  assert.equal(presentation({due,booking},now).action,'完成结算')
  assert.equal(presentation({due,booking,visit:{authorizedEndAt:at(30)}},now).action,'查看训练')
})

test('跨日营业、暂停及距离授权，月卡流水不按次数显示',()=>{
  const detail={openTime:'22:00:00',closeTime:'04:00:00',endsNextDay:true}
  assert.equal(opening(detail,now),'营业中')
  assert.equal(opening(detail,now+5*3600000),'休息中')
  assert.equal(opening({...detail,admissionPaused:true,is24h:true},now),'暂停入场')
  const point={latitude:30,longitude:120}
  assert.equal(distance(null,point),'')
  assert.equal(distance(point,{}),'')
  assert.equal(distance(point,{...point,latitude:30.01}),'1.1 km')
  assert.equal(ledgerLabel({kind:'COVER',countDelta:0}),'月卡预约')
  assert.equal(ledgerLabel({kind:'RETURN'}),'取消返次')
})

test('关闭训练计时后提供账单入口，复核前后保持上海时间',()=>{
  const recentExit={exitAt:at(-1),reviewRequired:true}
  assert.deepEqual(presentation({recentExit},now),{title:'离场待复核',time:'22:59',note:'今天 离场',action:'查看账单'})
  assert.equal(presentation({recentExit:{...recentExit,reviewRequired:false}},now).title,'训练已结束')
})
