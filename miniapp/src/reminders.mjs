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
