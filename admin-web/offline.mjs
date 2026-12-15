import {build,createServer} from 'vite'
import fs from 'node:fs'
const server=await createServer({server:{host:'127.0.0.1',port:5190}})
await server.listen()
for(const path of ['','api.js','demo.js','App.vue']){
 const res=await fetch(server.resolvedUrls.local[0]+path)
 console.log(path,res.status,(await res.text()).length)
 if(!res.ok)throw Error(path)
}
const bundle=await build({build:{write:false,cssCodeSplit:false,rollupOptions:{output:{inlineDynamicImports:true,format:'iife'}}},plugins:[{name:'offline',enforce:'pre',transform(s,id){if(id.endsWith('/App.vue'))return s.replace('function clear(){','function clear(){location.reload();return;').replace('async function enter(){','onMounted(demoLogin)\nasync function enter(){demoLogin();return;')}}]})
const js=bundle.output.find(x=>x.type==='chunk').code
const css=bundle.output.find(x=>x.fileName.endsWith('.css')).source
fs.writeFileSync('preview.html','<!doctype html><html lang="zh-CN" class="dark"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>MONO · 离线预览</title><style>'+css+'</style><div id="app"></div><script>'+js.replace(/<\/script/gi,'<\\/script')+'</script></html>')
await server.close()
