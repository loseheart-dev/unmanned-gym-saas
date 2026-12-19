import test from 'node:test'
import assert from 'node:assert/strict'
import {readFileSync} from 'node:fs'
import {compile} from '@dcloudio/uni-mp-compiler'
import {compileScript,parse} from 'vue/compiler-sfc'

const source=path=>readFileSync(new URL('../src/'+path,import.meta.url),'utf8')

test('微信确认页通过 u-p 向 BookingConfirm 传入所选时段',()=>{
  const tag=source('pages/index.vue').match(/<BookingConfirm\s[^>]*\/>/)?.[0]
  assert.ok(tag)
  let wxml
  const {code}=compile(tag,{
    filename:'pages/index.vue',prefixIdentifiers:true,
    miniProgram:{directive:'wx:',emitFile:file=>{wxml=file.source}}
  })
  // 微信会把 :slot 单独输出为插槽属性。保留 p() 的实参，按 WXML 的真实键查找组件 props。
  assert.doesNotMatch(wxml,/\sslot=/)
  const key=wxml.match(/\su-p="{{(\w+)}}"/)?.[1]
  assert.ok(key)
  const render=new Function('Vue',code)({e:Object.assign,o:fn=>fn,p:props=>props})
  const slot={startAt:'2026-12-18T10:00:00Z',endAt:'2026-12-18T11:00:00Z'}
  const props=render({page:'confirm',slot,album:{urls:[]}})[key]
  assert.equal(props['booking-slot']??props.bookingSlot,slot)
  const {descriptor}=parse(source('components/BookingConfirm.vue'))
  const {bindings}=compileScript(descriptor,{id:'booking-confirm'})
  assert.equal(bindings.bookingSlot,'props')
  assert.notEqual(bindings.slot,'props')
})
