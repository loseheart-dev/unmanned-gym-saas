import {readFileSync} from 'node:fs'
import {fileURLToPath} from 'node:url'

export function studioModels() {
  const files=new Map()
  for(const model of ['blazeface','facemesh','faceres','movenet-lightning']){
    for(const ext of ['bin','json']){
      const name=model+'.'+ext
      files.set('/camera-models/'+name,fileURLToPath(new URL('./node_modules/@vladmandic/human/models/'+name,import.meta.url)))
    }
  }
  return {
    name:'studio-models',
    configureServer(server){
      server.middlewares.use((req,res,next)=>{
        const file=files.get(req.url.split('?')[0])
        if(!file)return next()
        res.setHeader('Content-Type',file.endsWith('.json')?'application/json':'application/octet-stream')
        res.end(readFileSync(file))
      })
    },
    generateBundle(){
      for(const [name,path] of files)this.emitFile({type:'asset',fileName:name.slice(1),source:readFileSync(path)})
    }
  }
}
