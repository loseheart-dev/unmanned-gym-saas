import test from 'node:test'
import assert from 'node:assert/strict'
import {askForReminders,reminderChoices,reminderTarget,calendarEvent,reminderManager,reminderOrders} from '../src/reminders.mjs'

test('只保存微信明确允许的提醒，补订时不再申请已订阅的模板',async()=>{
  const templates={ENTRY:'arrival',END:'renew'}
  const choices=reminderChoices({templates,subscribed:[]})
  const result=await askForReminders({requestSubscribeMessage({tmplIds,success}){
    assert.deepEqual(tmplIds,['arrival','renew'])
    success({arrival:'accept',renew:'reject',extra:'accept'})
  }},choices)
  assert.deepEqual(result,['arrival'])
  assert.deepEqual(reminderChoices({templates,subscribed:result}),[['END','renew']])
  assert.deepEqual(reminderChoices(),[])
})
test('未授权不登记，拒绝和接口失败可以区分',async()=>{
  const choices=[['ENTRY','arrival']]
  assert.deepEqual(await askForReminders({requestSubscribeMessage:({success})=>success({arrival:'ban'})},choices),[])
  await assert.rejects(askForReminders({requestSubscribeMessage:({fail})=>fail(new Error('cancel'))},choices),/cancel/)
})
test('提醒跳转仅接收预约或到店记录的数字编号，保留长整型精度',()=>{
  assert.deepEqual(reminderTarget({reminderOrder:'9007199254740993'}),{view:'reservation',order:{id:'9007199254740993'}})
  assert.deepEqual(reminderTarget({reminderVisit:'123'}),{view:'session',visit:{id:'123'}})
  assert.equal(reminderTarget({reminderOrder:'../other'}),undefined)
})

const now=Date.parse('2026-12-30T10:00:00Z')
const reservation={id:'9007199254740995',storeName:'湖畔店',status:'RESERVED',startAt:'2026-12-30T11:00:00Z',endAt:'2026-12-30T12:00:00Z'}
function fixture(){
  let user='21'
  const cache=new Map(),prompts=[],registrations=[],events=[]
  const wxApi={
    requestSubscribeMessage({tmplIds,success}){
      prompts.push(tmplIds)
      success(Object.fromEntries(tmplIds.map(id=>[id,'accept'])))
    },
    addPhoneCalendar(o){events.push(o);o.success({})}
  }
  const request=async(path,data)=>{
    if(path==='/reminders')return {customerId:user,templates:{ENTRY:'arrive',END:'extend'}}
    registrations.push([path,data.accepted])
    return {subscribed:data.accepted}
  }
  const service=reminderManager({request,wxApi,base:'test',token:()=>user,storage:{
    getStorageSync:k=>structuredClone(cache.get(k)),setStorageSync:(k,v)=>cache.set(k,structuredClone(v))
  }})
  return {service,wxApi,prompts,registrations,events,change:id=>{user=id}}
}

test('设置授权仅用于下一笔合格预约，再次预约在点击时同步申请，关闭后不申请',async()=>{
  const {service,prompts,registrations,change}=fixture()
  await service.load()
  assert.deepEqual(await service.authorize(reservation,false,now),[])
  await service.toggle('wechat','ENTRY',true)
  await service.toggle('wechat','END',true)
  const first=await service.authorize(reservation,false,now)
  assert.deepEqual(prompts,[['arrive'],['extend']])
  assert.equal(await service.bind([reservation],first),2)
  assert.deepEqual(registrations,[['/orders/'+reservation.id+'/reminders',['arrive','extend']]])
  const again=service.authorize(reservation,false,now)
  assert.deepEqual(prompts.at(-1),['arrive','extend'])
  await again
  assert.deepEqual(await service.authorize(reservation,true,now),[['END','extend']])
  assert.deepEqual(await service.authorize(reservation,false,now+30*60000),[['END','extend']])
  await service.toggle('wechat','END',false)
  assert.deepEqual(await service.authorize(reservation,true,now),[])
  change('22')
  await service.load()
  assert.deepEqual(service.preferences(),{wechat:{},calendar:{}})
})
test('拒绝不打开开关，订阅调用失败时不影响预约，也不误登记',async()=>{
  const {service,wxApi,registrations}=fixture()
  await service.load()
  await service.toggle('wechat','END',true)
  await service.bind([reservation],await service.authorize(reservation,false,now))
  wxApi.requestSubscribeMessage=({fail})=>fail({errCode:20004})
  await assert.rejects(service.toggle('wechat','ENTRY',true))
  assert.ok(!service.preferences().wechat.ENTRY)
  assert.equal(await service.bind([reservation],await service.authorize(reservation,false,now)),0)
  assert.equal(registrations.length,1)
})
test('授权弹窗期间切换账号，不把上个用户的许可写给新用户',async()=>{
  const {service,wxApi,change}=fixture()
  await service.load()
  let accept
  wxApi.requestSubscribeMessage=({success})=>{accept=()=>success({arrive:'accept'})}
  const permission=service.toggle('wechat','ENTRY',true)
  change('22')
  await service.load()
  accept()
  await permission
  assert.deepEqual(service.preferences().wechat,{})
  assert.deepEqual(await service.authorize(reservation,false,now),[])
})
test('模板查询不可用时仍可用本人账号设置日历，无需微信订阅许可',async()=>{
  const events=[],cache=new Map()
  const service=reminderManager({
    token:()=>1,base:'old',wxApi:{addPhoneCalendar(o){events.push(o);o.success()}},
    request:async path=>{if(path==='/me')return {id:'22'};throw Error('404')},
    storage:{getStorageSync:k=>cache.get(k),setStorageSync:(k,v)=>cache.set(k,v)}
  })
  const settings=await service.load()
  assert.ok(settings.offline)
  await service.toggle('calendar','ENTRY',true)
  const order={...reservation,startAt:new Date(Date.now()+3600000).toISOString(),endAt:new Date(Date.now()+7200000).toISOString()}
  assert.deepEqual(await service.authorize(order,false),[])
  assert.equal((await service.add('ENTRY',order)).saved,true)
  assert.equal(events.length,1)
})
test('连续时段入场绑首单、结束绑尾单，待支付或复核的预约不绑定',()=>{
  const end={...reservation,id:'9007199254740997'}
  const both=[['ENTRY','arrive'],['END','extend']]
  assert.deepEqual([...reminderOrders([reservation,end],both)],[[reservation.id,['arrive']],[end.id,['extend']]])
  assert.equal(reminderOrders([{...reservation,status:'PENDING_PAYMENT'}],both).size,0)
  assert.equal(reminderOrders([{...reservation,reviewRequired:true}],both).size,0)
})
test('日历使用秒级真实起止时间和提醒提前量，已过提醒时间不回填',()=>{
  const arrival=calendarEvent('ENTRY',reservation,'',now)
  assert.equal(arrival.startTime,Date.parse(reservation.startAt)/1000)
  assert.equal(arrival.endTime,Date.parse(reservation.endAt)/1000)
  assert.equal(arrival.alarmOffset,1800)
  assert.equal(arrival.alarm,true)
  assert.equal(calendarEvent('ENTRY',reservation,'',now+30*60000),undefined)
  assert.equal(calendarEvent('END',reservation,'',now),undefined)
  const visit={id:'1',status:'IN_STORE',authorizedEndAt:reservation.endAt}
  const end=calendarEvent('END',visit,'湖畔店',now)
  assert.equal(end.startTime,arrival.endTime)
  assert.equal(end.alarmOffset,600)
  assert.equal(calendarEvent('END',{...visit,status:'LEFT'},'',now),undefined)
})
test('日历授权取消不重复弹窗，可显式重试，重复刷新去重且续时按新截止更新',async()=>{
  const {service,wxApi,events}=fixture()
  await service.load()
  await service.toggle('calendar','END',true)
  const v={id:'3',status:'IN_STORE',authorizedEndAt:new Date(Date.now()+3600000).toISOString()}
  const add=wxApi.addPhoneCalendar
  wxApi.addPhoneCalendar=o=>{events.push(o);o.fail({errMsg:'addPhoneCalendar:fail cancel'})}
  assert.equal((await service.add('END',v)).saved,false)
  wxApi.addPhoneCalendar=add
  assert.equal((await service.add('END',v)).saved,false)
  await Promise.all([service.add('END',v,'',true),service.add('END',v,'',true)])
  assert.equal((await service.add('END',v)).saved,true)
  assert.equal(events.length,2)
  const renewed=await service.add('END',{...v,authorizedEndAt:new Date(Date.now()+7200000).toISOString()})
  assert.equal(renewed.changed,true)
  assert.equal(events.length,3)
})
