<script setup>
import {support} from '../support.mjs'
import {selectRange,bundle} from '../experience.mjs'
const unread=ref(false),batchSize=ref(1)
import ProfileEditor from '../components/ProfileEditor.vue'
import MemberPass from '../components/MemberPass.vue'
import MemberLink from '../components/MemberLink.vue'
import {cardState,covers,trainingSummary} from '../member.mjs'
import ConfirmSheet from '../components/ConfirmSheet.vue'
import { venueInfo,extensionSlot,available,range,timerState,cancellation,benefit,chargeLabel,prepayment } from '../experience.mjs'
import { collect } from '../history.mjs'
import { enrolledMode, authenticateDoor } from '../soter.mjs'
import { ref, computed, watch } from 'vue'
import { onShow,onHide,onUnload,onPullDownRefresh } from '@dcloudio/uni-app'
import { base,request as api,token,save,demo,localMember,localLogin } from '../api'
import { dateKey,stamp,hm,money,clock } from '../time.mjs'

const tabIcons={today:'calendar',venues:'location',cards:'wallet',me:'person'}
const tabs={today:'今天',venues:'场馆',cards:'卡包',me:'我的'}
const titles={venue:'选时段',confirm:'确认预约',paid:'预约成功',cancel:'取消预约',door:'到场开门',session:'计时中',bill:'账单详情',shop:'购买会员卡',archive:'历史卡片',eligible:'适用门店',support:'帮助与反馈',bills:'训练记录',profile:'资料与隐私',orders:'我的预约',card:'会员卡详情',ledger:'流水明细'}
const labels={EMPTY:'已用完',UPCOMING:'未生效',PROCESSING:'处理中',PENDING_PAYMENT:'待支付',RESERVED:'已预约',IN_USE:'使用中',FINISHED:'已完成',CANCEL_PENDING:'取消中',CANCELLED:'已取消',NO_SHOW:'爽约',NO_SHOW_PENDING:'待核实',ACTIVE:'生效中',FROZEN:'已冻结',REFUNDED:'已退款',EXPIRED:'已过期',IN_STORE:'在场',LEFT:'已离场',SETTLED:'已结清',NOT_READY:'待结算',PENDING:'处理中',SUCCEEDED:'已成功',FAILED:'失败',PAYMENT_DUE:'待补缴',REFUND_PENDING:'退款中'}
const accessLabels={ORDER_NOT_ACTIVE:'预约已失效',STORE_CLOSED:'门店已关闭',ADMISSION_PAUSED:'暂停入场',MERCHANT_DISABLED:'商家已停用',MERCHANT_BLOCKED:'当前账号无法入场',OUTSIDE_ACCESS_WINDOW:'当前不在入场时段'}
const label=s=>labels[s]||accessLabels[s]||(/^[A-Z][A-Z_]+$/.test(s)?'状态待确认':s)
const coverFor=id=>id==='1'?'/static/store-daxuecheng.jpg':'/static/store-jiangnan.jpg'
const page=ref(token()?'today':'login'), busy=ref(false), error=ref(''), now=ref(Date.now())
const phoneMode=ref(false),phone=ref(''),sms=ref(''),challenge=ref(''),until=ref(0)
const wait=computed(()=>Math.max(0,Math.ceil((until.value-now.value)/1000)))
const stores=ref([]),store=ref({}),details=ref({}),slots=ref([]),day=ref(dateKey()),last=ref(''),slot=ref({})
const orders=ref([]),order=ref({}),visits=ref([]),visit=ref({}),bill=ref({}),op=ref({}),access=ref({})
const cards=ref([]),card=ref({}),wallet=ref({}),products=ref([]),channel=ref('MOCK'),merchant=ref('')
const rows=ref([]),source=ref(''),profile=ref({}),editor=ref(''),reason=ref(''),progress=ref('')
const next=computed(()=>orders.value.filter(o=>['RESERVED','PENDING_PAYMENT'].includes(o.status)&&Date.parse(o.endAt)>now.value).sort((a,b)=>Date.parse(a.startAt)-Date.parse(b.startAt))[0])
const current=computed(()=>visits.value.find(v=>v.status==='IN_STORE'))
const usable=computed(()=>cards.value.filter(c=>covers(c,store.value.merchantId,slot.value,now.value)&&(c.remainingCount==null||c.remainingCount>=(slot.value.slotIds?.length||1))))
const preferred=ref(null),refundOpen=ref(false),faceStatus=ref('')
const ledgerTitle=computed(()=>source.value==='/payments'?'交易记录':source.value==='/wallet/ledger'?'余额流水':'使用记录')
const month=computed(()=>dateKey(now.value).slice(0,7))
const initial=computed(()=>Array.from(profile.value.nickname?.trim()||'M')[0])
let checkedProfile=false
async function loadProfile(){
  profile.value=await api('/me')
  if(!checkedProfile && !demo && profile.value.needsProfile) editor.value='welcome'
  checkedProfile=true
}
function editProfile(){
  if(!busy.value) editor.value='edit'
}
function profileSaved(value,skipped){
  profile.value=value
  editor.value=''
  if(!skipped) notice('资料已保存')
}
function expired(){
  editor.value=''
  profile.value={}
  page.value='login'
  error.value='登录已过期，请重新登录'
}
const summary=computed(()=>trainingSummary(visits.value,month.value))
const lastMinutes=computed(()=>summary.value.latest?Math.round((Date.parse(summary.value.latest.exitAt)-Date.parse(summary.value.latest.entryAt))/60000):0)
const reservationStatus=computed(()=>{
  const pending=orders.value.filter(o=>o.status==='CANCEL_PENDING').length
  if(pending)return pending+' 笔取消中'
  const count=orders.value.filter(o=>o.status==='RESERVED'&&Date.parse(o.endAt)>now.value).length
  return count?count+' 个待使用':next.value?'待支付':''
})
const archived=c=>['CANCELLED','REFUNDED','EXPIRED','EMPTY'].includes(cardState(c,now.value))
const previous=computed(()=>cards.value.filter(archived))
const held=computed(()=>cards.value.filter(c=>!archived(c)).sort((a,b)=>
  Number(cardState(b,now.value)==='ACTIVE')-Number(cardState(a,now.value)==='ACTIVE')))
const branches=c=>stores.value.filter(s=>s.merchantId===c.merchantId)
const venues=computed(()=>page.value==='eligible'?branches(preferred.value):stores.value)
const branchNames=computed(()=>branches(card.value).map(s=>s.name).join('、'))
const origin=ref('cards'),cardOrigin=ref('cards')
function back(){
  const p=page.value
  const target=p==='confirm'&&extending.value?'session':p==='venue'&&preferred.value?'eligible':p==='eligible'?origin.value:
    p==='card'?cardOrigin.value:p==='ledger'&&source.value.startsWith('/member-cards/')?'card':parent[p]
  run(()=>show(target))
}
const photoIndex=ref(0),guideOpen=ref(false),extending=ref(false)
const info=computed(()=>venueInfo(details.value.description))
const photos=computed(()=>(details.value.images||[]).map(src=>src.startsWith('stores/')?
  base+'/api/v1/app/stores/'+store.value.id+'/images/'+src.split('/').pop():src))
function previewPhoto(src){uni.previewImage({current:src,urls:photos.value})}
const canNavigate=computed(()=>details.value.latitude!=null&&details.value.longitude!=null)
const renewal=computed(()=>extensionSlot(visit.value,slots.value,now.value,details.value.admissionPaused))
const days=computed(()=>Array.from({length:7},(_,i)=>dateKey(now.value+i*86400000)).filter(d=>!last.value||d<=last.value))
const merchants=computed(()=>stores.value.filter((s,i,a)=>a.findIndex(x=>x.merchantId===s.merchantId)===i))
const selected=ref([])
const chosen=computed(()=>bundle(slots.value,selected.value))
const upcoming=computed(()=>slots.value.filter(s=>Date.parse(s.startAt)>now.value))
const firstFree=computed(()=>upcoming.value.find(s=>available(s,now.value)))
const training=computed(()=>timerState((page.value==='today'?current.value:visit.value)?.authorizedEndAt,now.value))
const timeline=computed(()=>{
  const start=Date.parse(visit.value.entryAt), end=Date.parse(visit.value.authorizedEndAt)
  return end>start?Math.min(100,Math.max(0,(now.value-start)*100/(end-start))):0
})
const activeCard=computed(()=>cards.value.find(c=>c.id===channel.value))
const priceText=computed(()=>order.value.id?benefit(order.value):activeCard.value?(activeCard.value.cardType==='COUNT_CARD'?'扣 '+(slot.value.slotIds?.length||1)+' 次':'月卡覆盖'):money(slot.value.priceCent))
const mayCancel=o=>o.status==='PENDING_PAYMENT'||(o.status==='RESERVED'&&Date.parse(o.startAt)>now.value)
const countdown=o=>{
  const minutes=Math.ceil((Date.parse(o.startAt)-now.value)/60000)
  if(minutes>1440)return stamp(o.startAt)+' 起可入场'
  return (minutes>=60?Math.floor(minutes/60)+' 小时 ':'')+(minutes%60?minutes%60+' 分钟':'')+'后可入场'
}
const soon=o=>Date.parse(o.startAt)>now.value
function navigate(){
  const {latitude,longitude}=details.value
  if(latitude==null||longitude==null)return uni.setClipboardData({data:store.value.address})
  // #ifdef MP-WEIXIN
  uni.openLocation({latitude:Number(latitude),longitude:Number(longitude),name:store.value.name,address:store.value.address,
    fail:()=>notice('地图未打开，可复制下方地址')})
  // #endif
  // #ifdef H5
  window.open('https://uri.amap.com/navigation?to='+longitude+','+latitude+','+encodeURIComponent(store.value.name)+'&mode=walk&coordinate=gaode&callnative=1','_blank','noopener,noreferrer')
  // #endif
}
function chooseSlot(s){
  if(!available(s,Date.now())||details.value.admissionPaused)return
  selected.value=selectRange(slots.value,selected.value,s,Date.now())
}
function confirmSlot(s){
  if(!s||!available(s,Date.now())||details.value.admissionPaused)return notice('时段已不可约，请刷新')
  go('confirm',s)
}
const visitStore=v=>v.storeName||stores.value.find(s=>s.id===v.storeId)?.name||v.visitNo
const parent={shop:'cards',archive:'cards',eligible:'cards',support:'me',venue:'venues',confirm:'venue',paid:'today',cancel:'orders',door:'today',session:'today',bill:'bills',bills:'me',orders:'me',profile:'me',card:'cards',ledger:'cards'}
const sheet=ref()
const ask=(...args)=>sheet.value.ask(...args)
const notice=title=>uni.showToast({title,icon:'none'})
async function run(fn){
  if(busy.value) return
  busy.value=true
  error.value=''
  try {await fn()} catch(e){
    if(!token()) expired()
    error.value=e.message||e.errMsg||'操作未完成'
    uni.pageScrollTo({scrollTop:0,duration:0})
  } finally {busy.value=false}
}
const all=path=>collect(api,path)
let chosenProduct=null
function detail(p,id='',m=''){
  if(busy.value) return
  uni.navigateTo({url:'/pages/details?p='+p+'&id='+encodeURIComponent(id)+'&merchant='+encodeURIComponent(m),
    events:{choose:x=>{chosenProduct=x}}})
}
const phoneEnabled=__VITE_PHONE_BINDING__==='true'
function linkPhone(code){
  if(!code){notice('未获得手机号授权');return}
  run(async()=>{
    Object.assign(profile.value,await api('/me/phone-binding',{phoneCode:code}))
    notice('已绑定')
  })
}
const passwordCredential=computed(()=>access.value.credentials?.find(c=>
  c.credentialType==='TEMP_PASSWORD'&&c.observedStatus==='ACTIVE'&&c.generation===c.observedGeneration&&
  (demo||c.windows?.some(win=>Date.parse(win.validFrom)<=now.value&&Date.parse(win.validTo)>now.value))))
const password=ref('')
let clearTimer
function conceal(){
  clearTimeout(clearTimer)
  password.value=''
}
function reveal(){
  run(async()=>{
    const c=passwordCredential.value
    if((!c&&!studioEnabled)||!await ask('查看临时密码','请确认周围安全，密码将在 15 秒内自动隐藏。')) return
    const result=await api(c?'/access-credentials/'+c.id+'/secret':'/orders/'+order.value.id+'/studio-password',{})
    const ttl=Math.min(15000,Date.parse(result.validTo)-Date.now())
    if(page.value!=='door'||!visible||!(ttl>0)||!result.password) return
    password.value=result.password
    clearTimer=setTimeout(conceal,ttl)
  })
}
function changeDate(e){run(()=>loadSlots(e.detail.value))}
async function loadSlots(d){
  slots.value=[]
  selected.value=[]
  day.value=d
  const r=await api('/stores/'+store.value.id+'/slots?date='+d)
  last.value=r.lastBookableDate
  slots.value=r.items
}
async function catalog(id){
  merchant.value=id
  products.value=[]
  if(id) products.value=await all('/merchants/'+id+'/card-products')
}
async function show(p){
  conceal()
  if(!['eligible','venue','confirm'].includes(p))preferred.value=null
  page.value=p
  if(p==='me'||p==='profile'||(p==='today'&&!checkedProfile)) await loadProfile()
  if(tabs[p])unread.value=await api('/messages').then(rows=>rows.some(x=>x.unread)).catch(()=>false)
  uni.pageScrollTo({scrollTop:0,duration:0})
  if(['today','venues','cards'].includes(p)) stores.value=await all('/stores')
  if(p==='today'){
    ;[orders.value,visits.value]=await Promise.all([all('/orders'),all('/visits')])
    details.value={}
    store.value=stores.value.find(s=>s.id===(current.value||next.value)?.storeId)||stores.value[0]||{}
    slots.value=[]
    if(store.value.id&&!current.value){
      await Promise.all([loadSlots(dateKey()),api('/stores/'+store.value.id).then(r=>details.value=r)])
      const r=await api('/visits/current?storeId='+store.value.id)
      if(r.visit) visits.value.unshift(r.visit)
    }
  }
  if(p==='venue'){
    photoIndex.value=0
    guideOpen.value=false
    details.value={}
    slots.value=[]
    details.value=await api('/stores/'+store.value.id)
    await loadSlots(day.value<dateKey()?dateKey():day.value)
  }
  if(p==='confirm'||p==='cards'){
    ;[cards.value,wallet.value]=await Promise.all([all('/member-cards'),api('/wallet')])
    if(p==='confirm'&&preferred.value&&!order.value.id){
      if(usable.value.some(c=>c.id===preferred.value.id))channel.value=preferred.value.id
      else{
        await show('venue')
        notice('该卡无法覆盖此时段，请重新选择')
      }
    }
  }
  if(p==='shop')await catalog(merchant.value||stores.value[0]?.merchantId)
  if(p==='archive')cards.value=await all('/member-cards')
  if(p==='me'){
    faceStatus.value=''
    ;[orders.value,visits.value]=await Promise.all([all('/orders'),all('/visits')])
    const faces=await all('/face-profiles').catch(()=>null)
    if(faces)faceStatus.value=faces.some(f=>f.status==='ACTIVE'&&(!f.expiresAt||Date.parse(f.expiresAt)>Date.now()))?'已授权':'未授权'
  }
  if(p==='orders') orders.value=await all('/orders')
  if(p==='bills') visits.value=await all('/visits')
  if(p==='card'){
    refundOpen.value=false
    progress.value=''
    card.value=await api('/member-cards/'+card.value.id)
    if(card.value.refundRequestedAt||card.value.status==='REFUND_PENDING'){
      const r=await api('/member-cards/'+card.value.id+'/refund-request')
      progress.value=r.reviewTaskId?'审核中 · '+r.reviewTaskId:label(r.card.status)
    }
  }
  if(p==='ledger') rows.value=await all(source.value)
  if(['door','paid','cancel'].includes(p)){
    if(p!=='paid'||batchSize.value===1)order.value=await api('/orders/'+order.value.id)
    if(p==='door'&&order.value.status!=='RESERVED'){page.value='orders';orders.value=await all('/orders');return}
    if(p!=='cancel') access.value=await api('/orders/'+order.value.id+'/access')
  }
  if(p==='session'||p==='bill'){
    extending.value=false
    slots.value=[]
    const path='/visits/'+visit.value.id
    visit.value=await api(path)
    bill.value=await api(path+'/settlement')
    if(p==='session' && visit.value.exitAt) page.value='bill'
    const oid=visit.value.lastOrderId||visit.value.orderId
    order.value=oid?await api('/orders/'+oid):{}
    if(page.value==='session'&&Date.parse(visit.value.authorizedEndAt)>Date.now()){
      details.value=await api('/stores/'+visit.value.storeId)
      store.value=details.value.store
      await loadSlots(dateKey(visit.value.authorizedEndAt))
    }
  }
}
function go(p,item){
  run(async()=>{
    if(p==='venue'){store.value=item||store.value;day.value=dateKey();last.value=''}
    if(p==='confirm'){batchSize.value=1;extending.value=page.value==='session';cards.value=[];wallet.value={};slot.value=item;order.value={};channel.value='MOCK'}
    if(p==='cancel'||p==='door'){order.value=item;reason.value='';op.value={};access.value={}}
    if(p==='session'||p==='bill'){visit.value=item;bill.value={};order.value={}}
    if(p==='eligible'){origin.value=page.value;preferred.value=item}
    if(p==='card'){cardOrigin.value=page.value;card.value=item;reason.value=''}
    if(p==='ledger'){source.value=item;rows.value=[]}
    await show(p)
  })
}
// #ifdef H5
let firstPreview=true
async function previewScreen(){
  const {scenario}=await import('../scenarios.mjs')
  const name=new URLSearchParams(location.search).get('screen')||'today'
  const example=scenario(name,Date.now())
  uni.setStorageSync('mono-fixture-v1',example.data)
  save(name==='login'?'':'demo')
  store.value=(await all('/stores'))[0]
  order.value=example.order
  visit.value=example.data.visits[0]||{}
  if(['cases','messages','FAULT','SOS','APPEAL','detail'].includes(name)){
    await show('today')
    support(name,{storeId:1,...(name==='APPEAL'?{visitId:401}:name==='detail'?{id:1}:{})})
    return
  }
  if(name==='continuous'){
    day.value=dateKey(Date.now()+86400000)
    await show('venue')
    selected.value=slots.value.slice(7,9).map(x=>x.id)
    uni.pageScrollTo({scrollTop:350,duration:0})
    return
  }
  if(name==='confirm'){
    order.value={}
    details.value=await api('/stores/1')
    day.value=dateKey(Date.now()+86400000)
    await loadSlots(day.value)
    slot.value=slots.value[18]
  }
  await show(example.target)
}
// #endif
let timer
let visible=false
function stop(){cancelPair();visible=false;conceal();clearInterval(timer)}
onHide(stop)
onUnload(stop)
onShow(()=>{
  stop()
  visible=true
  now.value=Date.now()
  timer=setInterval(()=>now.value=Date.now(),1000)
  // #ifdef H5
  if(__VITE_MONO_STUDIO__==='1'&&demo&&firstPreview){
    firstPreview=false
    run(previewScreen)
    return
  }
  // #endif
  if(editor.value)return
  if(chosenProduct){const product=chosenProduct;chosenProduct=null;purchase(product);return}
  if(tabs[page.value]||page.value==='session') run(()=>show(page.value))
})
onPullDownRefresh(()=>editor.value?uni.stopPullDownRefresh():run(()=>show(page.value)).finally(()=>uni.stopPullDownRefresh()))
function sendCode(){
  run(async()=>{
    if(!/^1[3-9]\d{9}$/.test(phone.value)) throw Error('请输入 11 位手机号')
    const r=await api('/auth/phone-challenges',{phone:'+86'+phone.value})
    challenge.value=r.challengeId
    until.value=Date.now()+r.resendAfterSeconds*1000
    notice('验证码已发送')
  })
}
function login(member=false){
  run(async()=>{
    let result
    if(member&&localMember){
      result=await localLogin()
    }else if(phoneMode.value){
      if(!challenge.value||!/^\d{6}$/.test(sms.value)) throw Error('请获取并输入六位验证码')
      result=await api('/auth/phone-login',{challengeId:challenge.value,smsCode:sms.value})
    }else{
      const code=demo?'demo':(await uni.login({provider:'weixin'}).catch(()=>({}))).code
      if(!code) throw Error('微信授权未完成')
      result=await api('/auth/wechat-login',{code})
    }
    save(result.accessToken)
    profile.value={}
    checkedProfile=false
    sms.value=phone.value=challenge.value=''
    await show('today')
  })
}
function logout(){
  run(async()=>{
    if(!await ask('退出登录','此账号将在所有设备上退出登录。','退出登录')) return
    await api('/auth/logout',{})
    save('')
    uni.reLaunch({url:'/pages/index'})
  })
}
function bind(){
  run(async()=>{
    if(!profile.value.phoneVerified) return
    if(profile.value.phoneVerified && !await ask('解绑手机号','确认解除当前绑定？','确认解绑')) return
    Object.assign(profile.value,await api('/me/phone-binding',{},'DELETE'))
  })
}

function pay(pending){
  run(async()=>{
    const renew=!pending&&extending.value
    if(pending){
      if(!await ask('确认预约',pending.memberCardId?'将使用 '+benefit(pending):money(pending.baseAmountCent)+'，不会实际扣款。'))return
      order.value=pending
      channel.value='MOCK'
    }
    if(renew){
      const latest=await api('/visits/'+visit.value.id)
      if(latest.status!=='IN_STORE'||Date.parse(latest.authorizedEndAt)!==Date.parse(slot.value.startAt)||Date.parse(slot.value.startAt)<=Date.now()){
        await show('session')
        throw Error('训练时间已变更，请核对结束时间')
      }
    }
    if(!order.value.id){
      if(channel.value==='MOCK'&&!await ask(renew?'确认续时':'确认预约',priceText.value+'，不会实际扣款。'))return
      if(!available(slot.value,Date.now()))throw Error('时段已开始或不可约，请返回重新选择')
      if(!['WALLET','MOCK'].includes(channel.value)&&!usable.value.some(c=>c.id===channel.value)) throw Error('请重新选择支付方式')
      const c=usable.value.find(x=>x.id===channel.value)
      const data=c?{benefitType:c.cardType,memberCardId:c.id}:{benefitType:'TIME_FEE'}
      if(slot.value.slotIds?.length>1){
        if(channel.value!=='MOCK'&&!await ask('确认连续预约',slot.value.slotIds.length+' 个时段，'+priceText.value))return
        const result=await api('/orders/batch',{slotIds:slot.value.slotIds,...data,channel:c?'CARD':channel.value,expectedAmountCent:c?0:slot.value.priceCent})
        batchSize.value=result.items.length
        order.value={...result.items[0].order,endAt:result.items[result.items.length-1].order.endAt,baseAmountCent:c?0:slot.value.priceCent}
        await show('paid')
        return
      }
      order.value=await api('/orders',{slotId:slot.value.id,...data})
    }
    const o=order.value
    if(!pending&&!o.memberCardId&&o.baseAmountCent!==slot.value.priceCent){
      const accepted=await ask('预付金额已更新','订单预付金额为 '+money(o.baseAmountCent)+'，是否继续支付？')
      if(!accepted)return
    }
    const byCard=o.benefitType!=='TIME_FEE'
    const r=await api('/orders/'+o.id+(byCard?'/benefit-confirmation':'/mock-payment'),byCard?{}:{channel:channel.value})
    order.value=r.order
    if(renew){
      await show('session')
      if(page.value!=='session'||Date.parse(visit.value.authorizedEndAt)<Date.parse(slot.value.endAt)){
        throw Error('订单已确认，请核对本次训练的结束时间')
      }
      notice('已续时至 '+stamp(visit.value.authorizedEndAt))
    }else await show('paid')
  })
}
function cancel(){
  run(async()=>{
    if(!mayCancel(order.value))throw Error('已过自助取消时间，请联系门店')
    await api('/orders/'+order.value.id+'/cancellation',{reason:reason.value.trim()||'个人行程调整'})
    await show('orders')
  })
}
async function poll(){
  const id=op.value.id
  for(let i=0;i<10 && !op.value.canConfirmEntry && !op.value.retryAllowed && !op.value.visitId;i++){
    if(!id||page.value!=='door'||!visible)return
    await new Promise(resolve=>setTimeout(resolve,800))
    if(id!==op.value.id||page.value!=='door'||!visible)return
    const result=await api('/device-operations/'+id)
    if(id!==op.value.id||page.value!=='door'||!visible)return
    op.value=result
    if(['UNKNOWN','FAILED','SUPERSEDED'].includes(result.status)||result.autoEntryState==='REVIEW_REQUIRED')break
  }
  if(op.value.visitId&&page.value==='door'&&visible){
    visit.value={id:op.value.visitId}
    await show('session')
  }
}
const studioEnabled=__VITE_CAMERA_STUDIO__==='1'&&!demo
// #ifdef H5
import {readGate} from '../readGate.mjs'
// #endif
const mode=ref(''),pair=ref('')
let nativeAuth
// #ifdef MP-WEIXIN
nativeAuth=wx
// #endif
watch(page,async p=>{
  if(p!=='door') cancelPair()
  else mode.value=await enrolledMode(nativeAuth)
})
function cancelPair(){pair.value=''}
async function openFromFace(){
  if(!await ask('授权本次刷脸入场','在门禁端录入人脸，仅在该浏览器内存中比对，最长保存 3 分钟。匹配后自动开门并开始计时。'))return
  const id=order.value.id
  const path='/orders/'+id
  const {code}=await api(path+'/studio-pair',{})
  if(page.value!=='door'||id!==order.value.id||!visible)return
  pair.value=code
  try{
    while(pair.value===code){
      await new Promise(resolve=>setTimeout(resolve,1250))
      if(pair.value!==code)return
      const {scanCode}=await api(path+'/studio-result',{code})
      if(pair.value!==code)return
      if(!scanCode)continue
      op.value=await api(path+'/open-requests',{scanCode,startVisitOnSuccess:true})
      await poll()
      if(page.value==='door'&&!op.value.visitId)throw Error(op.value.message||'请查询开门结果')
      return
    }
  }finally{cancelPair()}
}
function scan(verify=false){
  run(async()=>{
    let imageCode
    // #ifdef H5
    if(verify==='image'){
      imageCode=await readGate()
      if(!imageCode)return
    }
    // #endif
    const scanCode=imageCode||(demo?'demo':localMember?JSON.parse(__VITE_MONO_ENTRANCES__||'{}')[order.value.storeId]:
      (await uni.scanCode({onlyFromCamera:true})).result.trim())
    if(!scanCode)throw Error('未找到该门店的入口，请联系门店')
    if(!/^[A-Za-z0-9_-]+$/.test(scanCode)) throw Error('请扫描门店入口码')
    const point=await api('/access-points/'+encodeURIComponent(scanCode))
    if(!demo && point.storeId!==order.value.storeId) throw Error('该入口与预约门店不符')
    const path='/orders/'+order.value.id
    if(verify===true){
      const {challenge}=await api(path+'/soter/challenge',{scanCode})
      const proof=await authenticateDoor(nativeAuth,mode.value,challenge)
      op.value=await api(path+'/soter/open',{scanCode,...proof})
    }else op.value=await api(path+'/open-requests',{scanCode})
    await poll()
  })
}
function enter(){
  run(async()=>{
    if(!op.value.canConfirmEntry) return
    visit.value=await api('/visits',{orderId:order.value.id,operationId:op.value.id})
    await show('session')
  })
}
function finish(){
  run(async()=>{
    if(!await ask('结束训练','请确认已经离场。结束后不能凭当前时段再次进入，其他未开始的预约仍然有效。')) return
    const r=await api('/visits/'+visit.value.id+'/finish',{})
    visit.value=r.visit
    bill.value=r.settlement||{}
    await show('bill')
  })
}
function settle(){
  run(async()=>{
    if(!await ask('确认补缴',money(bill.value.remainingCent)+'，仅更新账单，不会实际扣款。')) return
    await api('/visits/'+visit.value.id+'/mock-overtime-payment',{})
    await show('bill')
  })
}
function purchase(x){
  run(async()=>{
    if(!await ask(x.name,'创建购卡订单 · '+money(x.priceCent),'确认购卡')) return
    cardOrigin.value='cards'
    reason.value=''
    card.value=await api('/member-cards',{productId:x.id})
    await show('card')
  })
}
function cardAction(action){
  run(async()=>{
    const url='/member-cards/'+card.value.id+'/'
    let title=action==='mock-payment'?'确认支付':'取消购卡'
    let message=money(card.value.purchaseAmountCent)+(action==='mock-payment'?'，确认后会员卡生效，不会实际扣款。':'，取消后该订单无法恢复。')
    if(action==='refund-request'){
      const r=await api(url+'refund-eligibility')
      if(r.blockingOrderIds?.length) throw Error('请先处理关联预约')
      title='提交退卡申请'
      message=r.selfServiceAllowed?'最高可退 '+money(r.maxRefundCent):'该卡需转人工审核，确认提交申请？'
    }
    if(!await ask(title,message)) return
    await api(url+action,action==='mock-payment'?{}:{reason:reason.value.trim()||'个人计划调整'})
    await show('card')
  })
}
</script>

<template>
<view class="shell" :class="{login:page==='login'}">
  <view class="flex head" v-if="tabs[page]">
    <view class="brand"><text class="mark"/> MONO</view>
    <view class="flex"><text class="muted">{{stamp(now).slice(0,5).replace('-',' / ')}}</text><view role="button" aria-label="消息中心" class="bell" @tap="support('messages')"><uni-icons type="notification" color="#eee" :size="22"/><view v-if="unread" class="unread"/></view></view>
  </view>
  <view class="flex head" v-else-if="page!=='login'">
    <view class="back" @tap="back" aria-label="返回" role="button"><uni-icons type="back" color="#fafafa" :size="22"/></view>
    <text>{{page==='confirm'&&extending?'确认续时':page==='ledger'?ledgerTitle:titles[page]}}</text>
    <text class="muted" @tap="go('today')">首页</text>
  </view>
  <view v-if="error" class="warning" @tap="run(()=>show(page))">{{error}}　·　刷新页面</view>
  <view v-if="busy" class="loading"/>
  <template v-if="page==='login'">
    <view class="mark large"/>
    <view class="logo">MONO</view>
    <view class="rule"/>
    <template v-if="phoneMode">
      <input type="number" maxlength="11" v-model="phone" placeholder="手机号码" @input="challenge=''"/>
      <view class="flex">
        <input type="number" maxlength="6" v-model="sms" placeholder="短信验证码"/>
        <button class="small line" :disabled="wait>0" @tap="sendCode">{{wait?wait+' 秒':'获取验证码'}}</button>
      </view>
    </template>
    <!-- #ifdef MP-WEIXIN -->
    <button @tap="login()">{{phoneMode?'验证并登录':'微信一键登录'}}</button>
    <button v-if="localMember" class="line" @tap="login(true)">会员入口</button>
    <!-- #endif -->
    <!-- #ifdef H5 -->
    <button @tap="login(localMember)">{{demo||localMember?'进入场馆':phoneMode?'验证并登录':'微信一键登录'}}</button>
    <!-- #endif -->
    <button v-if="!demo&&!localMember" class="line" @tap="phoneMode=!phoneMode">{{phoneMode?'微信登录':'手机号登录'}}</button>
  </template>
  <template v-if="page==='today'">
    <view class="appointment">
    <template v-if="current">
      <view class="cap">{{store.name}} · {{training.title}}</view>
      <view class="hero" :class="{signal:training.urgent}">{{training.time}}</view>
      <view class="sub">{{stamp(current.authorizedEndAt)}} 结束</view>
      <view v-if="training.hint" class="warning">{{training.hint}}</view>
      <button @tap="go('session',current)">查看训练与结算</button>
    </template>
    <template v-else-if="next">
      <view class="cap">{{next.status==='PENDING_PAYMENT'?'待支付':'下一场'}}　{{stamp(next.startAt).slice(0,5)}}</view>
      <view class="hero time-range">{{hm(next.startAt)}}<text class="dim"> – {{dateKey(next.startAt)===dateKey(next.endAt)?'':'次日 '}}{{hm(next.endAt)}}</text></view>
      <view class="flex">
        <view>{{next.storeName}}<view class="signal sub">{{next.status==='PENDING_PAYMENT'?'请及时支付':soon(next)?countdown(next):'已到入场时间'}}</view></view>
        <button v-if="next.status==='RESERVED'&&(!soon(next)||demo)" class="small" @tap="go('door',next)">到店入场</button>
        <button v-else class="small" @tap="go('orders')">查看预约</button>
      </view>
      <view class="flex sub appointment-actions"><text v-if="mayCancel(next)" @tap="go('cancel',next)">取消预约</text><text @tap="go('orders')">全部预约 ›</text></view>
    </template>
    <template v-else>
      <view class="cap">今天 · 最近可约</view>
      <view class="big">{{firstFree&&!details.admissionPaused?range(firstFree.startAt,firstFree.endAt):'暂无预约'}}</view>
      <view class="sub">{{store.name||'暂无营业场馆'}}　{{firstFree&&!details.admissionPaused?money(firstFree.priceCent):''}}</view>
    </template>
    </view>
    <template v-if="store.id&&!current">
      <view class="rule"/>
      <view class="flex sub"><text>今天 · {{store.name}}</text><text v-if="store.estimatedOccupancy!=null">在场 {{store.estimatedOccupancy}} 人</text></view>
      <view class="rail">
        <view v-for="s in upcoming.slice(0,10)" :key="s.id" class="hour" :class="{off:!available(s,now)||details.admissionPaused}" @tap="confirmSlot(s)">
          <view class="bar"><view class="fill" :style="{height:(100*s.remaining/(s.capacity||1))+'%'}"/></view>
          <text>{{hm(s.startAt).slice(0,2)}}</text>
        </view>
      </view>
      <view class="muted">{{details.admissionPaused?'暂停入场':firstFree?'下一时段 '+hm(firstFree.startAt)+' 余 '+firstFree.remaining+' 位':'今日已约满'}}</view>
      <button @tap="go('venue',store)">查看场馆与排期</button>
    </template>
    <view class="rule"/>
    <view class="flex"><text class="cap">场馆</text><text class="sub" @tap="go('venues')">全部场馆 ›</text></view>
  </template>
  <template v-if="page==='venues'||page==='today'||page==='eligible'">
    <view v-if="preferred" class="title">{{preferred.productSnapshot?.name||preferred.productName}}</view>
    <view v-if="page==='venues'" class="big">{{stores.length}} 家场馆</view>
    <view v-for="s in venues" :key="s.id" class="row venue-row" @tap="go('venue',s)">
      <image v-if="(demo||localMember)&&['1','2'].includes(s.id)" class="thumb" mode="aspectFill" :src="coverFor(s.id)"/>
      <view class="grow">{{s.name}}<view class="muted">{{s.address}}</view></view>
      <view class="rate">{{money(s.slotPriceCent)}}<uni-icons type="forward" :size="15" color="#aaaab2"/></view>
    </view>
    <view v-if="!venues.length&&!busy&&!error" class="empty">暂无营业门店</view>
  </template>
  <template v-if="page==='venue'">
    <view class="poster">
      <swiper v-if="photos.length>1" class="cover" circular autoplay :interval="4500" @change="photoIndex=$event.detail.current">
        <swiper-item v-for="(src,i) in photos" :key="i"><image class="cover" mode="aspectFill" :src="src" @tap="previewPhoto(src)"/></swiper-item>
      </swiper>
      <image v-else-if="photos.length" class="cover" mode="aspectFill" :src="photos[0]" @tap="previewPhoto(photos[0])"/>
      <view v-if="photos.length>1" class="photo-count">{{photoIndex+1}} / {{photos.length}}</view>
      <view class="caption"><view class="big">{{store.name}}</view>{{details.is24h?'全天营业':details.openTime?details.openTime.slice(0,5)+' – '+details.closeTime.slice(0,5):''}}　{{money(store.slotPriceCent)}} / 时段</view>
    </view>
    <view class="flex">
      <view class="grow sub" selectable>{{store.address}}</view>
      <button class="small line" v-if="store.address||canNavigate" @tap="navigate">{{canNavigate?'导航':'复制地址'}}</button>
    </view>
    <view class="venue-info" v-if="info.intro">{{info.intro}}</view>
    <view class="amenity" v-if="info.facilities.length"><text class="muted">设施</text><view class="grow">{{info.facilities.join(' · ')}}</view></view>
    <view class="amenity" v-if="info.equipment.length"><text class="muted">器械</text><view class="grow">{{info.equipment.join(' · ')}}</view></view>
    <view v-if="info.guide" class="entry-guide">
      <view class="flex" role="button" :aria-expanded="guideOpen" @tap="guideOpen=!guideOpen">入场指引<uni-icons :type="guideOpen?'up':'down'" :size="16" color="#bbb"/></view>
      <view v-if="guideOpen" class="sub">{{info.guide}}</view>
    </view>
    <picker v-if="last" mode="date" :start="dateKey(now)" :end="last" :value="day" @change="changeDate">
      <view class="sub">{{day}} · 可约至 {{last}} ›</view>
    </picker>
    <view class="dates">
      <view class="date" v-for="(d,i) in days" :class="{chosen:d===day}" :key="d" @tap="run(()=>loadSlots(d))">{{i===0?'今天':d.slice(5).replace('-','/')}}</view>
    </view>
    <view v-if="details.admissionPaused" class="warning">{{details.pauseReason||'暂停入场'}}</view>
    <view v-if="!upcoming.length&&!busy&&!error" class="empty">当日无可约时段</view>
    <view v-if="upcoming.length" class="flex muted"><text>可连续选择相邻时段</text><text>余位 / 容量</text></view>
    <view class="grid">
      <view v-for="s in upcoming" :key="s.id" class="tile" :class="{off:!available(s,now)||details.admissionPaused,picked:selected.includes(s.id)}" @tap="chooseSlot(s)">
        <view>{{range(s.startAt,s.endAt)}}</view>
        <view class="flex muted"><text>{{money(s.priceCent)}}</text>{{details.admissionPaused?'暂停':!available(s,now)?(s.remaining?'不可约':'已满'):s.remaining+' / '+s.capacity}}</view>
      </view>
    </view>
    <view class="dock flex"><view class="grow">{{chosen?range(chosen.startAt,chosen.endAt):'请选择时段'}}<view class="muted">{{chosen?selected.length+' 段 · '+money(chosen.priceCent):day}}</view></view>
      <button class="small" :disabled="!chosen||!available(chosen,now)||details.admissionPaused" @tap="confirmSlot(chosen)">确认时段</button></view>
  </template>
  <template v-if="page==='confirm'">
    <view class="appointment booking">
      <view class="cap">{{store.name}} · {{day}}</view>
      <view class="big">{{range(slot.startAt,slot.endAt)}}</view>
    </view>
    <view class="sub">支付方式</view>
    <view v-if="!order.memberCardId">
      <view class="row option" @tap="channel='MOCK'">免扣款 <view class="radio" :class="{checked:channel==='MOCK'}"/></view>
      <view class="row option" @tap="channel='WALLET'">钱包 · {{money(wallet.balanceCent)}} <view class="radio" :class="{checked:channel==='WALLET'}"/></view>
    </view>
    <view v-for="c in usable" :key="c.id">
      <view v-if="!order.id||order.memberCardId===c.id" class="row option" @tap="channel=c.id">{{c.productSnapshot?.name||c.productName||'会员卡'}} · {{c.remainingCount==null?'月卡':c.remainingCount+' 次'}} <view class="radio" :class="{checked:channel===c.id}"/></view>
    </view>
    <view v-if="order.id" class="warning">待支付</view>
    <view class="row">超时费用 <text>{{money(details.overtimePriceCent)}} / 分钟</text></view>
    <view class="row">连续使用超时封顶 <text>{{money(details.overtimeCapCent)}}</text></view>
    <view class="sub">开始前未入场可全退。超时按分钟向上取整，会员卡不抵扣。</view>
    <view class="dock flex"><view>{{activeCard?'使用权益':channel==='WALLET'?'钱包扣款':'预约金额'}}<view class="title">{{priceText}}</view></view>
      <button class="small" :disabled="busy||(!order.id&&!available(slot,now))" @tap="pay()">{{activeCard?'确认用卡':channel==='WALLET'?'钱包支付':extending?'确认续时':'确认预约'}}</button></view>
    <button v-if="order.id" class="line" @tap="go('cancel',order)">取消待支付订单</button>
  </template>
  <template v-if="page==='paid'||page==='cancel'||page==='door'">
    <view class="cap" selectable>{{label(order.status)}} · {{order.orderNo}}</view>
    <view class="big">{{order.storeName}}</view>
    <view>{{stamp(order.startAt).slice(0,5)}}　{{range(order.startAt,order.endAt)}}</view>
    <view class="rule"/>
    <template v-if="page==='cancel'">
      <view class="sub">{{order.status==='PENDING_PAYMENT'?'未付款，取消后释放名额。':mayCancel(order)?'取消后将收回通行权限，再退款或返还卡权益。':'已过自助取消时间，如遇故障请联系门店。'}}</view>
      <input v-model="reason" maxlength="200" placeholder="取消原因（默认个人行程调整）"/>
      <button class="line" :disabled="busy||!mayCancel(order)" @tap="cancel">确认取消预约</button>
      <button @tap="go('today')">保留预约</button>
    </template>
    <template v-else-if="page==='paid'">
      <view class="title">{{batchSize>1?'已预约 '+batchSize+' 个连续时段':label(order.status)}}</view>
      <view class="row">预约权益 / 预付 <text>{{batchSize>1&&page==='paid'&&order.benefitType==='COUNT_CARD'?'扣 '+batchSize+' 次':benefit(order)}}</text></view>
      <view class="sub">{{stamp(order.startAt)}} 起可入场</view>
      <view class="sub">通行截止 {{stamp(access.authorizedEndAt)}}</view>
      <button v-if="order.status==='RESERVED'&&(!soon(order)||demo)" @tap="go('door',order)">到店入场</button>
      <button v-else @tap="go('orders')">我的预约</button>
      <button class="line" @tap="go('today')">返回今天</button>
    </template>
    <template v-else>
      <view v-if="soon(order)&&!demo" class="warning">{{stamp(order.startAt)}} 起可入场，请在预约时段内刷新。</view>
      <view v-if="passwordCredential||(studioEnabled&&access.canRequestOpen&&!pair&&!op.id)" class="block">
        <view v-if="password" class="title" @tap="conceal">{{password}}</view>
        <button v-else class="line" @tap="reveal">查看临时密码</button>
        <view class="muted" v-if="password">先输入 67# · 15 秒后隐藏</view>
      </view>
      <view class="ring" :class="{green:op.canConfirmEntry}">{{op.canConfirmEntry?'已响应':'到场'}}</view>
      <view v-if="op.message||op.status||access.unavailableReason" class="sub">{{op.message||label(op.status)||label(access.unavailableReason)||''}}</view>
      <view v-if="pair" class="block">
        <view class="title">{{pair}}</view>
        <view>在门禁端输入配对码，保持本页打开</view>
        <button class="line" @tap="cancelPair">取消配对</button>
      </view>
      <button v-else-if="op.canConfirmEntry" @tap="enter">我已入场，开始计时</button>
      <button v-else-if="op.id&&!op.retryAllowed" @tap="run(poll)">查询开门结果</button>
      <button v-else :disabled="!demo && !access.canRequestOpen" @tap="scan">{{demo?'确认到店':localMember?'申请开门':'扫码开门'}}</button>
      <template v-if="!pair&&!op.id&&access.canRequestOpen">
        <!-- #ifdef H5 -->
        <button v-if="localMember&&studioEnabled" class="line" :disabled="busy" @tap="scan('image')">识别入口码图片</button>
        <!-- #endif -->
        <button v-if="mode" class="line" :disabled="busy" @tap="scan(true)">扫码并验证{{mode==='facial'?'人脸':'指纹'}}</button>
        <button v-if="studioEnabled" class="line" :disabled="busy" @tap="run(openFromFace)">门禁刷脸入场</button>
      </template>
      <view class="row" @tap="support('FAULT',{orderId:order.id,storeId:order.storeId})">无法入场？<text class="signal">反馈故障 ›</text></view>
      <view class="row" @tap="support('SOS',{orderId:order.id,storeId:order.storeId})">现场求助 <text>›</text></view>
    </template>
  </template>
  <template v-if="page==='session'||page==='bill'">
    <view class="cap">{{order.storeName||visit.storeName||visit.visitNo}}</view>
    <template v-if="page==='session'">
      <view class="title">{{training.title}}</view>
      <view class="hero" :class="{signal:training.urgent}">{{training.time}}</view>
      <view class="meter"><view :style="{width:timeline+'%'}"/></view>
      <view class="flex muted"><text>{{hm(visit.entryAt)}} 入场</text><text>{{hm(visit.authorizedEndAt)}} 结束</text></view>
      <view v-if="training.hint" class="warning">{{training.hint}}</view>
      <view class="extend flex" v-if="!busy&&renewal.slot">
        <view class="grow"><view class="muted">下一时段 · {{money(renewal.slot.priceCent)}}</view>{{range(renewal.slot.startAt,renewal.slot.endAt)}}</view>
        <button class="small" @tap="confirmSlot(renewal.slot)">续时</button>
      </view>
      <view class="sub extend" v-else-if="!busy&&!error">{{renewal.reason}} · 请于 {{stamp(visit.authorizedEndAt)}} 前离场</view>
      <view class="row">已训练 <text>{{visit.entryAt?clock(now-Date.parse(visit.entryAt)):'—'}}</text></view>
      <view class="sub" v-if="bill.overtimePriceCent!=null">超时 {{money(bill.overtimePriceCent)}} / 分钟 · 封顶 {{money(bill.overtimeCapCent)}}</view>
      <view v-if="bill.isEstimate" class="muted">费用以离场结算为准</view>
    </template>
    <template v-else>
      <view class="title">{{bill.reviewRequired?'待复核':bill.isEstimate?'预估待补缴':bill.remainingCent>0?'待补缴':'本次结算'}}</view>
      <view class="big" v-if="!bill.reviewRequired">{{bill.remainingCent>0||bill.isEstimate?money(bill.remainingCent):bill.baseUsageCent!=null&&bill.totalDueCent!=null?money(bill.baseUsageCent+bill.totalDueCent):benefit(order)}}</view>
      <view class="sub">{{stamp(visit.entryAt)}} – {{stamp(visit.exitAt)}} · {{chargeLabel(bill)}}</view>
      <view class="row">训练时长 <text>{{visit.exitAt?clock(Date.parse(visit.exitAt)-Date.parse(visit.entryAt)):'—'}}</text></view>
      <view v-if="order.memberCardId" class="row">本单卡权益 <text>{{batchSize>1&&page==='paid'&&order.benefitType==='COUNT_CARD'?'扣 '+batchSize+' 次':benefit(order)}}</text></view>
    </template>
    <view v-if="page==='bill'" class="row">授权截止 <text>{{stamp(visit.authorizedEndAt)}}</text></view>
    <view v-if="bill.baseUsageCent!=null" class="row">{{bill.isEstimate?'预估使用费':'实际使用费'}} <text>{{money(bill.baseUsageCent)}}</text></view>
    <view class="row">预约预付 <text>{{money(prepayment(bill,order))}}</text></view>
    <view class="row">超时 {{bill.overtimeMinutes||0}} 分钟 <text>{{money(bill.overtimeAmountCent)}}</text></view>
    <view class="row" v-if="bill.refundCent>(bill.baseRefundedCent||0)">{{bill.isEstimate?'预计退还':'待退预付'}} <text>{{money(bill.refundCent-(bill.baseRefundedCent||0))}}</text></view>
    <view class="row" v-if="bill.baseRefundedCent">已退预付 <text>{{money(bill.baseRefundedCent)}}</text></view>
    <view class="row" v-if="bill.adjustmentCent">账单调整 <text>{{money(bill.adjustmentCent)}}</text></view>
    <view class="row">{{page==='session'?'预估待补缴':'待补缴'}} <text>{{money(bill.remainingCent)}}</text></view>
    <view class="sub">{{label(bill.status)}} {{bill.reviewRequired?'· 待复核':''}}</view>
    <view class="row" @tap="support('FAULT',{visitId:visit.id,storeId:visit.storeId})">设备或场地故障 <text>反馈 ›</text></view>
    <view v-if="page==='session'" class="row signal" @tap="support('SOS',{visitId:visit.id,storeId:visit.storeId})">现场求助 <text>›</text></view>
    <view v-else class="row" @tap="support('APPEAL',{visitId:visit.id,storeId:visit.storeId})">对账单有疑问？ <text>费用申诉 ›</text></view>
    <view v-if="page==='bill'" class="row" @tap="detail('versions',visit.id)">结算修订记录 <text>›</text></view>
    <view v-if="page==='session'" class="dock flex"><text class="sub" @tap="run(()=>show('session'))">刷新费用 ↻</text><button class="small" @tap="finish">结束锻炼并结算</button></view>
    <button v-else-if="bill.remainingCent>0&&!bill.isEstimate&&!bill.reviewRequired&&bill.status==='PAYMENT_DUE'" @tap="settle">确认补缴</button>
    <button v-else @tap="go('today')">回到今天</button>
  </template>
  <template v-if="page==='orders'">
    <view class="flex sub"><text>预约与退款进度</text><text @tap="run(()=>show('orders'))">刷新 ↻</text></view>
    <view v-for="o in orders" :key="o.id" class="block">
      <view class="flex">{{o.storeName}}<text class="signal">{{label(o.status)}}</text></view>
      <view class="sub">{{stamp(o.startAt).slice(0,5)}}　{{range(o.startAt,o.endAt)}} · {{benefit(o)}}</view>
      <view v-if="cancellation(o)" class="sub">{{cancellation(o)}}</view>
      <view v-if="o.status==='PENDING_PAYMENT'&&o.payDeadline" class="sub">支付截止 {{stamp(o.payDeadline)}}</view>
      <view class="flex">
        <text class="sub" @tap="support('FAULT',{orderId:o.id,storeId:o.storeId})">反馈问题</text>
        <button class="small line" v-if="mayCancel(o)" @tap="go('cancel',o)">取消预约</button>
        <button class="small" v-if="o.status==='PENDING_PAYMENT'" @tap="pay(o)">{{o.benefitType==='TIME_FEE'?'免扣款确认':'确认用卡'}}</button>
        <button class="small" v-if="o.status==='RESERVED'&&(!soon(o)||demo)" @tap="go('door',o)">到店入场</button>
      </view>
    </view>
    <view class="empty" v-if="!orders.length">暂无预约</view>
  </template>
  <template v-if="page==='bills'">
    <view class="row" v-for="v in visits" :key="v.id" @tap="go(v.exitAt?'bill':'session',v)">
      <view>{{visitStore(v)}}<view class="muted">{{stamp(v.entryAt)}} — {{hm(v.exitAt)}}</view></view>{{label(v.status)}} ›
    </view>
    <view class="empty" v-if="!visits.length">暂无到店记录</view>
  </template>
  <template v-if="page==='cards'||page==='archive'">
    <view class="flex" v-if="page==='cards'">
      <view class="big">我的卡</view>
      <text v-if="held.length" class="sub" role="button" @tap="go('shop')">＋ 购买会员卡</text>
    </view>
    <MemberPass v-for="c in (page==='cards'?held:previous)" :key="c.id" :card="c" :now="now"
      :status="label(cardState(c,now))" :merchant="branches(c)[0]?.merchantName" :stores="branches(c).length"
      @open="go('card',c)" @book="go('eligible',c)"/>
    <template v-if="page==='cards'">
      <view class="block" v-if="!held.length&&!busy&&!error">
        <view class="title">暂无在用会员卡</view>
        <button @tap="go('shop')">选购会员卡</button>
      </view>
      <MemberLink icon="wallet" title="钱包余额" :value="money(wallet.balanceCent)" @select="go('ledger','/wallet/ledger')"/>
      <MemberLink icon="list" title="交易记录" @select="go('ledger','/payments')"/>
      <MemberLink icon="reload" title="历史卡片" :value="previous.length+' 张'" @select="go('archive')"/>
    </template>
    <view v-else-if="!previous.length&&!busy" class="empty">暂无历史卡片</view>
  </template>
  <template v-if="page==='shop'">
    <view class="flex">
      <text v-for="m in merchants" :key="m.merchantId" :class="merchant===m.merchantId?'signal':'sub'" @tap="run(()=>catalog(m.merchantId))">{{m.merchantName}}</text>
    </view>
    <view class="row" v-for="x in products" :key="x.id" @tap="detail('product',x.id,merchant)">
      <view>{{x.name}}<view class="muted">有效期 {{x.validDays}} 天</view></view>{{money(x.priceCent)}} ＋
    </view>
    <view class="empty" v-if="!products.length">暂无在售卡</view>
  </template>
  <template v-if="page==='card'">
    <MemberPass :card="card" :now="now" :detail="true" :status="label(cardState(card,now))"
      :merchant="branches(card)[0]?.merchantName" :stores="branches(card).length" @book="go('eligible',card)"/>
    <view v-if="branches(card).length" class="sub">适用门店 · {{branchNames}}</view>
    <MemberLink icon="list" title="使用记录" @select="go('ledger','/member-cards/'+card.id+'/ledger')"/>
    <view class="row">购卡金额 <text>{{money(card.purchaseAmountCent)}}</text></view>
    <view v-if="progress" class="sub">退卡进度 · {{progress}}</view>
    <button v-if="card.status==='PENDING_PAYMENT'" @tap="cardAction('mock-payment')">确认支付</button>
    <view v-if="['ACTIVE','FROZEN'].includes(card.status)" class="row sub" role="button" @tap="refundOpen=!refundOpen">申请退卡 <text>{{refundOpen?'收起':'›'}}</text></view>
    <input v-if="card.status==='PENDING_PAYMENT'||refundOpen"  v-model="reason" placeholder="取消或退卡原因（选填）"/>
    <button class="line" v-if="card.status==='PENDING_PAYMENT'" @tap="cardAction('cancellation')">取消购卡</button>
    <button class="line" v-if="refundOpen" @tap="cardAction('refund-request')">查看退卡资格</button>
  </template>
  <template v-if="page==='ledger'">
    <view class="row" v-for="r in rows" :key="r.id" @tap="source==='/payments'&&detail('payment',r.id)">
      <view>{{r.reason||({RECEIPT:'支付',REFUND:'退款',BOOKING_DEBIT:'预约扣款',BOOKING_REFUND:'预约退款'})[r.kind]||r.kind||'权益变动'}}<view class="muted">{{stamp(r.createdAt||r.completedAt)}} {{label(r.status)}}</view></view>
      <text v-if="source==='/payments'">详情 ›</text>
      {{r.countDelta!=null?r.countDelta+' 次':money(r.deltaCent??r.amountCent)}}
    </view>
    <view class="empty" v-if="!rows.length">暂无流水</view>
  </template>
  <template v-if="page==='me'||page==='profile'">
    <view class="identity flex" role="button" aria-label="编辑头像和昵称" @tap="editProfile">
      <image v-if="profile.avatarData" class="monogram" mode="aspectFill" :src="profile.avatarData"/>
      <view v-else class="monogram">{{initial}}</view>
      <view class="grow"><view class="member-name">{{profile.nickname?.trim()||'MONO 会员'}}</view>
      <view class="sub">{{profile.phoneMasked||(profile.phoneVerified?'已绑定手机号':'未绑定手机号')}}</view></view>
      <uni-icons type="compose" color="#ccccd2" :size="24"/>
    </view>
    <template v-if="page==='me'">
      <view class="block activity">
        <view class="flex" role="button" @tap="go('bills')"><text>{{Number(month.slice(5))}} 月训练</text><text class="muted">全部记录 ›</text></view>
        <view class="metrics">
          <view><view>{{summary.count}}</view>到店次数</view>
          <view><view>{{summary.minutes}}</view>时长（分钟）</view>
          <view><view>{{summary.days}}</view>活跃天数</view>
        </view>
        <view class="recent flex" v-if="summary.latest" role="button" @tap="go('bill',summary.latest)">
          <image v-if="(demo||localMember)&&['1','2'].includes(summary.latest.storeId)" class="thumb" mode="aspectFill" :src="coverFor(summary.latest.storeId)"/>
          <view class="grow">{{visitStore(summary.latest)}}<view class="muted">最近训练 · {{stamp(summary.latest.entryAt)}}</view></view>
          <text>{{lastMinutes}} 分钟 ›</text>
        </view>
        <view v-else-if="!busy&&!error" class="recent flex" role="button" @tap="go('venues')"><text class="muted">暂无训练记录</text><text class="signal">去预约 ›</text></view>
      </view>
      <MemberLink icon="calendar" title="我的预约" :value="reservationStatus" @select="go('orders')"/>
      <MemberLink icon="wallet" title="消费账单" @select="detail('history')"/>
      <MemberLink icon="scan" title="人脸通行" :value="faceStatus" @select="detail('faces')"/>
      <MemberLink icon="shop" title="商家与信用" @select="detail('relations')"/>
      <MemberLink icon="notification" title="消息中心" @select="support('messages')"/>
      <MemberLink icon="help" title="帮助与反馈" @select="support('cases')"/>
      <MemberLink icon="phone" title="现场求助" @select="support('SOS',{storeId:current?.storeId})"/>
      <MemberLink icon="locked" title="资料与隐私" @select="go('profile')"/>
    </template>
    <template v-else>
      <button class="line" @tap="editProfile">编辑头像和昵称</button>
      <template v-if="demo||phoneEnabled||profile.phoneVerified">
        <button class="line" v-if="profile.phoneVerified" @tap="bind()">解绑手机号</button>
        <button class="line" v-else-if="demo" @tap="linkPhone('demo')">绑定手机号</button>
        <button class="line" v-else open-type="getPhoneNumber" @getphonenumber="linkPhone($event.detail.code)">授权绑定手机号</button>
      </template>
      <view class="muted" v-else>暂不支持绑定手机号</view>
      <button class="line" @tap="logout">退出登录</button>
    </template>
  </template>
  <view class="tabs" v-if="tabs[page]">
    <view v-for="(name,k) in tabs" :key="k" class="tab" role="button" :aria-label="name" :class="{active:k===page}" @tap="go(k)">
      <uni-icons :type="tabIcons[k]" :size="23" :color="k===page?'#ff794e':'#9b9ba5'"/><text>{{name}}</text>
    </view>
  </view>
  <ProfileEditor v-if="editor" :profile="profile" :onboarding="editor==='welcome'"
    @saved="profileSaved" @close="editor=''" @expired="expired"/>
  <ConfirmSheet ref="sheet"/>
</view>
</template>
<style src="./mono.css"></style>
