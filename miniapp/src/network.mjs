export function networkMessage(reason=''){
  if(/url not in domain list|domain (?:is )?not (?:in|configured|allowed)|不在.*合法域名|合法域名校验/i.test(reason))
    return '微信拦截了请求，请联系管理员核对 request 合法域名'
  if(/timeout|timed out|超时/i.test(reason))return '连接服务器超时，请切换网络后重试'
  if(/ssl|tls|certificate|证书/i.test(reason))return '安全连接失败，请联系管理员检查服务器证书'
  return '无法连接服务器，请检查网络后重试'
}
