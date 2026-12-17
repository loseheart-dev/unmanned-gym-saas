// node build-device.mjs https://已配置的合法域名，输出到独立目录，保留 34975 调试包。
import {spawnSync} from 'node:child_process'
import {readFileSync,writeFileSync} from 'node:fs'
const address=new URL(process.argv[2])
if(address.protocol!=='https:'||address.href!==address.origin+'/'||address.username||address.password)
 throw Error('请指定小程序 HTTPS 服务域名')
const result=spawnSync(process.platform==='win32'?'npm.cmd':'npm',
 ['run','build','--','--outDir=dist/device/mp-weixin'],{
  stdio:'inherit',shell:process.platform==='win32',
  env:{...process.env,VITE_API_BASE:address.origin,VITE_MONO_LOCAL:'0',VITE_CAMERA_STUDIO:'1',VITE_MONO_ENTRANCES:''}
 })
process.exitCode=result.status??1
if(result.status===0){
 const path='dist/device/mp-weixin/project.config.json'
 const config=JSON.parse(readFileSync(path,'utf8'))
 config.setting.urlCheck=true
 writeFileSync(path,JSON.stringify(config,null,2)+'\n')
}
