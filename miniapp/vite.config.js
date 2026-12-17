import { defineConfig, loadEnv } from 'vite'
import uni from '@dcloudio/vite-plugin-uni'

export default defineConfig(({mode})=>{
  const env=loadEnv(mode,process.cwd(),'VITE_')
  // 小程序构建不会自动保留 import.meta.env 中的自定义变量，只注入客户端公开配置。
  const names=['VITE_CAMERA_STUDIO','VITE_API_BASE','VITE_MONO_LOCAL','VITE_MONO_ENTRANCES','VITE_PHONE_BINDING','VITE_MONO_STUDIO']
  const define=Object.fromEntries(names.map(name=>['__'+name+'__',JSON.stringify(env[name]||'')]))
  return { plugins:[uni()],define }
})
