import test from 'node:test'
import assert from 'node:assert/strict'
import {call,route,authenticate} from './api.js'
import routes from './routes.json' with {type:'json'}
const id='9223372036854775807'
let request
globalThis.fetch=async (url,options)=>{
 request={url,...options}
 return Response.json({code:'OK',data:{id}},{headers:{etag:'"v2"'}})
}
test('104 个已映射操作均可构造请求，路径参数完整',async()=>{
 const active=routes.filter(o=>!o.pending)
 assert.equal(active.length,104)
 for(const op of active){
  const values=Object.fromEntries(op.params.filter(f=>f.in==='path').map(f=>[f.name,id]))
  if(op.fields.some(f=>f.name==='file'))values.file=new Blob(['test'])
  await call(op,values,'test-key-001','"v2"')
  assert.ok(!request.url.includes('{'),op.p)
  if(op.m==='get')assert.equal(request.body,undefined)
 }
})
test('不向服务端传入多余字段，保留长编号、零和布尔值',async()=>{
 authenticate('example')
 await call(route('orders'),{page:1,storeId:id,other:99})
 assert.match(request.url,/storeId=9223372036854775807/)
 assert.equal(request.headers.Authorization,'Bearer example')
 await call(route('stores/{storeId}/admission','put'),{storeId:id,paused:false,reason:'营业',other:99},'example-key','"v1"')
 assert.deepEqual(JSON.parse(request.body),{paused:false,reason:'营业'})
 assert.equal(request.headers['Idempotency-Key'],'example-key')
 assert.equal(request.headers['If-Match'],'"v1"')
 await call(route('stores','post'),{slotPriceCent:0})
 assert.equal(JSON.parse(request.body).slotPriceCent,0)
})
test('缺少版本时阻止写入',async()=>{
 await assert.rejects(call(route('merchant','patch'),{}),/配置版本/)
})
test('区分异步受理和业务失败',async()=>{
 globalThis.fetch=async()=>Response.json({code:'OK',data:{}},{status:202})
 assert.equal((await call(route('devices/{deviceId}/open-requests','post'),{deviceId:id})).accepted,true)
 globalThis.fetch=async()=>Response.json({code:'CONFLICT',message:'版本冲突',requestId:'req-a'},{status:409})
 await assert.rejects(call(route('orders')),/版本冲突.*req-a/)
})
