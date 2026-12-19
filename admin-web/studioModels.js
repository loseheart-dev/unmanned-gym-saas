import {createHash} from 'node:crypto'
import {readFileSync} from 'node:fs'

export function studioModels() {
  const read=ext=>readFileSync(new URL('./node_modules/@vladmandic/human/models/movenet-lightning.'+ext,import.meta.url))
  const weights=read('bin'),json=read('json')
  // 模型清单与权重一起换版本，旧标签页也只会请求同一版本的文件。
  const hash=createHash('sha256').update(json).update(weights).digest('hex').slice(0,16)
  const base='movenet-lightning-'+hash
  const manifest=JSON.parse(json)
  manifest.weightsManifest[0].paths=[base+'.bin']
  const files=new Map([
    ['/camera-models/'+base+'.json',JSON.stringify(manifest)],
    ['/camera-models/'+base+'.bin',weights]
  ])
  return {
    name:'studio-models',
    config(){return {define:{__MONO_BODY_MODEL__:JSON.stringify(base+'.json')}}},
    configureServer(server){
      server.middlewares.use((req,res,next)=>{
        const path=req.url.split('?')[0]
        if(!files.has(path))return next()
        res.setHeader('Content-Type',path.endsWith('.json')?'application/json':'application/octet-stream')
        res.end(files.get(path))
      })
    },
    generateBundle(){
      for(const [name,source] of files)this.emitFile({type:'asset',fileName:name.slice(1),source})
    }
  }
}
