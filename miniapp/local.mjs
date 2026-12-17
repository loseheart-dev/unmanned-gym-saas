// Loopback-only member preview. Only the server knows the development login key.
import {preview} from 'vite'
const host='127.0.0.1', port=Number(process.env.MONO_PORT||process.env.MONO_LOCAL_PORT||5174)
const target='http://127.0.0.1:'+Number(process.env.MONO_BACKEND_PORT||process.env.MONO_API_PORT||8080)
const key=process.env.DEV_AUTH_KEY
if(!key||key.length<32)throw Error('缺少本机登录配置')
const server=await preview({
  configFile:false,build:{outDir:'dist/build/h5'},
  preview:{host,port,strictPort:true,cors:false,proxy:{'/api/v1/app/':{target,changeOrigin:true}}},
  plugins:[{
    name:'local-customer',
    configurePreviewServer(server){
      server.middlewares.use(async(req,res,next)=>{
        const origin=req.headers.origin
        if(req.headers.host!==host+':'+port||(origin&&origin!=='http://'+host+':'+port)){
          res.writeHead(403).end()
          return
        }
        if(req.url!=='/member-session')return next()
        if(req.method!=='POST'||req.headers['x-mono-client']!=='member')return res.writeHead(403).end()
        try{
          const r=await fetch(target+'/api/v1/dev/auth/customer-login',{
            method:'POST',headers:{'Content-Type':'application/json','X-Dev-Key':key},
            body:JSON.stringify({fixtureKey:'CUSTOMER_A'}),redirect:'error',signal:AbortSignal.timeout(8000)
          })
          const body=await r.text()
          res.writeHead(r.status,{'Content-Type':'application/json','Cache-Control':'no-store'}).end(body)
        }catch{res.writeHead(502).end()}
      })
    }
  }]
})
server.printUrls()
