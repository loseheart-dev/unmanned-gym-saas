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
test('113 个已映射操作均可构造请求，路径参数完整',async()=>{
 const active=routes.filter(o=>!o.pending)
 assert.equal(active.length,113)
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
import {localTime,reading} from './occupancy.js'
import {sample} from './demo.js'
test('在场统计按北京时间显示，零人与缺少峰值不混用',()=>{
 assert.equal(localTime('2026-12-15T16:00:00Z'),'00:00')
 const slot={observedSamples:6,expectedSamples:12,peakOccupancy:null}
 assert.equal(reading(slot,true).text,'50%')
 assert.equal(reading(slot,false).level,null)
 assert.equal(reading({...slot,peakOccupancy:0},false).level,0)
 assert.equal(reading({...slot,coverage:'FUTURE'},true).level,null)
})
test('演示热力图按门店与小时查询',()=>{
 const r=sample(route('reports/occupancy'),{storeId:'101',date:'2026-01-01',startHour:6,endHourExclusive:9})
 assert.equal(r.items.length,1)
 assert.equal(r.items[0].buckets.length,3)
 assert.equal(localTime(r.items[0].buckets[0].startAt),'06:00')
})

import {label,hasLabel,show} from './labels.js'
test('业务表单及筛选项均有中文名称',()=>{
 for(const op of routes){
  for(const f of [...op.params,...op.fields]){
   if(f.in==='header')continue
   assert.ok(hasLabel(f.name),f.name)
   for(const value of f.e||f.options||[]){
    const text=show(f.name,value)
    assert.match(text,/\p{Script=Han}/u,value)
    assert.notEqual(text,'其他',value)
   }
  }
 }
})
test('报表保留零值、负数与未知值，日报和趋势明细一致',()=>{
 assert.equal(show('receiptCent',0),'¥0.00')
 assert.equal(show('netReceiptCent',-120),'¥-1.20')
 assert.equal(show('averageOrderReceiptCent',null),'—')
 assert.equal(show('usedMinutes',38),'38 分钟')
 assert.equal(show('onlineRate','0.985'),'98.5%')
 const {items}=sample(route('reports/trends'),{storeId:'101'})
 assert.equal(items.length,7)
 for(const row of items){
  assert.deepEqual(row,sample(route('reports/daily'),{storeId:'101',date:row.date}))
  assert.equal(row.receiptCent-row.refundCent,row.netReceiptCent)
  for(const key of Object.keys(row))assert.ok(hasLabel(key),key)
 }
})
test('详情和确认摘要不暴露未知字段、口令或内部枚举',()=>{
 assert.equal(label('newInternalField'),'其他信息')
 assert.equal(show('hours',[{hour:12,capacity:5,newInternalField:'hidden',password:'hidden'}]),'小时 12，容量 5')
 assert.equal(show('permissions',['STORE_READ','REPORT_READ']),'查看门店、查看报表')
 assert.equal(show('eventType','ADMIN_LOGIN'),'管理员登录')
 assert.deepEqual(['PASS_ISSUED','OPEN_RESULT','PASS_REMOVED'].map(v=>show('eventType',v)),
   ['临时密码已下发','开门回执','临时密码已回收'])
 assert.equal(show('eventType','ENTRY'),'入场')
 assert.equal(show('direction','ENTRY'),'入口')
 assert.equal(show('eventType','OFFLINE'),'设备离线')
 assert.equal(show('onlineStatus','OFFLINE'),'离线')
 assert.equal(show('action','SYNC_CREDENTIAL'),'同步通行凭证')
 assert.equal(show('status','SUPERSEDED'),'已替代')
 assert.equal(show('name','ADMIN_LOGIN'),'ADMIN_LOGIN')
})

import {columnsFor} from './columns.js'
test('分页列表清空后保留中文业务列',()=>{
 for(const op of routes.filter(r=>r.params.some(f=>f.name==='page')&&r.p!=='reports/occupancy')){
  const columns=columnsFor(op.p,[])
  assert.deepEqual(columns,columnsFor(op.p,[{id:'1',password:'hidden'}]),op.p)
  for(const k of columns)assert.ok(hasLabel(k),k)
 }
 assert.ok(columnsFor('review-tasks',[]).includes('category'))
 assert.equal(show('evidenceSummary','note=请核对门禁记录; source=DEVICE'),'请核对门禁记录 · 来源 设备')
})

import {canAccess,changes,codes,missingViews} from './permissions.js'
import {layout,display,applicable} from './detail.js'

test('运营授权与员工接口一致，运营人员即使拥有全部业务权限也不能管理账号或人工取消',()=>{
 const available=route('staff','post').fields.find(f=>f.name==='permissions').options
 assert.deepEqual([...codes].sort(),[...available].sort())
 const operator={role:'OPERATOR',permissions:codes}
 for(const op of [route('staff'),route('staff/{staffId}','patch'),route('orders/{orderId}/manual-cancellation','post')]){
  assert.equal(canAccess(operator,op),false)
  assert.equal(canAccess({role:'ADMIN'},op),true)
 }
 const reader={role:'OPERATOR',permissions:['DEVICE_READ']}
 assert.equal(canAccess(reader,route('devices')),true)
 assert.equal(canAccess(reader,route('devices/{deviceId}/status-refresh','post')),false)
 assert.equal(canAccess(reader,route('me')),true)
 assert.equal(canAccess(operator,route('staff/{staffId}','delete')),false)
 assert.equal(canAccess({role:'ADMIN'},route('staff/{staffId}','delete')),true)
})
test('管理员空权限数组代表全部权限，切换角色时正确核对收回和新增项',()=>{
 const admin={role:'ADMIN',permissions:[]}
 const operator={role:'OPERATOR',permissions:['STORE_READ']}
 assert.deepEqual(changes(admin,operator),{added:[],removed:codes.filter(x=>x!=='STORE_READ')})
 assert.deepEqual(changes(operator,admin).added,changes(admin,operator).removed)
 assert.deepEqual(missingViews(['VIDEO_READ','DEVICE_CONTROL']),['DEVICE_READ'])
 assert.deepEqual(missingViews(['DEVICE_READ','VIDEO_READ']),[])
})
test('设备详情保留零电量与布尔值，隐藏无关操作和内部字段',()=>{
 const path='devices/{deviceId}'
 const row={id:'2',name:'出口门禁',deviceType:'ACCESS',direction:'EXIT',onlineStatus:'ONLINE',batteryPercent:0,
  observedAt:null,storeId:'8',password:'secret',snapshotId:'abc',newKey:1,provider:'MOCK',capabilities:{remoteOpen:false}}
 const view=layout(path,row)
 assert.deepEqual(view.metrics,['batteryPercent'])
 assert.equal(display('batteryPercent',row,path,[]),'0%')
 assert.equal(display('storeId',row,path,[{id:'8',name:'滨江店'}]),'滨江店')
 assert.deepEqual(view.objects,['capabilities'])
 assert.deepEqual(layout('',row.capabilities).sections[0].fields,['remoteOpen'])
 assert.doesNotMatch(JSON.stringify(view),/password|snapshotId|newKey/)
 assert.ok(view.badges.includes('provider'))
 assert.equal(display('provider',row,path,[]),'模拟设备')
 for(const suffix of ['open-requests','scan-code-rotation','video/live-authorization','recording-segments']){
  assert.equal(applicable({p:path+'/'+suffix},row),false)
 }
 assert.equal(applicable({p:path+'/open-requests'},{...row,direction:'ENTRY'}),true)
})

test('登录失败显示对应提示，不展示请求编号或触发会话过期',async t=>{
 const op=route('auth/login','post')
 const login=()=>call(op,{username:'test',password:'invalid'})
 const mock=t.mock.method(globalThis,'fetch')
 for(const [status,message] of [[401,'账号或密码错误，请重新输入'],[403,'此账号暂时无法登录，请联系管理员'],[429,'登录尝试过于频繁，请稍后再试'],[503,'登录服务暂时不可用，请稍后重试']]){
  mock.mock.mockImplementation(async()=>Response.json({message:'请先登录',requestId:'internal-id'},{status}))
  await assert.rejects(login,{message})
 }
 mock.mock.mockImplementation(async()=>{throw new TypeError('Failed to fetch')})
 await assert.rejects(login,{message:'无法连接登录服务，请检查网络后重试'})
})

test('模拟渠道以成功流水为准，卡和未知订单不推断渠道',()=>{
 const view=layout('orders/{orderId}',{paymentMode:'MOCK',paymentChannel:'WALLET'})
 assert.doesNotMatch(JSON.stringify(view),/paymentMode/)
 assert.match(JSON.stringify(view),/paymentChannel/)
 assert.equal(show('paymentChannel','WALLET'),'模拟余额')
 assert.equal(show('channel','MOCK'),'模拟支付（免扣款）')
 assert.equal(show('paymentChannel','OTHER'),'未知渠道')
})
test('按状态、真实可退金额和卡权益展示动作',()=>{
 const available=(p,row)=>applicable({p},row)
 for(const name of ['manual-cancellation','cancellation']){
  assert.equal(available('orders/{orderId}/'+name,{status:'RESERVED'}),true)
  assert.equal(available('orders/{orderId}/'+name,{status:'IN_USE'}),false)
 }
 const refund='orders/{orderId}/refunds',paid={status:'FINISHED',benefitType:'TIME_FEE',refundableCent:500}
 assert.equal(available(refund,paid),true)
 assert.equal(available(refund,{...paid,refundableCent:0}),false)
 assert.equal(available(refund,{...paid,benefitType:'MONTH_CARD'}),false)
 const card='member-cards/{cardId}/count-compensation'
 assert.equal(available(card,{status:'ACTIVE',cardType:'MONTH_CARD',remainingCount:0,totalCount:5}),false)
 assert.equal(available(card,{status:'ACTIVE',cardType:'COUNT_CARD',remainingCount:1,totalCount:5}),true)
 assert.equal(available('reports/daily/refresh',{}),false)
 assert.equal(available('device-operations/{operationId}/retry',{retryAllowed:false}),false)
 assert.equal(available('devices/{deviceId}/video/live-authorization',{deviceType:'CAMERA'}),false)
})

import {passAction,passReceipt} from './studioPass.js'
test('仅服务端允许的已撤销订单可重新下发，只接受新通行编号的生效回执',()=>{
 const old={id:'9007199254740992',state:'REVOKED'}
 assert.equal(passAction(old),undefined)
 assert.equal(passAction({...old,canReissue:true}),'reissue')
 assert.equal(passAction({...old,state:'REMOVING',canReissue:true}),undefined)
 const pending={id:'9007199254740993',action:'reissue'}
 assert.equal(passReceipt([{...old,state:'ACTIVE'}],pending),'')
 assert.equal(passReceipt([{id:pending.id,state:'ISSUED'}],pending),'')
 assert.match(passReceipt([{id:pending.id,state:'ACTIVE'}],pending),/已生效/)
})

import {groupDevices,lowBattery,imageSource,isOpen,uploadPhoto,batteryDevices} from './storeDevices.js'

test('设备按门店编号分组，同名和扩展类型均保留，电量 0 和 20 都告警',()=>{
 const stores=[{id:'9',name:'湖畔店'},{id:id,name:'湖畔店'}]
 const rows=['LIGHT','ACCESS','CAMERA','LOCK','LOCK','SENSOR'].map((deviceType,i)=>({
  id:String(i),storeId:id,name:'入口',deviceType
 }))
 rows.push({id:'6',storeId:9,deviceType:'CAMERA'},{id:'7',storeId:'10',deviceType:'LOCK'})
 const groups=groupDevices(rows,stores)
 assert.deepEqual(groups.map(g=>g.id),['9',id,'10'])
 assert.deepEqual(groups[1].items.map(r=>r.id),['3','4','2','0','1','5'])
 assert.equal(groups[2].name,'门店 10')
 assert.deepEqual([0,20,21,null,undefined,-1,''].filter(batteryPercent=>lowBattery({batteryPercent})),[0,20])
 assert.equal(isOpen({status:'OPEN',admissionPaused:true}),false)
 assert.equal(isOpen({status:'CLOSED'}),false)
 assert.equal(imageSource(id,'stores/1/20261217/file 2.png'),'/api/v1/app/stores/'+id+'/images/file%202.png')
 assert.equal(imageSource(id,'..'),'')
})

test('低电筛选读取所有匹配页，查询条件保持一致，跨页数据变化时拒绝不完整结果',async t=>{
 const query={storeId:id,deviceType:'LOCK',onlineStatus:'ONLINE',page:2,pageSize:20}
 let changed=false
 t.mock.method(globalThis,'fetch',async url=>{
  const params=new URL(url,'https://localhost').searchParams
  for(const field of ['storeId','deviceType','onlineStatus'])assert.equal(params.get(field),query[field])
  assert.equal(params.get('pageSize'),'100')
  const page=Number(params.get('page'))
  const items=Array.from({length:page===1?100:1},(_,i)=>({id:String(100*(page-1)+i),batteryPercent:page===1?21:0}))
  return Response.json({code:'OK',data:{items,page,total:changed&&page===2?102:101}})
 })
 assert.deepEqual(await batteryDevices(query,()=>true),[{id:'100',batteryPercent:0}])
 changed=true
 await assert.rejects(batteryDevices(query,()=>true),/不完整/)
 await assert.rejects(batteryDevices(query,()=>false),/查询条件已变更/)
})

test('图片上传保护重试键，资料保存重试不重复上传，跨店和换图不复用',async t=>{
 const requests=[]
 t.mock.method(globalThis,'fetch',async(url,options)=>{
  requests.push({url,key:options.headers['Idempotency-Key']})
  assert.equal(options.body.get('file').name,'cover.jpg')
  if(requests.length===1)throw Error('断开')
  return Response.json({code:'OK',data:{objectKey:'stores/1/'+requests.length+'.jpg'}})
 })
 const file=new File(['photo'],'cover.jpg')
 await assert.rejects(uploadPhoto(id,file),/断开/)
 assert.equal(await uploadPhoto(id,file),'stores/1/2.jpg')
 assert.equal(await uploadPhoto(id,file),'stores/1/2.jpg')
 assert.equal(await uploadPhoto('99',file),'stores/1/3.jpg')
 assert.equal(await uploadPhoto('99',new File(['second'],'cover.jpg')),'stores/1/4.jpg')
 assert.equal(requests[0].url,'/api/v1/admin/stores/'+id+'/images')
 assert.equal(requests[0].key,requests[1].key)
 assert.equal(new Set(requests.map(r=>r.key)).size,3)
})

import {storePhoto} from './api.js'
import {useStorePhotos} from './storeDevices.js'
import {effectScope,nextTick,ref} from 'vue'
test('门店照片仅通过同源鉴权请求，拒绝重定向、非图片和旧登录的响应',async t=>{
 const path=imageSource('101','stores/7/20261217/a.jpg')
 const requests=[]
 t.mock.method(globalThis,'fetch',(url,options)=>new Promise(resolve=>requests.push({url,options,resolve})))
 authenticate('photo-session')
 for(const other of ['https://example.org'+path,'//example.org'+path,path+'?token=1',path+'/../test.jpg']){
  await assert.rejects(storePhoto(other),/无效/)
 }
 const read=storePhoto(path)
 assert.equal(requests.length,1)
 const {url,options,resolve}=requests[0]
 assert.equal(url,'/api/v1/app/stores/101/images/a.jpg')
 assert.equal(options.headers.Authorization,'Bearer photo-session')
 assert.equal(options.mode,'same-origin')
 assert.equal(options.redirect,'error')
 assert.equal(options.cache,'no-store')
 resolve(new Response('html',{headers:{'content-type':'text/html'}}))
 await assert.rejects(read,/不可用/)
 const stale=storePhoto(path)
 authenticate('new-session')
 requests[1].resolve(new Response('old',{headers:{'content-type':'image/jpeg'}}))
 await assert.rejects(stale,/登录状态已变更/)
 const body=storePhoto(path)
 let complete
 requests[2].resolve({ok:true,status:200,headers:new Headers({'content-type':'image/jpeg'}),blob:()=>new Promise(done=>{complete=done})})
 await Promise.resolve()
 authenticate()
 complete(new Blob(['old']))
 await assert.rejects(body,/登录状态已变更/)
 await assert.rejects(storePhoto(path),/无效/)
 assert.equal(requests.length,3)
})

test('门店图片切换时撤销旧 URL，迟到响应不覆盖新店，销毁时释放全部 URL',async t=>{
 const scope=effectScope(),jobs=[],released=[],created=[]
 authenticate('test')
 const original=globalThis.Image
 globalThis.Image=class {async decode(){if(this.src==='blob:bad')throw Error('bad')}}
 t.after(()=>{scope.stop();if(original)globalThis.Image=original;else delete globalThis.Image})
 t.mock.method(URL,'createObjectURL',blob=>{created.push(blob.name);return 'blob:'+blob.name})
 t.mock.method(URL,'revokeObjectURL',url=>released.push(url))
 t.mock.method(globalThis,'fetch',(_,options)=>new Promise(resolve=>jobs.push({signal:options.signal,finish:name=>resolve({
  status:200,ok:true,headers:new Headers({'content-type':'image/jpeg'}),blob:async()=>({name})
 })})))
 const id=ref('101')
 const urls=scope.run(()=>useStorePhotos(()=>[[imageSource(id.value,'a.jpg'),imageSource(id.value,'b.jpg')]]))
 const turn=()=>new Promise(done=>setImmediate(done))
 id.value='102'
 await nextTick()
 assert.ok(jobs[0].signal.aborted)
 jobs[1].finish('bad')
 await turn()
 jobs[2].finish('new')
 await turn()
 jobs[0].finish('old')
 await turn()
 assert.equal(urls.value[0],'blob:new')
 assert.deepEqual(created,['bad','new'])
 assert.deepEqual(released,['blob:bad'])
 id.value='103'
 await nextTick()
 assert.deepEqual(released,['blob:bad','blob:new'])
 assert.equal(urls.value[0],null)
 jobs[3].finish('last')
 await turn()
 scope.stop()
 assert.deepEqual(released,['blob:bad','blob:new','blob:last'])
})

test('新建、预览和保存规则携带同一组配置，零宽限及零延时不会丢失',async t=>{
 t.mock.method(globalThis,'fetch',async (url,options)=>{
  request={url,...options}
  return Response.json({code:'OK',data:{}})
 })
 const policy={slotMinutes:30,entryGraceMinutes:0,exitGraceMinutes:8,noShowPenalty:7,
   noShowLimit:2,inactivityMinutes:10,quietSeconds:9,lightOffDelaySeconds:0}
 for(const op of [route('stores','post'),route('stores/{storeId}/rule-preview','post'),route('stores/{storeId}/rules','put')]){
  await call(op,{storeId:id,...policy,reason:'调整营业时段',previewHash:'preview'},'store-policy-key','"v1"')
  const body=JSON.parse(request.body)
  for(const [k,v] of Object.entries(policy))assert.equal(body[k],v)
  assert.equal(body.previewHash,op.m==='put'?'preview':undefined)
  assert.deepEqual(op.fields.find(f=>f.name==='slotMinutes').e,[15,30,60])
 }
})

import {tableLayout} from './tableLayout.js'

test('会员在 960px 窗口保持九列，窄屏和抽屉中各业务字段只出现一次',()=>{
 const table=path=>({...Object.fromEntries(columnsFor(path,[]).map(key=>[key,label(key)])),rowAction:'操作'})
 const members=table('customers')
 assert.equal(tableLayout(members,{},697).length,9)
 assert.ok(members.totalSpendCent)
 for(const op of routes.filter(r=>r.params.some(f=>f.name==='page'))){
  const fields=table(op.p)
  for(const width of [300,432,550,697,790,1200]){
   const groups=tableLayout(fields,{},width)
   assert.deepEqual(groups.flatMap(g=>g.keys).sort(),Object.keys(fields).sort(),op.p)
   assert.ok(Math.abs(groups.reduce((sum,g)=>sum+parseFloat(g.width),0)-100)<0.01)
  }
 }
})

test('自动生成的列保留第九个业务字段并过滤内部字段',()=>{
 const keys=['id','name','status','priceCent','createdAt','role','storeId','userId','totalSpendCent']
 const data=Object.fromEntries([...keys,'password','merchantId','provider'].map(k=>[k,1]))
 assert.deepEqual(columnsFor('other',[data]),keys)
})
