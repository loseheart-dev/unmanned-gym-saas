import test from 'node:test'
import assert from 'node:assert/strict'
import { simulate as api } from '../src/demo.mjs'
import { collect,summarize,demoHistory } from '../src/history.mjs'
import { dateKey } from '../src/time.mjs'
let db
globalThis.uni={getStorageSync:()=>structuredClone(db),setStorageSync:(_,v)=>{db=structuredClone(v)}}
test.beforeEach(()=>{db=null})
const post=(path,data={})=>api(path,data,'POST')
const month=()=>api('/me/billing-history?month='+dateKey().slice(0,7)).items

test('带月份和商家筛选的请求逐页加载',async()=>{
  const path='/me/billing-history?month=2026-12&merchantId=1'
  let n=0
  const result=await collect(async url=>{
    assert.equal(url,path+'&page='+(++n)+'&pageSize=50')
    return {items:[n],total:2}
  },path)
  assert.deepEqual(result,[1,2])
})
test('上海月界按记录发生时间切分',()=>{
  const state={visits:[],ledger:[],payments:[{memberCardId:'2',amountCent:12000,completedAt:'2026-11-30T16:01:00Z'}]}
  assert.equal(demoHistory(state,'2026-11').length,0)
  assert.equal(summarize(demoHistory(state,'2026-12')).net,12000)
})
test('到店结算后不重复计入预约费用，支持核对收据和修订',()=>{
  const order=post('/orders',{slotId:'1_'+Date.now(),benefitType:'TIME_FEE'})
  post('/orders/'+order.id+'/mock-payment',{channel:'MOCK'})
  const receipt=api('/payments').items[0]
  assert.equal(api('/payments/'+receipt.id).amountCent,1500)
  assert.equal(summarize(month()).net,1500)
  const visit=post('/visits',{orderId:order.id})
  assert.equal(api('/visits/current?storeId=2').visit,undefined)
  post('/visits/'+visit.id+'/finish')
  assert.deepEqual(summarize(month()),{visits:1,count:0,net:1500})
  assert.equal(api('/visits/'+visit.id+'/settlement/revisions').items[0].version,1)
})
test('产品详情与购卡退款金额相抵',()=>{
  const p=api('/merchants/1/card-products/1')
  const c=post('/member-cards',{productId:p.id})
  post('/member-cards/'+c.id+'/mock-payment')
  assert.equal(summarize(month()).net,p.priceCent)
  post('/member-cards/'+c.id+'/refund-request')
  assert.equal(summarize(month()).net,0)
})
test('只允许查询和撤销历史人脸授权，不再新增',()=>{
  const path='/face-profiles'
  const face={id:'42',merchantId:'1',status:'ACTIVE'}
  db={orders:[],cards:[],visits:[],faces:[face]}
  assert.throws(()=>post(path,{merchantId:'1',consentVersion:'demo-v1',consentAccepted:true}))
  assert.deepEqual(api(path).items,[face])
  assert.equal(api(path+'?merchantId=2').total,0)
  api(path+'/'+face.id,{},'DELETE')
  assert.equal(api(path+'/'+face.id).status,'DELETED')
})
test('模拟绑定不持久化授权码，信用事件可追溯',()=>{
  const path='/me/phone-binding'
  assert.equal(api(path,{},'DELETE').phoneVerified,false)
  const phone='13900000018'
  const {challengeId,code}=post(path+'/challenge',{phone})
  assert.match(code,/^[0-9]{6}$/)
  assert.equal(db.phoneChallenge,undefined)
  assert.throws(()=>post(path,{phone,phoneCode:'bad',challengeId}))
  post(path,{phone,phoneCode:code,challengeId})
  assert.throws(()=>post(path,{phone,phoneCode:code,challengeId}))
  assert.equal(api('/me').phoneMasked,'139****0018')
  assert.equal(api('/me').phoneVerified,true)
  assert.equal(api('/me').phoneCode,undefined)
  const m=api('/merchant-relations').items[0]
  assert.equal(api('/merchants/'+m.merchantId+'/relationship').creditScore,api('/merchants/1/credit-events').items[0].scoreDelta)
})
test('购卡账单使用卡编号查询实际收退款，申诉使用支付编号',()=>{
  const c=post('/member-cards',{productId:'1'})
  post('/member-cards/'+c.id+'/mock-payment')
  post('/member-cards/'+c.id+'/refund-request')
  const purchase=month().find(x=>x.kind==='CARD_PURCHASE')
  const payments=api('/support/payments?memberCardId='+purchase.id)
  assert.deepEqual(payments.map(x=>x.kind),['REFUND','RECEIPT'])
  assert.notEqual(payments[1].id,c.id)
  assert.deepEqual(api('/support/payments?paymentId='+payments[0].id),[payments[0]])
})
