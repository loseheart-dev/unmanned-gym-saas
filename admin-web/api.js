import {label} from './labels.js'
import routes from './routes.json' with {type:'json'}
export const route=(p,m='get')=>routes.find(o=>o.p===p&&o.m===m)
export const uid=()=>crypto.randomUUID()
let token=''
let demo=false
export function preview(on){demo=on}
export function authenticate(value=''){token=value}
export async function call(op,values={},key,etag){
 if(demo)return {data:(await import('./demo.js')).sample(op,values)}
 const headers={},query=new URLSearchParams(),payload={}
 const current=token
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
 const response=await fetch('/api/v1/admin/'+path+(query.size?'?'+query:''),{method:op.m.toUpperCase(),headers,body,cache:'no-store',signal:AbortSignal.timeout(25000)})
 if(current!==token)throw Error('登录状态已变更')
 if(response.status===401&&current)window.dispatchEvent(new Event('expired'))
 const result=await response.json().catch(()=>({}))
 if(!response.ok||result.code!=='OK'){
  const errors=result.fieldErrors?.map(e=>label(e.field?.split('.').pop())+' '+e.message).join('，')
  throw Error([errors||result.message||'服务不可用 HTTP '+response.status,result.requestId].filter(Boolean).join(' · '))
 }
 return {data:result.data,etag:response.headers.get('etag')||result.data?.etag,accepted:response.status===202}
}
