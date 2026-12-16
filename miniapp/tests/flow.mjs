import test from 'node:test'
import assert from 'node:assert/strict'
import { simulate as api } from '../src/demo.mjs'
import { dateKey,stamp,money,clock } from '../src/time.mjs'
let state
globalThis.uni={
  getStorageSync:()=>structuredClone(state),
  setStorageSync:(_,s)=>{state=structuredClone(s)}
}
test.beforeEach(()=>{state=null})
const post=(path,data={})=>api(path,data,'POST')
const book=(i,memberCardId)=>post('/orders',{slotId:'1_'+i,benefitType:memberCardId?'COUNT_CARD':'TIME_FEE',memberCardId})
const pay=o=>post('/orders/'+o.id+'/mock-payment',{channel:'WALLET'})
const cancel=o=>post('/orders/'+o.id+'/cancellation')
test('上海跨日与分转元',()=>{
  assert.equal(stamp(Date.parse('2026-12-31T16:03:00Z')),'01-01 00:03')
  assert.equal(money(103),'¥1.03')
  assert.equal(clock(3601000),'01:00:01')
})
test('钱包支付与取消只记账一次',()=>{
  const o=book(1)
  pay(o)
  assert.throws(()=>pay(o))
  assert.equal(api('/wallet').balanceCent,4500)
  cancel(o)
  assert.throws(()=>cancel(o))
  assert.equal(api('/wallet').balanceCent,6000)
  assert.equal(api('/wallet/ledger').total,2)
})
test('余额不足后保留待支付订单',()=>{
  for(let i=1;i<=4;i++) pay(book(i))
  const o=book(5)
  assert.throws(()=>pay(o),/余额不足/)
  assert.equal(api('/orders/'+o.id).status,'PENDING_PAYMENT')
  post('/orders/'+o.id+'/mock-payment',{channel:'MOCK'})
  assert.equal(api('/orders/'+o.id).status,'RESERVED')
})
test('购卡、扣次、取消返次与退款',()=>{
  const c=post('/member-cards',{productId:'1'})
  const path='/member-cards/'+c.id
  post(path+'/mock-payment')
  const o=book(1,c.id)
  post('/orders/'+o.id+'/benefit-confirmation')
  assert.equal(api(path).remainingCount,9)
  cancel(o)
  assert.equal(api(path).remainingCount,10)
  assert.equal(api(path+'/ledger').total,2)
  post(path+'/refund-request')
  assert.equal(api(path).status,'REFUNDED')
})
test('排期到开门、入场、离场和结算',()=>{
  const s=api('/stores/1/slots?date='+dateKey()).items.find(s=>s.remaining)
  const o=post('/orders',{slotId:s.id,benefitType:'TIME_FEE'})
  pay(o)
  const op=post('/orders/'+o.id+'/open-requests',{scanCode:'demo'})
  assert.ok(op.canConfirmEntry)
  const v=post('/visits',{orderId:o.id,operationId:op.id})
  assert.equal(api('/visits/current').visit.id,v.id)
  assert.throws(()=>cancel(o))
  post('/visits/'+v.id+'/finish')
  assert.equal(api('/visits/'+v.id+'/settlement').status,'SETTLED')
  assert.equal(api('/orders/'+o.id).status,'FINISHED')
})
