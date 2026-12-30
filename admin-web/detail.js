import {hasLabel,show} from './labels.js'

const titles={
 'staff/{staffId}':'员工详情','customers/{userId}':'会员详情','orders/{orderId}':'订单详情',
 'visits/{visitId}':'到店详情','visits/{visitId}/settlement':'结算详情','payments/{paymentId}':'收付款详情',
 'review-tasks/{taskId}':'异常详情','member-cards/{cardId}':'会员卡详情','card-products/{productId}':'卡产品详情',
 'audit-events/{auditId}':'操作详情','devices/{deviceId}/persons':'关联人员','devices/{deviceId}/recording-segments':'录像时段',
 'customers/{userId}/orders':'预约订单','customers/{userId}/visits':'到店记录','customers/{userId}/credit-events':'信用流水',
 'member-cards/{cardId}/ledger':'权益流水','visits/{visitId}/settlement/revisions':'账单修订',
 'access-credentials/{credentialId}':'通行凭证详情'
}
export const drawerTitle=op=>op?(titles[op.p]||op.title):'记录详情'
const captions={
 '修改设备展示配置':'编辑设备','启停设备登记':'启停设备','主动刷新设备观察状态':'更新状态',
 '商家为有效订单申请开门':'申请开门','申请短期实时预览授权':'实时预览','申请指定消费时段回放授权':'录像回放',
 '调整员工角色权限':'独立授权','启停员工账号':'启停账号','重置员工密码':'重置密码',
 '商家处理故障取消':'故障取消','商家退还预约费':'退还预约费','后台人工取消预约':'普通取消',
 '冻结持有卡的新预约权益':'冻结预约','解除持有卡人工冻结':'解除冻结','提交结论并关闭待办':'提交结论',
 '设置或解除商家黑名单':'管理黑名单','提前解除信用预约限制':'解除预约限制'
}
export const caption=op=>op.m==='get'?drawerTitle(op):captions[op.title]||op.title
export function applicable(op,row){
 if(op.p==='reports/daily/refresh')return false
 if(op.p.startsWith('orders/{orderId}/')){
  if(op.p.endsWith('/refunds'))return row?.benefitType==='TIME_FEE'&&row.refundableCent>0&&['IN_USE','FINISHED','CANCELLED','NO_SHOW'].includes(row.status)
  if(op.p.endsWith('cancellation'))return ['PENDING_PAYMENT','RESERVED'].includes(row?.status)
 }
 if(op.p.startsWith('member-cards/{cardId}/')){
  if(op.p.endsWith('/freeze'))return row?.status==='ACTIVE'
  if(op.p.endsWith('/unfreeze'))return row?.status==='FROZEN'
  if(op.p.endsWith('/refund-decision'))return row?.status==='REFUND_PENDING'
  if(op.p.endsWith('/count-compensation'))return row?.cardType==='COUNT_CARD'&&['ACTIVE','FROZEN'].includes(row.status)&&row.remainingCount!=null&&row.remainingCount<row.totalCount
 }
 if(op.p.endsWith('/retry'))return row?.retryAllowed===true
 if(op.p==='device-operations/{operationId}/reconciliation')return ['UNKNOWN','FAILED'].includes(row?.status)
 if(op.p.startsWith('review-tasks/{taskId}/')){
  if(row?.status==='RESOLVED')return false
  if(op.p.endsWith('/processing'))return row?.status==='OPEN'
  if(/\/(settlement-decision|departure-confirmation)$/.test(op.p))return !!row?.visitId
 }
 if(!op.p.startsWith('devices/{deviceId}/'))return true
 const access=['ACCESS','LOCK'].includes(row?.deviceType)
 if(/\/(scan-code-rotation|open-requests)$/.test(op.p))return access&&row.direction==='ENTRY'
 if(/\/video\/|\/recording-segments$/.test(op.p))return false
 if(op.p.endsWith('/persons'))return access
 return true
}

const highlights={
 devices:['batteryPercent','observedAt'],stores:['capacity','slotPriceCent'],
 orders:['baseAmountCent','benefitType'],visits:['entryAt','exitAt','authorizedEndAt'],
 payments:['amountCent','kind'],customers:['totalSpendCent','creditScore','outstandingCent'],
 'card-products':['priceCent','validDays','totalCount'],'member-cards':['remainingCount','validTo'],
 'review-tasks':['storeId','createdAt'],'device-operations':['action','acceptedAt'],
 'device-events':['deviceId','occurredAt'],'audit-events':['actorType','occurredAt'],
 'merchant/credit':['creditScore','balanceCent'],settlements:['baseUsageCent','refundCent','remainingCent'],
 'reports/device-health':['onlineRate','coverageRate'],'reports/traffic':['enteredCount','usedMinutes']
}
const groups=[
 ['设备资料',['storeId','deviceType','direction','model','provider','channelNo','status']],
 ['门店资料',['address','is24h','openTime','closeTime','endsNextDay','admissionPaused','pauseReason','description','images','latitude','longitude']],
 ['预约时段',['storeName','storeId','startAt','endAt','capacityHeld','confirmedAt','payDeadline','paymentChannel','refundableCent']],
 ['使用记录',['entryAt','exitAt','entrySource','exitSource','authorizedEndAt','reviewRequired','baseBilledMinutes','basePricingMode','baseQuoteAt']],
 ['费用明细',['basePaidCent','baseRefundedCent','baseRefundStatus','overtimeMinutes','overtimePriceCent','overtimeCapCent','overtimeAmountCent','adjustmentCent','totalDueCent','paidCent','refundDueCent']],
 ['处理记录',['reason','cancelReason','resolution','resolvedBy','resolvedAt','cancelStage','cancelRequestedAt','cancelledAt','errorMessage']],
 ['关联记录',['userId','orderId','visitId','paymentId','memberCardId','deviceId','matchedOrderId','targetType','targetId','adminId','lastOrderId','usedOrderIds']]
]
const present=v=>v!=null&&v!==''&&(!Array.isArray(v)||v.length>0)
const nested=v=>typeof v==='object'&&(!Array.isArray(v)||v.some(x=>x&&typeof x==='object'))
const privateKeys=['snapshotId','previewHash','environment']
export function layout(path,row){
 const kind=path.endsWith('/settlement')?'settlements':path.replace(/\/\{[^}]+\}$/,'')
 const keys=new Set(Object.keys(row).filter(k=>hasLabel(k)&&!privateKeys.includes(k)&&!/password/i.test(k)&&present(row[k])))
 if(row.storeName)keys.delete('storeId')
 keys.delete('paymentMode')
 if(row.cardType==='MONTH_CARD')for(const k of ['remainingCount','totalCount'])keys.delete(k)
 if(row.is24h)for(const k of ['openTime','closeTime','endsNextDay'])keys.delete(k)
 if(row.updatedAt===row.createdAt)keys.delete('updatedAt')
 if(row.cancelStage==='NONE')keys.delete('cancelStage')
 if(row.role)keys.delete('permissions')
 const take=items=>items.filter(k=>keys.delete(k))
 const title=takeFirst(['name','nickname','username','category','eventType','orderNo','visitNo','paymentNo','operationNo','purchaseNo','settlementNo','productName','date'])
 function takeFirst(items){return items.find(k=>keys.delete(k))}
 const badges=take(['provider','onlineStatus','status','processingStatus','role'])
 const metrics=take(highlights[kind]||[])
 const notes=take(['evidenceSummary','summary','resolution','reason','errorMessage','blockReason','pauseReason'])
   .filter(k=>k!=='summary'||(!row.evidenceSummary&&row.summary!==row[title]))
 const objects=take([...keys].filter(k=>nested(row[k])))
 const sections=[]
 function group(name,items){
  const fields=take(items)
  if(fields.length)sections.push({name,fields})
 }
 if(['devices','device-events'].includes(kind))group(...groups[0])
 if(kind==='stores'){
  group(...groups[1])
  group('通行与预约',['slotMinutes','entryGraceMinutes','exitGraceMinutes','noShowPenalty','noShowLimit'])
  group('离场与灯控',['inactivityMinutes','quietSeconds','lightOffDelaySeconds'])
 }
 if(kind==='orders')group(...groups[2])
 if(kind==='visits'||kind==='settlements')group(...groups[3])
 if(kind==='settlements'||kind==='stores')group(...groups[4])
 for(const pair of groups.slice(5))group(...pair)
 const ids=take([...keys].filter(k=>/^(id|version)$|Id$/.test(k)))
 group(({customers:'会员资料',staff:'账号资料','member-cards':'权益资料',payments:'支付信息'})[kind]||'基本信息',[...keys])
 if(ids.length&&!sections.length&&!metrics.length&&!title&&!badges.length&&!notes.length)sections.push({name:'基本信息',fields:ids.splice(0)})
 return {title,badges,metrics,notes,objects,sections,ids}
}

export function display(k,row,path,stores){
 const v=row[k]
 if(k==='status'&&row.admissionPaused&&v==='OPEN')return '暂停入场'
 if(k==='storeId')return stores.find(s=>String(s.id)===String(v))?.name||'门店 '+v
 if(k==='status'&&v==='OPEN'&&row.category)return '待处理'
 if(k==='status'&&v==='OPEN'&&path.startsWith('stores')&&!path.endsWith('/slots'))return '营业中'
 if(k==='status'&&v==='ACTIVE'&&(row.deviceType||row.role))return '已启用'
 if(k==='capacity')return v+' 人'
 if(k==='validDays')return v+' 天'
 if(k==='remainingCount'&&row.totalCount!=null)return v+' / '+row.totalCount+' 次'
 if(k==='openTime'||k==='closeTime')return v.slice(0,5)
 return show(k,v)
}
