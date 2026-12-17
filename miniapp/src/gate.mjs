// 不从二维码接收地址、用户或订单，只把设备码交给当前登录的服务端。
export async function resolveGate(request, raw, expectedStore) {
  const scanCode = String(raw || '').trim()
  if (!/^[A-Za-z0-9_-]{8,64}$/.test(scanCode)) throw Error('请扫描门店入口码')
  const point = await request('/access-points/' + scanCode)
  if (expectedStore && point.storeId !== expectedStore) throw Error('该入口与预约门店不符')
  if (!point.supportsRemoteOpen || point.onlineStatus !== 'ONLINE') throw Error('入口暂不可用，请联系门店')
  if (!point.orderId) throw Error(point.storeName + '当前没有可入场的预约，请核对预约时段')
  return {...point, scanCode}
}

export function confirmedOpen(op) {
  return op.status === 'SUCCEEDED' && !!op.executedAt && !!op.receivedAt && op.canConfirmEntry === true
}
