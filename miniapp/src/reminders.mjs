export function reminderChoices({templates={},subscribed=[]}={}){
  return Object.entries(templates).filter(([,id])=>id&&!subscribed.includes(id))
}

// 微信要求在用户点击的同步调用栈内申请授权，不能先等网络请求。
export function askForReminders(wxApi,choices){
  const tmplIds=choices.map(([,id])=>id)
  return new Promise((resolve,reject)=>{
    wxApi.requestSubscribeMessage({
      tmplIds,
      success:result=>resolve(tmplIds.filter(id=>result[id]==='accept')),
      fail:reject
    })
  })
}

export function reminderTarget(query){
  const valid=id=>typeof id==='string'&&/^[1-9]\d{0,18}$/.test(id)
  if(valid(query.reminderOrder))return {view:'reservation',order:{id:query.reminderOrder}}
  if(valid(query.reminderVisit))return {view:'session',visit:{id:query.reminderVisit}}
}

export const timing={ENTRY:30,END:10}
const kinds=Object.keys(timing)

export function calendarEvent(kind,record,place,now=Date.now()){
  const entry=kind==='ENTRY'
  if(!record?.id||record.reviewRequired||record.status!==(entry?'RESERVED':'IN_STORE'))return
  const when=Date.parse(entry?record.startAt:record.authorizedEndAt)
  const lead=timing[kind]*60
  const startTime=Math.floor(when/1000)
  if(!(startTime-lead>now/1000))return
  const finish=Math.floor(Date.parse(record.endAt)/1000)
  return {
    title:entry?'MONO · 预约入场':'MONO · 训练结束',
    location:record.storeName||place||'MONO',
    startTime,endTime:entry&&finish>startTime?finish:startTime+60,
    alarm:true,alarmOffset:lead,
    description:entry?'如已取消预约，请删除此日程。':'如已续时或提前离场，请删除此日程。'
  }
}

// 连续预约只申请一组模板，首单提醒入场，末单对应最终通行截止。
export function reminderOrders(orders,choices){
  const groups=new Map()
  for(const [kind,id] of choices){
    const order=orders[kind==='ENTRY'?0:orders.length-1]
    if(!order?.id||order.reviewRequired||!['RESERVED','IN_USE'].includes(order.status))continue
    if(kind==='ENTRY'&&order.status!=='RESERVED')continue
    if(!groups.has(order.id))groups.set(order.id,[])
    groups.get(order.id).push(id)
  }
  return groups
}

export function reminderManager({wxApi,storage,request,token,base}){
  let session,setup,pending
  const key=id=>'mono:reminders:'+base+':'+id
  const active=()=>session&&session===token()&&setup
  const read=()=>{
    if(!active())return {}
    try{return storage.getStorageSync(key(setup.customerId))||{}}catch{return {}}
  }
  function write(data){
    if(!active())throw Error('登录已变更')
    storage.setStorageSync(key(setup.customerId),data)
  }
  async function load(refresh=false){
    const auth=token()
    if(!auth||!wxApi)return
    if(session!==auth){session=auth;setup=null;pending=null}
    if(pending)return pending
    if(setup&&!refresh&&!setup.offline)return setup
    const work=async()=>{
      let result
      try{result=await request('/reminders')}
      catch{
        if(auth!==token())return
        // 旧服务没有模板查询接口时，仍可按本人会员编号使用日历。
        const me=await request('/me').catch(()=>null)
        if(!me?.id)return
        result={customerId:me.id,templates:{},offline:true}
      }
      if(session!==auth||auth!==token()||!result?.customerId)return
      setup=result
      return result
    }
    pending=work().finally(()=>{if(session===auth)pending=null})
    return pending
  }
  function preferences(){
    const data=read()
    return {wechat:data.wechat||{},calendar:data.calendar||{}}
  }
  async function toggle(channel,kind,enabled){
    if(!active())throw Error('请刷新提醒设置')
    const auth=session
    const id=setup.templates[kind]
    if(enabled&&channel==='wechat'){
      if(!id||!wxApi.requestSubscribeMessage)throw Error('微信提醒暂不可用')
      const accepted=await askForReminders(wxApi,[[kind,id]])
      if(!accepted.includes(id))throw Error('未允许微信提醒')
    }
    if(auth!==token())return
    const data=read()
    data[channel]={...data[channel],[kind]:enabled}
    if(channel==='wechat'){
      // 开启开关时刚取得的一次授权供下一笔符合条件的预约使用。
      data.grants={...data.grants,[kind]:enabled?id:''}
    }
    write(data)
  }
  async function authorize(slot,renew,now=Date.now()){
    if(!active()||!wxApi.requestSubscribeMessage)return []
    const auth=session
    const data=read()
    const choices=reminderChoices(setup).filter(([kind])=>data.wechat?.[kind]&&
      (kind==='END'||(!renew&&Date.parse(slot.startAt)>now+timing.ENTRY*60000)))
    const missing=choices.filter(([kind,id])=>data.grants?.[kind]!==id)
    // 必须在确认点击时发起，支付或用卡请求完成后已离开用户点击栈。
    const granted=missing.length?await askForReminders(wxApi,missing).catch(()=>[]):[]
    if(session!==auth||token()!==auth)return []
    return choices.filter(([kind,id])=>data.grants?.[kind]===id||granted.includes(id))
  }
  async function bind(orders,chosen){
    if(!active()||!chosen.length)return 0
    const data=read()
    const targets=reminderOrders(orders,chosen)
    // 网络超时也不能把同一次授权分给另一个订单。
    for(const [kind,id] of chosen)if(data.grants?.[kind]===id)delete data.grants[kind]
    write(data)
    const results=await Promise.all([...targets].map(async ([orderId,accepted])=>{
      const saved=await request('/orders/'+orderId+'/reminders',{accepted})
      return accepted.filter(id=>saved.subscribed.includes(id)).length
    }))
    return results.reduce((n,count)=>n+count,0)
  }
  const eventKey=(kind,id)=>kind+':'+id
  function recorded(kind,id){
    const entry=read().events?.[eventKey(kind,id)]
    return entry?.time*1000>Date.now()?entry:null
  }
  const adding=new Map()
  async function add(kind,record,place,retry=false){
    if(!active()||!wxApi.addPhoneCalendar||!read().calendar?.[kind])return
    const event=calendarEvent(kind,record,place)
    if(!event)return
    const name=eventKey(kind,record.id)
    const id=key(setup.customerId)+':'+name
    if(adding.has(id))return adding.get(id)
    const prior=recorded(kind,record.id)
    if(prior?.time===event.startTime&&(prior.saved||!retry))return prior
    const auth=session
    const changed=!!prior?.saved||!!prior?.changed
    function remember(saved,issue){
      const result={time:event.startTime,saved,changed,issue}
      if(auth!==token()||session!==auth)return
      const data=read()
      const events=data.events||{}
      for(const k of Object.keys(events))if(events[k].time*1000<=Date.now())delete events[k]
      events[name]=result
      write({...data,events})
      return result
    }
    const job=new Promise((resolve,reject)=>wxApi.addPhoneCalendar({...event,success:resolve,fail:reject}))
      .then(()=>remember(true,''),e=>remember(false,calendarIssue(e)))
      .finally(()=>adding.delete(id))
    adding.set(id,job)
    return job
  }
  return {load,preferences,toggle,authorize,bind,recorded,add}
}

export function calendarIssue(error){
  const reason=error?.errMsg||''
  if(/cancel/i.test(reason))return '已取消添加'
  if(/privacy|隐私|errno.?112/i.test(reason)||error?.errno===112)return '小程序暂未开通日历权限'
  if(/auth|deny|denied|permission|权限/i.test(reason))return '请允许微信添加日历'
  return '日历未添加'
}
