import test from 'node:test'
import assert from 'node:assert/strict'
import {duration,relativeTime,linkedVisit,usedIds,settlementSummary} from '../src/visitSummary.mjs'

test('跨月跨年按上海时间标次日，训练时长保留秒',()=>{
  const entryAt='2026-12-31T15:56:01Z',exitAt='2027-01-01T00:44:45+08:00'
  assert.equal(relativeTime(entryAt,exitAt),'次日 00:44')
  assert.equal(relativeTime(exitAt,entryAt),'前日 23:56')
  assert.equal(duration({entryAt,exitAt}),'48 分 44 秒')
})
test('训练仅关联本店已使用预约，连续续时不误计尚未使用的最后一单',()=>{
  const v={storeId:'2',usedOrderIds:['1','2','2'],lastOrderId:'3'}
  assert.deepEqual(usedIds(v),['1','2'])
  assert.equal(linkedVisit([v],{id:'2',storeId:'2'}),v)
  assert.equal(linkedVisit([v],{id:'3',storeId:'2'}),undefined)
  assert.equal(linkedVisit([v],{id:'2',storeId:'1'}),undefined)
})
test('次卡、月卡、混合权益与超时实付独立计算',()=>{
  const card={benefitType:'COUNT_CARD'},month={benefitType:'MONTH_CARD'}
  const b={basePaidCent:0,paidCent:0,status:'SETTLED',remainingCent:0}
  assert.equal(settlementSummary(b,[card,card]).title,'次卡 2 次')
  assert.equal(settlementSummary(b,[month]).title,'月卡覆盖')
  assert.equal(settlementSummary({...b,paidCent:280},[month,card]).subtitle,'实付 ¥2.80')
  assert.equal(settlementSummary({...b,isEstimate:true},[card]).summary,'预计无需补缴')
})
test('实付取净收款，区分应退、已退、待补缴和人工复核',()=>{
  const b={basePaidCent:850,baseRefundedCent:350,refundCent:350,paidCent:100,status:'SETTLED',remainingCent:0}
  const result=settlementSummary(b,[])
  assert.equal(result.paid,950)
  assert.equal(result.subtitle,'实付 · 已退款 ¥3.50')
  assert.equal(settlementSummary({...b,refundDueCent:50,refundCent:500},[]).title,'¥2.00')
  assert.equal(settlementSummary({...b,remainingCent:140},[]).title,'¥1.40')
  assert.equal(settlementSummary({...b,remainingCent:140,reviewRequired:true},[]).title,'待复核')
})

import {matchesCurrentVisit} from '../src/visitSummary.mjs'
test('失去开门回执后只接受同一门店、同一实际预约、仍在场的训练',()=>{
  const order={id:'11',storeId:'2'}
  const visit={id:'3',status:'IN_STORE',storeId:'2',usedOrderIds:['11'],lastOrderId:'12'}
  assert.equal(matchesCurrentVisit(visit,order),true)
  for(const patch of [{id:null},{status:'LEFT'},{exitAt:'2026-12-17T22:00:00Z'},
    {storeId:'4'},{usedOrderIds:['10'],lastOrderId:'11'}]){
    assert.equal(matchesCurrentVisit({...visit,...patch},order),false)
  }
  assert.equal(matchesCurrentVisit(null,order),false)
})

import {validVisit,validSettlement,canPaySettlement} from '../src/visitSummary.mjs'
test('在场与离场只认同一会员、门店和训练的有效详情',()=>{
  const visit={id:'403',userId:'73',storeId:'2',status:'IN_STORE',entryAt:'2026-12-17T23:00:00+08:00'}
  const left={...visit,status:'LEFT',exitAt:'2026-12-18T00:03:00+08:00'}
  assert.equal(validVisit(visit,visit),true)
  assert.equal(validVisit(left,visit),true)
  for(const patch of [{id:'404'},{userId:'74'},{storeId:'3'},{entryAt:null},{status:'PENDING'},
    {exitAt:left.exitAt},{status:'LEFT'},{status:'LEFT',exitAt:'2026-12-17T22:10:00+08:00'}]){
    assert.equal(validVisit({...visit,...patch},visit),false)
  }
  assert.equal(validVisit(null,visit),false)
})
test('费用须匹配当前训练和估算阶段，未知金额不能补缴',()=>{
  const visit={id:'403',status:'LEFT'}
  const bill={visitId:'403',isEstimate:false,remainingCent:270,status:'PAYMENT_DUE'}
  assert.equal(canPaySettlement(bill,visit),true)
  for(const patch of [{visitId:'404'},{visitId:null},{isEstimate:true},{isEstimate:undefined},
    ...[null,undefined,NaN,'270',2.5,-1,Number.MAX_SAFE_INTEGER+1].map(remainingCent=>({remainingCent}))]){
    assert.equal(validSettlement({...bill,...patch},visit),false)
    assert.equal(canPaySettlement({...bill,...patch},visit),false)
  }
  const active={...visit,status:'IN_STORE'}
  assert.equal(validSettlement({...bill,isEstimate:true},active),true)
  assert.equal(validSettlement(bill,active),false)
  assert.equal(canPaySettlement({...bill,isEstimate:true},active),false)
  assert.equal(canPaySettlement({...bill,remainingCent:0},visit),false)
  assert.equal(canPaySettlement({...bill,reviewRequired:true},visit),false)
  assert.equal(canPaySettlement(bill,{...visit,reviewRequired:true}),false)
  assert.equal(canPaySettlement({...bill,status:'REVIEW_REQUIRED'},visit),false)
})

test('同步训练只跟随同一人在同一门店的本次记录，迟到的响应不能恢复计时',async()=>{
  const {visitChange}=await import('../src/visitSummary.mjs')
  const v={id:'26',storeId:'2',userId:'19',status:'IN_STORE',entryAt:'2026-12-29T06:04:00Z',authorizedEndAt:'2026-12-29T07:00:00Z'}
  const exited={...v,status:'LEFT',reviewRequired:true,exitAt:'2026-12-29T06:40:00Z'}
  assert.equal(visitChange(v,v),'')
  assert.equal(visitChange(v,{...v,authorizedEndAt:'2026-12-29T08:00:00Z'}),'extended')
  assert.equal(visitChange(v,exited),'ended')
  assert.equal(visitChange(exited,{...exited,reviewRequired:false}),'reviewed')
  for(const key of ['userId','storeId','id'])assert.equal(visitChange(v,{...exited,[key]:'99'}),'')
  assert.equal(visitChange(exited,v),'')
})
