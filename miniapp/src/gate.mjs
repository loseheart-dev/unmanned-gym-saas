// 不从二维码接收地址、用户或订单，只把设备码交给当前登录的服务端。
export async function resolveGate(request, raw, expectedStore) {
  const scanCode = String(raw || '').trim()
  if (!/^[A-Za-z0-9_-]{8,64}$/.test(scanCode)) throw Error('请扫描门店入口码')
  const point = await request('/access-points/' + scanCode)
  if (expectedStore && point.storeId !== expectedStore) throw Error('该入口与预约门店不符')
  if (!point.supportsRemoteOpen || point.onlineStatus !== 'ONLINE') throw Error('入口暂不可用，请联系门店')
  // 撤销授权也会返回在线设备和空订单，调用方须重新核对当前预约的 access。
  if (!point.orderId) throw Object.assign(Error((point.storeName||'门店') + '当前没有可入场的预约，请核对预约时段'),{checkAccess:true})
  return {...point, scanCode}
}

export function confirmedOpen(op) {
  return op.status === 'SUCCEEDED' && !!op.executedAt && !!op.receivedAt && op.canConfirmEntry === true
}

import {clock} from './time.mjs'

const reasons={
  ORDER_NOT_ACTIVE:'预约已失效',STORE_CLOSED:'门店已关闭',ADMISSION_PAUSED:'暂停入场',
  MERCHANT_DISABLED:'商家已停用',MERCHANT_BLOCKED:'当前账号无法入场',STORE_FULL:'门店已满员',
  ALREADY_IN_STORE:'已有进行中的训练',ENTRY_PROCESSING:'正在确认入场',ACCESS_PENDING:'等待门锁确认授权',
  ACCESS_REVOKED:'通行权限已撤销',DEVICE_OFFLINE:'门锁离线',ACCESS_UNAVAILABLE:'暂无可用的通行凭证'
}

export function entryStart(order,access){
  const provided=Date.parse(access?.accessStartsAt)
  if(Number.isFinite(provided))return provided
  const rule=order.ruleSnapshot
  const grace=rule?.version==='v1.0'?5:(rule?.entryGraceMinutes??5)
  return Date.parse(order.startAt)-grace*60000
}

export function gateState(order,access,now){
  const denied=(note,action='查看预约')=>({note,action,allowed:false})
  if(order.status!=='RESERVED')return denied('预约未生效')
  if(now>=Date.parse(order.endAt))return denied('入场时段已结束')
  if(access?.failed)return denied('无法获取入场资格','重新加载')
  if(!access||!order.id||access.orderId!==order.id)return denied('正在核对入场资格')
  const reason=access.unavailableReason
  if(['ACCESS_REVOKED','DEVICE_OFFLINE'].includes(reason)){
    const phone=access.servicePhone?.trim()
    return {...denied(reasons[reason]+'，请联系商家',phone?'联系商家':'帮助与反馈'),contact:true,phone}
  }
  if(reason&&reason!=='OUTSIDE_ACCESS_WINDOW')return denied(reasons[reason]||'暂不可入场',reason==='ADMISSION_PAUSED'?'查看详情':'查看预约')
  const remaining=entryStart(order,access)-now
  if(remaining>0)return denied('距可入场还有 '+clock(Math.ceil(remaining/1000)*1000))
  if(access.canRequestOpen===true&&!reason&&remaining<=0&&now<Date.parse(order.endAt))
    return {note:'可入场',action:'扫码开门',allowed:true}
  return denied(reason==='OUTSIDE_ACCESS_WINDOW'?'当前不在入场时段':'暂不可入场')
}

export function needsAccessRefresh(order,access,last,now){
  if(order.status!=='RESERVED')return false
  const start=entryStart(order,access),end=Date.parse(order.endAt)
  if(now>=end)return last<end
  if(now>=start&&last<start)return true
  const interval=access?.failed?10000:now<start?60000:access?.canRequestOpen?10000:4000
  return now-last>=interval
}

export function scanFailure(error,storeName='预约门店'){
  const message=error?.errMsg||error?.message||''
  if(error?.statusCode===403)return {note:'当前无权使用此入口，请核对通行资格',action:'重新扫码'}
  if(!error?.statusCode&&/cancel/i.test(message))return null
  if(!error?.statusCode&&/auth deny|auth denied|authorize|permission|auth setting|no camera|camera denied|system deny|权限|无权|未授权/i.test(message))
    return {note:'请在设置中允许使用相机，返回后再扫码',action:'去设置',settings:true}
  if(/门店不符/.test(message))
    return {note:'请扫'+storeName.replace(/^MONO\s*·\s*/i,'')+'入口的二维码',action:'重新扫码'}
  if(/网络|timeout|network/i.test(message)||error?.statusCode>=500)
    return {note:'连接失败，请检查网络后重试',action:'重新扫码'}
  if(/预约|暂不可用|10 MB/.test(message))return {note:message,action:'重新扫码'}
  return {note:'未识别到入口码，请对准门口二维码',action:'重新扫码'}
}

export function receiptMatches(result,booking,id){
  return !!result?.id && (!id||result.id===id) && result.orderId===booking.id && result.action==='OPEN'
}

export function mayRescan(result,now){
  if(result.visitId||result.autoEntryState==='REVIEW_REQUIRED')return false
  if(result.status==='FAILED')return result.retryAllowed===true
  // 过期的成功回执不可再消费。只有重新查询确认过期后才允许主动扫码。
  return result.status==='SUCCEEDED'&&!result.canConfirmEntry&&!!result.receivedAt&&!!result.executedAt&&
    Date.parse(result.confirmEntryExpiresAt)<=now
}

// 页面返回、进程重启或网络中断都不能把一次发出的开门请求变成新的扫码机会。
// 仅存订单与回执编号，不存入口码或令牌。空 id 表示响应丢失，此时只能核对在场状态。
export function openJournal(storage,base){
  const key='mono:open:'+base
  function read(){
    const items=storage.getStorageSync(key)||[]
    return items.filter(x=>x.end>Date.now())
  }
  function write(order,operationId){
    const items=read().filter(x=>x.orderId!==order.id)
    if(operationId!==null)items.push({orderId:order.id,end:Date.parse(order.endAt),id:operationId})
    storage.setStorageSync(key,items)
  }
  return {
    find:order=>read().find(x=>x.orderId===order?.id),
    begin(order){
      if(this.find(order)||!(Date.parse(order.endAt)>Date.now()))return false
      write(order,'')
      return true
    },
    remember(order,result){
      if(receiptMatches(result,order))write(order,mayRescan(result,Date.now())?null:result.id)
    },
    clear:order=>write(order,null)
  }
}

// 只用于开门 POST 本身的失败。回执查询失败不能释放已被受理的操作。
export function openRejected(error){
  const status=error?.statusCode
  return status===401||status===403||(status>=400&&status<500&&
    ['STATE_CONFLICT','VALIDATION_ERROR','NOT_FOUND','CAPABILITY_UNSUPPORTED'].includes(error.code))
}
