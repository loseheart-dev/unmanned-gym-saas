import test from 'node:test'
import assert from 'node:assert/strict'
import {askForReminders,reminderChoices,reminderTarget} from '../src/reminders.mjs'

test('只保存微信明确允许的提醒，补订时不再申请已订阅的模板',async()=>{
  const templates={ENTRY:'arrival',END:'renew'}
  const choices=reminderChoices({templates,subscribed:[]})
  const result=await askForReminders({requestSubscribeMessage({tmplIds,success}){
    assert.deepEqual(tmplIds,['arrival','renew'])
    success({arrival:'accept',renew:'reject',extra:'accept'})
  }},choices)
  assert.deepEqual(result,['arrival'])
  assert.deepEqual(reminderChoices({templates,subscribed:result}),[['END','renew']])
  assert.deepEqual(reminderChoices(),[])
})
test('未授权不登记，拒绝和接口失败可以区分',async()=>{
  const choices=[['ENTRY','arrival']]
  assert.deepEqual(await askForReminders({requestSubscribeMessage:({success})=>success({arrival:'ban'})},choices),[])
  await assert.rejects(askForReminders({requestSubscribeMessage:({fail})=>fail(new Error('cancel'))},choices),/cancel/)
})
test('提醒跳转仅接收预约或到店记录的数字编号，保留长整型精度',()=>{
  assert.deepEqual(reminderTarget({reminderOrder:'9007199254740993'}),{view:'reservation',order:{id:'9007199254740993'}})
  assert.deepEqual(reminderTarget({reminderVisit:'123'}),{view:'session',visit:{id:'123'}})
  assert.equal(reminderTarget({reminderOrder:'../other'}),undefined)
})
