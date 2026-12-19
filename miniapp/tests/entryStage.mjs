import test from 'node:test'
import assert from 'node:assert/strict'
import {awaitingReceipt,entryStage,failedReason,signalOpenOnce} from '../src/entryStage.mjs'
import {confirmedOpen,gateState,scanFailure} from '../src/gate.mjs'

const order={id:'3',status:'RESERVED',startAt:'2026-12-17T23:00:00+08:00',endAt:'2026-12-18T00:00:00+08:00'}
const access={orderId:'3',canRequestOpen:true}
const now=Date.parse(order.startAt)
const entry=gateState(order,access,now)
const pending={id:'812'}
const stage=options=>entryStage({entry,operation:{},...options})

test('扫码前不显示错误，拒绝相机权限与错码分别提供设置和重扫',()=>{
  assert.deepEqual(stage({issue:scanFailure({errMsg:'scanCode:fail cancel'})}),{kind:'scan'})
  const settings=stage({issue:scanFailure({errMsg:'scanCode:fail auth deny'})})
  assert.equal(settings.action,'去设置')
  const wrong=stage({issue:scanFailure(Error('该入口与预约门店不符'),'MONO · 江南店')})
  assert.deepEqual(wrong,{kind:'failure',title:'请扫江南店入口的二维码',action:'重新扫码'})
})

test('只在开门请求和自动轮询期间等待，轮询耗尽或恢复页面只提供核对',()=>{
  for(const status of ['PENDING','RUNNING']){
    const operation={status}
    assert.equal(awaitingReceipt(operation),true)
    assert.deepEqual(stage({opening:true,pending,operation}),{kind:'opening',title:'正在开门'})
    assert.equal(stage({opening:false,pending,operation}).action,'查询开门结果')
    assert.equal(awaitingReceipt({...operation,visitId:'1'}),false)
  }
  for(const status of ['UNKNOWN','SUPERSEDED','FAILED','SUCCEEDED',undefined]){
    const operation={status}
    assert.equal(awaitingReceipt(operation),false)
    assert.equal(stage({pending,operation}).action,'查询开门结果')
  }
})

test('服务端拒绝重试或查询断网时不显示重扫，无操作编号时核对在场记录',()=>{
  const operation={status:'FAILED',retryAllowed:false,message:'门锁电量不足'}
  const failed=stage({pending,operation})
  assert.equal(failed.title,'门锁电量不足')
  assert.equal(failed.action,'查询开门结果')
  assert.ok(failedReason({message:''}))
  assert.equal(stage({pending,issue:{note:'连接失败'}}).action,'查询开门结果')
  for(const state of [{},{entry:{allowed:false},checkCurrent:true}]){
    assert.equal(stage({...state,pending:{id:''}}).action,'核对入场状态')
  }
})

test('只有有效成功回执显示解锁，同一操作重查只震一次，撤权和暂停优先',()=>{
  const operation={...pending,status:'SUCCEEDED',receivedAt:'now',executedAt:'now',canConfirmEntry:true}
  const show=op=>stage({operation:op,pending,canConfirm:confirmedOpen(op)})
  assert.deepEqual(show(operation),{kind:'success',title:'门已打开'})
  assert.equal(show({...operation,receivedAt:null}).kind,'verify')
  let calls=0
  for(const id of ['812','812','813'])signalOpenOnce({...operation,id},()=>calls++)
  assert.equal(calls,2)
  for(const unavailableReason of ['ACCESS_REVOKED','ADMISSION_PAUSED','DEVICE_OFFLINE']){
    const blocked=gateState(order,{...access,unavailableReason},now)
    const state=stage({entry:blocked,canConfirm:true,pending,operation})
    assert.equal(state.kind,'blocked')
    assert.equal(state.title,blocked.note)
  }
})
