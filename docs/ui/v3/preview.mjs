import {createServer} from 'node:http'
import {readFile,stat} from 'node:fs/promises'
import {resolve,extname,sep} from 'node:path'
import {fileURLToPath} from 'node:url'
import {execFileSync} from 'node:child_process'

const here=fileURLToPath(new URL('.',import.meta.url))
const root=resolve(here,'../../..')
const web=resolve(root,'admin-web'), mini=resolve(root,'miniapp')
const env={...process.env,VITE_MONO_STUDIO:'1',VITE_API_BASE:''}
const build=(cwd,args)=>execFileSync('npm',['run',...args],{cwd,stdio:'inherit',env})
build(web,['build','--','--base=/web/','--outDir=node_modules/.cache/mono-studio'])
build(mini,['preview','--','--outDir=dist/studio'])
const types={'.js':'text/javascript','.html':'text/html','.css':'text/css','.jpg':'image/jpeg','.png':'image/png','.svg':'image/svg+xml','.woff2':'font/woff2'}
const port=Number(process.env.PORT||18736)
createServer(async(req,res)=>{
  try{
    let path=decodeURIComponent(new URL(req.url,'http://localhost').pathname)
    const admin=path.startsWith('/web/')
    const panel=path==='/studio/'
    const dir=admin?resolve(web,'node_modules/.cache/mono-studio'):panel?here:resolve(mini,'dist/studio')
    if(admin)path=path.slice(4)
    if(panel)path='/'
    if(path.endsWith('/'))path+='index.html'
    const file=resolve(dir,'.'+path)
    if(!file.startsWith(resolve(dir)+sep)||!(await stat(file)).isFile())throw Error()
    const data=await readFile(file)
    res.writeHead(200,{'Content-Type':types[extname(file)]||'application/octet-stream','Cache-Control':'no-store'})
    res.end(data)
  }catch{res.writeHead(404);res.end()}
}).listen(port,'127.0.0.1',()=>console.log('http://127.0.0.1:'+port+'/studio/'))
