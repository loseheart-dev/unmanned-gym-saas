// 只有明确还在执行的操作需要继续自动查。未知或不完整的回执留给用户核对。
export function awaitingReceipt(operation){
  return !operation.visitId&&['PENDING','RUNNING'].includes(operation.status)
}

export function failedReason(operation){
  const message=typeof operation.message==='string'?operation.message.trim():''
  return message||'门锁未能打开'
}

export function entryStage({entry,checkCurrent,pauseReason,opening,pending,issue,operation,canConfirm}){
  if(!entry.allowed&&!checkCurrent){
    return {kind:'blocked',title:pauseReason?entry.note+'，'+pauseReason:entry.note}
  }
  if(canConfirm)return {kind:'success',title:'门已打开'}
  if(opening)return {kind:'opening',title:'正在开门'}
  if(pending){
    const failed=operation.status==='FAILED'
    return {kind:failed?'failure':'verify',title:issue?.note||(failed?failedReason(operation):'开门结果待确认'),
      action:pending.id?'查询开门结果':'核对入场状态'}
  }
  if(issue)return {kind:'failure',title:issue.note,action:issue.action}
  return {kind:'scan'}
}

// 页面返回、轮询或网络恢复可能再次读到同一回执，轻震只随第一次成功触发。
let lastOpened
export function signalOpenOnce(operation,feedback){
  if(lastOpened===operation.id)return
  lastOpened=operation.id
  feedback()
}
