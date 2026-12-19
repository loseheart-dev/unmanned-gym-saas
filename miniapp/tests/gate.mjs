import test from 'node:test'
import assert from 'node:assert/strict'
import {resolveGate, confirmedOpen} from '../src/gate.mjs'
const gate = {storeId:'7', storeName:'湖畔店', onlineStatus:'ONLINE', supportsRemoteOpen:true}
test('扫码只信任后台根据当前身份和入口返回的预约',async()=>{
  const scan='MONO_GATE_01'
  const request=async path=>{
    assert.equal(path,'/access-points/'+scan)
    return {...gate,orderId:'9223372036854775807'}
  }
  assert.equal((await resolveGate(request,' '+scan)).orderId,'9223372036854775807')
  await assert.rejects(resolveGate(request,scan,'6'),/门店不符/)
  await assert.rejects(resolveGate(request,'https://example.org'),/入口码/)
  await assert.rejects(resolveGate(async()=>gate,scan),/湖畔店/)
  await assert.rejects(resolveGate(async()=>({...gate,onlineStatus:'OFFLINE'}),scan),/暂不可用/)
})
test('只有设备已回执且可确认入场时展示成功动画',()=>{
  const result={status:'SUCCEEDED',executedAt:'now',receivedAt:'now',canConfirmEntry:true}
  assert.equal(confirmedOpen(result),true)
  for(const status of ['FAILED','UNKNOWN','RUNNING','PENDING'])assert.equal(confirmedOpen({...result,status}),false)
  for(const key of ['executedAt','receivedAt','canConfirmEntry'])assert.equal(confirmedOpen({...result,[key]:null}),false)
})

import {gateState,needsAccessRefresh} from '../src/gate.mjs'
const booking={id:'56',status:'RESERVED',startAt:'2026-12-18T00:02:00+08:00',endAt:'2026-12-18T01:02:00+08:00'}
const access={orderId:'56',canRequestOpen:true}
const start=Date.parse(booking.startAt)-300000,end=Date.parse(booking.endAt)
test('跨日提前五分钟刷新，开始含、结束不含，倒计时不能代替授权',()=>{
 assert.equal(gateState(booking,access,start-1).allowed,false)
 assert.match(gateState(booking,access,start-1).note,/00:00:01/)
 assert.equal(gateState(booking,access,start).allowed,true)
 assert.equal(gateState(booking,access,end).allowed,false)
 assert.equal(gateState(booking,{canRequestOpen:true},start).allowed,false)
 assert.equal(gateState(booking,{...access,orderId:'57'},start).allowed,false)
 assert.equal(needsAccessRefresh(booking,access,start-1,start),true)
 assert.equal(needsAccessRefresh(booking,access,end-1,end),true)
 assert.equal(needsAccessRefresh(booking,{canRequestOpen:false},start,start+4000),true)
})
test('暂停、受限、离线、已撤销和网络失败的操作各自独立',()=>{
 const show=(reason,servicePhone)=>gateState(booking,{...access,unavailableReason:reason,servicePhone},start)
 assert.equal(show('ADMISSION_PAUSED').action,'查看详情')
 assert.equal(show('ACCESS_REVOKED','1234567').phone,'1234567')
 assert.equal(show('DEVICE_OFFLINE').action,'帮助与反馈')
 assert.match(show('MERCHANT_BLOCKED').note,/账号/)
 assert.equal(show('ACCESS_PENDING').allowed,false)
 assert.equal(gateState(booking,{failed:true},start).action,'重新加载')
})

import {scanFailure,receiptMatches,mayRescan,openJournal} from '../src/gate.mjs'
test('取消静默，权限、门店和无效码分别引导',()=>{
  assert.equal(scanFailure({errMsg:'scanCode:fail cancel'}),null)
  assert.equal(scanFailure({errMsg:'scanCode:fail auth deny'}).settings,true)
  assert.match(scanFailure(Error('该入口与预约门店不符'),'MONO · 江南店').note,/江南店/)
  assert.equal(scanFailure(Error('无效')).action,'重新扫码')
  assert.equal(scanFailure(Error('网络连接失败')).action,'重新扫码')
})
test('开门请求跨页面互斥，丢失响应或回执异常都不补发',()=>{
  let value
  const storage={getStorageSync:()=>structuredClone(value),setStorageSync:(_,v)=>{value=structuredClone(v)}}
  const first=openJournal(storage,'local'),second=openJournal(storage,'local')
  const order={id:'7',endAt:new Date(Date.now()+600000).toISOString()}
  assert.ok(first.begin(order))
  assert.equal(second.find(order).id,'')
  assert.equal(second.begin(order),false)
  const op={id:'22',orderId:'7',action:'OPEN',status:'UNKNOWN',retryAllowed:true}
  assert.equal(receiptMatches(op,order,'23'),false)
  first.remember(order,{...op,orderId:'8'})
  assert.equal(second.find(order).id,'')
  first.remember(order,op)
  assert.equal(second.find(order).id,'22')
  assert.equal(second.begin(order),false)
  second.remember(order,{...op,status:'FAILED',retryAllowed:false})
  assert.equal(first.begin(order),false)
  second.remember(order,{...op,status:'FAILED'})
  assert.equal(first.begin(order),true)
})
test('仅已过期且不可消费的成功回执或明确可重试失败才允许重扫',()=>{
  const expired={status:'SUCCEEDED',canConfirmEntry:false,receivedAt:'x',executedAt:'x',confirmEntryExpiresAt:new Date(1000).toISOString()}
  assert.equal(mayRescan(expired,999),false)
  assert.equal(mayRescan(expired,1000),true)
  for(const patch of [{canConfirmEntry:true},{visitId:'2'},{receivedAt:null},{status:'UNKNOWN',retryAllowed:true},{autoEntryState:'REVIEW_REQUIRED'}]){
    assert.equal(mayRescan({...expired,...patch},1000),false)
  }
})

import {openRejected} from '../src/gate.mjs'
test('仅开门请求被明确拒绝时解除防重，未知结果仍保留',()=>{
  for(const statusCode of [401,403])assert.equal(openRejected({statusCode}),true)
  assert.equal(openRejected({statusCode:409,code:'STATE_CONFLICT'}),true)
  for(const error of [Error('网络连接中断'),{statusCode:409,code:'OPERATION_UNCERTAIN'},
    {statusCode:500,code:'STATE_CONFLICT'},{statusCode:408},{statusCode:502}]){
    assert.equal(openRejected(error),false)
  }
})
test('设备在线但返回空订单时要求复核授权，入口接口 403 不触发相机授权',async()=>{
  await assert.rejects(resolveGate(async()=>({...gate,orderId:null}),'MONO_GATE_01','7'),
    e=>e.checkAccess===true)
  const failure=scanFailure(Object.assign(Error('没有该操作权限'),{statusCode:403}))
  assert.equal(failure.action,'重新扫码')
  assert.ok(!failure.settings)
  assert.equal(scanFailure({errMsg:'scanCode:fail auth deny'}).settings,true)
})
