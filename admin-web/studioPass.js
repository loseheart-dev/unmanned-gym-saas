export function passAction(pass){
 if(pass.state==='REVOKED'&&pass.canReissue===true)return 'reissue'
 if(['QUEUED','ISSUED','ACTIVE'].includes(pass.state))return 'revoke'
}
export function passReceipt(passes,pending){
 const pass=passes.find(p=>p.id===pending?.id)
 if(!pass)return ''
 if(pending.action==='revoke'&&pass.state==='REVOKED')return '门锁已确认撤销通行权限'
 if(pending.action==='reissue'&&pass.state==='ACTIVE')return '门锁已确认，新授权已生效'
 return ''
}
