import test from 'node:test'
import assert from 'node:assert/strict'
import {sharedReads} from '../src/reads.mjs'

test('相同的在途 GET 共享请求，不复用已完成或失败的请求',async()=>{
  const calls=[]
  const reads=sharedReads(async path=>{
    calls.push(path)
    if(path==='/broken')throw Error('offline')
    return calls.length
  })
  const path='/stores/1/slots?date=2026-12-17'
  assert.deepEqual(await Promise.all([reads.get(path),reads.get(path),reads.get(path+'1')]),[1,1,2])
  assert.equal(await reads.get(path),3)
  await assert.rejects(reads.get('/broken'),/offline/)
  await assert.rejects(reads.get('/broken'),/offline/)
  assert.equal(calls.length,5)
})

test('换账号后的请求不被旧响应清除',async()=>{
  const pending=[]
  const reads=sharedReads(()=>new Promise(resolve=>pending.push(resolve)))
  const first=reads.get('/orders')
  reads.clear()
  const second=reads.get('/orders')
  pending[0]('old')
  await first
  assert.equal(reads.get('/orders'),second)
  pending[1]('new')
  assert.equal(await second,'new')
})
