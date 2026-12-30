import test from 'node:test'
import assert from 'node:assert/strict'
import {bookingTime,canPay,overtimeRule,paymentOptions,bookingDates,switchSchedule,refreshSelection} from '../src/bookingConfirm.mjs'
import {bundle,extensionSlot,selectRange} from '../src/experience.mjs'

const now=Date.parse('2026-12-18T14:30:00Z')
const at=n=>new Date(now+n*60000).toISOString()
const items=[0,1].map(i=>({id:String(i),startAt:at(30+60*i),endAt:at(90+60*i),
  status:'OPEN',remaining:2,priceCent:1500+300*i}))
const pair=bundle(items,['0','1'])
const card={id:'9800000000000000001',cardType:'COUNT_CARD',status:'ACTIVE',merchantId:'8',remainingCount:2,validTo:at(151)}
const pending={id:'42',startAt:at(30),status:'PENDING_PAYMENT',payDeadline:at(15),benefitType:'TIME_FEE',baseAmountCent:1888}
const options=(cards,order={},balance=3300)=>paymentOptions(cards,'8',pair,order,balance,now)

test('跨日连续预约按门店日期、实际起止和时段数展示',()=>{
  assert.deepEqual(bookingTime(pair,now),{relative:'今天',date:'12 月 18 日',weekday:'周五',
    start:'23:00',end:'01:00',overnight:true,minutes:120,count:2})
  assert.equal(bookingTime(items[1],now).relative,'明天')
})

test('连续次卡扣次与余次、有效期、适用商户和余额均按整段计算',()=>{
  const [count,wallet,mock]=options([card,{...card,id:'2',remainingCount:1},{...card,id:'3',merchantId:'7'},
    {...card,id:'4',validTo:pair.endAt},{...card,id:'5',remainingCount:null}])
  assert.equal(count.id,card.id)
  assert.equal(count.detail,'本次扣 2 次，使用后剩 0 次')
  assert.equal(wallet.total,'¥33.00')
  assert.equal(wallet.disabled,false)
  assert.equal(mock.summary,'模拟支付 ¥33.00，不扣款')
  assert.equal(options([],{},3299)[0].disabled,true)
  assert.equal(options([],{},null)[0].disabled,true)
})

test('月卡不显示扣次，待支付订单只能确认原权益或原计费类型',()=>{
  const month={...card,id:'9',cardType:'MONTH_CARD',remainingCount:null}
  assert.equal(options([month])[0].total,'月卡覆盖')
  const locked=options([month,card],{...pending,benefitType:'COUNT_CARD',memberCardId:card.id})
  assert.deepEqual(locked.map(c=>c.id),[card.id])
  assert.equal(locked[0].total,'扣 1 次')
  const missing=options([],{...pending,benefitType:'MONTH_CARD',memberCardId:'9'})
  assert.deepEqual(missing.map(c=>c.total),['月卡覆盖'])
  assert.deepEqual(options([month,card],pending,1800).map(c=>[c.id,c.total,!!c.disabled]),
    [['WALLET','¥18.88',true],['MOCK','¥18.88',false]])
})

test('快速测试续时按父订单匹配，刷新、下单和恢复待支付均只展示模拟支付',()=>{
  const parent='8800000000000000001'
  const ordinary={...items[0],storeId:'7'}
  const slot={...ordinary,id:'11',studioQuickParent:parent}
  const visit={status:'IN_STORE',storeId:'7',authorizedEndAt:slot.startAt,lastOrderId:parent}
  const extension=extensionSlot(visit,[ordinary,slot],now,false).slot
  assert.equal(extension,slot)
  assert.equal(extensionSlot({...visit,lastOrderId:'12'},[slot],now,false).slot,undefined)
  const month={...card,id:'9',cardType:'MONTH_CARD',remainingCount:null}
  const ids=(s,o={})=>paymentOptions([card,month],'8',s,o,5000,now).map(c=>c.id)
  assert.deepEqual(ids(extension),['MOCK'])
  const refreshed=refreshSelection([{...slot,priceCent:1888}],extension,now)
  assert.deepEqual(ids(refreshed),['MOCK'])
  assert.equal(refreshSelection([{...slot,studioQuickParent:undefined}],extension,now),null)
  const resumed={...pending,ruleSnapshot:{studioQuickParent:parent}}
  assert.deepEqual(ids(refreshed,resumed),['MOCK'])
  assert.deepEqual(ids({startAt:slot.startAt,endAt:slot.endAt},resumed),['MOCK'])
  const normal=extensionSlot(visit,[ordinary],now,false).slot
  assert.deepEqual(ids(normal),[card.id,month.id,'WALLET','MOCK'])
  assert.deepEqual(ids(normal,pending),['WALLET','MOCK'])
})

test('支付截止、时段开始和已完成状态阻止重复支付',()=>{
  assert.ok(canPay(pair,{},now))
  assert.ok(canPay(pair,pending,now))
  assert.equal(canPay(pair,pending,Date.parse(pending.payDeadline)),false)
  assert.equal(canPay(pair,{},Date.parse(pair.startAt)),false)
  assert.equal(canPay(pair,{...pending,status:'RESERVED'},now),false)
})

test('重新选时段保留连续区间和新报价，失效、缺段或不连续时不缩单',()=>{
  assert.deepEqual(refreshSelection(items,pair,now).slotIds,['0','1'])
  assert.equal(refreshSelection([items[0],{...items[1],priceCent:2000}],pair,now).priceCent,3500)
  assert.equal(refreshSelection([items[0]],pair,now),null)
  for(const patch of [{remaining:0},{bookable:false},{startAt:at(91)},{endAt:at(155)}])
    assert.equal(refreshSelection([items[0],{...items[1],...patch}],pair,now),null)
})

test('超时费按门店或订单快照展示，缺失金额不填默认数值',()=>{
  assert.match(overtimeRule({overtimePriceCent:75,overtimeCapCent:2599}),/¥0\.75.*¥25\.99/)
  assert.equal(overtimeRule({overtimePriceCent:75,overtimeCapCent:0}),'超时不收费。')
  assert.doesNotMatch(overtimeRule({}),/¥|undefined/)
})

test('23 点切到次日连选至 02 点，往返切日不丢段、不重复计价',()=>{
  const today='2026-12-18',tomorrow='2026-12-19'
  const [a,b]=items,c={...b,id:'2',startAt:b.endAt,endAt:at(210)}
  assert.deepEqual(bookingDates(a),[today])
  const next=switchSchedule([a],[a.id],tomorrow,[b,c],now)
  const two=selectRange(next.items,next.ids,b,now)
  const ids=selectRange(next.items,two,c,now)
  assert.deepEqual(ids,['0','1','2'])
  const back=switchSchedule(next.items,ids,today,[a],now)
  const chosen=bundle(back.items,back.ids)
  assert.deepEqual(bookingDates(chosen),[today,tomorrow])
  assert.equal(chosen.priceCent,5100)
  assert.equal(bookingTime(chosen,now).minutes,180)
  assert.equal(bookingTime(chosen,now).end,'02:00')
  assert.deepEqual(selectRange(back.items,back.ids,a,now),['1','2'])
  assert.equal(refreshSelection([a,b,{...c,remaining:0}],chosen,now),null)
  assert.equal(refreshSelection([a,b,{...c,priceCent:2000}],chosen,now).priceCent,5300)
  assert.deepEqual(switchSchedule([a],[a.id],tomorrow,[c],now).ids,[])
  assert.deepEqual(switchSchedule([a],[a.id],tomorrow,[{...b,remaining:0}],now).ids,[])
})
