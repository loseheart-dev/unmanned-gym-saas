import { simulate } from './demo.mjs'
const base = (import.meta.env.VITE_API_BASE || '').replace(/\/$/,'')
export const demo = !base
const key = 'mono:'+ (base || 'demo')
export const token = () => uni.getStorageSync(key)
export function save(value) {
  if(value) uni.setStorageSync(key,value)
  else uni.removeStorageSync(key)
  retries.clear()
}
const retries = new Map()
export function request(path,data,method=data ? 'POST':'GET') {
  if(demo) return Promise.resolve().then(()=>simulate(path,data,method))
  const signature = method+path+JSON.stringify(data)
  const id = retries.get(signature) || Date.now()+'-'+Math.random().toString(36).slice(2)
  const auth = token()
  const header = {'Content-Type':'application/json'}
  if(auth) header.Authorization='Bearer '+auth
  if(method!=='GET') header['Idempotency-Key']=id
  return new Promise((resolve,reject)=>{
    uni.request({url:base+'/api/v1/app'+path,method,data,header,timeout:12000,
      success({statusCode,data:body}) {
        if(statusCode<500) retries.delete(signature)
        else if(method!=='GET') retries.set(signature,id)
        if(statusCode===401 && auth===token()) save('')
        if(statusCode>=200 && statusCode<300 && body?.code==='OK') resolve(body.data)
        else reject(new Error(body?.message || '请求失败 '+statusCode))
      },
      fail() {
        if(method!=='GET') retries.set(signature,id)
        reject(new Error('网络连接失败，请检查服务地址后重试'))
      }
    })
  })
}
