// The signature covers the original JSON string. Send it to the server without reserialization.
function invoke(api, method, input = {}) {
  return new Promise((resolve, reject) => api[method]({...input, success:resolve, fail:reject}))
}

export async function enrolledMode(api) {
  if (!api?.startSoterAuthentication) return ''
  const supported = await invoke(api, 'checkIsSupportSoterAuthentication').catch(() => null)
  for (const mode of ['facial', 'fingerPrint']) {
    if (!supported?.supportMode?.includes(mode)) continue
    const result = await invoke(api, 'checkIsSoterEnrolledInDevice', {checkAuthMode:mode}).catch(() => null)
    if (result?.isEnrolled) return mode
  }
  return ''
}

export async function authenticateDoor(api, mode, challenge) {
  if(!challenge)throw Error('认证请求已过期，请重新扫码')
  const result = await invoke(api, 'startSoterAuthentication', {
    requestAuthModes:[mode], authContent:'验证后申请预约入场',
    challenge
  }).catch(() => null)
  if (!result?.resultJSON || !result.resultJSONSignature) {
    throw Error('未完成本机认证，可重新验证或选择扫码开门')
  }
  return {resultJSON:result.resultJSON,resultJSONSignature:result.resultJSONSignature}
}
