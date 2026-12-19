import test from 'node:test'
import assert from 'node:assert/strict'
import {back,openScreen,returnTo,takeScreen} from '../src/navigation.mjs'

let calls,pages
test.beforeEach(()=>{
  pages=[{route:'pages/index',options:{}}]
  calls=[]
  globalThis.getCurrentPages=()=>pages
  globalThis.uni=Object.fromEntries(['navigateTo','redirectTo','navigateBack','reLaunch','showToast']
    .map(name=>[name,options=>calls.push({name,...options})]))
})
const params=({url})=>Object.fromEntries(new URL(url,'https://localhost').searchParams)

test('原生页面只接收一次自己的业务数据，连续点击不重复入栈',()=>{
  const payload={scanCode:'private',order:{id:123}}
  openScreen('door',payload)
  openScreen('door',payload)
  assert.equal(calls.length,1)
  assert.equal(calls[0].name,'navigateTo')
  assert.match(calls[0].url,/^\/pages\/index\?view=door&key=\d+$/)
  const q=params(calls[0])
  assert.equal(takeScreen({...q,view:'ledger'}),undefined)
  assert.equal(takeScreen(q),payload)
  assert.equal(takeScreen(q),undefined)
})

test('支付成功替换确认页，替换失败则退回来源并释放本次参数',()=>{
  pages.push({options:{view:'venue'}},{options:{view:'confirm'}})
  openScreen('paid',{order:{id:123}},true)
  assert.equal(calls[0].name,'redirectTo')
  calls[0].fail()
  assert.deepEqual(calls[1],{name:'navigateBack',delta:1})
  assert.equal(takeScreen(params(calls[0])),undefined)
  openScreen('ledger',{source:'/payments'})
  assert.equal(takeScreen(params(calls[2])).source,'/payments')
})

test('系统弹栈后，界面返回和跳回已有预约列表均依据现有原生栈',()=>{
  pages.push({options:{view:'orders'}},{options:{view:'reservation'}},{options:{view:'paid'}})
  assert.equal(returnTo('orders'),true)
  assert.deepEqual(calls.pop(),{name:'navigateBack',delta:2})
  pages.pop()
  back()
  assert.deepEqual(calls.pop(),{name:'navigateBack',delta:1})
  pages.length=1
  assert.equal(returnTo('orders'),false)
  back()
  assert.deepEqual(calls.pop(),{name:'reLaunch',url:'/pages/index'})
})
