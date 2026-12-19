import {existsSync} from 'node:fs'
import {resolve} from 'node:path'
import {studioModels} from './studioModels.js'
import {cacheControl,privateCache} from './staticPolicy.mjs'
import vue from '@vitejs/plugin-vue'
import {defineConfig} from 'vite'

const proxy={'/api/':{
 target:process.env.API_TARGET||'http://localhost:8080',changeOrigin:true,
 configure(server){
  server.on('proxyRes',reply=>{reply.headers['cache-control']=privateCache})
 }
}}
const staticCache={
 name:'mono-static-cache',
 configurePreviewServer(server){
  const root=resolve(server.config.root,server.config.build.outDir)
  // Vite preview 负责 gzip 和 ETag。仅给实际存在的哈希文件设置长缓存，避免缓存 SPA 回退页。
  server.middlewares.use((req,res,next)=>{
   const path=req.url.split('?')[0]
   if(path==='/')req.url='/index.html'+req.url.slice(1)
   if(!path.startsWith('/api/'))res.setHeader('Vary','Accept-Encoding')
   const policy=cacheControl(path,200)
   if(policy==='no-cache'||path.startsWith('/api/')||existsSync(resolve(root,'.'+path))){
    res.setHeader('Cache-Control',policy)
   }
   next()
  })
 }
}
export default defineConfig({plugins:[vue(),studioModels(),staticCache],server:{proxy},preview:{proxy}})
