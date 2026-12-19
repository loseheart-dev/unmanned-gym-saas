import {stamp,dateKey,hm} from './time.mjs'

// 工单列表和交易时间由 SQL 输出 UTC，旧接口还可能返回无时区的数据库时间。
function instantOf(value, shanghaiJdbc=false) {
  if(value==null || value==='') return null
  let instant=value
  if(typeof value==='string'){
    const iso=value.trim().replace(' ','T').replace(/(\.\d{3})\d+/, '$1')
    instant=Date.parse(/(Z|[+-]\d\d:\d\d)$/.test(iso)?iso:iso+'Z')
    // 仅旧热点服务的 JDBC Timestamp 按上海时区读了 UTC 列，再由 Jackson 转成 +00:00。
    // 服务改用 UTC JVM 或显式输出 UTC 后，构建时移除 VITE_SUPPORT_JDBC_ZONE。
    if(shanghaiJdbc && iso.endsWith('+00:00')) instant+=8*3600000
  }
  return Number.isFinite(instant)?instant:null
}

export function supportTime(value,shanghaiJdbc=false){
  const instant=instantOf(value,shanghaiJdbc)
  return instant==null?'':stamp(new Date(instant))
}

// 只从服务端的业务事件编号跳转，门店自由撰写的通知正文不作为路由。
export function messageTarget(row){
  if(row.taskId)return {task:row.taskId,icon:'MessageCircle'}
  if(row.orderId||/^[bc]\d+$/.test(row.mid))return {order:row.orderId||row.mid.slice(1),icon:'CalendarCheck'}
  if(row.paymentId||/^r\d+$/.test(row.mid))return {payment:row.paymentId||row.mid.slice(1),icon:'CreditCard'}
  return {icon:'Megaphone'}
}

export function inboxRows(rows,now,shanghaiJdbc=false){
  const today=dateKey(now),yesterday=dateKey(now-86400000)
  let previous
  return rows.map(row=>{
    const instant=instantOf(row.stamp,shanghaiJdbc)
    const day=instant==null?'':dateKey(instant)
    const group=day===today?'今天':day===yesterday?'昨天':'更早'
    const time=!day?'':group==='更早'?Number(day.slice(5,7))+' 月 '+Number(day.slice(8))+' 日':hm(instant)
    const target=messageTarget(row)
    let title=row.title,body=row.content
    const booking=/^(?:MONO\s*·\s*)?(.+?) · (\d{2})月(\d{2})日 (.+)$/.exec(body)
    if(target.order&&title==='预约成功'&&booking){
      title=booking[1]+title
      // 通知只有月日，跨年时不推算没有返回的年份。
      const when=group==='今天'&&today.slice(5)===booking[2]+'-'+booking[3]?'今天':Number(booking[2])+' 月 '+Number(booking[3])+' 日'
      body=when+' '+booking[4]
    }
    const heading=group===previous?'':group
    previous=group
    return {...row,...target,time,heading,title,body}
  })
}
