// 外层代理只在已通过路径白名单的静态请求上转发协商头。业务与影像不接受条件命中。
export const staticHeaders=['accept-encoding','if-none-match','if-modified-since']
export const privateCache='private, no-store'
const hashed=/^\/(?:assets\/[\w.-]+-[\w-]{8}\.(?:js|css|woff2)|camera-models\/movenet-lightning-[a-f0-9]{16}\.(?:bin|json))$/
export function cacheControl(path,status,type=''){
 if(path.startsWith('/api/')||![200,206,304].includes(status))return privateCache
 if(hashed.test(path)&&!type.includes('text/html'))return 'public, max-age=31536000, immutable'
 return 'no-cache'
}
