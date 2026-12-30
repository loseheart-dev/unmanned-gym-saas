import test from 'node:test'
import assert from 'node:assert/strict'
import {networkMessage} from '../src/network.mjs'

test('微信网络错误区分域名、超时、证书和普通断网',()=>{
  assert.match(networkMessage('request:fail url not in domain list'),/合法域名/)
  assert.match(networkMessage('request:fail timeout'),/超时/)
  assert.match(networkMessage('request:fail SSL handshake failed'),/证书/)
  assert.match(networkMessage('request:fail -1009'),/检查网络/)
})
