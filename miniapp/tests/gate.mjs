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
