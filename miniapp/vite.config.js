import { defineConfig, loadEnv } from 'vite'
import uni from '@dcloudio/vite-plugin-uni'

export default defineConfig(({mode})=>{
  const env=loadEnv(mode,process.cwd(),'VITE_')
  // 小程序构建不会自动保留 import.meta.env 中的自定义变量，只注入客户端公开配置。
  const names=['VITE_CAMERA_STUDIO','VITE_API_BASE','VITE_MONO_LOCAL','VITE_MONO_ENTRANCES','VITE_PHONE_BINDING','VITE_MONO_STUDIO']
  if(env.VITE_API_BASE?.startsWith('https://')){
    const remote=new URL(env.VITE_API_BASE)
    if(remote.origin!==env.VITE_API_BASE.replace(/\/$/,'')||remote.username||remote.password)throw Error('请配置 HTTPS 服务域名')
    env.VITE_MONO_LOCAL='0'
    env.VITE_MONO_ENTRANCES=''
  }
  const define=Object.fromEntries(names.map(name=>['__'+name+'__',JSON.stringify(env[name]||'')]))
  return { plugins:[uni()],define }
})
