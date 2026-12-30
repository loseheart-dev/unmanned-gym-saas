import {hasLabel} from './labels.js'

// Keep the same columns even when a filter returns zero rows.
const order=['orderNo','storeName','startAt','endAt','status','baseAmountCent','benefitType','paymentChannel']
const revisions=['visitNo','version','previousCashDueCent','cashDueCent','deltaCent','reason','createdAt']
const credit=['occurredAt','orderId','scoreDelta','reason']
const lists={
 'reports/trends':['date','receiptCent','refundCent','netReceiptCent','payingOrderCount','averageOrderReceiptCent','visitCount'],
 'reports/device-health':['date','deviceId','onlineRate','coverageRate','offlineCount','openFailureCount','alarmCount'],
 'reports/traffic':['startAt','endAt','enteredCount','usedMinutes'],
 'audit-events':['occurredAt','eventType','targetType','targetId','actorType','adminId'],
 'review-tasks':['category','storeId','evidenceSummary','status','createdAt'],
 customers:['nickname','phoneMasked','totalSpendCent','creditScore','outstandingCent','blocked','bookingRestrictedUntil','inStoreVisitId'],
 'card-products':['name','cardType','priceCent','totalCount','validDays','status'],
 'member-cards':['purchaseNo','userId','cardType','remainingCount','purchaseAmountCent','validTo','status'],
 'member-cards/{cardId}/ledger':['createdAt','kind','countDelta','orderId','reason'],
 orders:order,'customers/{userId}/orders':order,
 visits:['visitNo','storeId','userId','status','entryAt','exitAt','reviewRequired'],
 payments:['paymentNo','kind','channel','amountCent','status','completedAt'],
 settlements:['visitNo','storeName','customerName','baseUsageCent','refundCent','cashDueCent','settledAt'],
 'settlement-revisions':revisions,
 'visits/{visitId}/settlement/revisions':['version','totalDueCent','reason','adminId','createdAt'],
 'merchant/credit-events':credit,'customers/{userId}/credit-events':credit,
 stores:['name','address','capacity','slotPriceCent','status'],
 'stores/{storeId}/slots':['startAt','endAt','priceCent','capacity','remaining','status'],
 devices:['name','storeId','deviceType','provider','onlineStatus','observedAt'],
 'device-events':['eventType','deviceId','provider','occurredAt','processingStatus','matchedOrderId'],
 'device-operations':['operationNo','storeId','deviceId','provider','action','status','acceptedAt'],
 'devices/{deviceId}/persons':['userId','providerPersonId','createdAt'],
 'access-credentials':['deviceId','provider','userId','credentialType','observedStatus','lastError'],
 staff:['username','role','permissions','status','createdAt']
}
lists['customers/{userId}/visits']=lists.visits

export function columnsFor(path,rows){
 const fields=lists[path]
 if(fields)return fields
 const keys=new Set((rows||[]).flatMap(row=>Object.keys(row)))
 if(!keys.size)return ['id','status','createdAt']
 return [...keys].filter(k=>hasLabel(k)&&!['merchantId','provider'].includes(k)&&!/password/i.test(k))
}
