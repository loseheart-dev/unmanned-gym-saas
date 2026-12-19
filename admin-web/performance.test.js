import test from 'node:test'
import assert from 'node:assert/strict'
import {authenticate,call,desk,readPanel,route,studioCall,studioMedia} from './api.js'
import {visiblePoll} from './visiblePoll.js'
import {cacheControl} from './staticPolicy.mjs'

const ok=data=>Response.json({code:'OK',data})
function network(t){
 authenticate('first')
 const requests=[]
 t.mock.method(globalThis,'fetch',(url,options)=>new Promise(resolve=>requests.push({url,options,resolve})))
 return requests
}

test('同会话内合并同参数 GET，按门店、页码和筛选分开，结果互不污染',async t=>{
 const requests=network(t)
 const read=values=>call(route('devices'),{storeId:1,page:1,...values})
 const results=[read(),read(),read({storeId:2}),read({page:2}),read({onlineStatus:'ONLINE'})]
 assert.equal(requests.length,4)
 for(const r of requests)r.resolve(ok({items:[{id:1}]}))
 const [a,b]=await Promise.all(results)
 a.data.items[0].id=2
 assert.equal(b.data.items[0].id,1)
 const support=[desk('support?page=1'),desk('support?page=1'),desk('support?page=2')]
 assert.equal(requests.length,6)
 requests.slice(4).forEach(r=>r.resolve(ok([])))
 await Promise.all(support)
})

test('短期回显仍发起后台刷新，超时、筛选变化、权限拒绝后均不回显',async t=>{
 authenticate('first')
 let now=1000,n=0,deny=false
 t.mock.method(Date,'now',()=>now)
 t.mock.method(globalThis,'fetch',async()=>deny?Response.json({message:'无权限'},{status:403}):ok(++n))
 const seen=[]
 const load=(storeId=1)=>readPanel(route('dashboard'),{storeId},r=>seen.push(r.data))
 await load()
 assert.equal((await load()).data,2)
 assert.deepEqual(seen,[1])
 await load(2)
 now+=15001
 await load()
 assert.deepEqual(seen,[1])
 deny=true
 await assert.rejects(load(),/无权限/)
 deny=false
 await load()
 assert.deepEqual(seen,[1,4])
})

test('成功写入使旧数据和在途请求失效，迟到响应不能覆盖随后读取',async t=>{
 const requests=network(t),seen=[]
 const read=()=>readPanel(route('stores'),{page:1},r=>seen.push(r.data))
 const first=read()
 requests[0].resolve(ok(1))
 await first
 const stale=read()
 const writes=[desk('stores',{name:'A'}),desk('stores',{name:'A'})]
 assert.equal(requests.length,4)
 requests.slice(2).forEach(r=>r.resolve(ok({})))
 await Promise.all(writes)
 const fresh=read()
 requests[1].resolve(ok(2))
 await assert.rejects(stale,/数据已变更/)
 const join=read()
 assert.equal(requests.length,5)
 assert.deepEqual(seen,[1])
 requests[4].resolve(ok(3))
 assert.deepEqual((await Promise.all([fresh,join])).map(x=>x.data),[3,3])
})

test('重新登录清空旧快照，上一账号的 401 不会退出新账号',async t=>{
 const requests=network(t),seen=[]
 const read=()=>readPanel(route('devices'),{},r=>seen.push(r.data))
 const first=read()
 requests[0].resolve(ok(1))
 await first
 const old=read()
 authenticate('second')
 const current=read()
 assert.equal(requests[2].options.headers.Authorization,'Bearer second')
 requests[1].resolve(new Response(null,{status:401}))
 await assert.rejects(old,/登录状态已变更/)
 requests[2].resolve(ok(2))
 assert.equal((await current).data,2)
 assert.deepEqual(seen,[1])
})

test('会话、门禁与媒体逐次读取，门禁观察不打断工单',async t=>{
 const requests=network(t)
 const support=desk('support?page=1')
 const observe=studioCall('1','observe',{gateId:'2'})
 requests[1].resolve(ok({}))
 await observe
 const reads=[support,desk('support?page=1')]
 for(let i=0;i<2;i++)reads.push(desk('me'),studioCall('1','devices/2'),studioMedia('1','frame'))
 assert.equal(requests.length,8)
 for(const req of requests){
  assert.equal(req.options.cache,'no-store')
  req.resolve(ok([]))
 }
 await Promise.all(reads)
})

test('可见轮询等待完成后再调度，隐藏与卸载时停止',async t=>{
 const document=globalThis.document=new EventTarget()
 t.after(()=>{delete globalThis.document})
 t.mock.timers.enable({apis:['setTimeout']})
 const tasks=[]
 const stop=visiblePoll(()=>new Promise(resolve=>tasks.push(resolve)),12000)
 const visible=on=>{document.hidden=!on;document.dispatchEvent(new Event('visibilitychange'))}
 t.mock.timers.tick(30000)
 visible(false);visible(true)
 assert.equal(tasks.length,1)
 tasks[0]();await Promise.resolve()
 t.mock.timers.tick(11999)
 assert.equal(tasks.length,1)
 t.mock.timers.tick(1)
 assert.equal(tasks.length,2)
 visible(false)
 tasks[1]();await Promise.resolve()
 t.mock.timers.tick(30000)
 assert.equal(tasks.length,2)
 visible(true)
 assert.equal(tasks.length,3)
 stop()
 tasks[2]();await Promise.resolve()
 visible(true)
 t.mock.timers.tick(30000)
 assert.equal(tasks.length,3)
})

test('仅哈希静态资源长期缓存，入口重验证，业务和媒体始终私有',()=>{
 for(const path of ['/','/index.html','/assets/index.js','/camera-models/movenet-lightning.json'])
  assert.equal(cacheControl(path,200),'no-cache')
 for(const path of ['/assets/index-dcROIS0Z.js','/assets/index-CuVL2Ifg.css','/camera-models/movenet-lightning-820996ebc95ec0aa.bin']){
  assert.match(cacheControl(path,200),/immutable/)
  assert.equal(cacheControl(path,200,'text/html'),'no-cache')
  assert.equal(cacheControl(path,404),'private, no-store')
 }
 for(const path of ['/api/v1/admin/dashboard','/api/v1/admin/studio/1/video/frame','/api/v1/app/me'])
  assert.equal(cacheControl(path,200),'private, no-store')
})

import {beijing,dates,hourly,limit,loadLedger,money,readPages} from './dashboard.js'

test('看板分页按窗口并发读取，跨页重复或缺失时不展示部分数据',async t=>{
 let active=0,peak=0,bad=false
 const pages=[]
 t.mock.method(globalThis,'fetch',async url=>{
  const page=Number(new URL(url,'https://test.invalid').searchParams.get('page'))
  pages.push(page)
  peak=Math.max(peak,++active)
  await new Promise(resolve=>setImmediate(resolve))
  active--
  const items=Array.from({length:page===5?3:100},(_,n)=>({id:(page-1)*100+n}))
  if(bad&&page===2)items[1].id=0
  return ok({items,total:403,page})
 })
 assert.equal((await readPages('visits',{},limit(()=>true,2),310)).length,310)
 assert.deepEqual(pages,[1,2,3,4])
 assert.equal(peak,2)
 assert.equal((await readPages('stores')).length,403)
 bad=true
 await assert.rejects(readPages('review-tasks'),/不完整/)
 await assert.rejects(readPages('visits',{},limit(),404),/不完整/)
})

test('过期看板不再发出队列中的后续请求',async()=>{
 let current=true,reads=0
 const schedule=limit(()=>current,1)
 const jobs=Array.from({length:5},()=>schedule(()=>{reads++;current=false}))
 const results=await Promise.allSettled(jobs)
 assert.equal(reads,1)
 assert.equal(results.filter(r=>r.status==='rejected').length,4)
})

test('按北京时间跨年分配入场，当前时段后的格子为未到达，报表不合时失败',async t=>{
 const days=dates('2027-01-01',2)
 assert.deepEqual(days,['2026-12-31','2027-01-01'])
 const entries=['2026-12-31T16:00:00Z','2026-12-31T15:59:59Z'].map((entryAt,id)=>({id,entryAt,storeId:'1'}))
 t.mock.method(globalThis,'fetch',async()=>ok({items:entries,page:1,total:2}))
 const hours=Array(24).fill(0)
 hours[0]=hours[23]=1
 const run=()=>hourly(days,'1',{visits:2,hours},true,limit(),beijing('2026-12-31T16:30:00Z'))
 const rows=await run()
 assert.equal(rows[0].hours[23],1)
 assert.equal(rows[1].hours[0],1)
 assert.equal(rows[1].hours[1],null)
 assert.equal(rows[1].entries[0].time,'00:00')
 hours[0]=2
 await assert.rejects(run(),/不完整/)
})

test('未授权到店明细时只取单店报表，不泄露会员',async t=>{
 t.mock.method(globalThis,'fetch',async url=>{
  assert.match(url,/reports\/traffic\?date=2026-12-17&storeId=3/)
  return ok({date:'2026-12-17',buckets:Array.from({length:24},()=>({enteredCount:0}))})
 })
 const [day]=await hourly(['2026-12-17'],'3',{visits:0,hours:Array(24).fill(0)},false,limit(),'2026-12-17T13:00:00')
 assert.equal(day.entries,null)
 assert.equal(day.hours[13],0)
 assert.equal(day.hours[14],null)
})

test('按流水号核对支付时刻，跨日退款计入负净额，金额冲突时拒绝展示',async t=>{
 const refund={id:'9',status:'SUCCEEDED',paymentNo:'R9',kind:'REFUND',amountCent:439,completedAt:'2026-12-31T16:00:01Z'}
 let amountCent=439
 t.mock.method(globalThis,'fetch',async url=>{
  const {pathname,searchParams:q}=new URL(url,'https://test.invalid')
  assert.equal(q.get('storeId'),'2')
  if(pathname.endsWith('reconciliation'))return ok({items:[{...refund,completedAt:'2026-12-31T08:00:01Z',amountCent}]})
  assert.equal(q.get('from'),'2027-01-01T00:00:00+08:00')
  assert.equal(q.get('to'),'2027-01-02T00:00:00+08:00')
  return ok({items:[refund],page:1,total:1})
 })
 const result=await loadLedger('2027-01-01','2')
 assert.equal(result.items[0].completedAt,refund.completedAt)
 assert.equal(money(result.net),'−¥4.39')
 amountCent++
 await assert.rejects(loadLedger('2027-01-01','2'),/不完整/)
})
