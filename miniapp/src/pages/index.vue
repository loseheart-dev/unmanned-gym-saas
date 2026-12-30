<script setup>
import MonoHeader from '../components/MonoHeader.vue'
import EntryStage from '../components/EntryStage.vue'
import {entryStage,awaitingReceipt,failedReason,signalOpenOnce} from '../entryStage.mjs'
import MonoIcon from '../components/MonoIcon.vue'
import VenueGallery from '../components/VenueGallery.vue'
import {photoLibrary} from '../photos.mjs'
import {nextOrder,usualStore,outstanding,nearestSchedule,firstSlot,opening,dayLabel,rate,distance,presentation,ledgerLabel} from '../dashboard.mjs'
import {sharedReads} from '../reads.mjs'
import {resolveGate,confirmedOpen,gateState,needsAccessRefresh,scanFailure,openRejected,openJournal,receiptMatches,mayRescan} from '../gate.mjs'
import {dayText,relativeTime,duration,usedIds,linkedVisit,matchesCurrentVisit,validVisit,visitChange,validSettlement,canPaySettlement,settlementSummary} from '../visitSummary.mjs'
import {support} from '../support.mjs'
import {selectRange,bundle} from '../experience.mjs'
const unread=ref(false),batchSize=ref(1)
import PhoneBinding from '../components/PhoneBinding.vue'
import ProfileEditor from '../components/ProfileEditor.vue'
import MemberPass from '../components/MemberPass.vue'
import MemberLink from '../components/MemberLink.vue'
// #ifdef MP-WEIXIN
import ReminderSettings from '../components/ReminderSettings.vue'
import CalendarReminder from '../components/CalendarReminder.vue'
import {phoneReminders} from '../phoneReminders'
import {reminderTarget} from '../reminders.mjs'
// #endif
import {cardState} from '../member.mjs'
import BookingConfirm from '../components/BookingConfirm.vue'
import {paymentOptions,canPay,bookingDates,switchSchedule,refreshSelection,privateRenewal} from '../bookingConfirm.mjs'
import TrainingRecords from '../components/TrainingRecords.vue'
import OrderRecords from '../components/OrderRecords.vue'
import LedgerRecords from '../components/LedgerRecords.vue'
import RecordRow from '../components/RecordRow.vue'
import ConfirmSheet from '../components/ConfirmSheet.vue'
import { venueInfo,extensionSlot,available,range,timerState,occupancyText,cancellation,benefit,chargeLabel,prepayment } from '../experience.mjs'
import { collect, paymentLabel, recordTime } from '../history.mjs'
import { ref, computed } from 'vue'
import { openScreen,takeScreen,back,returnTo } from '../navigation.mjs'
import { onLoad,onShow,onHide,onUnload,onPullDownRefresh } from '@dcloudio/uni-app'
import { base,request as api,token,save,demo,localMember,localLogin } from '../api'
import { dateKey,stamp,hm,money,clock } from '../time.mjs'

const tabIcons={today:'CalendarCheck',venues:'MapPin',cards:'Wallet',me:'UserRound'}
const tabs={today:'今天',venues:'场馆',cards:'卡包',me:'我的'}
const titles={reminders:'消息提醒',reservation:'预约详情',venue:'选时段',confirm:'确认预约',paid:'预约成功',cancel:'取消预约',door:'到场开门',session:'计时中',bill:'账单详情',shop:'购买会员卡',archive:'历史卡片',eligible:'适用门店',support:'帮助与反馈',bills:'训练记录',profile:'资料与隐私',orders:'我的预约',card:'会员卡详情',ledger:'流水明细'}
const labels={EMPTY:'已用完',UPCOMING:'未生效',PROCESSING:'处理中',PENDING_PAYMENT:'待支付',RESERVED:'已预约',IN_USE:'使用中',FINISHED:'已完成',CANCEL_PENDING:'取消中',CANCELLED:'已取消',NO_SHOW:'爽约',NO_SHOW_PENDING:'待核实',ACTIVE:'生效中',FROZEN:'已冻结',REFUNDED:'已退款',EXPIRED:'已过期',IN_STORE:'在场',LEFT:'已离场',SETTLED:'已结清',NOT_READY:'待结算',PENDING:'处理中',SUCCEEDED:'已成功',FAILED:'失败',PAYMENT_DUE:'待补缴',REFUND_PENDING:'退款中'}
const label=s=>labels[s]||(/^[A-Z][A-Z_]+$/.test(s)?'状态待确认':s)
const reads=sharedReads(api)
const albums=ref({})
const library=photoLibrary(base,options=>uni.downloadFile(options),path=>{
  // #ifdef H5
  if(path.startsWith('blob:'))URL.revokeObjectURL(path)
  // #endif
})
function resetSession(){
  screen++
  reads.clear()
  library.clear()
  albums.value={}
  home.value=null
  summaries.value={}
  position.value=null
  ready.value={}
  passId.value=''
  usage.value={}
  locationId++
  locating.value=false
  unread.value=false
  checkedProfile=false
  for(const list of [orders,visits,stores,slots,cards])list.value=[]
  for(const data of [details,store,wallet])data.value={}
}
const page=ref(token()?'today':'login'), busy=ref(false), error=ref(''), now=ref(Date.now())
// #ifdef H5
const phoneMode=ref(false),phone=ref(''),sms=ref(''),challenge=ref(''),until=ref(0)
const wait=computed(()=>Math.max(0,Math.ceil((until.value-now.value)/1000)))
// #endif
const stores=ref([]),store=ref({}),details=ref({}),slots=ref([]),day=ref(dateKey()),last=ref(''),slot=ref({})
const orders=ref([]),order=ref({}),visits=ref([]),visit=ref({}),bill=ref({}),op=ref({}),access=ref({})
const cards=ref([]),card=ref({}),wallet=ref({}),products=ref([]),channel=ref(''),merchant=ref('')
const rows=ref([]),source=ref(''),profile=ref({}),editor=ref(''),reason=ref(''),progress=ref('')
const next=computed(()=>nextOrder(orders.value,now.value))
const current=computed(()=>visits.value.find(v=>v.status==='IN_STORE'))
const paymentChoices=computed(()=>paymentOptions(cards.value,store.value.merchantId,slot.value,order.value,wallet.value.balanceCent,now.value))
const preferred=ref(null),refundOpen=ref(false)
const ledgerTitle=computed(()=>source.value==='/payments'?'交易记录':source.value==='/wallet/ledger'?'模拟余额流水':'使用记录')
const initial=computed(()=>Array.from(profile.value.nickname?.trim()||'M')[0].toUpperCase())
const calendar=computed(()=>{
  const day=dateKey(now.value)
  return Number(day.slice(5,7))+' 月 '+Number(day.slice(8))+' 日 · 周'+'日一二三四五六'[new Date(day+'T00:00:00Z').getUTCDay()]
})
let checkedProfile=false
function applyProfile(value){
  profile.value=value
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
  if(disposed)return
  if(getCurrentPages().length>1)return uni.reLaunch({url:'/pages/index'})
  resetSession()
  editor.value=''
  profile.value={}
  page.value='login'
  error.value='登录已过期，请重新登录'
}
const reservationStatus=computed(()=>{
  const pending=orders.value.filter(o=>o.status==='CANCEL_PENDING').length
  if(pending)return pending+' 笔取消中'
  const count=orders.value.filter(o=>o.status==='RESERVED'&&Date.parse(o.endAt)>now.value).length
  return count?count+' 场待入场':next.value?'待支付':''
})
const archived=c=>['CANCELLED','REFUNDED','EXPIRED','EMPTY'].includes(cardState(c,now.value))
const previous=computed(()=>cards.value.filter(archived))
const held=computed(()=>cards.value.filter(c=>!archived(c)).sort((a,b)=>
  Number(cardState(b,now.value)==='ACTIVE')-Number(cardState(a,now.value)==='ACTIVE')))
const passId=ref(''),usage=ref({}),ready=ref({})
const passIndex=computed(()=>Math.max(0,held.value.findIndex(c=>c.id===passId.value)))
const selectedPass=computed(()=>held.value[passIndex.value])
const featured=computed(()=>held.value[0])
const remainingDays=computed(()=>Math.ceil((Date.parse(featured.value?.validTo)-now.value)/86400000))
const recentUsage=computed(()=>usage.value[selectedPass.value?.id])
const skeleton=computed(()=>!!tabs[page.value]&&!ready.value[page.value])
function changePass(index){
  const c=held.value[index]
  if(!c||page.value!=='cards')return
  passId.value=c.id
  fetchUsage(c,screen)
}
async function fetchUsage(c,version){
  if(!c)return
  try{
    const r=await reads.get('/member-cards/'+c.id+'/ledger?page=1&pageSize=3')
    if(version===screen)usage.value[c.id]=r.items.slice(0,3)
  }catch{
    if(version!==screen)return
    if(!token())expired()
    else usage.value[c.id]=null
  }
}
const branches=c=>stores.value.filter(s=>s.merchantId===c.merchantId)
const venues=computed(()=>page.value==='eligible'?branches(preferred.value):stores.value)
const branchNames=computed(()=>branches(card.value).map(s=>s.name).join('、'))
const guideOpen=ref(false),extending=ref(false)
const info=computed(()=>venueInfo(details.value.description))
const album=computed(()=>albums.value[store.value.id]||{urls:[]})
const home=ref(null),summaries=ref({}),position=ref(null),locating=ref(false)
const homeAlbum=computed(()=>albums.value[home.value?.store?.id])
const today=computed(()=>presentation(home.value||{},now.value))
const homeName=computed(()=>home.value?.store?.name?.replace(/^MONO\s*·\s*/i,''))
const interval=computed(()=>today.value.time.split(' – '))
const venueRows=computed(()=>venues.value.map(s=>{
  const {detail,schedule,failed}=summaries.value[s.id]||{}
  const slot=firstSlot(schedule?.items,now.value)
  return {store:s,detail,occupancy:occupancyText(s),album:albums.value[s.id],status:opening(detail,now.value),
    distance:distance(position.value,detail),price:rate(s,detail,slot),slot,
    when:slot?'最近可约 · '+dayLabel(slot.startAt,now.value)+' '+hm(slot.startAt):
      failed?'排期加载失败':schedule?'暂无可约时段':'查询排期中'}
}))
async function loadPhotos(s,images,version,coverOnly=false){
  const result=await library.album(s,images,token(),coverOnly)
  if(version!==screen||!token())return
  albums.value[s.id]={...result,loadedAt:Date.now()}
}
// 列表只取首图，详情与今天才取整组。排期、门店资料并行，分三路限制请求数。
async function loadVenues(list,version){
  const queue=list.slice()
  const valid=()=>version===screen
  async function worker(){
    while(queue.length&&valid()){
      const s=queue.shift()
      try{
        const [detail,schedule]=await readVenue(s,valid,true,version)
        if(valid())summaries.value[s.id]={detail,schedule}
      }catch{
        if(!valid())return
        if(!token()){expired();return}
        summaries.value[s.id]={...summaries.value[s.id],failed:true,schedule:null}
      }
    }
  }
  await Promise.all([worker(),worker(),worker()])
}
// 私有续时只在对应训练中展示，不参与场馆最近可约时段和普通连选。
async function bookingSchedule(path){
  const schedule=await reads.get(path)
  return {...schedule,items:schedule.items.filter(s=>s.studioQuickParent==null)}
}
function readVenue(s,valid,cover,version,needsSlots=true){
  let stopped=false
  const detail=reads.get('/stores/'+s.id).then(data=>{
    if(valid()){
      stopped=data.admissionPaused||data.store.status==='CLOSED'
      if(cover)summaries.value[s.id]={...summaries.value[s.id],detail:data}
      if(!cover||!albums.value[s.id]||Date.now()-albums.value[s.id].loadedAt>=60000)
        loadPhotos(s,data.images,version,cover)
    }
    return data
  })
  const schedule=needsSlots?nearestSchedule(s.id,bookingSchedule,()=>valid()&&!stopped):null
  return Promise.all([detail,schedule]).then(([data,result])=>[data,stopped?{items:[]}:result])
}
async function loadToday(version){
  const valid=()=>version===screen
  const [places,bookings,history,member,relations]=await Promise.all([
    all('/stores'),all('/orders'),all('/visits'),checkedProfile?null:reads.get('/me'),all('/merchant-relations')
  ])
  if(!valid())return
  const active=history.find(v=>v.status==='IN_STORE')
  const due=active?null:await outstanding(history,relations,reads.get,valid)
  if(!valid())return
  const booking=active||due?null:nextOrder(bookings,Date.now())
  const target=active||due?.visit||booking
  const s=target?places.find(x=>x.id===target.storeId):usualStore(places,history)
  const checkStarted=Date.now()
  const [venue,permission,live]=await Promise.all([
    s?readVenue(s,valid,false,version,!target):[],
    booking?.status==='RESERVED'?readAccess(booking):null,
    s&&!active&&!due?reads.get('/visits/current?storeId='+s.id):null
  ])
  if(!valid())return
  const [detail,schedule]=venue
  stores.value=places
  orders.value=bookings
  visits.value=live?.visit?[live.visit,...history.filter(v=>v.id!==live.visit.id)]:history
  if(member)applyProfile(member)
  if(home.value?.booking?.id!==booking?.id)scanIssue.value=null
  home.value={store:detail?.store||s||{name:target?.storeName||'暂无营业场馆'},detail,schedule,
    visit:live?.visit||active,due,booking,access:permission}
  restoreGate(booking)
  checkedAt=checkStarted
}
function primaryAction(){
  if(busy.value||error.value||!home.value)return
  const {visit,due,booking,store:s}=home.value
  if(home.value.recentExit)return go('bill',home.value.recentExit)
  if(visit)return go('session',visit)
  if(due)return go('bill',due.visit)
  if(booking){
    if(booking.status==='PENDING_PAYMENT')return resumePayment(booking)
    if(today.value.allowed)return scan(booking)
    if(today.value.contact)return contactMerchant(booking,today.value)
    if(home.value.access?.failed)return retryAccess()
    return go('reservation',booking)
  }
  if(today.value.slot)return go('venue',s,today.value.slot)
  go('venues')
}
const numberOpen=ref(false),feesOpen=ref(false),reservationVisit=ref(null),usedOrders=ref([])
const reservationLive=computed(()=>reservationVisit.value?.status==='IN_STORE'&&!reservationVisit.value?.exitAt)
const summary=computed(()=>settlementSummary(bill.value,usedOrders.value))
const visitReady=ref(false),feeState=ref(''),renewalStatus=ref(''),ordersUnavailable=ref(false)
const visitStoreName=computed(()=>order.value.storeName||visit.value.storeName||
  stores.value.find(s=>s.id===visit.value.storeId)?.name||visit.value.visitNo)
const finishable=computed(()=>page.value==='session'&&visitReady.value&&visit.value.status==='IN_STORE'&&!visit.value.exitAt)
const payable=computed(()=>page.value==='bill'&&visitReady.value&&feeState.value==='ready'&&canPaySettlement(bill.value,visit.value))
function copyOrder(){
  uni.setClipboardData({data:order.value.orderNo,fail:()=>notice('复制失败，请长按编号复制')})
}
function showReservation(){
  if(!returnTo('reservation'))route('reservation',{order:order.value},true)
}
const entry=computed(()=>gateState(order.value,access.value,now.value))
const canConfirm=computed(()=>entry.value.allowed&&confirmedOpen(op.value)&&
  (!op.value.confirmEntryExpiresAt||Date.parse(op.value.confirmEntryExpiresAt)>now.value))
function contactMerchant(booking,state){
  const help=()=>support('FAULT',{orderId:booking.id,storeId:booking.storeId})
  if(!state.phone)return help()
  uni.makePhoneCall({phoneNumber:state.phone,fail:e=>{if(!e.errMsg?.includes('cancel'))help()}})
}
async function readAccess(booking){
  try{
    const data=await api('/orders/'+booking.id+'/access')
    if(!data||data.orderId!==booking.id)throw Error('预约已变更')
    return data
  }catch(e){
    if(!token())throw e
    return {failed:true}
  }
}
let checkedAt=0,checking=false,accessSequence=0
const gatePages=['reservation','door','paid']
function retryAccess(){
  if(!checking)run(()=>page.value==='door'?show('door'):refreshAccess(page.value==='today'?home.value.booking:order.value))
}
async function refreshAccess(booking){
  const version=screen,homePage=page.value==='today',sequence=++accessSequence
  checking=true
  checkedAt=Date.now()
  try{
    const result=await readAccess(booking)
    if(version!==screen||!visible||sequence!==accessSequence)return
    if(homePage)home.value.access=result
    else access.value=result
    if(!result.studioPasswordAvailable)conceal()
    // 入场成功会使原预约失效。遗失操作编号时只查在场记录，不再下发开门。
    if(checkCurrent.value)return await queryReceipt()
    if(result.unavailableReason==='ORDER_NOT_ACTIVE'&&!busy.value)return run(()=>show(page.value),homePage)
    if(page.value==='door'&&pendingOpen.value?.id&&result.canRequestOpen){
      await queryReceipt()
    }
  }catch{
    if(sequence!==accessSequence)return
    if(version===screen&&!token())expired()
    else if(version===screen&&page.value==='door'){access.value={failed:true};conceal()}
  }finally{if(sequence===accessSequence)checking=false}
}
// Only refresh attendance while the relevant page is visible. Keep selected slots and photos intact.
let refreshAt=0, refreshingOccupancy=false
async function refreshOccupancy(){
  if(refreshingOccupancy||!token())return
  const version=screen, p=page.value
  if(!['today','venues','venue','eligible'].includes(p))return
  refreshingOccupancy=true
  refreshAt=Date.now()+15000
  try{
    if(p==='venues'||p==='eligible'){
      const list=await all('/stores')
      if(visible&&version===screen)stores.value=list
    }else{
      const current=p==='today'?home.value?.store:store.value
      if(!current?.id)return
      const fresh=await reads.get('/stores/'+current.id)
      if(!visible||version!==screen||fresh.store?.id!==current.id)return
      if(p==='today')home.value={...home.value,store:fresh.store,detail:fresh}
      else{store.value=fresh.store;details.value=fresh}
    }
  }catch{
    if(!token()&&visible&&version===screen)expired()
    else if(visible&&version===screen){
      if(p==='venue')details.value={...details.value,store:{...details.value.store,estimatedOccupancy:null}}
      else if(p==='today'&&home.value)home.value={...home.value,store:{...home.value.store,estimatedOccupancy:null}}
      else stores.value=stores.value.map(s=>({...s,estimatedOccupancy:null}))
    }
  }finally{refreshingOccupancy=false}
}
let nextVisitCheck=0,checkingVisit=false
async function refreshVisit(){
  if(checkingVisit||now.value<nextVisitCheck)return
  const p=page.value,version=screen,opId=operation
  const prior=p==='today'?home.value?.visit||home.value?.recentExit:
    (p==='session'||p==='bill')&&visitReady.value?visit.value:null
  if(!prior?.id||!(prior.status==='IN_STORE'||prior.reviewRequired))return
  checkingVisit=true
  nextVisitCheck=now.value+10000
  try{
    const fresh=await reads.get('/visits/'+prior.id)
    if(!visible||disposed||version!==screen||opId!==operation||busy.value||checking||editor.value)return
    const change=visitChange(prior,fresh)
    if(!change)return
    if(p==='today'){
      home.value={...home.value,visit:fresh.status==='IN_STORE'?fresh:null,
        recentExit:fresh.status==='LEFT'?fresh:null,booking:null,access:null}
      visits.value=visits.value.map(v=>v.id===fresh.id?fresh:v)
    }else if(change==='ended'&&p==='session'){
      route('bill',{visit:fresh},true)
    }else{
      await run(()=>show(p))
    }
  }catch{
    if(visible&&version===screen&&!token())expired()
  }finally{checkingVisit=false}
}
async function tick(){
  const previous=now.value
  now.value=Date.now()
  if(!visible||busy.value||checking||editor.value||error.value)return
  refreshVisit()
  if(now.value>=refreshAt)refreshOccupancy()
  if(gatePages.includes(page.value)){
    if(needsAccessRefresh(order.value,access.value,checkedAt,now.value))await refreshAccess(order.value)
    return
  }
  if(page.value!=='today'||!home.value)return
  const {booking,visit,due,recentExit,schedule,access:permission}=home.value
  if(visit||due||recentExit)return
  if((booking&&nextOrder([booking],now.value)==null)||
     (!booking&&(dateKey(previous)!==dateKey(now.value)||firstSlot(schedule?.items,previous)&&!today.value.slot))){
    return run(()=>show('today'),true)
  }
  if(booking&&needsAccessRefresh(booking,permission,checkedAt,now.value))await refreshAccess(booking)
}
const canNavigate=computed(()=>details.value.latitude!=null&&details.value.longitude!=null)
const renewal=computed(()=>extensionSlot(visit.value,slots.value,now.value,details.value.admissionPaused))
const days=computed(()=>Array.from({length:7},(_,i)=>dateKey(now.value+i*86400000)).filter(d=>!last.value||d<=last.value))
const merchants=computed(()=>stores.value.filter((s,i,a)=>a.findIndex(x=>x.merchantId===s.merchantId)===i))
const selected=ref([])
let bookingChanged=false
function bookingSaved(endAt){
  bookingChanged=true
  if(page.value==='session')renewedUntil=endAt
  if(visible&&!disposed&&!busy.value)refreshBooking()
}
let renewedUntil
function refreshBooking(){
  bookingChanged=false
  const expected=renewedUntil
  renewedUntil=null
  run(async()=>{
    await show(page.value)
    if(expected&&visible&&visit.value.status==='IN_STORE'){
      notice(Date.parse(visit.value.authorizedEndAt)>=Date.parse(expected)
        ?'已续时至 '+stamp(visit.value.authorizedEndAt):'订单已确认，请核对本次训练的结束时间')
    }
  })
}
const chosen=computed(()=>bundle(slots.value,selected.value))
const upcoming=computed(()=>slots.value.filter(s=>dateKey(s.startAt)===day.value&&Date.parse(s.startAt)>now.value))
const training=computed(()=>timerState(visit.value.authorizedEndAt,now.value,visit.value.exitGraceMinutes))
const timeline=computed(()=>{
  const start=Date.parse(visit.value.entryAt), end=Date.parse(visit.value.authorizedEndAt)
  return end>start?Math.min(100,Math.max(0,(now.value-start)*100/(end-start))):0
})
const mayCancel=o=>o.status==='PENDING_PAYMENT'||(o.status==='RESERVED'&&Date.parse(o.startAt)>now.value)
let locationId=0
async function locate(){
  if(locating.value)return
  const id=++locationId
  locating.value=true
  try{
    let result
    // #ifdef MP-WEIXIN
    result=await uni.getLocation({type:'gcj02'})
    // #endif
    // #ifdef H5
    const point=await new Promise((resolve,reject)=>navigator.geolocation.getCurrentPosition(resolve,reject,{timeout:8000}))
    result=point.coords
    // #endif
    if(id===locationId)position.value={latitude:result.latitude,longitude:result.longitude}
  }catch{
    if(id===locationId&&page.value==='venues')notice('未获取位置，仍可浏览场馆')
  }finally{if(id===locationId)locating.value=false}
}
function navigate(s,data){
  if(busy.value||error.value)return notice('请稍后再试')
  const {latitude,longitude}=data||{}
  if(latitude==null||longitude==null)return s.address&&uni.setClipboardData({data:s.address})
  // #ifdef MP-WEIXIN
  uni.openLocation({latitude:Number(latitude),longitude:Number(longitude),name:s.name,address:s.address,
    fail:()=>notice('地图未打开，可复制下方地址')})
  // #endif
  // #ifdef H5
  window.open('https://uri.amap.com/navigation?to='+longitude+','+latitude+','+encodeURIComponent(s.name)+'&mode=walk&coordinate=gaode&callnative=1','_blank','noopener,noreferrer')
  // #endif
}
function chooseSlot(s){
  if(busy.value||error.value||!available(s,Date.now())||details.value.admissionPaused)return
  selected.value=selectRange(slots.value,selected.value,s,Date.now())
}
function confirmSlot(s){
  if(busy.value||error.value||!s||!available(s,Date.now())||details.value.admissionPaused)return notice('时段已不可约，请刷新')
  go('confirm',s)
}
const sheet=ref()
const ask=(...args)=>sheet.value.ask(...args)
const notice=title=>uni.showToast({title,icon:'none'})
// 只允许底栏切换打断另一个底栏读取，扫码、支付和预约始终互斥。
let operation=0,screen=0,switching=false
async function run(fn,tab=false){
  if(busy.value&&!(tab&&switching))return
  const id=++operation
  switching=tab
  busy.value=true
  error.value=''
  try {await fn()} catch(e){
    if(disposed||id!==operation)return
    if(!token()) expired()
    error.value=e.message||e.errMsg||'操作未完成'
    if(visible)uni.pageScrollTo({scrollTop:0,duration:0})
  } finally {
    if(id===operation){busy.value=false;switching=false}
  }
}
const all=path=>collect(reads.get,path)
let chosenProduct=null
function detail(p,id='',m=''){
  if(busy.value) return
  uni.navigateTo({url:'/pages/details?p='+p+'&id='+encodeURIComponent(id)+'&merchant='+encodeURIComponent(m),
    events:{choose:x=>{chosenProduct=x}}})
}
const hasFaces=ref(false)
const password=ref('')
let clearTimer
function conceal(){
  clearTimeout(clearTimer)
  password.value=''
}
function reveal(){
  run(async()=>{
    if(!entry.value.allowed||pendingOpen.value||!access.value.studioPasswordAvailable||!await ask('查看临时密码','请确认周围安全，密码将在 15 秒内自动隐藏。')) return
    await refreshAccess(order.value)
    if(!visible||!entry.value.allowed||pendingOpen.value||!access.value.studioPasswordAvailable)return
    const result=await api('/orders/'+order.value.id+'/studio-password',{})
    const ttl=Math.min(15000,Date.parse(result.validTo)-Date.now())
    if(page.value!=='door'||!visible||!(ttl>0)||!result.password||!gateState(order.value,access.value,Date.now()).allowed)return
    password.value=result.password
    clearTimer=setTimeout(conceal,ttl)
  })
}
function changeDate(d){
  if(d!==day.value)run(()=>loadSlots(d))
}
async function loadSlots(d){
  const version=screen
  const r=await bookingSchedule('/stores/'+store.value.id+'/slots?date='+d)
  if(version!==screen)return
  const next=switchSchedule(slots.value,selected.value,d,r.items,Date.now())
  applySlots({...r,items:next.items},d)
  selected.value=next.ids
}
async function selectionItems(venue,dates){
  const schedules=await Promise.all(dates.map(d=>reads.get(venue+'/slots?date='+d)))
  return schedules.flatMap(r=>r.items)
}
function applySlots(r,d){
  day.value=d
  selected.value=[]
  last.value=r.lastBookableDate
  slots.value=r.items
}
async function catalog(id){
  merchant.value=id
  products.value=[]
  if(id) products.value=await all('/merchants/'+id+'/card-products')
}
let confirmLoaded=false
async function loadConfirmation(version){
  const venue='/stores/'+store.value.id
  const pending=order.value.id
  if(!pending)loadPhotos(store.value,details.value.images,version,true)
  else reads.get(venue).then(data=>{
    if(version===screen)loadPhotos(store.value,data.images,version,true)
  }).catch(()=>{if(version===screen&&!token())expired()})

  // 失败后已创建的单只查原订单；未创建的单按原选择刷新，避免沿用过期的批量报价。
  const dates=pending?[]:bookingDates(slot.value)
  const recheck=confirmLoaded||dates.length>1
  const retry=recheck&&(pending?api('/orders/'+pending):selectionItems(venue,dates))
  const mockOnly=privateRenewal(slot.value,order.value)
  const [passes,balance,latest]=await Promise.all([
    mockOnly?[]:all('/member-cards'),mockOnly?{}:reads.get('/wallet'),retry,
    // #ifdef MP-WEIXIN
    phoneReminders.load(),
    // #endif
  ])
  if(version!==screen)return
  cards.value=passes
  wallet.value=balance
  if(recheck){
    if(pending){
      if(latest.ruleSnapshot?.studioQuickParent!==order.value.ruleSnapshot?.studioQuickParent)
        throw Error('订单已变更，请核对预约详情')
      order.value=latest
      if(latest.status!=='PENDING_PAYMENT')return goToReservation()
    }else{
      const fresh=refreshSelection(latest,slot.value,Date.now())
      if(!fresh)throw Error('时段已不可约，请重新选择')
      if(slot.value.priceCent!==fresh.priceCent)notice('预约金额已更新，请重新确认')
      slot.value=fresh
    }
  }
  const choices=paymentChoices.value
  if(!mockOnly&&!pending&&preferred.value&&!choices.some(c=>c.id===preferred.value.id)){
    whenVisible(()=>{back();notice('该卡无法覆盖此时段，请重新选择')})
    return
  }
  const id=order.value.memberCardId||channel.value||preferred.value?.id
  if(choices.some(c=>c.id===id&&!c.disabled))channel.value=id
  else channel.value=choices.find(c=>c.cardType&&!c.disabled)?.id||choices.find(c=>c.id==='MOCK')?.id||''
  confirmLoaded=true
}

async function show(p){
  conceal()
  if(!['eligible','venue','confirm'].includes(p))preferred.value=null
  if(p!==page.value)uni.pageScrollTo({scrollTop:0,duration:0})
  page.value=p
  const version=++screen
  if(tabs[p]){
    // 未读提示不阻塞导航。切页后旧响应不能覆盖新的页面。
    reads.get('/messages').then(rows=>{
      if(version===screen)unread.value=rows.some(x=>x.unread)
    }).catch(()=>{if(version===screen&&!token())expired()})
  }
  if(p==='today')await loadToday(version)
  if(p==='venues'||p==='eligible'){
    const list=p==='venues'?await all('/stores'):venues.value
    if(version!==screen)return
    if(p==='venues')stores.value=list
    loadVenues(list,version)
  }
  if(p==='venue'){
    guideOpen.value=false
    details.value={}
    slots.value=[]
    selected.value=[]
    const s=store.value,d=day.value<dateKey()?dateKey():day.value
    const [data,schedule]=await Promise.all([reads.get('/stores/'+s.id),bookingSchedule('/stores/'+s.id+'/slots?date='+d)])
    if(version!==screen)return
    details.value=data
    applySlots(schedule,d)
    loadPhotos(s,data.images,version)
  }
  if(p==='confirm')await loadConfirmation(version)
  if(p==='cards'){
    const [passes,balance,places]=await Promise.all([all('/member-cards'),reads.get('/wallet'),all('/stores')])
    if(version!==screen)return
    cards.value=passes
    wallet.value=balance
    stores.value=places
    passId.value=selectedPass.value?.id||''
    fetchUsage(selectedPass.value,version)
  }
  if(p==='shop')await catalog(merchant.value||stores.value[0]?.merchantId)
  if(p==='archive')cards.value=await all('/member-cards')
  if(p==='profile'){
    hasFaces.value=false
    const [member,faces]=await Promise.all([reads.get('/me'),api('/face-profiles?page=1&pageSize=1').catch(()=>null)])
    applyProfile(member)
    hasFaces.value=!!faces?.items?.length
  }
  if(p==='me'){
    const [member,bookings,history,passes]=await Promise.all([reads.get('/me'),all('/orders'),all('/visits'),all('/member-cards')])
    if(version!==screen)return
    applyProfile(member)
    orders.value=bookings
    visits.value=history
    cards.value=passes
  }
  if(p==='orders') orders.value=await all('/orders')
  if(p==='bills'){
    const [history,places]=await Promise.all([all('/visits'),stores.value.length?null:all('/stores')])
    if(version!==screen)return
    visits.value=history
    if(places)stores.value=places
  }
  if(p==='card'){
    progress.value=''
    const [fresh,places]=await Promise.all([api('/member-cards/'+card.value.id),stores.value.length?null:all('/stores')])
    card.value=fresh
    if(places)stores.value=places
    if(card.value.refundRequestedAt||card.value.status==='REFUND_PENDING'){
      const r=await api('/member-cards/'+card.value.id+'/refund-request')
      progress.value=r.card.status==='REFUND_PENDING'?'审核中':label(r.card.status)
    }
  }
  if(p==='ledger') rows.value=await all(source.value)
  if(p==='reservation'){
    const fresh=await api('/orders/'+order.value.id)
    if(!stores.value.length)stores.value=await all('/stores')
    const venue=stores.value.find(s=>s.id===fresh.storeId)
    order.value=fresh
    const [permission,data,history]=await Promise.all([
      fresh.status==='RESERVED'?readAccess(fresh):{},
      venue?reads.get('/stores/'+venue.id):{},
      ['IN_USE','FINISHED'].includes(fresh.status)?all('/visits'):[]
    ])
    reservationVisit.value=linkedVisit(history,fresh)
    if(venue)loadPhotos(venue,data.images,version)
    access.value=permission
    checkedAt=Date.now()
    details.value=data
    store.value=data.store||venue||{}
  }
  if(['door','paid','cancel'].includes(p)){
    if(p!=='paid'||batchSize.value===1){
      try{order.value=await api('/orders/'+order.value.id)}
      catch(e){
        if(p!=='door'||!token())throw e
        access.value={failed:true}
        restoreGate(order.value)
        return
      }
    }
    if(p==='door'&&order.value.status!=='RESERVED'){
      restoreGate(order.value)
      if(pendingOpen.value&&!pendingOpen.value.id){
        access.value={orderId:order.value.id,unavailableReason:'ORDER_NOT_ACTIVE'}
        await queryReceipt()
      }else whenVisible(back)
      return
    }
    if(p!=='cancel'){
      if(p==='door'){
        restoreGate(order.value)
        await refreshAccess(order.value)
      }
      else {checkedAt=Date.now();access.value=await readAccess(order.value)}
    }
  }
  if(p==='session'||p==='bill'){
    extending.value=false
    slots.value=[]
    visitReady.value=false
    bill.value={}
    feeState.value=''
    const expected=visit.value
    if(!expected.id)throw Error('请重新选择训练记录')
    const current=await api('/visits/'+expected.id)
    if(version!==screen||disposed)return
    if(!validVisit(current,expected))throw Error('无法确认训练记录，请刷新')
    visit.value=current
    if(p==='session'&&current.status==='LEFT')return route('bill',{visit:current},true)
    visitReady.value=true
    loadFees()
    loadVisitExtras(current,version)
  }
  if(version===screen&&tabs[p])ready.value[p]=true
}
// 费用查询不占用全页操作锁。切页、刷新或离场后，旧估算不能覆盖新账单。
async function loadFees(){
  if(!visitReady.value||feeState.value==='loading')return
  const current=visit.value,version=screen
  const valid=()=>!disposed&&version===screen&&visitReady.value&&visit.value===current
  feeState.value='loading'
  bill.value={}
  try{
    const result=await api('/visits/'+current.id+'/settlement')
    if(!valid())return
    if(!validSettlement(result,current))throw Error('账单信息不完整')
    bill.value=current.reviewRequired?{...result,reviewRequired:true}:result
    feeState.value='ready'
  }catch{
    if(!valid())return
    if(!token())return expired()
    feeState.value='failed'
  }
}
// 续时和权益仅补充展示，不让慢请求或失败阻塞离场、补缴。每次刷新丢弃上次的余位和权益。
function loadVisitExtras(current,version){
  order.value={}
  usedOrders.value=[]
  ordersUnavailable.value=false
  renewalStatus.value=''
  const ids=usedIds(current)
  const valid=()=>version===screen&&!disposed
  const bookings=ids.length>3?all('/orders').then(list=>list.filter(o=>ids.includes(o.id))):
    Promise.all(ids.map(id=>api('/orders/'+id)))
  bookings.then(list=>{
    if(!valid())return
    if(list.length!==ids.length||list.some(o=>!ids.includes(o?.id)||o.storeId!==current.storeId))
      throw Error('关联预约不完整')
    usedOrders.value=list
    order.value=list[0]||{}
  }).catch(()=>{
    if(!valid())return
    if(!token())return expired()
    ordersUnavailable.value=true
  })
  if(page.value!=='session'||!finishable.value||!(Date.parse(current.authorizedEndAt)>Date.now()))return
  const venue='/stores/'+current.storeId,d=dateKey(current.authorizedEndAt)
  renewalStatus.value='正在查询续时'
  Promise.all([reads.get(venue),reads.get(venue+'/slots?date='+d)]).then(([data,schedule])=>{
    if(!valid())return
    if(data?.store?.id!==current.storeId||!Array.isArray(schedule?.items))throw Error('时段信息不完整')
    details.value=data
    store.value=data.store
    applySlots(schedule,d)
    renewalStatus.value=''
  }).catch(()=>{
    if(!valid())return
    if(!token())return expired()
    renewalStatus.value='暂时无法查询续时'
  })
}
// 写入完成时小程序可能在后台。仅在原实例重新显示时跳转，用户已经返回则不再干预。
let deferred
function whenVisible(action){
  if(disposed)return
  if(visible)action()
  else deferred=action
}
function route(view,data={},replace=false){
  whenVisible(()=>openScreen(view,{stores:stores.value,...data},replace))
}
function goToReservation(){
  whenVisible(()=>{
    if(!returnTo('reservation'))route('reservation',{order:order.value},true)
  })
}
function editBooking(){
  if(busy.value||order.value.id||extending.value)return
  // 正常入口返回原选时段实例，保留日期、滚动位置及连续区间。
  if(rememberChannel){
    rememberChannel(channel.value)
    return back()
  }
  route('venue',{store:store.value,preferred:preferred.value,suggested:slot.value,preselect:true,channel:channel.value},true)
}
function go(p,item,suggested){
  if(tabs[p]){
    if(!tabs[page.value]){if(!busy.value)uni.reLaunch({url:'/pages/index'+(p==='venues'?'?tab=venues':'')});return}
    if(page.value!==p||error.value)run(()=>show(p),true)
    return
  }
  if(busy.value)return
  if(tabs[page.value]&&error.value)return notice('请先刷新页面')
  if(p==='venue')return route(p,{store:item,preferred:preferred.value,suggested,preselect:page.value==='today'})
  if(p==='confirm')return route(p,{slot:item,store:store.value,details:details.value,
    preferred:preferred.value,extending:page.value==='session',visit:visit.value,bookingSaved,
    channel:channel.value,rememberChannel:id=>{channel.value=id}})
  if(p==='eligible')return route(p,{preferred:item})
  if(p==='card')return route(p,{card:item})
  if(p==='ledger')return route(p,{source:item,card:page.value==='cards'?selectedPass.value:card.value})
  if(p==='session'||p==='bill')return route(p,{visit:item})
  if(p==='orders'&&page.value==='paid'&&returnTo('orders'))return
  route(p,{order:item},page.value==='paid')
}

let entryData,onBooked,rememberChannel,disposed=false
let reminder
function openReminder(){
  const target=reminder
  reminder=null
  order.value=target.order||{}
  visit.value=target.visit||{}
  return show(target.view)
}
onLoad(query=>{
  // #ifdef MP-WEIXIN
  reminder=reminderTarget(query)
  if(reminder)return
  // #endif
  const data=takeScreen(query)
  if(!data&&query.tab==='venues'&&token())page.value='venues'
  if(!data||!token())return
  // #ifdef H5
  firstPreview=false
  // #endif
  page.value=query.view
  entryData=data
  stores.value=data.stores||[]
  store.value=data.store||{}
  preferred.value=data.preferred||null
  card.value=data.card||{}
  source.value=data.source||''
  order.value=data.order||{}
  batchSize.value=data.batchSize||1
  visit.value=data.visit||{}
  slot.value=data.slot||{}
  details.value=data.details||{}
  channel.value=data.channel||''
  extending.value=!!data.extending
  onBooked=data.bookingSaved
  rememberChannel=data.rememberChannel
  day.value=dateKey(data.suggested?.startAt||Date.now())
})
async function loadScreen(data){
  await show(page.value)
  if(!visible)return
  if(data.preselect&&data.suggested){
    const extra=bookingDates(data.suggested).filter(d=>d!==day.value)
    if(extra.length){
      const more=await selectionItems('/stores/'+store.value.id,extra)
      if(!visible)return
      slots.value=[...slots.value,...more.filter(s=>s.studioQuickParent==null)]
    }
    const fresh=refreshSelection(slots.value,data.suggested,Date.now())
    if(fresh&&!details.value.admissionPaused)selected.value=fresh.slotIds
    else notice('该时段已不可约，请重新选择')
  }
  if(data.scanCode&&entry.value.allowed&&!pendingOpen.value)await openGate(data.scanCode)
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
function stop(){visible=false;conceal();clearInterval(timer)}
onHide(stop)
onUnload(()=>{disposed=true;stop();screen++;library.clear()})
onShow(()=>{
  stop()
  visible=true
  now.value=Date.now()
  refreshAt=now.value+15000
  nextVisitCheck=now.value+10000
  timer=setInterval(tick,1000)
  if(reminder&&token())return run(openReminder)
  if(entryData){
    const data=entryData
    entryData=null
    run(()=>loadScreen(data))
    return
  }
  // #ifdef H5
  if(__VITE_MONO_STUDIO__==='1'&&demo&&firstPreview){
    firstPreview=false
    run(previewScreen)
    return
  }
  // #endif
  if(!token()&&page.value!=='login')return expired()
  if(deferred){const action=deferred;deferred=null;action();return}
  if(editor.value)return
  if(chosenProduct){const product=chosenProduct;chosenProduct=null;purchase(product);return}
  if(busy.value)return
  if(bookingChanged)return refreshBooking()
  if(page.value==='venue'||page.value==='eligible')refreshOccupancy()
  if(gatePages.includes(page.value)||tabs[page.value]||['session','orders','bills','bill','archive','card','profile'].includes(page.value)){
    run(()=>show(page.value),!!tabs[page.value])
  }
})
onPullDownRefresh(()=>editor.value?uni.stopPullDownRefresh():run(()=>show(page.value)).finally(()=>uni.stopPullDownRefresh()))
// #ifdef H5
function sendCode(){
  run(async()=>{
    if(!/^1[3-9]\d{9}$/.test(phone.value)) throw Error('请输入 11 位手机号')
    const r=await api('/auth/phone-challenges',{phone:'+86'+phone.value})
    challenge.value=r.challengeId
    until.value=Date.now()+r.resendAfterSeconds*1000
    notice('验证码已发送')
  })
}
// #endif
function login(){
  run(async()=>{
    let result
    // #ifdef H5
    if(demo){
      result=await api('/auth/wechat-login',{code:'demo'})
    }else if(!localMember&&phoneMode.value){
      if(!challenge.value||!/^\d{6}$/.test(sms.value)) throw Error('请获取并输入六位验证码')
      result=await api('/auth/phone-login',{challengeId:challenge.value,smsCode:sms.value})
    }
    // #endif
    if(localMember)result=await localLogin()
    if(!result){
      const code=(await uni.login({provider:'weixin'}).catch(()=>({}))).code
      if(!code) throw Error('微信授权未完成')
      result=await api('/auth/wechat-login',{code})
    }
    resetSession()
    save(result.accessToken)
    profile.value={}
    checkedProfile=false
    // #ifdef H5
    sms.value=phone.value=challenge.value=''
    // #endif
    if(reminder)return openReminder()
    await show('today')
  })
}
function logout(){
  run(async()=>{
    if(!await ask('退出登录','此账号将在所有设备上退出登录。','退出登录')) return
    await api('/auth/logout',{})
    resetSession()
    save('')
    uni.reLaunch({url:'/pages/index'})
  })
}
function phoneSaved(value){
  Object.assign(profile.value,value)
  editor.value=''
  notice('手机号已绑定')
}
function bind(){
  if(!profile.value.phoneVerified){
    if(!busy.value)editor.value='phone'
    return
  }
  run(async()=>{
    if(!await ask('解绑手机号','确认解除当前绑定？','确认解绑')) return
    Object.assign(profile.value,await api('/me/phone-binding',{},'DELETE'))
    notice('已解绑手机号')
  })
}

function resumePayment(pending){
  run(async()=>{
    const o=await api('/orders/'+pending.id)
    if(o.status!=='PENDING_PAYMENT'||(o.payDeadline&&Date.parse(o.payDeadline)<=Date.now())){
      await show(page.value)
      return notice('订单已变更，请核对预约状态')
    }
    route('confirm',{order:o,channel:o.memberCardId||'',
      store:{id:o.storeId,name:o.storeName,merchantId:o.merchantId},
      slot:{startAt:o.startAt,endAt:o.endAt,priceCent:o.baseAmountCent},details:o.ruleSnapshot})
  })
}
// #ifdef MP-WEIXIN
function registerReminders(auth,bookings,chosen){
  if(auth!==token()||!chosen.length)return
  // 提醒登记与支付分开，提醒失败不能触发第二次支付。
  phoneReminders.bind(bookings,chosen).then(count=>{
    if(count!==chosen.length&&auth===token())notice('部分微信提醒未生效')
  }).catch(()=>{if(auth===token())notice('预约已成功，微信提醒未保存')})
}
function hasCalendar(kind,id){
  return phoneReminders.recorded(kind,id)?.saved
}
// #endif
function pay(){
  if(busy.value||error.value||!visible||disposed||!confirmLoaded)return
  run(async()=>{
    const renew=extending.value
    const method=channel.value
    const selected=paymentChoices.value.find(c=>c.id===method)
    if(!selected||selected.disabled)throw Error('请重新选择支付方式')
    const expected=order.value.id?order.value.baseAmountCent:slot.value.priceCent
    // #ifdef MP-WEIXIN
    const auth=token()
    const authorized=await phoneReminders.authorize(slot.value,renew)
    if(!visible||disposed||!auth||auth!==token())return
    // #endif
    if(renew){
      const latest=await api('/visits/'+visit.value.id)
      if(disposed||!visible)return
      if(latest.status!=='IN_STORE'||Date.parse(latest.authorizedEndAt)!==Date.parse(slot.value.startAt)||Date.parse(slot.value.startAt)<=Date.now()){
        whenVisible(()=>{back();notice('训练时间已变更，请核对结束时间')})
        return
      }
    }
    if(!canPay(slot.value,order.value,Date.now()))throw Error('预约状态已变更，请刷新')
    if(!order.value.id){
      const data=selected.cardType?{benefitType:selected.cardType,memberCardId:method}:{benefitType:'TIME_FEE'}
      if(slot.value.slotIds?.length>1){
        const result=await api('/orders/batch',{slotIds:slot.value.slotIds,...data,
          channel:selected.cardType?'CARD':method,expectedAmountCent:selected.cardType?0:expected})
        // #ifdef MP-WEIXIN
        registerReminders(auth,result.items.map(item=>item.order),authorized)
        // #endif
        batchSize.value=result.items.length
        order.value={...result.items[0].order,endAt:result.items[result.items.length-1].order.endAt,
          baseAmountCent:result.items.reduce((sum,item)=>sum+item.order.baseAmountCent,0)}
        onBooked?.()
        route('paid',{order:order.value,batchSize:batchSize.value},true)
        return
      }
      order.value=await api('/orders',{slotId:slot.value.id,...data})
      if(!renew)onBooked?.()
      if(disposed||!visible)return
    }
    const o=order.value
    if(privateRenewal(slot.value,o)&&method!=='MOCK')throw Error('请重新选择支付方式')
    if(o.benefitType!==(selected.cardType||'TIME_FEE')||(selected.cardType&&o.memberCardId!==method))
      throw Error('订单权益已变更，请核对预约详情')
    if(!selected.cardType&&o.baseAmountCent!==expected){
      const accepted=await ask('预付金额已更新','订单预付金额为 '+money(o.baseAmountCent)+'，是否继续支付？','继续支付')
      if(!accepted||disposed||!visible)return
    }
    if(method==='WALLET'&&wallet.value.balanceCent<o.baseAmountCent)throw Error('模拟余额不足，请选择其他支付方式')
    if(!canPay(slot.value,o,Date.now()))throw Error('已过支付时间，请核对预约详情')
    const r=await api('/orders/'+o.id+(selected.cardType?'/benefit-confirmation':'/mock-payment'),selected.cardType?{}:{channel:method})
    order.value=r.order
    // #ifdef MP-WEIXIN
    registerReminders(auth,[r.order],authorized)
    // #endif
    if(renew){
      onBooked?.(slot.value.endAt)
      whenVisible(back)
    }else route('paid',{order:order.value},true)
  })
}
function cancel(){
  run(async()=>{
    if(!mayCancel(order.value))throw Error('已过自助取消时间，请联系门店')
    await api('/orders/'+order.value.id+'/cancellation',{reason:reason.value.trim()||'个人行程调整'})
    whenVisible(back)
  })
}
const journal=openJournal({
  getStorageSync:key=>uni.getStorageSync(key),
  setStorageSync:(key,value)=>uni.setStorageSync(key,value)
},base)
const scanIssue=ref(null),pendingOpen=ref(null),openingDoor=ref(false)
const checkCurrent=computed(()=>page.value==='door'&&pendingOpen.value?.id===''&&
  access.value.unavailableReason==='ORDER_NOT_ACTIVE')
const doorStage=computed(()=>entryStage({
  entry:entry.value,checkCurrent:checkCurrent.value,
  pauseReason:access.value.unavailableReason==='ADMISSION_PAUSED'?access.value.pauseReason:null,
  opening:openingDoor.value,pending:pendingOpen.value,issue:scanIssue.value,
  operation:op.value,canConfirm:canConfirm.value
}))
const canReveal=computed(()=>entry.value.allowed&&access.value.studioPasswordAvailable&&!pendingOpen.value&&!canConfirm.value)
const doorHelp=computed(()=>{
  if(!['failure','verify','blocked'].includes(doorStage.value.kind))return {}
  const phone=access.value.servicePhone?.trim()
  const contact=!entry.value.contact&&!!(pendingOpen.value||phone)
  // 没有电话时，联系门店本身就进入故障反馈，避免出现两个相同入口。
  return {contact,phone,feedback:!!phone||(!contact&&!entry.value.contact)}
})
const gateFeedback=computed(()=>{
  if(!today.value.allowed)return null
  if(pendingOpen.value){
    const known=!!pendingOpen.value.id
    return {note:scanIssue.value?.note||(known?'开门请求已发出，正在核对门锁回执':'开门结果未返回，请核对入场状态或联系门店'),
      action:known?'查询开门结果':'核对入场状态'}
  }
  return scanIssue.value
})
function restoreGate(booking){
  const pending=demo?null:journal.find(booking)
  pendingOpen.value=pending
  if(!pending||pending.id!==op.value.id||op.value.orderId!==booking?.id)op.value={}
}
function applyReceipt(result,booking,id){
  if(!receiptMatches(result,booking,id))throw Error('回执与预约不符')
  if(!demo){
    const current=journal.find(booking)
    if(!current||current.id!==id)return
    journal.remember(booking,result)
    restoreGate(booking)
  }
  if(!visible||disposed)return
  now.value=Date.now()
  scanIssue.value=null
  if(result.visitId){
    route('session',{visit:{id:result.visitId}},true)
    return
  }
  if(mayRescan(result,now.value)){
    scanIssue.value={note:result.status==='FAILED'?failedReason(result):'入场确认已过期',action:'重新扫码'}
    return
  }
  op.value=result
  if(canConfirm.value&&!demo)signalOpenOnce(result,feedback)
}
async function queryReceipt(){
  const booking=order.value
  const pending=pendingOpen.value
  if(!pending||!visible||disposed)return
  try{
    if(pending.id){
      const result=await api('/device-operations/'+encodeURIComponent(pending.id))
      if(visible&&!disposed&&pendingOpen.value===pending)applyReceipt(result,booking,pending.id)
    }else{
      const data=await api('/visits/current?storeId='+booking.storeId)
      if(!visible||disposed||pendingOpen.value!==pending)return
      if(matchesCurrentVisit(data.visit,booking))return route('session',{visit:data.visit},true)
      scanIssue.value={note:'尚未查到入场记录，请联系门店核实开门结果'}
    }
  }catch(e){
    if(!token())throw e
    if(pendingOpen.value!==pending)return
    op.value={}
    if(!disposed)scanIssue.value={note:'暂时无法核实开门结果，请稍后再查或联系门店'}
  }
}
async function poll(){
  for(let i=0;i<10&&pendingOpen.value?.id&&!canConfirm.value&&!scanIssue.value;i++){
    if(!visible||disposed||!awaitingReceipt(op.value))return
    await new Promise(resolve=>setTimeout(resolve,800))
    await queryReceipt()
  }
}
let gateAction='扫码开门'
// #ifdef H5
gateAction='识别入口码图片'
import {readGate} from '../readGate.mjs'
// #endif
function feedback(){
  // #ifdef MP-WEIXIN
  uni.vibrateShort({type:'light',fail:()=>{}})
  // #endif
  // #ifdef H5
  navigator.vibrate?.(20)
  // #endif
}
function openCameraSettings(){
  // #ifdef MP-WEIXIN
  run(async()=>{
    try{
      const result=await uni.openSetting()
      if(result.authSetting?.['scope.camera']!==false)scanIssue.value=null
    }catch{
      scanIssue.value={note:'请在系统设置中允许微信使用相机，返回后重试',action:'重新扫码'}
    }
  })
  // #endif
  // #ifdef H5
  scanIssue.value=null
  // #endif
}
function scan(expected){
  if(error.value||busy.value||!expected)return
  const homePage=page.value==='today'
  if(checkCurrent.value)return run(queryReceipt)
  if(!(homePage?today.value:entry.value).allowed)return
  restoreGate(expected)
  if(pendingOpen.value){
    if(homePage)return go('door',expected)
    return run(async()=>{
      await refreshAccess(expected)
      if(!pendingOpen.value?.id&&entry.value.allowed)await queryReceipt()
    })
  }
  if(scanIssue.value?.settings)return openCameraSettings()
  run(async()=>{
    conceal()
    scanIssue.value=null
    try{
      let code
      // #ifdef MP-WEIXIN
      code=(await uni.scanCode({onlyFromCamera:true,scanType:['qrCode']})).result
      // #endif
      // #ifdef H5
      code=demo?'demo':await readGate()
      if(code==='')return
      // #endif
      if(!visible||disposed)return
      const point=demo?{orderId:expected.id,scanCode:code}:await resolveGate(api,code,expected.storeId)
      if(!visible||disposed)return
      if(point.orderId!==expected.id)throw Error('预约已变更，请核对预约时段')
      if(homePage)return route('door',{order:expected,scanCode:point.scanCode})
      await refreshAccess(expected)
      await openGate(point.scanCode)
    }catch(e){
      if(!token())throw e
      if(disposed)return
      scanIssue.value=scanFailure(e,expected.storeName)
      if(visible&&(e.checkAccess||e.statusCode===403))await refreshAccess(expected)
    }
  })
}
async function openGate(scanCode){
  const booking=order.value
  if(!visible||disposed||page.value!=='door'||!token()||!gateState(booking,access.value,Date.now()).allowed)return
  if(!demo&&!journal.begin(booking)){
    restoreGate(booking)
    return
  }
  restoreGate(booking)
  openingDoor.value=true
  try{
    await requestAndPoll(booking,scanCode)
  }finally{openingDoor.value=false}
}
async function requestAndPoll(booking,scanCode){
  let result
  try{
    result=await api('/orders/'+booking.id+'/open-requests',{scanCode})
  }catch(e){
    // 只有服务端明确拒绝才释放本次请求，超时、5xx 或异常响应都不能推断门锁未执行。
    if(openRejected(e)){
      journal.clear(booking)
      restoreGate(booking)
      scanIssue.value=scanFailure(e,booking.storeName)
      if(visible&&token())await refreshAccess(booking)
    }
    if(!token())throw e
    return
  }
  if(!receiptMatches(result,booking))return
  applyReceipt(result,booking,'')
  if(!demo)await poll()
}
function enter(){
  run(async()=>{
    if(!canConfirm.value)return
    await refreshAccess(order.value)
    now.value=Date.now()
    if(!visible||!token()||!canConfirm.value||scanIssue.value)return
    visit.value=await api('/visits',{orderId:order.value.id,operationId:op.value.id})
    if(!demo)journal.clear(order.value)
    route('session',{visit:visit.value},true)
  })
}
// 确认期间只防止重复点击，不占用网络加载状态。微信端不依赖嵌套弹层的挂载时机。
let confirmingVisit=false
async function confirmVisit(title,content,confirmText,submit){
  if(confirmingVisit||busy.value||!visible||disposed)return
  confirmingVisit=true
  const current=visit.value
  const version=screen
  try{
    let accepted
    // #ifdef MP-WEIXIN
    accepted=await new Promise((resolve,reject)=>uni.showModal({
      title,content,confirmText,cancelText:'取消',confirmColor:'#D65320',
      success:result=>resolve(result.confirm),fail:reject
    }))
    // #endif
    // #ifndef MP-WEIXIN
    accepted=await ask(title,content,confirmText)
    // #endif
    if(!accepted||disposed||!visible||version!==screen)return
    if(!token())return expired()
    if(current!==visit.value||busy.value)return notice('训练状态已更新，请重新确认')
    await run(()=>submit(current))
  }catch{
    if(visible&&!disposed)notice('确认框打开失败，请重试')
  }finally{
    confirmingVisit=false
  }
}
function finish(){
  if(!finishable.value)return
  let message='请确认已经离场。结束后不能凭当前时段再次进入，其他未开始的预约仍然有效。'
  // #ifdef MP-WEIXIN
  if(hasCalendar('END',visit.value.id))message+='请在手机日历中删除结束提醒。'
  // #endif
  return confirmVisit('确认结束训练？',message,'确认结束',async current=>{
    if(!finishable.value)return
    // 从确认起锁定本次离场。响应丢失或异常时，须先重新读取本人训练状态。
    visitReady.value=false
    bill.value={}
    feeState.value=''
    const r=await api('/visits/'+current.id+'/finish',{})
    if(!validVisit(r?.visit,current)||r.visit.status!=='LEFT')throw Error('请刷新核对离场状态')
    visit.value=r.visit
    route('bill',{visit:r.visit},true)
  })
}
function settle(){
  if(!payable.value)return
  const amount=bill.value.remainingCent
  return confirmVisit('模拟补缴',money(amount)+'，仅更新账单，不会实际扣款。','确认',async current=>{
    if(!payable.value||amount!==bill.value.remainingCent)return notice('账单已更新，请重新确认')
    await api('/visits/'+current.id+'/mock-overtime-payment',{})
    await show('bill')
  })
}
function purchase(x){
  run(async()=>{
    if(!await ask(x.name,'创建模拟购卡订单 · '+money(x.priceCent),'确认购卡')) return
    const created=await api('/member-cards',{productId:x.id})
    route('card',{card:created})
  })
}
function cardAction(action){
  run(async()=>{
    const url='/member-cards/'+card.value.id+'/'
    let title=action==='mock-payment'?'模拟支付':'取消购卡'
    let message=money(card.value.purchaseAmountCent)+(action==='mock-payment'?'，确认后会员卡生效，不会实际扣款。':'，取消后该订单无法恢复。')
    if(action==='refund-request'){
      const r=await api(url+'refund-eligibility')
      if(r.blockingOrderIds?.length) throw Error('请先处理关联预约')
      title='提交退卡申请'
      message=r.selfServiceAllowed?'模拟退款最高 '+money(r.maxRefundCent):'该卡需转人工审核，确认提交申请？'
    }
    if(!await ask(title,message)) return
    await api(url+action,action==='mock-payment'?{}:{reason:reason.value.trim()||'个人计划调整'})
    refundOpen.value=false
    await show('card')
  })
}
</script>

<template>
<view class="shell" :class="{login:page==='login','door-page':page==='door'}">
  <MonoHeader v-if="tabs[page]"/>
  <MonoHeader v-else-if="page!=='login'" :home="page!=='confirm'" @home="go('today')"
    :title="page==='confirm'&&extending?'确认续时':page==='ledger'?ledgerTitle:titles[page]"/>
  <view class="flex head" v-if="tabs[page]">
    <view class="page-name">{{tabs[page]}}<text v-if="page==='today'" class="calendar">{{calendar}}</text></view>
    <view class="flex head-actions">
      <view v-if="page==='venues'" role="button" class="head-link" @tap="locate">
        <MonoIcon name="MapPin" tone="item" :size="17"/>{{locating?'定位中':position?'更新位置':'显示距离'}}
      </view>
      <view v-if="page==='cards'&&!skeleton&&held.length" class="head-link" role="button" @tap="go('shop')">＋ 购卡</view>
      <view role="button" aria-label="消息中心" class="bell" @tap="support('messages')"><MonoIcon name="Bell"/><view v-if="unread" class="unread"/></view>
    </view>
  </view>
  <view v-if="error" class="warning" @tap="run(()=>show(page))">{{error}}　·　刷新页面</view>
  <view v-if="busy&&!openingDoor" class="loading"/>
  <view v-if="skeleton&&busy" class="skeleton" aria-label="正在加载">
    <view class="ghost cover"/><view class="ghost short"/><view class="ghost"/><view class="ghost action"/>
  </view>
  <!-- #ifdef MP-WEIXIN -->
  <ReminderSettings v-if="page==='reminders'" @expired="expired"/>
  <!-- #endif -->
  <template v-if="page==='login'">
    <view class="login-brand"><view class="mark large"/><view class="logo">MONO</view></view>
    <view class="login-actions">
      <!-- #ifdef MP-WEIXIN -->
      <button :loading="busy" :disabled="busy" @tap="login()">{{localMember?'进入场馆':'微信一键登录'}}</button>
      <!-- #endif -->
      <!-- #ifdef H5 -->
      <template v-if="phoneMode">
        <input type="number" maxlength="11" v-model="phone" placeholder="手机号码" @input="challenge=''"/>
        <view class="flex">
          <input type="number" maxlength="6" v-model="sms" placeholder="短信验证码"/>
          <button class="small line" :disabled="wait>0" @tap="sendCode">{{wait?wait+' 秒':'获取验证码'}}</button>
        </view>
      </template>
      <button :loading="busy" :disabled="busy" @tap="login()">{{demo||localMember?'进入场馆':phoneMode?'验证并登录':'微信一键登录'}}</button>
      <button v-if="!demo&&!localMember" class="line" @tap="phoneMode=!phoneMode">{{phoneMode?'微信登录':'手机号登录'}}</button>
      <!-- #endif -->
    </view>
  </template>
  <template v-if="page==='today'&&home">
    <VenueGallery v-if="homeAlbum?.urls.length" :album="homeAlbum" :name="homeName" compact/>
    <view v-else-if="home.store.id&&!homeAlbum" class="ghost cover"/>
    <view v-else class="place-name">{{homeName}}</view>
    <view class="agenda">
      <view class="flex">
        <text class="agenda-label">{{today.title}}<text v-if="!home.visit&&!home.recentExit&&!home.booking&&!home.due&&occupancyText(home.store)"> · {{occupancyText(home.store)}}</text></text>
        <view v-if="home.store.address||home.detail?.latitude!=null" class="navigate" role="button" @tap="navigate(home.store,home.detail)">
          {{home.detail?.latitude!=null&&home.detail?.longitude!=null?'导航':'复制地址'}} <MonoIcon name="ArrowUpRight" tone="accent"/>
        </view>
      </view>
      <view class="agenda-time">{{interval[0]}}<text v-if="interval[1]" class="end-time">{{' – '+interval[1]}}</text></view>
      <view v-if="today.note" class="agenda-note">{{today.note}}</view>
      <view v-if="today.hint" class="warning">{{today.hint}}</view>
      <view v-if="gateFeedback" class="scan-note" role="alert"><MonoIcon name="ScanLine" :size="16"/>{{gateFeedback.note}}</view>
      <button class="primary" :disabled="busy||!!error" @tap="primaryAction">{{gateFeedback?.action||today.action}}</button>
    </view>
    <view class="divider">
      <MemberLink v-if="!home.visit&&home.booking&&(today.allowed||today.contact||home.access?.failed||home.booking.status==='PENDING_PAYMENT')" icon="CalendarDays" title="预约详情" @select="go('reservation',home.booking)"/>
      <MemberLink icon="MapPin" title="全部场馆" :value="stores.length+' 家'" @select="go('venues')"/>
      <MemberLink icon="Dumbbell" title="训练记录" @select="go('bills')"/>
    </view>
  </template>
  <template v-if="(page==='venues'&&!skeleton)||page==='eligible'">
    <view v-if="preferred" class="title">{{preferred.productSnapshot?.name||preferred.productName}}</view>
    <view v-for="row in venueRows" :key="row.store.id" class="venue-row" role="button" @tap="go('venue',row.store,row.slot)">
      <view v-if="row.album?.urls.length" class="venue-cover">
        <image class="cover" mode="aspectFill" lazy-load :src="row.album.urls[0]"/>
        <text v-if="row.album.example">示例图</text>
      </view>
      <view v-else-if="!row.album&&!row.failed" class="ghost cover"/>
      <view class="flex venue-name"><view class="grow place-name">{{row.store.name}}</view><text class="rate">{{row.price}}</text></view>
      <view class="flex venue-line">
        <view class="grow">
          <view class="availability"><text v-if="row.status">{{row.status}}</text><text v-if="row.occupancy">{{row.occupancy}}</text><text>{{row.when}}</text></view>
          <view class="muted">{{row.distance?row.distance+' · ':''}}{{row.store.address}}</view>
        </view>
        <view v-if="row.detail&&(row.store.address||row.detail.latitude!=null)" class="navigate" role="button" @tap.stop="navigate(row.store,row.detail)">
          <MonoIcon name="Navigation" tone="accent" :size="18"/>{{row.detail?.latitude!=null&&row.detail?.longitude!=null?'导航':'复制地址'}}
        </view>
      </view>
    </view>
    <view v-if="!venues.length&&!busy&&!error" class="empty">暂无营业门店</view>
  </template>
  <template v-if="page==='venue'">
    <view class="poster">
      <VenueGallery v-if="album.urls.length" :album="album"/>
      <view class="caption"><view class="big">{{store.name}}</view>{{details.is24h?'全天营业':details.openTime?details.openTime.slice(0,5)+' – '+details.closeTime.slice(0,5):''}}　{{rate(store,details)}}</view>
    </view>
    <view class="flex">
      <view class="grow">
        <view v-if="occupancyText(details.store)" class="venue-live">{{occupancyText(details.store,true)}}</view>
        <view class="sub" selectable>{{store.address}}</view>
      </view>
      <button class="small line" v-if="store.address||canNavigate" @tap="navigate(store,details)">{{canNavigate?'导航':'复制地址'}}</button>
    </view>
    <view class="venue-info" v-if="info.intro">{{info.intro}}</view>
    <view class="amenity" v-if="info.facilities.length"><text class="muted">设施</text><view class="grow">{{info.facilities.join(' · ')}}</view></view>
    <view class="amenity" v-if="info.equipment.length"><text class="muted">器械</text><view class="grow">{{info.equipment.join(' · ')}}</view></view>
    <view v-if="info.guide" class="entry-guide">
      <view class="flex" role="button" :aria-expanded="guideOpen" @tap="guideOpen=!guideOpen">入场指引<uni-icons :type="guideOpen?'up':'down'" :size="16" color="#bbb"/></view>
      <view v-if="guideOpen" class="sub">{{info.guide}}</view>
    </view>
    <picker v-if="last" mode="date" :start="dateKey(now)" :end="last" :value="day" @change="changeDate($event.detail.value)">
      <view class="sub">{{day}} · 可约至 {{last}} ›</view>
    </picker>
    <view class="dates">
      <view class="date" v-for="(d,i) in days" :class="{chosen:d===day}" :key="d" @tap="changeDate(d)">{{i===0?'今天':d.slice(5).replace('-','/')}}</view>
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
    <view class="dock flex"><view class="grow">{{chosen?range(chosen.startAt,chosen.endAt):'请选择时段'}}<view class="muted"><text v-if="chosen&&dateKey(chosen.startAt)!==day">{{dateKey(chosen.startAt).slice(5)}} · </text>{{chosen?selected.length+' 段 · '+money(chosen.priceCent):day}}</view></view>
      <button class="small" :disabled="busy||!!error||!chosen||!available(chosen,now)||details.admissionPaused" @tap="confirmSlot(chosen)">确认时段</button></view>
  </template>
  <BookingConfirm v-if="page==='confirm'&&slot.startAt" :store="store" :booking-slot="slot" :order="order"
    :details="details" :cover="album.urls[0]" :now="now" :extending="extending" :options="paymentChoices"
    :channel="channel" :busy="busy" :failed="!!error" @edit="editBooking" @reservation="goToReservation"
    @select="channel=$event" @submit="pay"/>
  <template v-if="page==='reservation'">
    <view class="reservation-hero" :class="{'has-photo':album.urls.length}">
      <VenueGallery v-if="album.urls.length" :album="album"/>
      <view class="reservation-name">{{order.storeName||store.name}}</view>
      <view class="flex reservation-date">
        <text>{{dayText(order.startAt,true)}}</text>
        <text :class="{positive:order.status==='IN_USE'||entry.allowed}">{{entry.allowed?entry.note:label(order.status)}}</text>
      </view>
      <view class="reservation-time">{{range(order.startAt,order.endAt)}}</view>
      <view v-if="reservationVisit?.entryAt" class="sub">{{relativeTime(order.startAt,reservationVisit.entryAt)}} 已入场</view>
      <view v-else-if="order.status==='RESERVED'&&!entry.allowed" class="sub" :class="{signal:access.unavailableReason&&access.unavailableReason!=='OUTSIDE_ACCESS_WINDOW'}">{{entry.note}}</view>
      <view v-else-if="order.status==='PENDING_PAYMENT'&&order.payDeadline" class="sub">支付截止 {{stamp(order.payDeadline)}}</view>
      <view v-if="cancellation(order)" class="sub">{{cancellation(order)}}</view>
      <view v-if="access.unavailableReason==='ADMISSION_PAUSED'&&access.pauseReason" class="sub">{{access.pauseReason}}</view>
    </view>
    <view class="flex reservation-address" v-if="store.address||canNavigate">
      <view class="grow">
        <view v-if="occupancyText(details.store)" class="venue-live">{{occupancyText(details.store,true)}}</view>
        <view class="sub" selectable>{{store.address}}</view>
      </view>
      <view class="navigate" role="button" @tap="navigate(store,details)">{{canNavigate?'导航':'复制地址'}}<MonoIcon v-if="canNavigate" name="ArrowUpRight" tone="accent" :size="16"/></view>
    </view>
    <view class="row"><MonoIcon name="CreditCard" tone="item" :size="18"/><text class="grow">{{order.benefitType==='TIME_FEE'?'预约金额':'使用权益'}}</text><text>{{benefit(order)}}</text></view>
    <view v-if="order.orderNo" class="row fold" role="button" :aria-expanded="numberOpen" @tap="numberOpen=!numberOpen">预约编号<view :class="{expanded:numberOpen}"><MonoIcon name="ChevronRight" tone="arrow" :size="17"/></view></view>
    <view v-if="numberOpen" class="row"><text selectable class="grow">{{order.orderNo}}</text><view class="navigate" role="button" @tap="copyOrder">复制</view></view>
    <view class="visit-links">
      <MemberLink icon="MessageCircle" title="反馈问题" @select="support('FAULT',{orderId:order.id,storeId:order.storeId})"/>
      <view v-if="mayCancel(order)" role="button" class="row" @tap="go('cancel',order)">取消预约<MonoIcon name="ChevronRight" tone="arrow" :size="17"/></view>
    </view>
    <view class="dock visit-dock" v-if="order.id&&!error">
      <button v-if="entry.contact" :disabled="busy" @tap="contactMerchant(order,entry)">{{entry.action}}</button>
      <button v-else-if="access.failed" :disabled="busy" @tap="retryAccess">重新加载</button>
      <button v-else-if="order.status==='PENDING_PAYMENT'" :disabled="busy" @tap="resumePayment(order)">继续支付</button>
      <button v-else-if="entry.allowed" :disabled="busy" @tap="go('door',order)">到店入场</button>
      <button v-else-if="reservationVisit" :disabled="busy" @tap="go(reservationLive?'session':'bill',reservationVisit)">{{reservationLive?'查看训练':'查看账单'}}</button>
      <button v-else-if="order.status==='IN_USE'||order.status==='FINISHED'" class="quiet" :disabled="busy" @tap="go('bills')">训练记录</button>
      <button v-else-if="order.status==='CANCEL_PENDING'||order.status==='NO_SHOW_PENDING'" class="quiet" :disabled="busy" @tap="run(()=>show('reservation'))">刷新进度</button>
      <button v-else-if="order.status==='CANCELLED'||order.status==='NO_SHOW'" :disabled="busy" @tap="go('venues')">重新预约</button>
      <button v-else class="quiet" :disabled="busy" @tap="go('today')">回到今天</button>
    </view>
  </template>
  <template v-if="page==='paid'||page==='cancel'">
    <view class="cap" selectable>{{label(order.status)}} · {{order.orderNo}}</view>
    <view class="big">{{order.storeName}}</view>
    <view>{{dayText(order.startAt)}}　{{range(order.startAt,order.endAt)}}</view>
    <view class="rule"/>
    <template v-if="page==='cancel'">
      <view class="sub">{{order.status==='PENDING_PAYMENT'?'未付款，取消后释放名额。':mayCancel(order)?'取消后将收回通行权限，再退款或返还卡权益。':'已过自助取消时间，如遇故障请联系门店。'}}</view>
      <!-- #ifdef MP-WEIXIN -->
      <view v-if="hasCalendar('ENTRY',order.id)" class="sub">取消后请在手机日历中删除入场提醒。</view>
      <!-- #endif -->
      <input v-model="reason" maxlength="200" placeholder="取消原因（默认个人行程调整）"/>
      <button class="line" :disabled="busy||!!error||!mayCancel(order)" @tap="cancel">确认取消预约</button>
      <button @tap="back()">保留预约</button>
    </template>
    <template v-else-if="page==='paid'">
      <view class="title">{{batchSize>1?'已预约 '+batchSize+' 个连续时段':label(order.status)}}</view>
      <view v-if="order.paymentChannel" class="row">支付方式 <text>{{paymentLabel(order.paymentChannel)}}</text></view>
      <view class="row">预约权益 / 预付 <text>{{batchSize>1&&page==='paid'&&order.benefitType==='COUNT_CARD'?'扣 '+batchSize+' 次':benefit(order)}}</text></view>
      <view class="sub">{{entry.note}}</view>
      <button v-if="access.failed" @tap="retryAccess">重新加载</button>
      <view class="sub">通行截止 {{stamp(access.authorizedEndAt)}}</view>
      <!-- #ifdef MP-WEIXIN -->
      <CalendarReminder v-if="order.id&&order.status==='RESERVED'" kind="ENTRY" :record="order"/>
      <!-- #endif -->
      <button v-if="entry.allowed" @tap="go('door',order)">到店入场</button>
      <button v-else @tap="go('orders')">我的预约</button>
      <button class="line" @tap="go('today')">返回今天</button>
    </template>
  </template>
  <template v-if="page==='door'">
    <view class="flex door-head">
      <view class="grow">
        <view class="place-name">{{order.storeName}}</view>
        <view class="sub">{{dayText(order.startAt)}}　{{range(order.startAt,order.endAt)}}</view>
      </view>
      <view class="door-link" role="button" @tap="support('SOS',{orderId:order.id,storeId:order.storeId})">
        <MonoIcon name="CircleHelp" tone="item" :size="18"/>现场求助
      </view>
    </view>
    <view class="door-center">
      <EntryStage :kind="doorStage.kind" :title="doorStage.title"/>
    </view>
    <view class="door-actions">
      <view v-if="!openingDoor">
        <button v-if="entry.contact" @tap="contactMerchant(order,entry)">{{entry.action}}</button>
        <button v-else-if="access.failed" :disabled="busy" @tap="retryAccess">重新加载</button>
        <button v-else-if="!entry.allowed&&!checkCurrent" :disabled="busy" @tap="showReservation">查看详情</button>
        <button v-else-if="canConfirm" :disabled="busy||!!error" @tap="enter">我已入场，开始计时</button>
        <button v-else :disabled="busy||!!error" @tap="scan(order)">{{doorStage.action||(demo?'确认到店':gateAction)}}</button>
        <view v-if="canReveal&&password" class="flex door-password" role="button" aria-label="隐藏临时密码" @tap="conceal">
          <text class="title">{{password}}</text><text class="muted">先输入 67# · 15 秒后隐藏</text>
        </view>
        <view v-else class="door-options">
          <view v-if="canReveal" class="door-link" role="button" @tap="reveal">
            <MonoIcon name="ShieldCheck" tone="item" :size="17"/>查看临时密码
          </view>
          <view v-if="doorHelp.contact" class="door-link" role="button" @tap="contactMerchant(order,doorHelp)">联系门店</view>
          <view v-if="doorHelp.feedback" class="door-link" role="button" @tap="support('FAULT',{orderId:order.id,storeId:order.storeId})">反馈问题</view>
        </view>
      </view>
    </view>
  </template>
  <template v-if="(page==='session'||page==='bill')&&visit.entryAt">
    <view class="flex visit-head">
      <text class="grow">{{visitStoreName}}</text>
      <text v-if="page==='session'">已训练 {{clock(now-Date.parse(visit.entryAt))}}</text>
      <text v-else-if="feeState==='ready'" :class="bill.status==='SETTLED'&&!bill.reviewRequired?'positive':'signal'">{{bill.reviewRequired?'待复核':label(bill.status)}}</text>
    </view>
    <template v-if="page==='session'">
      <view class="visit-focus training-clock">
        <view class="muted">{{training.title}}</view>
        <view class="hero timer-digits" :class="{signal:training.urgent}">{{training.time}}</view>
        <view class="meter"><view :style="{width:timeline+'%'}"/></view>
        <view class="flex muted"><text>{{hm(visit.entryAt)}} 入场</text><text>{{relativeTime(visit.entryAt,visit.authorizedEndAt)}} 结束</text></view>
        <view v-if="training.hint" class="warning">{{training.hint}}</view>
      </view>
      <!-- #ifdef MP-WEIXIN -->
      <CalendarReminder v-if="visitReady&&visit.status==='IN_STORE'" kind="END" :record="visit" :place="visitStoreName"/>
      <!-- #endif -->
      <view class="extend flex" v-if="renewal.slot" :class="{'renew-soon':training.urgent}">
        <view class="grow"><view class="renew-title">续至{{relativeTime(visit.entryAt,renewal.slot.endAt)}}</view><view class="muted">下一时段 · {{money(renewal.slot.priceCent)}}</view></view>
        <button class="small" :disabled="busy||!!error" @tap="confirmSlot(renewal.slot)">续时</button>
      </view>
      <view class="sub extend" v-else-if="!busy&&!error">{{renewalStatus||renewal.reason}}</view>
      <view v-if="feeState==='ready'" class="row"><MonoIcon name="CreditCard" tone="item" :size="18"/><text class="grow">{{summary.card||chargeLabel(bill)}}</text><text>{{summary.summary}}</text></view>
    </template>
    <template v-else>
      <view v-if="feeState==='ready'" class="visit-focus"><view class="hero">{{summary.title}}</view><view>{{summary.subtitle}}</view></view>
      <view v-if="visit.exitSource==='CAMERA_INFERRED'&&visit.reviewRequired" class="sub">离场时间按最后活动记录推断，账单待门店复核。</view>
      <view class="visit-stats">
        <view><view class="muted">训练时长</view>{{duration(visit)}}</view>
        <view v-if="feeState==='ready'"><view class="muted">{{summary.card&&!bill.basePaidCent?'额外支付':'实付金额'}}</view>{{money(summary.paid)}}</view>
      </view>
      <view class="row"><MonoIcon name="CalendarDays" tone="item" :size="18"/><text class="grow">{{dayText(visit.entryAt)}}</text><text>{{range(visit.entryAt,visit.exitAt)}}</text></view>
      <view v-if="feeState==='ready'&&summary.card&&summary.title!==summary.card" class="row">使用权益<text>{{summary.card}}</text></view>
    </template>
    <view v-if="ordersUnavailable" class="sub">暂时无法查看关联预约</view>
    <view v-if="feeState==='loading'" class="row muted">费用查询中</view>
    <view v-else-if="feeState==='failed'" class="row">
      <text>费用暂不可用</text>
      <button class="small quiet" :disabled="busy" @tap="loadFees">刷新费用</button>
    </view>
    <view v-else-if="feeState==='ready'" class="row fold" role="button" :aria-expanded="feesOpen" @tap="feesOpen=!feesOpen">{{page==='session'?'费用明细':'结算明细'}}<view :class="{expanded:feesOpen}"><MonoIcon name="ChevronRight" tone="arrow" :size="17"/></view></view>
    <view v-if="feeState==='ready'&&feesOpen" class="fee-breakdown">
      <view class="row">计费方式 <text>{{chargeLabel(bill)}}</text></view>
      <view class="row">预约结束 <text>{{stamp(visit.authorizedEndAt)}}</text></view>
      <view v-if="bill.exitGraceMinutes" class="row">离场宽限 <text>{{bill.exitGraceMinutes}} 分钟</text></view>
      <view v-if="bill.baseUsageCent!=null" class="row">{{bill.isEstimate?'预计使用费':'实际使用费'}} <text>{{money(bill.baseUsageCent)}}</text></view>
      <view class="row">预约预付 <text>{{money(prepayment(bill,order))}}</text></view>
      <view class="row">超时 {{bill.overtimeMinutes||0}} 分钟 <text>{{money(bill.overtimeAmountCent)}}</text></view>
      <view class="row" v-if="bill.refundCent>(bill.baseRefundedCent||0)">{{bill.isEstimate?'预计退还':'待退预付'}} <text>{{money(bill.refundCent-(bill.baseRefundedCent||0))}}</text></view>
      <view class="row" v-if="bill.baseRefundedCent">已退预付 <text>{{money(bill.baseRefundedCent)}}</text></view>
      <view class="row" v-if="bill.refundDueCent">待退补缴 <text>{{money(bill.refundDueCent)}}</text></view>
      <view class="row" v-if="bill.adjustmentCent">账单调整 <text>{{money(bill.adjustmentCent)}}</text></view>
      <view class="row" v-if="bill.paidCent">已补缴 <text>{{money(bill.paidCent)}}</text></view>
      <view class="row">{{bill.isEstimate?'预计待补缴':'待补缴'}} <text>{{money(bill.remainingCent)}}</text></view>
      <view class="sub" v-if="bill.overtimePriceCent!=null">超时 {{money(bill.overtimePriceCent)}} / 分钟 · 封顶 {{money(bill.overtimeCapCent)}}</view>
      <view v-if="bill.isEstimate" class="sub">费用以离场结算为准</view>
      <view v-if="page==='session'" role="button" class="navigate" @tap="loadFees">刷新费用</view>
    </view>
    <view class="visit-section" v-if="page==='bill'">售后与记录</view>
    <view class="visit-links">
      <MemberLink v-if="page==='session'" icon="CircleHelp" title="现场求助" @select="support('SOS',{visitId:visit.id,storeId:visit.storeId})"/>
      <MemberLink v-else icon="ReceiptText" title="费用申诉" @select="support('APPEAL',{visitId:visit.id,storeId:visit.storeId})"/>
      <MemberLink icon="MessageCircle" :title="page==='bill'?'设备或场地故障':'反馈问题'" @select="support('FAULT',{visitId:visit.id,storeId:visit.storeId})"/>
      <MemberLink v-if="page==='bill'" icon="Clock3" title="结算修订记录" @select="detail('versions',visit.id)"/>
    </view>
    <view class="dock visit-dock">
      <button v-if="page==='session'" class="quiet finish-training" :disabled="busy||!!error||!finishable" @tap="finish">结束锻炼并结算</button>
      <button v-else-if="payable" :disabled="busy||!!error" @tap="settle">模拟补缴 {{money(bill.remainingCent)}}</button>
      <button v-else class="quiet" :disabled="busy" @tap="go('today')">回到今天</button>
    </view>
  </template>
  <OrderRecords v-if="page==='orders'" :orders="orders" :labels="labels" :busy="busy" :error="error"
    @refresh="run(()=>show('orders'))" @open="go('reservation',$event)" @resume="resumePayment"/>
  <TrainingRecords v-if="page==='bills'" :visits="visits" :stores="stores" :busy="busy" :error="error"
    @open="go($event.status==='IN_STORE'&&!$event.exitAt?'session':'bill',$event)" @book="go('venues')"/>
  <template v-if="page==='cards'&&!skeleton">
    <template v-if="held.length">
      <swiper class="pass-deck" :current="passIndex" @change="changePass($event.detail.current)">
        <swiper-item v-for="c in held" :key="c.id">
          <MemberPass :card="c" :now="now" :status="label(cardState(c,now))"
            :merchant="branches(c)[0]?.merchantName" :stores="branches(c).length"
            @open="go('card',c)" @book="go('eligible',c)"/>
        </swiper-item>
      </swiper>
      <view class="page-dots" v-if="held.length>1">
        <view v-for="(c,i) in held" :key="c.id" :class="{on:i===passIndex}" @tap="changePass(i)"/>
      </view>
      <view v-if="recentUsage?.length" class="usage">
        <view class="flex">
          <text>最近使用</text>
          <view class="muted" role="button" @tap="go('ledger','/member-cards/'+selectedPass.id+'/ledger')">全部记录 ›</view>
        </view>
        <view v-for="r in recentUsage" :key="r.id" class="use-line flex">
          <view class="grow">{{ledgerLabel(r)}} <text class="muted">{{stamp(r.createdAt)}}</text></view>
          <text v-if="r.countDelta">{{r.countDelta>0?'+':''}}{{r.countDelta}} 次</text>
        </view>
      </view>
      <view v-if="recentUsage===null" class="sub" role="button" @tap="changePass(passIndex)">使用记录加载失败，点击重试</view>
    </template>
    <view v-else-if="!busy&&!error" class="empty">
      暂无在用会员卡
      <button @tap="go('shop')">选购会员卡</button>
    </view>
    <view class="account">
      <MemberLink icon="Wallet" title="账户余额" :value="money(wallet.balanceCent)" @select="go('ledger','/wallet/ledger')"/>
      <MemberLink icon="ReceiptText" title="交易记录" @select="go('ledger','/payments')"/>
      <MemberLink v-if="previous.length" icon="Clock3" title="历史卡片" :value="previous.length+' 张'" @select="go('archive')"/>
    </view>
  </template>
  <template v-if="page==='archive'">
    <RecordRow v-for="(c,i) in previous" :key="c.id" :first="i===0" icon="CreditCard" :title="c.productSnapshot?.name||c.productName||'会员卡'"
      :subtitle="(branches(c)[0]?.merchantName||'')+(c.validTo?'　'+recordTime(c.validTo)+' 到期':'')"
      :amount="label(cardState(c,now))" quiet link @select="go('card',c)"/>
    <view v-if="!previous.length&&!busy" class="empty">暂无历史卡片</view>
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
    <view v-if="card.validFrom" class="sub">生效时间 · {{dateKey(card.validFrom)}} {{hm(card.validFrom)}}</view>
    <view v-if="branches(card).length" class="sub">适用门店 · {{branchNames}}</view>
    <MemberLink icon="ReceiptText" title="使用记录" @select="go('ledger','/member-cards/'+card.id+'/ledger')"/>
    <view class="row">模拟购卡金额 <text>{{money(card.purchaseAmountCent)}}</text></view>
    <MemberLink v-if="card.purchaseAmountCent>0&&(card.validFrom||card.validTo)" icon="CircleHelp" title="费用申诉" @select="support('APPEAL',{memberCardId:card.id})"/>
    <view v-if="progress" class="sub">退卡进度 · {{progress}}</view>
    <button v-if="card.status==='PENDING_PAYMENT'" @tap="cardAction('mock-payment')">模拟支付</button>
    <view v-if="['ACTIVE','FROZEN'].includes(card.status)" class="row sub" role="button" @tap="refundOpen=!refundOpen">申请退卡 <text>{{refundOpen?'收起':'›'}}</text></view>
    <input v-if="card.status==='PENDING_PAYMENT'||refundOpen"  v-model="reason" placeholder="取消或退卡原因（选填）"/>
    <button class="line" v-if="card.status==='PENDING_PAYMENT'" @tap="cardAction('cancellation')">取消购卡</button>
    <button class="line" v-if="refundOpen" @tap="cardAction('refund-request')">查看退卡资格</button>
  </template>
  <LedgerRecords v-if="page==='ledger'" :rows="rows" :source="source" :card="card" :busy="busy" :error="error"
    @payment="detail('payment',$event)" @order="go('reservation',{id:$event})"/>
  <template v-if="(page==='me'&&!skeleton)||page==='profile'">
    <view class="identity flex" role="button" aria-label="编辑头像和昵称" @tap="editProfile">
      <image v-if="profile.avatarData" class="monogram" mode="aspectFill" :src="profile.avatarData"/>
      <view v-else class="monogram">{{initial}}</view>
      <view class="grow"><view class="member-name">{{profile.nickname?.trim()||'MONO 会员'}}</view>
      <view v-if="page==='me'" class="muted">个人资料</view>
      <view v-else-if="profile.phoneVerified" class="sub">{{profile.phoneMasked||'已绑定手机号'}}</view></view>
      <MonoIcon name="ChevronRight"/>
    </view>
    <template v-if="page==='me'">
      <view v-if="featured" class="pass-summary" role="button" @tap="go('card',featured)">
        <view class="flex"><view class="grow">{{featured.productSnapshot?.name||featured.productName||'会员卡'}}</view><MonoIcon name="ArrowUpRight" tone="ink"/></view>
        <view class="pass-time" v-if="cardState(featured,now)!=='ACTIVE'">{{label(cardState(featured,now))}}</view>
        <view class="pass-time" v-else-if="featured.cardType==='MONTH_CARD'&&remainingDays>0"><text>剩余 </text>{{remainingDays}}<text> 天</text></view>
        <view class="pass-time" v-else-if="featured.remainingCount!=null"><text>剩余 </text>{{featured.remainingCount}}<text> 次</text></view>
        <view class="pass-time" v-else>生效中</view>
      </view>
      <MemberLink v-else icon="CreditCard" title="我的卡包" @select="go('cards')"/>
      <MemberLink icon="CalendarDays" title="我的预约" :value="reservationStatus" @select="go('orders')"/>
      <MemberLink icon="Dumbbell" title="训练记录" @select="go('bills')"/>
      <MemberLink icon="ReceiptText" title="消费账单" @select="detail('history')"/>
      <view class="divider">
        <MemberLink icon="ShieldCheck" title="商家与信用" @select="detail('relations')"/>
        <!-- #ifdef MP-WEIXIN -->
        <MemberLink v-if="!localMember" icon="Clock3" title="消息提醒" @select="go('reminders')"/>
        <!-- #endif -->
        <MemberLink icon="Settings" title="资料与隐私" @select="go('profile')"/>
        <MemberLink icon="CircleHelp" title="帮助与反馈" @select="support('cases')"/>
        <MemberLink v-if="current" icon="MessageCircle" title="现场求助" @select="support('SOS',{storeId:current.storeId})"/>
      </view>
    </template>
    <template v-else>
      <button class="line" :disabled="busy" @tap="bind()">{{profile.phoneVerified?'解绑手机号':'绑定手机号'}}</button>
      <button class="line" v-if="hasFaces" @tap="detail('faces')">管理历史授权</button>
      <button class="line" @tap="logout">退出登录</button>
    </template>
  </template>
  <view class="tabs" v-if="tabs[page]">
    <view v-for="(name,k) in tabs" :key="k" class="tab" role="button" :aria-label="name" :class="{active:k===page}" @tap="go(k)">
      <MonoIcon :name="tabIcons[k]" :size="22" :tone="k===page?'accent':'tab'"/><text>{{name}}</text>
    </view>
  </view>
  <PhoneBinding v-if="editor==='phone'" @saved="phoneSaved" @close="editor=''" @expired="expired"/>
  <ProfileEditor v-else-if="editor" :profile="profile" :onboarding="editor==='welcome'"
    @saved="profileSaved" @close="editor=''" @expired="expired"/>
  <ConfirmSheet ref="sheet"/>
</view>
</template>
<style src="./mono.css"></style>
