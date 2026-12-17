import {test} from 'node:test'
import assert from 'node:assert/strict'
import {enrolledMode,authenticateDoor} from '../src/soter.mjs'
const api={
  checkIsSupportSoterAuthentication:({success})=>success({supportMode:['facial','fingerPrint']}),
  checkIsSoterEnrolledInDevice:({checkAuthMode,success})=>success({isEnrolled:checkAuthMode==='fingerPrint'}),
  startSoterAuthentication:({fail})=>fail()
}
test('未录入人脸时选用指纹，能力缺失保留扫码',async()=>{
  assert.equal(await enrolledMode(api),'fingerPrint')
  assert.equal(await enrolledMode({}),'')
  assert.equal(await enrolledMode({...api,checkIsSoterEnrolledInDevice:({success})=>success({isEnrolled:true})}),'facial')
})
test('取消本机验证不得自动开门',async()=>{
  await assert.rejects(authenticateDoor(api,'fingerPrint','8'),/未完成/)
  await authenticateDoor({...api,startSoterAuthentication:({success})=>success({resultJSON:'{}',resultJSONSignature:'ok'})},'facial','8')
})

test('生物认证使用服务端挑战，原文和签名完整交给服务端',async()=>{
  const payload={resultJSON:'{ "raw": "fromServer" }',resultJSONSignature:'test-signature'}
  const verified=await authenticateDoor({...api,startSoterAuthentication:({challenge,success})=>{
    assert.equal(challenge,'fromServer')
    success(payload)
  }},'fingerPrint','fromServer')
  assert.deepEqual(verified,payload)
  await assert.rejects(authenticateDoor(api,'facial',''),/过期/)
})
