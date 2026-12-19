// 仅按需启动。MONO_TLS_BIND 指定本机网卡，MONO_TLS_CERT / MONO_TLS_KEY 指向证书链与私钥。
// 直接连接 API 和商家静态站点，绝不转发本机会员预览或开发登录。
import {readFileSync} from 'node:fs'
import {request} from 'node:http'
import {createServer} from 'node:https'
import {staticHeaders,cacheControl,privateCache} from './staticPolicy.mjs'

const env=process.env
const bind=env.MONO_TLS_BIND||'127.0.0.1',port=Number(env.MONO_TLS_PORT||34976)
if(!env.MONO_TLS_CERT||!env.MONO_TLS_KEY)throw Error('请配置 MONO_TLS_CERT 和 MONO_TLS_KEY')
const server=createServer({cert:readFileSync(env.MONO_TLS_CERT),key:readFileSync(env.MONO_TLS_KEY)},(req,res)=>{
 res.setHeader('Cache-Control',privateCache)
 const path=req.url.split('?')[0]
 const api=/^\/api\/v1\/(admin|app)\/[a-zA-Z0-9_./-]+$/.test(path)
 const asset=/^\/(index\.html|(?:assets|camera-models)\/[a-zA-Z0-9_.-]+)?$/.test(path)
 if(path.includes('..')||path.includes('//')||(!api&&!(asset&&['GET','HEAD'].includes(req.method)))){
  res.writeHead(404).end()
  return
 }
 const headers={}
 for(const key of ['accept','content-type','content-length','if-match','idempotency-key','authorization']){
  if(req.headers[key]!==undefined)headers[key]=req.headers[key]
 }
 if(!api)for(const key of staticHeaders){
  if(req.headers[key]!==undefined)headers[key]=req.headers[key]
 }
 const target=api?Number(env.MONO_API_PORT||34973):Number(env.MONO_ADMIN_PORT||34974)
 const proxy=request({hostname:'127.0.0.1',port:target,path:req.url,method:req.method,headers},reply=>{
  reply.headers['cache-control']=cacheControl(path,reply.statusCode,reply.headers['content-type'])
  res.writeHead(reply.statusCode,{...reply.headers,'permissions-policy':'camera=(self), microphone=()','x-content-type-options':'nosniff'})
  reply.pipe(res)
 })
 proxy.setTimeout(30000,()=>proxy.destroy())
 proxy.on('error',()=>{if(!res.headersSent)res.writeHead(502);res.end()})
 res.on('close',()=>proxy.destroy())
 req.pipe(proxy)
})
server.listen(port,bind,()=>console.log('MONO HTTPS',bind,port))
