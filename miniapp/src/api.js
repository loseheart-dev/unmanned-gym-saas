import {networkMessage} from './network.mjs'
// #ifdef H5
import { simulate } from './demo.mjs'
// #endif
// 未指定服务器的微信开发包也走微信授权；独立的 H5 设计稿才使用场景数据。
let defaultBase=''
// #ifdef MP-WEIXIN
defaultBase='http://127.0.0.1:8080'
// #endif
export const base = (__VITE_API_BASE__ || defaultBase).replace(/\/$/,'')
export const demo = !base
export const localMember = /^http:\/\/127\.0\.0\.1:\d{4,5}$/.test(base) && __VITE_MONO_LOCAL__==='1'
export function localLogin(){
  if(!localMember) throw Error('当前登录方式不可用')
  return new Promise((resolve,reject)=>uni.request({
    url:base+'/member-session',method:'POST',timeout:10000,header:{'X-Mono-Client':'member'},
    success({data}){if(data?.data?.accessToken)resolve(data.data)
      else reject(Error(data?.message||'登录服务暂不可用'))},
    fail(){reject(Error('暂时无法连接登录服务'))}
  }))
}
let key = 'mono:'+ (base || 'demo')
// #ifdef MP-WEIXIN
// 旧版调试包可能缓存了模拟会员令牌，微信登录独立使用新的会话键。
key = (localMember?'mono:preview:':'mono:wechat:')+base
// #endif
export const token = () => uni.getStorageSync(key)
export function save(value) {
  if(value) uni.setStorageSync(key,value)
  else uni.removeStorageSync(key)
  retries.clear()
}
const retries = new Map()
export function request(path,data,method=data ? 'POST':'GET') {
  // #ifdef H5
  if(demo) return Promise.resolve().then(()=>simulate(path,data,method))
  // #endif
  const signature = method+path+JSON.stringify(data)
  const id = retries.get(signature) || Date.now()+'-'+Math.random().toString(36).slice(2)
  const auth = token()
  const header = {'Content-Type':'application/json'}
  if(auth) header.Authorization='Bearer '+auth
  if(method!=='GET'&&!path.endsWith('/secret')&&!path.endsWith('/studio-password')) header['Idempotency-Key']=id
  return new Promise((resolve,reject)=>{
    uni.request({url:base+'/api/v1/app'+path,method,data,header,timeout:12000,
      success({statusCode,data:body}) {
        if(statusCode<500) retries.delete(signature)
        else if(header['Idempotency-Key']) retries.set(signature,id)
        if(statusCode===401 && auth===token()) save('')
        if(statusCode>=200 && statusCode<300 && body?.code==='OK') resolve(body.data)
        else if(path.startsWith('/access-points/')&&statusCode===404)reject(Error('入口码无效，请扫描门店二维码'))
        else if(path.endsWith('/open-requests')){
          const message=statusCode===404?'入口码无效，请扫描门店二维码':'暂时无法入场，请核对预约时段和门店状态'
          reject(Object.assign(Error(message),{statusCode,code:body?.code}))
        }
        else if(path==='/auth/wechat-login')reject(Error(statusCode===401?'微信授权已失效，请重新登录':'微信登录暂不可用，请稍后重试'))
        else reject(Object.assign(new Error(path.endsWith('/studio-password')&&statusCode===404?'临时密码尚未生效或已使用，可扫码入场':path.endsWith('/secret')&&statusCode===404?'当前服务未提供临时密码，请扫码入场':body?.message || '请求失败 '+statusCode),{statusCode}))
      },
      fail(err) {
        if(header['Idempotency-Key']) retries.set(signature,id)
        reject(new Error(networkMessage(err?.errMsg)))
      }
    })
  })
}
