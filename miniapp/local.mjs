// 仅在本机提供编译产物和会员 API，开发密钥不下发到 H5 或微信开发包。
import {createServer,request} from 'node:http'
import {createReadStream} from 'node:fs'
import {realpath,stat} from 'node:fs/promises'
import {resolve,extname,sep} from 'node:path'

const host='127.0.0.1', port=Number(process.env.MONO_PORT||process.env.MONO_LOCAL_PORT||5174)
const backend=Number(process.env.MONO_BACKEND_PORT||process.env.MONO_API_PORT||8080)
const key=process.env.DEV_AUTH_KEY
if(!key||key.length<32)throw Error('缺少本机登录配置')
const root=await realpath('dist/build/h5')
const content={'.html':'text/html;charset=utf-8','.js':'text/javascript;charset=utf-8','.css':'text/css;charset=utf-8','.png':'image/png','.jpg':'image/jpeg','.jpeg':'image/jpeg','.svg':'image/svg+xml','.webp':'image/webp','.json':'application/json','.woff2':'font/woff2','.ttf':'font/ttf'}
const server=createServer(async(req,res)=>{
  const end=status=>res.writeHead(status).end()
  const origin=req.headers.origin,local=host+':'+port
  if(req.headers.host!==local||(origin&&origin!=='http://'+local))return end(403)
  let url
  try{url=new URL(req.url,'http://'+local)}catch{return end(400)}
  if(url.host!==local||url.protocol!=='http:')return end(403)
  res.setHeader('Cache-Control','no-store')
  res.setHeader('X-Content-Type-Options','nosniff')
  if(req.url==='/member-session'){
    if(req.method!=='POST'||req.headers['x-mono-client']!=='member')return end(403)
    try{
      const r=await fetch('http://'+host+':'+backend+'/api/v1/dev/auth/customer-login',{
        method:'POST',headers:{'Content-Type':'application/json','X-Dev-Key':key},
        body:JSON.stringify({fixtureKey:'CUSTOMER_A'}),redirect:'error',signal:AbortSignal.timeout(8000)
      })
      const body=await r.text()
      res.writeHead(r.status,{'Content-Type':'application/json'}).end(body)
    }catch{end(502)}
    return
  }
  if(url.pathname.startsWith('/api/v1/app/')){
    const headers={host:host+':'+backend}
    for(const k of ['authorization','content-type','content-length','idempotency-key','x-request-id','if-match','accept']){
      if(req.headers[k])headers[k]=req.headers[k]
    }
    const proxy=request({host,port:backend,path:url.pathname+url.search,method:req.method,headers,timeout:15000},r=>{
      res.writeHead(r.statusCode,r.headers)
      r.on('error',()=>res.destroy()).pipe(res)
    })
    proxy.on('timeout',()=>proxy.destroy())
    proxy.on('error',()=>res.headersSent?res.destroy():end(502))
    req.on('aborted',()=>proxy.destroy()).pipe(proxy)
    return
  }
  if(req.method!=='GET'&&req.method!=='HEAD')return end(405)
  try{
    const name=decodeURIComponent(url.pathname==='/'?'/index.html':url.pathname)
    const file=await realpath(resolve(root,'.'+name))
    if(!file.startsWith(root+sep)||!(await stat(file)).isFile())return end(404)
    res.setHeader('Content-Type',content[extname(file)]||'application/octet-stream')
    if(req.method==='HEAD')return end(200)
    createReadStream(file).on('error',()=>res.destroy()).pipe(res)
  }catch{end(404)}
})
server.listen(port,host,()=>console.log('http://'+host+':'+port))
