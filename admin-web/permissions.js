export const groups = [
 ['门店与会员',['STORE_READ','STORE_CONTROL','CUSTOMER_READ','CARD_READ']],
 ['订单与财务',['ORDER_READ','VISIT_READ','FINANCE_READ']],
 ['设备与视频',['DEVICE_READ','DEVICE_CONTROL','VIDEO_READ','LIGHT_CONTROL']],
 ['异常复核',['REVIEW_READ','REVIEW_HANDLE']],
 ['报表与审计',['REPORT_READ','REPORT_REFRESH','AUDIT_READ']]
]
export const codes=groups.flatMap(([,items])=>items)
const common=new Set(['get me','post me/password','get merchant','post auth/logout'])

export function canAccess(user,op){
 if(!user||!op||op.pending||(user.demo&&op.m!=='get'))return false
 if(user.role==='ADMIN')return true
 if(user.role!=='OPERATOR')return false
 if(common.has(op.m+' '+op.p))return true
 // 未标注运营权限的接口默认仅管理员可用，包括人工取消预约。
 return op.access.match(/[A-Z]+_[A-Z_]+/g)?.some(code=>codes.includes(code)&&user.permissions?.includes(code))??false
}
export function changes(before,after){
 const effective=account=>account?.role==='ADMIN'?codes:account?.permissions||[]
 const current=effective(before),next=effective(after)
 return {added:next.filter(x=>!current.includes(x)),removed:current.filter(x=>!next.includes(x))}
}

// 这里只提示进入对应后台页面需要的权限，不擅自扩大授权。
const prerequisites={STORE_CONTROL:['STORE_READ'],REVIEW_HANDLE:['REVIEW_READ'],REPORT_REFRESH:['REPORT_READ'],
 DEVICE_CONTROL:['DEVICE_READ'],VIDEO_READ:['DEVICE_READ'],LIGHT_CONTROL:['STORE_READ','DEVICE_READ']}
export function missingViews(selected){
 return [...new Set(selected.flatMap(x=>prerequisites[x]||[]))].filter(x=>!selected.includes(x))
}
