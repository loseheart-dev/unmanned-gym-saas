import test from 'node:test'
import assert from 'node:assert/strict'
import {available,range,timerState,cancellation,chargeLabel,benefit,prepayment} from '../src/experience.mjs'

const t=Date.parse('2026-12-16T23:00:00+08:00')
const slot={startAt:new Date(t).toISOString(),endAt:new Date(t+3600000).toISOString(),status:'OPEN',remaining:3}
test('跨日预约、开场边界和售罄状态',()=>{
 assert.equal(range(slot.startAt,slot.endAt),'23:00 – 次日 00:00')
 assert.equal(available(slot,t-1),true)
 assert.equal(available(slot,t),false)
 assert.equal(available({...slot,remaining:0},t-1),false)
 assert.equal(available({...slot,bookable:false},t-1),false)
})
test('最后十分钟提醒，过期后显示超时时长',()=>{
 assert.equal(timerState(slot.endAt,t).urgent,false)
 assert.equal(timerState(slot.endAt,t+3000000).urgent,true)
 assert.equal(timerState(slot.endAt,t+3600000).title,'剩余时间')
 assert.equal(timerState(slot.endAt,t+3601000).time,'00:00:01')
 assert.equal(timerState(slot.endAt,t+3601000).title,'已超时')
 assert.equal(timerState(null,t).time,'—')
})
test('取消处理中不展示已退款，按实际权益与结算快照区分计费',()=>{
 assert.match(cancellation({status:'CANCEL_PENDING',cancelStage:'REVOKE_PENDING'}),/尚未完成/)
 assert.equal(benefit({benefitType:'COUNT_CARD',baseAmountCent:0}),'次卡 · 1 次')
 assert.equal(chargeLabel({basePricingMode:'ACTUAL_MINUTE_V1'}),'按实际分钟')
 assert.equal(chargeLabel({basePricingMode:'FIXED_SLOT'}),'固定时段')
 assert.equal(chargeLabel({basePricingMode:'MIXED'}),'混合计费')
})

test('预约预付与结算净额分开，连续预约逐单汇总',()=>{
  assert.equal(prepayment({basePaidCent:25,baseRefundedCent:1475}),1500)
  assert.equal(prepayment({basePaidCent:1500,refundCent:1475,isEstimate:true}),1500)
  assert.equal(prepayment({baseOrderCharges:[{prepaidCent:1500},{prepaidCent:500}]}),2000)
  assert.equal(prepayment({basePaidCent:0},{baseAmountCent:1500}),0)
})

import {extensionSlot,venueInfo} from '../src/experience.mjs'
test('续时只接同店下一段，不跳过满额、暂停、已开始或空档',()=>{
 const visit={status:'IN_STORE',storeId:'1',authorizedEndAt:'2026-12-17T00:00:00+08:00'}
 const s={...slot,storeId:'1',startAt:slot.endAt,endAt:new Date(t+7200000).toISOString()}
 assert.equal(extensionSlot(visit,[s],t).slot,s)
 for(const diff of [{remaining:0},{bookable:false},{storeId:'2'},{startAt:s.endAt}]){
   assert.ok(extensionSlot(visit,[{...s,...diff}],t).reason)
 }
 assert.ok(extensionSlot(visit,[s],t,true).reason)
 assert.ok(extensionSlot(visit,[s],t+3600000).reason)
})
test('门店介绍保留旧文案并分离设施、器械和指引',()=>{
 assert.deepEqual(venueInfo('二楼\n设施：饮水区、淋浴间\n器械：深蹲架\n入场指引：从东门进入'),{
  intro:'二楼',facilities:['饮水区','淋浴间'],equipment:['深蹲架'],guide:'从东门进入'})
})

test('连约保持顺序，跳段重选，不能越过满员时段，价格逐段累加',async()=>{
 const {selectRange,bundle}=await import('../src/experience.mjs')
 const items=[0,1,2,3].map(i=>({...slot,id:String(i),startAt:new Date(t+3600000*i).toISOString(),
   endAt:new Date(t+3600000*(i+1)).toISOString(),priceCent:1500+i*100,remaining:i===2?0:2}))
 const choose=(ids,i)=>selectRange(items,ids,items[i],t-1)
 const ids=choose(choose([],1),0)
 assert.deepEqual(ids,['0','1'])
 assert.equal(bundle(items,ids).priceCent,3100)
 assert.equal(bundle(items,ids).endAt,items[1].endAt)
 assert.deepEqual(choose(ids,2),ids)
 assert.deepEqual(choose(ids,3),['3'])
 assert.deepEqual(choose(ids,0),['1'])
})
