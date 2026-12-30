import {label} from './labels.js'
import routes from './routes.json' with {type:'json'}
export const route=(p,m='get')=>routes.find(o=>o.p===p&&o.m===m)
export const uid=()=>crypto.randomUUID()
let token=''
let demo=false
// 只在本次登录内短暂保留可展示的列表。详情、通行凭证、账号和操作依据始终等服务端返回。
const reusable=new Set(['dashboard','stores','devices','reports/trends','reports/occupancy','review-tasks'])
const pending=new Map()
let recent=new Map(),session=0
function invalidate(){
 pending.clear()
 recent=new Map()
}
export function preview(on){demo=on;authenticate()}
export function authenticate(value=''){
 session++
 token=value
 invalidate()
}
export function readPanel(op,values,onCached){
 return call(op,values,undefined,undefined,onCached)
}
export async function call(op,values={},key,etag,onCached){
 if(demo)return {data:(await import('./demo.js')).sample(op,values)}
 const headers={},query=new URLSearchParams(),payload={}
 const current=session
 if(token)headers.Authorization='Bearer '+token
 let path=op.p
 for(const f of op.params){
  const n=f.name,v=values[n]
  if(f.in==='path'){
   if(n==='accountRef'?!/^[a-zA-Z0-9_-]+$/.test(v):!/^\d+$/.test(v))throw Error('缺少有效的资源编号 '+n)
   path=path.replace('{'+n+'}',v)
  }
  if(f.in==='query'&&v!=null&&v!=='')query.set(n,v)
  if(n==='Idempotency-Key')headers[n]=key||uid()
  if(n==='If-Match'){
   if(!etag)throw Error('未获取到配置版本，请刷新详情后重试')
   headers[n]=etag
  }
 }
 let body
 if(op.body){
  if(op.fields.some(f=>f.name==='file')){
   body=new FormData()
   body.append('file',values.file)
  }else{
   for(const f of op.fields){
    const v=values[f.name]
    if(v!==undefined&&v!==''&&v!==null)payload[f.name]=v
    else if(f.type?.includes('null')&&f.r)payload[f.name]=null
   }
   headers['Content-Type']='application/json'
   body=JSON.stringify(payload)
  }
 }
 const url='/api/v1/admin/'+path+(query.size?'?'+query:'')
 const options={method:op.m.toUpperCase(),headers,body,cache:'no-store'}
 const studio=path.startsWith('studio/')
 if(op.m!=='get'){
  const response=await send(url,options,current,op.p==='auth/login')
  // observe 是门禁的持续心跳，不能打断工单轮询或冲掉在途查询。
  if(!studio||!path.endsWith('/observe'))invalidate()
  return response
 }
 if(!token||studio||/^(me|access-credentials|device-operations|devices\/\d+)(\/|$)/.test(path))return send(url,options,current)
 const remember=reusable.has(op.p)
 const saved=remember&&recent.get(url)
 if(saved&&Date.now()-saved.at<15000)onCached?.(structuredClone(saved.value))
 if(!pending.has(url)){
  const cache=recent
  const task=send(url,options,current).then(value=>{
   if(pending.get(url)!==task)throw Error('数据已变更，请刷新')
   if(remember&&cache===recent){
    recent.delete(url)
    if(recent.size>=24)recent.delete(recent.keys().next().value)
    recent.set(url,{at:Date.now(),value})
   }
   return value
  }).finally(()=>{
   if(pending.get(url)===task)pending.delete(url)
  })
  pending.set(url,task)
 }
 // 同一响应可能同时用于可编辑表单和只读列表，不能共享可变对象。
 const value=await pending.get(url)
 if(current!==session)throw Error('登录状态已变更')
 return structuredClone(value)
}
async function send(url,options,current,signingIn=false){
 const response=await fetch(url,{...options,signal:AbortSignal.timeout(25000)}).catch(e=>{
  if(!signingIn)throw e
  throw Error(e.name==='TimeoutError'?'登录超时，请重试':'无法连接登录服务，请检查网络后重试')
 })
 if(current!==session)throw Error('登录状态已变更')
 if(!signingIn&&(response.status===401||response.status===403)){
  recent=new Map()
  if(response.status===401&&token)window.dispatchEvent(new Event('expired'))
 }
 const result=await response.json().catch(()=>({}))
 if(current!==session)throw Error('登录状态已变更')
 if(!response.ok||result.code!=='OK'){
  if(signingIn){
   // 登录失败与会话过期共用 401，不向未认证用户透露账号是否存在。
   const message={
    400:'请检查账号和密码的格式',
    401:'账号或密码错误，请重新输入',
    403:'此账号暂时无法登录，请联系管理员',
    429:'登录尝试过于频繁，请稍后再试'
   }[response.status]
   throw Error(message||'登录服务暂时不可用，请稍后重试')
  }
  const errors=result.fieldErrors?.map(e=>label(e.field?.split('.').pop())+' '+e.message).join('，')
  const message=[errors||result.message||'服务不可用 HTTP '+response.status,result.requestId].filter(Boolean).join(' · ')
  throw Object.assign(Error(message),{status:response.status})
 }
 return {data:result.data,etag:response.headers.get('etag')||result.data?.etag,accepted:response.status===202}
}

export async function desk(path,body,method=body?'POST':'GET',etag,key){
 const op={p:path,m:method.toLowerCase(),params:[],fields:[],body:!!body}
 if(method!=='GET')op.params.push({name:'Idempotency-Key'})
 if(etag)op.params.push({name:'If-Match'})
 op.fields=Object.keys(body||{}).map(name=>({name,r:true,type:'nullable'}))
 return (await call(op,body||{},key,etag)).data
}
export async function studioCall(store,action,values){
 if(!token||demo||!/^\d+$/.test(store))throw Error('请登录并选择门店')
 const fields=Object.keys(values||{}).map(name=>({name}))
 return (await call({p:'studio/'+store+'/'+action,m:values?'post':'get',params:[],fields,body:!!values},values)).data
}

// 媒体也使用当前登录凭据。避免把访问令牌放进 URL 或视频元素。
export async function studioMedia(store,resource,body){
 if(!token||demo||!/^\d+$/.test(store)||! /^(frame|clips(?:\/[\da-f-]+\.webm)?)$/.test(resource))throw Error('无效的录像请求')
 const current=session
 const headers={Authorization:'Bearer '+token}
 if(body)headers['Content-Type']=resource==='frame'?'image/jpeg':'video/webm'
 const response=await fetch('/api/v1/admin/studio/'+store+'/video/'+resource,{
  headers,method:body?'POST':'GET',body,redirect:'error',cache:'no-store',
  signal:AbortSignal.timeout(resource==='frame'?3500:15000)
 })
 if(current!==session)throw Error('登录状态已变更')
 if(response.status===401)window.dispatchEvent(new Event('expired'))
 if(!response.ok)throw Error(response.status===413?'录像分段过大':response.status===404?'录像或摄像头不可用':'媒体服务暂不可用')
 if(!body&&response.status!==204){
  const blob=await response.blob()
  if(current!==session)throw Error('登录状态已变更')
  return blob
 }
}

// 图片也经过商家代理。只向固定同源门店路径发送凭据，登录切换后丢弃在途响应。
export async function storePhoto(path,signal){
 if(!token||demo||!/^\/api\/v1\/app\/stores\/[1-9]\d{0,18}\/images\/[\w-]+\.(jpe?g|png|webp)$/i.test(path))throw Error('无效的门店照片')
 const current=session
 const response=await fetch(path,{
  headers:{Authorization:'Bearer '+token},mode:'same-origin',redirect:'error',cache:'no-store',
  signal:signal?AbortSignal.any([signal,AbortSignal.timeout(15000)]):AbortSignal.timeout(15000)
 })
 if(current!==session)throw Error('登录状态已变更')
 if(response.status===401)window.dispatchEvent(new Event('expired'))
 if(!response.ok||!/^image\/(jpeg|png|webp)(;|$)/i.test(response.headers.get('content-type')||''))throw Error('门店照片不可用')
 const blob=await response.blob()
 if(current!==session)throw Error('登录状态已变更')
 return blob
}
