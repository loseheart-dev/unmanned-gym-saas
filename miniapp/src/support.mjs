export function support(mode,context={}){
 const params=Object.entries(context).filter(([,x])=>x!=null&&x!=='').map(([k,v])=>k+'='+encodeURIComponent(v))
 uni.navigateTo({url:'/pages/support?mode='+mode+(params.length?'&'+params.join('&'):'')})
}
export const serviceTitles={FAULT:'故障反馈',APPEAL:'费用申诉',SOS:'现场求助',cases:'帮助与反馈',messages:'消息中心',detail:'处理进度'}
export const serviceStatus={OPEN:'待受理',PROCESSING:'处理中',RESOLVED:'已办结'}
